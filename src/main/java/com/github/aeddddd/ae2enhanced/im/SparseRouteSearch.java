package com.github.aeddddd.ae2enhanced.im;

import appeng.api.storage.data.IAEItemStack;
import java.util.*;
import java.math.BigInteger;
import static com.github.aeddddd.ae2enhanced.im.SupplyGraph.get;
import static java.math.BigInteger.ZERO;
import static java.math.BigInteger.ONE;

/**
 * 只建议执行次数，不传播证明、下界、不可行或剪枝结论给精确求解器。
 * 非基变量稀疏字典，按缺料、执行数分别估价。所有结果回到整数库存另行验证。
 */
final class SparseRouteSearch {
    private static final double TOL = 1e-7;
    private final SupplyTrial trial;
    private final SupplyGraph b;
    private final SearchBudget budget;
    private final int n;
    private final Map<IAEItemStack, Integer> key = new LinkedHashMap<>();
    private final Map<IAEItemStack, Integer> buy = new LinkedHashMap<>();
    private int visits, pivots, candidates, work, serial;
    private final int width;
    private long bestRuns = Long.MAX_VALUE;
    private double rejected = Double.POSITIVE_INFINITY;
    private double bound = Double.POSITIVE_INFINITY;
    private final boolean shopping;
    private final int limit;
    private boolean dropped;
    private final boolean cuts;
    private final BigInteger batchLimit;
    private int cutCount;
    private long pendingCells;
    private int rounds;
    private int repairs;
    private BigInteger deadCost;
    private List<IntegerPlan.Execution> deadJobs;
    private Map<IAEItemStack, BigInteger> deadStock;
    private final double[] scratch;
    private final int[] touched;
    private final boolean[] seen;

    private SparseRouteSearch(SupplyTrial trial, boolean shopping, SearchBudget budget, int limit, boolean cuts,
            BigInteger batchLimit) {
        this.trial = trial;
        this.b = trial.b;
        this.budget = budget;
        this.limit = limit;
        this.cuts = cuts;
        this.batchLimit = batchLimit;
        this.shopping = shopping;
        n = b.moves.size();
        for (IAEItemStack k : b.keys) {
            key.put(k, key.size());
            if (shopping && trial.raw(k)) buy.put(k, n + buy.size());
        }
        width = n + buy.size();
        scratch = new double[width];
        touched = new int[width];
        seen = new boolean[width];
    }
    static boolean suggest(SupplyTrial trial, boolean shopping, int limit) throws InterruptedException {
        return suggest(trial, shopping, limit, true);
    }
    static boolean suggest(SupplyTrial trial, boolean shopping, int limit, boolean cuts) throws InterruptedException {
        return suggest(trial, shopping, limit, cuts, null);
    }

    // 大图有多个外购缺口时，单独试一轮便宜的首批来源。限制只用于换路，不参与原单排除。
    static void discount(SupplyTrial trial) throws InterruptedException {
        BigInteger cost = trial.best.cost;
        BigInteger cap = cost.shiftRight(2);
        suggest(trial, true, 512, true, cap);
        if (trial.best.cost.shiftLeft(1).compareTo(cost) > 0) suggest(trial, true, 512, false, cap);
    }

    private static boolean suggest(SupplyTrial trial, boolean shopping, int limit, boolean cuts, BigInteger batchLimit)
            throws InterruptedException {
        SupplyGraph b = trial.b;
        if (b.moves.isEmpty() || b.moves.size() > 256 || b.keys.size() > 512 || !b.emit.isEmpty()
                || b.target.bitLength() > 46 || !b.budget.canRefine(b.keys.size(), b.moves.size() + b.keys.size()))
            return false;
        for (BigInteger v : b.stock.values())
            if (v.bitLength() > 46) return false;
        SearchBudget part = b.budget.probe(limit);
        if (part == null) return false;
        SupplyTrial inner = new SupplyTrial(trial, part);
        try {
            SparseRouteSearch s = new SparseRouteSearch(inner, shopping, part, limit, cuts, batchLimit);
            try {
                s.run();
            } catch (SearchBudget.BudgetException limited) {
                b.budget.check();
                s.dropped = true;
            }
            if (shopping && s.deadJobs != null) {
                SearchBudget more = b.budget.probe(160);
                if (more != null) {
                    try {
                        SupplyTrial extra = new SupplyTrial(inner, more);
                        try {
                            s.boot(extra);
                        } finally {
                            inner.best = extra.best;
                        }
                    } finally {
                        b.budget.charge(more);
                    }
                }
            }
            // 只有本轮采纳了新路线，才允许省略后续的可选换路。继承的报价不算本轮成功。
            return inner.best != trial.best && s.candidates > 0 && !s.dropped && s.visits < limit && s.candidates < 32
                    && s.pivots < limit * 8 && s.work < s.workLimit() && (shopping || s.rejected >= s.bestRuns - TOL);
        } catch (SearchBudget.BudgetException | ArithmeticException ignored) {
            b.budget.check();
            return false;
        } finally {
            b.budget.charge(part);
            trial.best = inner.best;
        }
    }

    // 等待队列内的行不可变；共享行在各个分支上保守重复计费。
    private void enqueue(Queue<Frame> pending, Frame frame) throws InterruptedException {
        budget.checkTableau(frame.rows.length + 2, width + 2);
        long cells = frame.free.length + 2L * frame.rows.length + 2L * (frame.money.col.length + frame.calls.col.length);
        for (Row row : frame.rows) cells += 2L * row.col.length;
        budget.checkPendingCells(pendingCells + cells);
        pendingCells += cells;
        frame.cells = cells;
        pending.add(frame);
    }

    private static final class Row {
        final int[] col;
        final double[] a;
        final double rhs;
        Row(int[] col, double[] a, double rhs) {
            this.col = col;
            this.a = a;
            this.rhs = rhs;
        }
        Row(int j, double v, double rhs) {
            this(new int[] {j}, new double[] {v}, rhs);
        }
        double get(int j) {
            for (int k = 0; k < col.length; k++)
                if (col[k] == j) return a[k];
            return 0;
        }
        Row scale(double f, double constant) {
            double[] v = a.clone();
            for (int i = 0; i < v.length; i++) v[i] *= f;
            return new Row(col, v, rhs * f + constant);
        }
        Row pivot(int j) {
            double f = get(j);
            double[] v = a.clone();
            for (int i = 0; i < v.length; i++) v[i] = (col[i] == j ? 1 : -v[i]) / f;
            return new Row(col, v, -rhs / f);
        }
    }
    private Row add(Row a, Row b, int j, double v) {
        if (v == 0) return a;
        int len = 0;
        for (int i = 0; i < a.col.length; i++) {
            int k = a.col[i];
            if (k == j) continue;
            touched[len++] = k;
            seen[k] = true;
            scratch[k] = a.a[i];
        }
        for (int i = 0; i < b.col.length; i++) {
            int k = b.col[i];
            if (!seen[k]) {
                touched[len++] = k;
                seen[k] = true;
            }
            scratch[k] += b.a[i] * v;
        }
        int count = 0;
        for (int i = 0; i < len; i++)
            if (Math.abs(scratch[touched[i]]) > 1e-11) count++;
        int[] col = new int[count];
        double[] values = new double[count];
        int p = 0;
        for (int i = 0; i < len; i++) {
            int k = touched[i];
            if (Math.abs(scratch[k]) > 1e-11) {
                col[p] = k;
                values[p++] = scratch[k];
            }
            seen[k] = false;
            scratch[k] = 0;
        }
        return new Row(col, values, a.rhs + v * b.rhs);
    }
    // basic = rhs + A * nonbasic。父层各行不可变；兄弟分支只复制行引用。
    private final class Frame {
        final int id = serial++;
        long cells;
        final int[] free, base;
        final Row[] rows;
        Row money, calls;
        Frame(int extra) {
            free = new int[width];
            base = new int[key.size() + extra];
            rows = new Row[key.size() + extra];
            for (int j = 0; j < width; j++) free[j] = j;
            for (int i = 0; i < base.length; i++) base[i] = width + i;
        }
        Frame(Frame p, int i, double floor, boolean up) {
            free = p.free.clone();
            int z = p.rows.length;
            rows = Arrays.copyOf(p.rows, z + 1);
            base = Arrays.copyOf(p.base, z + 1);
            rows[z] = p.rows[i].scale(up ? 1 : -1, up ? -floor - 1 : floor);
            base[z] = width + z;
            money = p.money;
            calls = p.calls;
        }
        // 对原字典中的整数非基变量取分数部分，新增松弛列保守当作连续量。
        Frame(Frame p, int i) {
            this(p, i, 0, true);
            Row r = p.rows[i];
            double f = r.rhs - Math.floor(r.rhs);
            double[] c = new double[r.col.length];
            for (int z = 0; z < c.length; z++) {
                double v = r.a[z];
                if (free[r.col[z]] < width + key.size()) {
                    double frac = v - Math.floor(v);
                    c[z] = Math.min(frac / (1 - f), (1 - frac) / f);
                } else
                    c[z] = Math.max(v / (1 - f), -v / f);
            }
            rows[rows.length - 1] = new Row(r.col, c, -1);
        }
        // 首次缺少启动材料：试用其他净供给，或禁用这次受阻活动。
        Frame(Frame p, int i, IAEItemStack blocked) {
            this(p, i, 0, false);
            BigInteger gap = b.moves.get(base[i]).in.get(blocked).subtract(get(b.stock, blocked));
            Row cut = new Row(new int[0], new double[0], -gap.doubleValue());
            int raw = buy.getOrDefault(blocked, -1);
            for (int j = 0; j < free.length; j++) {
                int id = free[j];
                double q = id == raw ? 1 : id < n ? get(b.moves.get(id).net, blocked).doubleValue() : 0;
                if (q > 0) cut = add(cut, new Row(j, 1, 0), -1, q);
            }
            for (int j = 0; j < p.base.length; j++) {
                if (j == i) continue;
                int id = base[j];
                double q = id == raw ? 1 : id < n ? get(b.moves.get(id).net, blocked).doubleValue() : 0;
                if (q > 0) cut = add(cut, rows[j], -1, q);
            }
            rows[rows.length - 1] = cut;
        }
        boolean startup(Queue<Frame> pending) throws InterruptedException {
            for (int i = 0; i < base.length; i++) {
                if ((i & 31) == 0) budget.check();
                if (base[i] >= n || rows[i].rhs < TOL) continue;
                SupplyGraph.Move m = b.moves.get(base[i]);
                for (IAEItemStack k : m.in.keySet()) {
                    BigInteger gap = m.in.get(k).subtract(get(b.stock, k));
                    if (gap.signum() <= 0 || get(m.net, k).signum() < 0 && get(m.net, k).negate().equals(m.in.get(k)))
                        continue;
                    Frame next = new Frame(this, i, k);
                    if (next.rows[rows.length].rhs >= -TOL) continue;
                    enqueue(pending, new Frame(this, i, 0, false));
                    enqueue(pending, next);
                    return true;
                }
            }
            return false;
        }
        // 若一组活动按累计净增也无法开工，则第一张开工的活动不能依赖组内其他产物。
        // 只影响浮点探路。另保留整组不用的分支，所有可接受结果仍以完整调度为准。
        boolean blocked(Queue<Frame> pending) throws InterruptedException {
            if (n > 96 || pending.size() > 84 || rows.length >= key.size() + 72) return false;
            long[] amount = new long[width];
            for (int i = 0; i < base.length; i++)
                if (base[i] < width) {
                    if (!Double.isFinite(rows[i].rhs) || rows[i].rhs > 0x1p46) return false;
                    amount[base[i]] = Math.round(rows[i].rhs);
                }
            Map<IAEItemStack, BigInteger> supply = new HashMap<>(b.stock);
            buy.forEach((k, j) -> supply.merge(k, BigInteger.valueOf(amount[j]), BigInteger::add));
            BitSet waiting = new BitSet();
            for (int j = 0; j < n; j++)
                if (amount[j] > 0) waiting.set(j);
            boolean changed;
            do {
                budget.check();
                changed = false;
            outer:
                for (int j = waiting.nextSetBit(0); j >= 0; j = waiting.nextSetBit(j + 1)) {
                    SupplyGraph.Move m = b.moves.get(j);
                    for (IAEItemStack k : m.in.keySet())
                        if (get(supply, k).compareTo(m.in.get(k)) < 0) continue outer;
                    BigInteger count = BigInteger.valueOf(amount[j]);
                    m.net.forEach((k, q) -> {
                        if (q.signum() > 0) supply.merge(k, q.multiply(count), BigInteger::add);
                    });
                    waiting.clear(j);
                    changed = true;
                }
            } while (changed);
            if (waiting.isEmpty()) return false;
            Map<IAEItemStack, BigInteger> gaps = new LinkedHashMap<>();
            for (int j = waiting.nextSetBit(0); j >= 0; j = waiting.nextSetBit(j + 1)) {
                SupplyGraph.Move m = b.moves.get(j);
                for (IAEItemStack k : m.in.keySet())
                    if (get(supply, k).compareTo(m.in.get(k)) < 0) {
                        gaps.merge(k, m.in.get(k).subtract(get(b.stock, k)), BigInteger::min);
                        break;
                    }
            }
            if (gaps.size() > 8) return false;
            for (IAEItemStack k : gaps.keySet()) {
                Row cut = new Row(new int[0], new double[0], -gaps.get(k).doubleValue());
                for (int j = 0; j < width; j++) {
                    int id = free[j];
                    double q = gain(id, k, waiting);
                    if (q > 0) cut = add(cut, new Row(j, 1, 0), -1, q);
                }
                for (int i = 0; i < base.length; i++) {
                    double q = gain(base[i], k, waiting);
                    if (q > 0) cut = add(cut, rows[i], -1, q);
                }
                if (cut.rhs >= -TOL) return false;
                Frame child = new Frame(this, 0, 0, false);
                child.rows[rows.length] = cut;
                enqueue(pending, child);
            }
            Row disabled = new Row(new int[0], new double[0], 0);
            for (int i = 0; i < base.length; i++)
                if (waiting.get(base[i])) disabled = add(disabled, rows[i], -1, -1);
            Frame child = new Frame(this, 0, 0, false);
            child.rows[rows.length] = disabled;
            enqueue(pending, child);
            return true;
        }
        double gain(int id, IAEItemStack k, BitSet waiting) {
            if (id < n) return waiting.get(id) ? 0 : get(b.moves.get(id).net, k).doubleValue();
            return id == buy.getOrDefault(k, -1) ? 1 : 0;
        }
        boolean relax() throws InterruptedException {
            while (true) {
                if (work > workLimit() || pivots > limit * 8) return false;
                budget.check();
                work += rows.length;
                int i = -1;
                for (int k = 0; k < rows.length; k++) {
                    if (!Double.isFinite(rows[k].rhs)) return false;
                    if (rows[k].rhs < -TOL && (i < 0 || rows[k].rhs < rows[i].rhs)) i = k;
                }
                if (i < 0) return true;
                Row r = rows[i];
                int j = -1;
                double low = 0, run = 0;
                for (int z = 0; z < r.col.length; z++) {
                    if (r.a[z] < TOL) continue;
                    int c = r.col[z];
                    double primary = money.get(c) / r.a[z], secondary = calls.get(c) / r.a[z];
                    if (j < 0 || primary < low - TOL
                            || Math.abs(primary - low) <= TOL
                                    && (secondary < run - TOL
                                            || Math.abs(secondary - run) <= TOL && free[c] < free[j])) {
                        j = c;
                        low = primary;
                        run = secondary;
                    }
                }
                if (j < 0) return false;
                budget.enterPivot();
                pivots++;
                int id = base[i];
                base[i] = free[j];
                free[j] = id;
                Row pivot = r.pivot(j);
                for (int k = 0; k < rows.length; k++)
                    if (k != i) rows[k] = add(rows[k], pivot, j, rows[k].get(j));
                rows[i] = pivot;
                money = add(money, pivot, j, money.get(j));
                calls = add(calls, pivot, j, calls.get(j));
            }
        }
    }
    private int workLimit() {
        return n <= 64 ? 420000 : 160000;
    }
    private void run() throws InterruptedException {
        // 首个产出目标的活动不能借用尚未生产的目标库存。
        List<Integer> starters = new ArrayList<>();
        boolean recursive = false;
        for (int i = 0; i < n; i++) {
            SupplyGraph.Move m = b.moves.get(i);
            if (get(m.net, b.graph.root).signum() <= 0) continue;
            if (get(m.in, b.graph.root).compareTo(get(b.stock, b.graph.root)) > 0)
                recursive = true;
            else
                starters.add(i);
        }
        if (starters.isEmpty()) return;
        Frame f = new Frame(recursive ? 1 : 0);
        if (recursive) {
            double[] ones = new double[starters.size()];
            Arrays.fill(ones, 1);
            f.rows[key.size()] = new Row(starters.stream().mapToInt(Integer::intValue).toArray(), ones, -1);
        }
        List<Map<Integer, Double>> initial = new ArrayList<>();
        for (int i = 0; i < key.size(); i++) initial.add(new LinkedHashMap<>());
        for (int j = 0; j < n; j++) {
            budget.check();
            if (!shopping && b.reached != null && !b.reached.get(j)) continue;
            SupplyGraph.Move m = b.moves.get(j);
            if (batchLimit != null) {
                BigInteger direct = ZERO;
                for (IAEItemStack k : m.in.keySet()) {
                    if (!buy.containsKey(k)) continue;
                    BigInteger gap = get(m.net, k).negate().subtract(get(b.stock, k));
                    if (gap.signum() > 0) direct = direct.add(gap.multiply(b.price(k)));
                }
                if (direct.compareTo(batchLimit) > 0) continue;
            }
            for (IAEItemStack k : m.net.keySet()) {
                BigInteger q = m.net.get(k);
                if (q.bitLength() > 46) return;
                if (q.signum() != 0) initial.get(key.get(k)).put(j, q.doubleValue());
            }
        }
        int[] cj = new int[n];
        double[] ca = new double[n];
        for (int j = 0; j < n; j++) {
            cj[j] = j;
            ca[j] = 1;
        }
        f.calls = new Row(cj, ca, 0);
        int[] mj = new int[buy.size()];
        double[] ma = new double[buy.size()];
        for (IAEItemStack k : buy.keySet()) {
            int j = buy.get(k);
            mj[j - n] = j;
            ma[j - n] = b.price(k).doubleValue();
            initial.get(key.get(k)).put(j, 1d);
        }
        f.money = new Row(mj, ma, 0);
        for (IAEItemStack k : key.keySet()) {
            int i = key.get(k);
            Map<Integer, Double> a = initial.get(i);
            int[] cols = new int[a.size()];
            double[] v = new double[a.size()];
            int j = 0;
            for (int c : a.keySet()) {
                cols[j] = c;
                v[j++] = a.get(c);
            }
            BigInteger rhs =
                    k.equals(b.graph.root) ? b.target.negate() : get(b.stock, k).subtract(get(trial.retain, k));
            f.rows[i] = new Row(cols, v, rhs.doubleValue());
        }
        if (trial.best != null) {
            bound = trial.best.cost.doubleValue();
            bestRuns = RouteSearch.runs(trial.best.jobs).min(BigInteger.valueOf(Long.MAX_VALUE)).longValue();
        }
        PriorityQueue<Frame> pending =
                new PriorityQueue<>(Comparator.comparingDouble((Frame p) -> Math.ceil(p.money.rhs - TOL))
                                .thenComparingDouble(p -> Math.ceil(p.calls.rhs - TOL))
                                .thenComparingInt(p -> -p.id));
        enqueue(pending, f);
        while (!pending.isEmpty() && visits++ < limit && candidates < 32 && pivots <= limit * 8
                && work <= workLimit()) {
            budget.enterNode();
            f = pending.remove();
            pendingCells -= f.cells;
            if (!f.relax()) continue;
            if (f.money.rhs > bound + TOL || f.money.rhs >= bound - TOL && f.calls.rhs >= bestRuns - TOL) continue;
            int i = -1;
            double score = -1;
            for (int k = 0; k < f.rows.length; k++) {
                if (f.base[k] >= n) continue;
                double val = f.rows[k].rhs;
                double d = Math.abs(val - Math.rint(val));
                // 不加割的换路尝试先决定不足一批的配方是否启用，避免低估首批采购。
                if (batchLimit != null && !cuts && val < 1 && d > TOL) d += 1;
                if (d > TOL && d > score) {
                    score = d;
                    i = k;
                }
            }
            if (i < 0) {
                if (pending.size() < 96 && f.rows.length < key.size() + 96 && f.startup(pending)) continue;
                if (shopping && f.blocked(pending)) continue;
                accept(f);
                continue;
            }
            if (shopping && rounds < 18 && (visits < 5 || visits % 29 == 0)) {
                rounds++;
                round(f);
            }
            if (cuts && cutCount < 10 && score > .05 && f.rows[i].col.length < 64) {
                cutCount++;
                enqueue(pending, new Frame(f, i));
                continue;
            }
            if (pending.size() >= 96 || f.rows.length >= key.size() + 96) {
                dropped = true;
                continue;
            }
            double x = f.rows[i].rhs, floor = Math.floor(x);
            boolean up = x - floor >= .5;
            enqueue(pending, new Frame(f, i, floor, !up));
            enqueue(pending, new Frame(f, i, floor, up));
        }
    }
    private void accept(Frame f) throws InterruptedException {
        long[] counts = new long[n];
        for (int i = 0; i < f.rows.length; i++)
            if (f.base[i] < n) {
                double q = f.rows[i].rhs;
                if (q < -TOL || q > 0x1p46 || !Double.isFinite(q)) {
                    dropped = true;
                    return;
                }
                counts[f.base[i]] = Math.round(q);
            }
        candidates++;
        evaluate(counts);
        if (!shopping && f.calls.rhs < bestRuns - TOL) rejected = Math.min(rejected, f.calls.rhs);
    }
    // 把小数向量转成真实批次，从成品向上游补足取整导致的内部缺口。
    private void round(Frame f) throws InterruptedException {
        long[] counts = new long[n];
        double[] values = new double[n];
        Map<IAEItemStack, BigInteger> stock = new LinkedHashMap<>(b.stock);
        stock.merge(b.graph.root, b.target.negate(), BigInteger::add);
        trial.retain.forEach((k, v) -> {
            if (!k.equals(b.graph.root)) stock.merge(k, v.negate(), BigInteger::add);
        });
        for (int i = 0; i < f.rows.length; i++)
            if (f.base[i] < n) {
                double q = f.rows[i].rhs;
                if (q < -TOL || q > 0x1p46 || !Double.isFinite(q)) return;
                int j = f.base[i];
                values[j] = q;
                counts[j] = (long) Math.floor(q + TOL);
                if (counts[j] > 0)
                    b.moves.get(j).net.forEach(
                            (k, d) -> stock.merge(k, d.multiply(BigInteger.valueOf(counts[j])), BigInteger::add));
            }
        for (int pass = 0; pass < Math.min(n + 1, 32); pass++) {
            budget.check();
            boolean changed = false;
            for (IAEItemStack k : b.keys) {
                if (get(stock, k).signum() >= 0 || buy.containsKey(k)) continue;
                int pick = -1;
                for (int j = 0; j < n; j++)
                    if (values[j] > TOL && get(b.moves.get(j).net, k).signum() > 0
                            && (pick < 0 || values[j] - counts[j] > values[pick] - counts[pick]))
                        pick = j;
                if (pick < 0) return;
                SupplyGraph.Move m = b.moves.get(pick);
                BigInteger missing = get(stock, k).negate().subtract(ONE).divide(m.net.get(k)).add(ONE);
                if (missing.bitLength() > 47) return;
                counts[pick] += missing.longValueExact();
                m.net.forEach((i, q) -> stock.merge(i, missing.multiply(q), BigInteger::add));
                changed = true;
            }
            if (!changed) {
                evaluate(counts);
                return;
            }
        }
    }
    private void evaluate(long[] counts) throws InterruptedException {
        List<IntegerPlan.Execution> jobs = new ArrayList<>();
        Map<IAEItemStack, BigInteger> st = new LinkedHashMap<>(b.stock);
        Map<IAEItemStack, BigInteger> tools = new LinkedHashMap<>();
        for (int j = 0; j < n; j++)
            if (counts[j] > 0) {
                SupplyGraph.Move m = b.moves.get(j);
                BigInteger q = BigInteger.valueOf(counts[j]);
                jobs.add(new IntegerPlan.Execution(m.pattern, m.variant, q));
                m.net.forEach((k, v) -> st.merge(k, v.multiply(q), BigInteger::add));
                for (IAEItemStack k : m.in.keySet())
                    if (get(m.net, k).signum() >= 0 && trial.raw(k)) tools.merge(k, m.in.get(k), BigInteger::max);
            }
        if (get(st, b.graph.root).subtract(get(b.stock, b.graph.root)).compareTo(b.target) < 0) return;
        Map<IAEItemStack, BigInteger> add = new LinkedHashMap<>();
        for (IAEItemStack k : b.keys) {
            BigInteger extra = get(trial.retain, k).subtract(get(st, k));
            if (extra.signum() <= 0) continue;
            if (!buy.containsKey(k)) return;
            add.put(k, extra);
        }
        SupplyTrial.Offer prev = trial.best;
        trial.check(SupplyTrial.Route.DIRECT, add, jobs);
        if (!shopping && trial.best == prev && repairs < 10
                && (prev == null || RouteSearch.runs(jobs).compareTo(RouteSearch.runs(prev.jobs)) < 0)) {
            repairs++;
            repair(jobs);
        }
        if (trial.best == prev && shopping && !tools.isEmpty()) {
            for (IAEItemStack k : tools.keySet()) {
                BigInteger extra = tools.get(k).subtract(get(b.stock, k));
                if (extra.signum() > 0) add.merge(k, extra, BigInteger::max);
            }
            trial.check(SupplyTrial.Route.DIRECT, add, jobs);
        }
        if (shopping && n <= 64 && trial.best == prev && prev != null) {
            BigInteger price = ZERO;
            for (IAEItemStack k : add.keySet()) price = price.add(add.get(k).multiply(b.price(k)));
            if (price.compareTo(prev.cost) < 0 && (deadCost == null || price.compareTo(deadCost) < 0)) {
                deadJobs = jobs;
                deadCost = price;
                deadStock = new LinkedHashMap<>(b.stock);
                add.forEach((k, q) -> deadStock.merge(k, q, BigInteger::add));
            }
        }
        if (trial.best != null) {
            bound = trial.best.cost.doubleValue();
            bestRuns = RouteSearch.runs(trial.best.jobs).min(BigInteger.valueOf(Long.MAX_VALUE)).longValue();
        }
    }
    private void boot(SupplyTrial trial) throws InterruptedException {
        if (deadJobs == null || deadCost.compareTo(trial.best.cost) >= 0) return;
        IntegerScheduler.Result r =
                IntegerScheduler.schedulePrefix(trial.index, deadJobs, deadStock, b.graph.root, b.target, trial.budget);
        if (r.partial == null) return;
        // 先保护净增活动的启动量。另一种消费顺序能完成时，不再额外购买启动材料。
        if (RouteSearch.runs(deadJobs).compareTo(BigInteger.valueOf(8192)) <= 0) {
            Map<IAEItemStack, BigInteger> add = new LinkedHashMap<>();
            for (IAEItemStack k : deadStock.keySet()) {
                BigInteger q = deadStock.get(k).subtract(get(b.stock, k));
                if (q.signum() > 0) add.put(k, q);
            }
            Map<IAEItemStack, BigInteger> net = new LinkedHashMap<>(b.stock);
            for (IntegerPlan.Execution x : deadJobs)
                new SupplyGraph.Move(x.pattern, x.variantInputs)
                        .net.forEach((k, q) -> net.merge(k, q.multiply(x.count), BigInteger::add));
            Map<IAEItemStack, BigInteger> need = new LinkedHashMap<>();
            for (IAEItemStack k : add.keySet()) {
                BigInteger q = get(trial.retain, k).subtract(get(net, k));
                if (q.signum() > 0) need.put(k, q);
            }
            if (!need.equals(add)) trial.check(SupplyTrial.Route.SHARED, need, deadJobs);
            trial.check(SupplyTrial.Route.SHARED, add, deadJobs);
            if (deadCost.compareTo(trial.best.cost) >= 0) return;
        }
        Map<IAEItemStack, BigInteger> gaps = new LinkedHashMap<>();
        for (IntegerPlan.Execution x : r.partial.remaining) {
            for (Map.Entry<IAEItemStack, Long> u :
                    RecipeMathematics.condensedInputs(x.pattern, x.variantInputs).entrySet()) {
                BigInteger gap = BigInteger.valueOf(u.getValue()).subtract(get(r.partial.finalStock, u.getKey()));
                if (gap.signum() > 0 && !trial.raw(u.getKey())) gaps.merge(u.getKey(), gap, BigInteger::min);
            }
        }
        int tries = 0;
        if (gaps.size() >= 2 && gaps.size() <= 8) RouteForest.bootstrap(trial, deadJobs, gaps);
        for (IAEItemStack k : gaps.keySet()) {
            if (++tries > 4 || deadCost.compareTo(trial.best.cost) >= 0) return;
            RouteForest.bootstrap(trial, deadJobs, Collections.singletonMap(k, gaps.get(k)));
        }
    }
    private void repair(List<IntegerPlan.Execution> jobs) throws InterruptedException {
        IntegerScheduler.Result r =
                IntegerScheduler.schedulePrefix(trial.index, jobs, b.stock, b.graph.root, b.target, budget);
        if (r.partial == null) return;
        Map<IAEItemStack, BigInteger> gaps = new LinkedHashMap<>();
        for (IntegerPlan.Execution x : r.partial.remaining) {
            RecipeMathematics.condensedInputs(x.pattern, x.variantInputs).forEach((k, q) -> {
                BigInteger d = BigInteger.valueOf(q).subtract(get(r.partial.finalStock, k));
                if (d.signum() > 0) gaps.merge(k, d, BigInteger::min);
            });
        }
        int tries = 0;
        for (SupplyGraph.Move m : b.moves) {
            budget.check();
            for (IAEItemStack k : m.net.keySet()) {
                if (m.net.get(k).signum() <= 0 || !gaps.containsKey(k)) continue;
                if (++tries > 24) return;
                BigInteger q = gaps.get(k).subtract(ONE).divide(m.net.get(k)).add(ONE);
                boolean ok = true;
                for (IAEItemStack i : m.in.keySet())
                    if (m.in.get(i).compareTo(get(b.stock, i)) > 0) {
                        ok = false;
                        break;
                    }
                if (!ok) continue;
                List<IntegerPlan.Execution> plan = new ArrayList<>(jobs);
                int j = 0;
                while (j < plan.size()
                        && (plan.get(j).pattern != m.pattern || !plan.get(j).variantInputs.equals(m.variant)))
                    j++;
                if (j == plan.size())
                    plan.add(new IntegerPlan.Execution(m.pattern, m.variant, q));
                else
                    plan.set(j, new IntegerPlan.Execution(m.pattern, m.variant, q.add(plan.get(j).count)));
                trial.check(SupplyTrial.Route.DIRECT, Collections.emptyMap(), plan);
            }
        }
    }
}

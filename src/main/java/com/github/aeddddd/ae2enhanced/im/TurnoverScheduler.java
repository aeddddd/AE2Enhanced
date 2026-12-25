package com.github.aeddddd.ae2enhanced.im;

import appeng.api.storage.data.IAEItemStack;
import java.math.BigInteger;
import java.util.*;
import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/** 确定性固定向量调度。只提交完整见证，失败不覆盖已有尝试。 */
final class TurnoverScheduler {
    private final List<IntegerPlan.Execution> jobs;
    private final List<Map<IAEItemStack, Long>> inputs;
    private final List<Map<IAEItemStack, BigInteger>> changes;
    private final SearchBudget budget;
    private final List<Group> groups = new ArrayList<>();
    private final List<ScheduleWitness.Step> path = new ArrayList<>();
    private final Map<IAEItemStack, BigInteger> have, drawn = new LinkedHashMap<>();
    private int work;
    private Set<Group> delayed = Collections.emptySet();
    private Set<Group> terminal = Collections.emptySet();

    private TurnoverScheduler(List<IntegerPlan.Execution> jobs, List<Map<IAEItemStack, Long>> inputs,
            List<Map<IAEItemStack, BigInteger>> changes, Map<IAEItemStack, BigInteger> stock, SearchBudget budget) {
        this.jobs = jobs;
        this.inputs = inputs;
        this.changes = changes;
        this.budget = budget;
        this.have = new LinkedHashMap<>(stock);
    }
    static BigInteger qty(Map<IAEItemStack, BigInteger> map, IAEItemStack key) {
        return map.getOrDefault(key, ZERO);
    }
    private boolean visit() throws InterruptedException {
        if ((work++ & 255) == 0) budget.check();
        return work <= 2000000;
    }
    private final class Group {
        final Map<Integer, BigInteger> parts;
        final Map<IAEItemStack, BigInteger> peak = new LinkedHashMap<>(), delta = new LinkedHashMap<>(),
                                            draw = new LinkedHashMap<>();
        BigInteger left;
        Group(Map<Integer, BigInteger> parts, BigInteger n) {
            this.parts = parts;
            this.left = n;
            for (int j : parts.keySet()) {
                BigInteger q = parts.get(j);
                Map<IAEItemStack, BigInteger> net = changes.get(j);
                inputs.get(j).forEach((k, v) -> {
                    BigInteger d = BigInteger.valueOf(v).add(qty(net, k).negate().max(ZERO).multiply(q.subtract(ONE)));
                    draw.merge(k, d, BigInteger::add);
                    BigInteger need = d.subtract(qty(delta, k));
                    if (need.signum() > 0) peak.merge(k, need, BigInteger::max);
                });
                net.forEach((k, v) -> delta.merge(k, v.multiply(q), BigInteger::add));
            }
        }
        BigInteger limit(Map<IAEItemStack, BigInteger> protect) {
            BigInteger n = left;
            for (IAEItemStack k : peak.keySet()) {
                BigInteger excess = qty(have, k).subtract(peak.get(k));
                if (excess.signum() < 0) return ZERO;
                BigInteger loss = qty(delta, k).negate();
                if (loss.signum() > 0) {
                    n = n.min(excess.divide(loss).add(ONE));
                    if (protect.containsKey(k)) n = n.min(qty(have, k).subtract(protect.get(k)).max(ZERO).divide(loss));
                }
            }
            return n;
        }
        void apply(BigInteger n) {
            left = left.subtract(n);
            delta.forEach((k, v) -> have.merge(k, v.multiply(n), BigInteger::add));
            if (parts.size() == 1) {
                // 普通步以原调度器的单段毛提取计量，同键返还可参与下一批。
                int j = parts.keySet().iterator().next();
                path.add(new ScheduleWitness.Step(jobs.get(j), n));
                draw.forEach((k, v) -> {
                    BigInteger loss = qty(delta, k).negate().max(ZERO);
                    drawn.merge(k, v.add(loss.multiply(n.subtract(ONE))), BigInteger::add);
                });
            } else {
                boolean first = true;
                for (int j : parts.keySet()) {
                    path.add(first ? new ScheduleWitness.Step(jobs.get(j), parts.get(j), parts.size(), n)
                                   : new ScheduleWitness.Step(jobs.get(j), parts.get(j)));
                    first = false;
                }
                draw.forEach((k, v) -> drawn.merge(k, v.multiply(n), BigInteger::add));
            }
        }
    }
    // 按净增键记录唯一供应活动。若多个投入共用一条生产活动，仅保留一个槽位。
    private boolean group(NetworkPatternIndex ix) throws InterruptedException {
        Map<IAEItemStack, Integer> suppliers = new HashMap<>();
        BigInteger[] left = new BigInteger[jobs.size()];
        for (int j = 0; j < left.length; j++) {
            left[j] = jobs.get(j).count;
            if (left[j].signum() <= 0 || inputs.get(j).size() > 512 || changes.get(j).size() > 512) return false;
            for (Map.Entry<IAEItemStack, BigInteger> e : changes.get(j).entrySet()) {
                if (!visit() || ix.canEmit(e.getKey())) return false;
                if (e.getValue().signum() > 0) suppliers.merge(e.getKey(), j, (x, y) -> -1);
            }
        }
        for (int j = 0; j < left.length; j++) {
            for (IAEItemStack tool : changes.get(j).keySet()) {
                if (left[j].signum() == 0 || changes.get(j).get(tool).signum() <= 0) continue;
                Map<Integer, BigInteger> seq = new LinkedHashMap<>();
                for (Map.Entry<IAEItemStack, Long> e : inputs.get(j).entrySet()) {
                    if (!visit()) return false;
                    int t = suppliers.getOrDefault(e.getKey(), -1);
                    if (t < 0 || t == j || left[t].signum() == 0 || qty(changes.get(t), tool).signum() >= 0) continue;
                    BigInteger[] q =
                            BigInteger.valueOf(e.getValue()).divideAndRemainder(changes.get(t).get(e.getKey()));
                    if (q[0].signum() > 0 && q[1].signum() == 0) seq.merge(t, q[0], BigInteger::max);
                }
                if (seq.isEmpty() || seq.size() > 32) continue;
                seq.put(j, ONE);
                BigInteger count = left[j];
                for (int t : seq.keySet()) count = count.min(left[t].divide(seq.get(t)));
                if (count.signum() == 0) continue;
                Group g = new Group(seq, count);
                if (qty(g.delta, tool).signum() < 0) continue;
                groups.add(g);
                for (int t : seq.keySet()) left[t] = left[t].subtract(seq.get(t).multiply(count));
            }
        }
        if (groups.isEmpty() && quote == null) return false;
        for (int j = 0; j < left.length; j++) {
            if (!visit()) return false;
            if (left[j].signum() > 0) groups.add(new Group(Collections.singletonMap(j, ONE), left[j]));
        }
        return true;
    }
    private boolean schedule() throws InterruptedException {
        Map<IAEItemStack, BigInteger> protect = new HashMap<>();
        for (Group g : groups) {
            if (!visit()) return false;
            for (IAEItemStack k : g.peak.keySet())
                if (qty(g.delta, k).signum() >= 0) protect.merge(k, g.peak.get(k), BigInteger::max);
        }
        int pending = groups.size();
        while (pending > 0) {
            int start = path.size();
            for (int i = groups.size() - 1; i >= 0; i--) {
                if (!visit()) return false;
                Group g = groups.get(i);
                if (g.left.signum() == 0 || delayed.contains(g)) continue;
                BigInteger n = g.limit(protect);
                if (n.signum() <= 0) continue;
                if (path.size() + g.parts.size() > 100000) return false;
                g.apply(n);
                if (g.left.signum() == 0) pending--;
            }
            if (start == path.size()) {
                if (!protect.isEmpty())
                    protect.clear();
                else if (!delayed.isEmpty()) {
                    delayed = terminal;
                    terminal = Collections.emptySet();
                } else if (!restartPair() && (quote == null || !supply()))
                    return false;
            }
        }
        return true;
    }

    // A→B、B→A+产物可能被反向归组。仅在停滞后，按当前库存重新核对另一种起点。
    private boolean restartPair() throws InterruptedException {
        for (int i = groups.size() - 1; i >= 0; i--) {
            if (!visit()) return false;
            Group g = groups.get(i);
            if (g.left.signum() <= 0 || g.parts.size() != 2) continue;
            Iterator<Integer> order = g.parts.keySet().iterator();
            int first = order.next(), second = order.next();
            Map<Integer, BigInteger> reversed = new LinkedHashMap<>();
            reversed.put(second, g.parts.get(second));
            reversed.put(first, g.parts.get(first));
            Group candidate = new Group(reversed, g.left);
            if (candidate.limit(Collections.emptyMap()).signum() <= 0) continue;
            groups.set(i, candidate);
            return true;
        }
        return false;
    }

    /** 小图中先让选中的循环内部完成回流，避免末端先拿走启动所需的材料。 */
    static IntegerScheduler.Result cycles(NetworkPatternIndex ix, List<IntegerPlan.Execution> jobs,
            Map<IAEItemStack, BigInteger> stock, IAEItemStack root, BigInteger target, SearchBudget budget)
            throws InterruptedException {
        if (jobs.size() < 2 || jobs.size() > 64 || !budget.canEnterNode()
                || RouteSearch.runs(jobs).compareTo(BigInteger.valueOf(8192)) > 0)
            return null;
        List<Map<IAEItemStack, Long>> inputs = new ArrayList<>();
        List<Map<IAEItemStack, BigInteger>> net = new ArrayList<>();
        Map<IAEItemStack, Set<IAEItemStack>> edges = new LinkedHashMap<>();
        for (IntegerPlan.Execution x : jobs) {
            budget.check();
            SupplyGraph.Move m = new SupplyGraph.Move(x.pattern, x.variantInputs);
            inputs.add(RecipeMathematics.condensedInputs(x.pattern, x.variantInputs));
            net.add(m.net);
            for (IAEItemStack k : m.net.keySet()) {
                if (ix.canEmit(k)) return null;
                if (m.net.get(k).signum() > 0)
                    edges.computeIfAbsent(k, z -> new LinkedHashSet<>()).addAll(m.in.keySet());
            }
        }
        Map<IAEItemStack, Integer> cyclic = NetworkPatternIndex.cyclicComponents(edges);
        if (cyclic.isEmpty()) return null;
        TurnoverScheduler run = new TurnoverScheduler(jobs, inputs, net, stock, budget);
        run.delayed = new HashSet<>();
        run.terminal = new HashSet<>();
        for (int j = 0; j < jobs.size(); j++) {
            Group g = run.new Group(Collections.singletonMap(j, ONE), jobs.get(j).count);
            run.groups.add(g);
            for (IAEItemStack k : g.peak.keySet()) {
                if (!cyclic.containsKey(k) || qty(g.delta, k).signum() >= 0) continue;
                boolean internal = false;
                for (IAEItemStack v : g.delta.keySet())
                    if (g.delta.get(v).signum() > 0 && cyclic.get(k).equals(cyclic.get(v))) internal = true;
                if (!internal) run.delayed.add(g);
            }
            if (run.delayed.contains(g) && qty(g.delta, root).signum() > 0 && !cyclic.containsKey(root))
                run.terminal.add(g);
        }
        if (run.delayed.isEmpty()) return null;
        budget.enterNode();
        if (!run.schedule()) return null;
        return run.result(ix, stock, Collections.singletonMap(root, target));
    }
    // 仅补料副本可在真实停滞后提出启动物。普通调度永远不进入该分支。
    private Map<IAEItemStack, BigInteger> quote;
    private IAEItemStack root;
    private int stops;
    private boolean supply() throws InterruptedException {
        if (++stops > 64) return false;
        budget.enterNode();
        Map<IAEItemStack, Set<IAEItemStack>> edges = new LinkedHashMap<>();
        Map<IAEItemStack, BigInteger> need = new LinkedHashMap<>();
        for (Group g : groups) {
            if (!visit()) return false;
            if (g.left.signum() == 0) continue;
            for (IAEItemStack k : g.peak.keySet()) {
                BigInteger loss = qty(g.delta, k).negate().max(ZERO);
                BigInteger total = g.peak.get(k).add(loss.multiply(g.left.subtract(ONE)));
                need.merge(k, total, BigInteger::add);
                if (qty(have, k).compareTo(g.peak.get(k)) >= 0) continue;
                edges.computeIfAbsent(k, v -> new LinkedHashSet<>());
                for (IAEItemStack i : g.delta.keySet())
                    if (g.delta.get(i).signum() > 0) edges.computeIfAbsent(i, v -> new LinkedHashSet<>()).add(k);
            }
        }
        Map<IAEItemStack, Integer> cc = NetworkPatternIndex.tarjanScc(edges);
        Set<Integer> outside = new HashSet<>();
        Map<IAEItemStack, Integer> in = new HashMap<>(), out = new HashMap<>();
        for (IAEItemStack k : edges.keySet())
            for (IAEItemStack i : edges.get(k)) {
                if (!cc.get(k).equals(cc.get(i)))
                    outside.add(cc.get(k));
                else {
                    in.merge(i, 1, Integer::sum);
                    out.merge(k, 1, Integer::sum);
                }
            }
        Map<Integer, IAEItemStack> picks = new LinkedHashMap<>();
        Map<IAEItemStack, BigInteger> score = new HashMap<>();
        for (IAEItemStack k : need.keySet()) {
            Integer j = cc.get(k);
            if (j == null || outside.contains(j) || k.equals(root)) continue;
            BigInteger amount = need.get(k).subtract(qty(have, k));
            if (amount.signum() <= 0) continue;
            need.put(k, amount);
            score.put(k, BigInteger.valueOf((long) in.getOrDefault(k, 1) * out.getOrDefault(k, 1)));
            IAEItemStack old = picks.get(j);
            if (old == null || amount.multiply(score.get(old)).compareTo(need.get(old).multiply(score.get(k))) < 0)
                picks.put(j, k);
        }
        for (IAEItemStack k : picks.values()) {
            BigInteger q = need.get(k);
            quote.merge(k, q, BigInteger::add);
            have.merge(k, q, BigInteger::add);
        }
        return !picks.isEmpty();
    }
    static Map<IAEItemStack, BigInteger> quote(NetworkPatternIndex ix, SupplyGraph b, List<IntegerPlan.Execution> jobs,
            Map<IAEItemStack, BigInteger> base) throws InterruptedException {
        List<Map<IAEItemStack, Long>> inputs = new ArrayList<>();
        List<Map<IAEItemStack, BigInteger>> net = new ArrayList<>();
        for (IntegerPlan.Execution x : jobs) {
            b.budget.check();
            inputs.add(RecipeMathematics.condensedInputs(x.pattern, x.variantInputs));
            net.add(new SupplyGraph.Move(x.pattern, x.variantInputs).net);
        }
        Map<IAEItemStack, BigInteger> available = new LinkedHashMap<>(b.stock);
        base.forEach((k, q) -> available.merge(k, q, BigInteger::add));
        TurnoverScheduler calc = new TurnoverScheduler(jobs, inputs, net, available, b.budget);
        calc.quote = new LinkedHashMap<>(base);
        calc.root = b.graph.root;
        if (!calc.group(ix) || !calc.schedule()) return null;
        return calc.quote;
    }
    static IntegerScheduler.Result tryOrder(NetworkPatternIndex ix, List<IntegerPlan.Execution> jobs,
            List<Map<IAEItemStack, Long>> inputs, List<Map<IAEItemStack, BigInteger>> changes,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> targets, SearchBudget budget)
            throws InterruptedException {
        budget.check();
        if (jobs.size() < 2 || jobs.size() > 8192 || !budget.canEnterNode()) return null;
        budget.enterNode();
        TurnoverScheduler run = new TurnoverScheduler(jobs, inputs, changes, stock, budget);
        if (!run.group(ix) || !run.schedule()) return null;
        return run.result(ix, stock, targets);
    }
    private IntegerScheduler.Result result(NetworkPatternIndex ix, Map<IAEItemStack, BigInteger> stock,
            Map<IAEItemStack, BigInteger> targets) throws InterruptedException {
        for (IAEItemStack k : targets.keySet()) {
            if (ix.canEmit(k) || qty(have, k).subtract(qty(stock, k)).compareTo(targets.get(k)) < 0) return null;
        }
        Map<IAEItemStack, BigInteger> used = new LinkedHashMap<>();
        drawn.forEach((k, n) -> {
            BigInteger take = qty(stock, k).min(n);
            if (take.signum() > 0) used.put(k, take);
        });
        budget.check();
        return new IntegerScheduler.Result(new ScheduleWitness(path, stock, have), used, Collections.emptyMap(), null);
    }
}

package com.github.aeddddd.ae2enhanced.im;

import appeng.api.storage.data.IAEItemStack;
import java.util.*;
import java.math.BigInteger;
import static com.github.aeddddd.ae2enhanced.im.SupplyGraph.get;

/** 只尝试真实供料，局部上下界只用于找见证。失败不对外报告任何不可行性。 */
final class SupplyPropagation {
    private final SupplyTrial trial;
    private final SupplyGraph b;
    private final int[] slots;
    private final List<Row> rows = new ArrayList<>();
    private final int[] cost;
    private int work;
    private long rowCells;
    private static final class Row {
        final long rhs;
        final int[] j;
        final long[] a;
        int ifUsed = -1;
        Row(long rhs, int n) {
            this.rhs = rhs;
            j = new int[n];
            a = new long[n];
        }
    }
    private SupplyPropagation(SupplyTrial trial) {
        this.trial = trial;
        b = trial.b;
        slots = b.reached.stream().toArray();
        cost = new int[slots.length];
    }
    static void suggest(SupplyTrial trial) throws InterruptedException {
        SupplyGraph b = trial.b;
        if (b.reached == null || b.reached.isEmpty() || b.reached.cardinality() > 96 || b.keys.size() > 256) return;
        // 保留完整规划的预算，避免大量相似整数点重复跑同一条不可启动的调度。
        SearchBudget sub = b.budget.probe(640);
        if (sub == null) return;
        SupplyTrial inner = new SupplyTrial(trial, sub);
        try {
            new SupplyPropagation(inner).run();
        } catch (ArithmeticException | SearchBudget.BudgetException stop) {
            b.budget.check();
        } finally {
            b.budget.charge(sub);
            trial.best = inner.best;
        }
    }
    private void addRow(Row row) throws InterruptedException {
        rowCells += 1L + 2L * row.j.length;
        trial.budget.checkPendingCells(rowCells);
        rows.add(row);
    }

    private void run() throws InterruptedException {
        long[] hi = new long[slots.length];
        for (int j = 0; j < slots.length; j++) {
            BigInteger v = b.maximum[slots[j]];
            hi[j] = v == null ? 1000000000L : v.min(BigInteger.valueOf(1000000000)).longValueExact();
            SupplyGraph.Move m = b.moves.get(slots[j]);
            cost[j] = 1;
            for (IAEItemStack k : m.in.keySet()) cost[j] += get(m.in, k).min(BigInteger.valueOf(10000)).intValue();
        }
        for (IAEItemStack k : b.keys) {
            trial.budget.check();
            int count = 0;
            for (int j : slots)
                if (get(b.moves.get(j).net, k).signum() != 0) count++;
            BigInteger rhs = k.equals(b.graph.root) ? b.target : get(trial.retain, k).subtract(get(b.stock, k));
            if (rhs.bitLength() > 50) return;
            if (count == 0 && rhs.signum() <= 0) continue;
            Row row = new Row(rhs.longValueExact(), count);
            int p = 0;
            for (int j = 0; j < slots.length; j++) {
                BigInteger q = get(b.moves.get(slots[j]).net, k);
                if (q.signum() == 0) continue;
                if (q.abs().compareTo(BigInteger.valueOf(1000000)) > 0) return;
                row.j[p] = j;
                row.a[p++] = q.longValueExact();
            }
            addRow(row);
            for (int j = 0; j < slots.length; j++) {
                SupplyGraph.Move m = b.moves.get(slots[j]);
                BigInteger gap = get(m.in, k).subtract(get(b.stock, k));
                if (gap.signum() <= 0 || get(m.net, k).add(get(m.in, k)).signum() <= 0) continue;
                if (gap.bitLength() > 50) return;
                int pos = 0;
                for (int z = 0; z < row.j.length; z++)
                    if (row.a[z] > 0 && row.j[z] != j) pos++;
                Row start = new Row(gap.longValueExact(), pos);
                start.ifUsed = j;
                pos = 0;
                for (int z = 0; z < row.j.length; z++)
                    if (row.a[z] > 0 && row.j[z] != j) {
                        start.j[pos] = row.j[z];
                        start.a[pos++] = row.a[z];
                    }
                addRow(start);
            }
        }
        if (get(b.stock, b.graph.root).signum() == 0) {
            SupplyGraph.Move first = null;
            for (int i : slots)
                if (get(b.moves.get(i).net, b.graph.root).signum() > 0
                        && !b.moves.get(i).in.containsKey(b.graph.root)) {
                    if (first != null) {
                        first = null;
                        break;
                    }
                    first = b.moves.get(i);
                }
            if (first != null)
                for (IAEItemStack k : first.in.keySet()) {
                    BigInteger gap = first.in.get(k).subtract(get(b.stock, k));
                    if (gap.signum() <= 0 || gap.bitLength() > 50) continue;
                    int count = 0;
                    for (int i : slots)
                        if (get(b.moves.get(i).net, k).signum() > 0 && !b.moves.get(i).in.containsKey(b.graph.root))
                            count++;
                    Row start = new Row(gap.longValueExact(), count);
                    int p = 0;
                    for (int j = 0; j < slots.length; j++) {
                        SupplyGraph.Move m = b.moves.get(slots[j]);
                        if (get(m.net, k).signum() <= 0 || m.in.containsKey(b.graph.root)) continue;
                        start.j[p] = j;
                        start.a[p++] = m.net.get(k).longValueExact();
                    }
                    addRow(start);
                }
        }
        search(new long[hi.length], hi, 0);
    }
    // 最多 96 项，每项 10^6 × 10^9，rhs 不超过 51 位。更大模型直接跳过。
    private boolean search(long[] lo, long[] hi, int depth) throws InterruptedException {
        if (depth > 96 || work > 3000000) return false;
        trial.budget.checkPendingCells(rowCells + 2L * (depth + 1) * lo.length);
        trial.budget.enterNode();
        int branch = -1;
        long need = 0;
        for (int pass = 0; pass < 128; pass++) {
            trial.budget.check();
            boolean changed = false;
            int choices = Integer.MAX_VALUE;
            branch = -1;
            for (Row r : rows) {
                if (r.ifUsed >= 0 && lo[r.ifUsed] == 0) continue;
                work += r.j.length;
                if (work > 3000000) return false;
                long gap = r.rhs, free = -r.rhs;
                for (int z = 0; z < r.j.length; z++) {
                    int i = r.j[z];
                    long a = r.a[z];
                    gap -= a * lo[i];
                    free += a * (a > 0 ? hi[i] : lo[i]);
                }
                if (free < 0) return false;
                int options = 0, which = -1;
                long amount = 0;
                for (int z = 0; z < r.j.length; z++) {
                    int i = r.j[z];
                    long a = r.a[z];
                    if (lo[i] == hi[i]) continue;
                    if (a > 0) {
                        long min = hi[i] - free / a;
                        if (min > lo[i]) {
                            lo[i] = min;
                            changed = true;
                        }
                        if (gap > 0) {
                            options++;
                            if (which < 0 || cost[i] * amount < cost[which] * a) {
                                which = i;
                                amount = a;
                            }
                        }
                    } else {
                        long max = lo[i] + free / (-a);
                        if (max < hi[i]) {
                            hi[i] = max;
                            changed = true;
                        }
                    }
                }
                if (gap > 0 && which >= 0 && options < choices) {
                    choices = options;
                    branch = which;
                    need = Math.min(hi[which], lo[which] + (gap + amount - 1) / amount);
                }
            }
            if (changed) continue;
            if (branch < 0) {
                List<IntegerPlan.Execution> jobs = new ArrayList<>();
                for (int i = 0; i < lo.length; i++)
                    if (lo[i] > 0) {
                        SupplyGraph.Move move = b.moves.get(slots[i]);
                        jobs.add(new IntegerPlan.Execution(move.pattern, move.variant, BigInteger.valueOf(lo[i])));
                    }
                trial.check(SupplyTrial.Route.DIRECT, Collections.emptyMap(), jobs);
                return trial.best != null;
            }
            if (need <= lo[branch]) return false;
            long[] high = lo.clone();
            high[branch] = need;
            if (search(high, hi.clone(), depth + 1)) return true;
            hi[branch] = need - 1;
            return search(lo, hi, depth + 1);
        }
        return false;
    }
}

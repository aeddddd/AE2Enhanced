package com.github.aeddddd.ae2enhanced.im;

import appeng.api.storage.data.IAEItemStack;
import java.math.BigInteger;
import java.util.*;
import static com.github.aeddddd.ae2enhanced.im.SupplyGraph.get;
import static java.math.BigInteger.ZERO;

/** 只在没有完整见证时调用。所有叶都由精确不可行证书关闭才排除交付。 */
final class DeliveryExclusion {
    static boolean excludes(SupplyTrial trial) throws InterruptedException {
        SupplyGraph b = trial.b;
        if (b.reached == null || b.reached.isEmpty() || b.reached.cardinality() > 96 || !b.emit.isEmpty()) return false;
        int n = b.reached.cardinality();
        SearchBudget sub = b.budget.probe(256);
        if (sub == null || !sub.canRefine(b.keys.size() + n + 64, n)) return false;
        try {
            int[] slot = b.reached.stream().toArray();
            List<Rational[]> rows = new ArrayList<>();
            List<Rational> rhs = new ArrayList<>();
            for (IAEItemStack key : b.keys) {
                sub.check();
                BigInteger need = get(trial.retain, key).subtract(get(b.stock, key));
                if (key.equals(b.graph.root)) need = need.max(b.target);
                BigInteger gcd = ZERO;
                Rational[] row = new Rational[n];
                for (int j = 0; j < n; j++) {
                    BigInteger v = get(b.moves.get(slot[j]).net, key);
                    gcd = gcd.gcd(v);
                    row[j] = Rational.of(v);
                }
                if (gcd.signum() == 0) {
                    if (need.signum() > 0) return true;
                    continue;
                }
                rows.add(row);
                rhs.add(Rational.of(need.add(need.negate().mod(gcd))));
                // 若最终必须净增加，最早给该键带来净增的活动不能先借用尚未形成的产物。
                if (need.signum() > 0) {
                    boolean limited = false, possible = false;
                    Rational[] first = new Rational[n];
                    Arrays.fill(first, Rational.ZERO);
                    for (int j = 0; j < n; j++)
                        if (row[j].signum() > 0) {
                            SupplyGraph.Move m = b.moves.get(slot[j]);
                            if (get(m.in, key).compareTo(get(b.stock, key)) > 0)
                                limited = true;
                            else {
                                first[j] = Rational.ONE;
                                possible = true;
                            }
                        }
                    if (!possible) return true;
                    if (limited) {
                        rows.add(first);
                        rhs.add(Rational.ONE);
                    }
                }
            }
            for (int j = 0; j < n; j++)
                if (b.maximum[slot[j]] != null) {
                    Rational[] row = new Rational[n];
                    Arrays.fill(row, Rational.ZERO);
                    row[j] = Rational.ONE.negate();
                    rows.add(row);
                    rhs.add(Rational.of(b.maximum[slot[j]].negate()));
                }
            Rational[] cost = new Rational[n];
            Arrays.fill(cost, Rational.ONE);
            sub.enterNode();
            ExactRelaxation.Result r = ExactRelaxation.minimize(
                    rows.toArray(new Rational[0][]), rhs.toArray(new Rational[0]), cost, n, sub);
            SupplyTrial test = new SupplyTrial(trial, sub);
            boolean impossible = empty(r, sub, n, 0, test, slot);
            if (test.best != null) trial.best = test.best;
            return impossible;
        } catch (SearchBudget.BudgetException | ArithmeticException stopped) {
            b.budget.check();
            return false;
        } finally {
            b.budget.charge(sub);
        }
    }
    private static boolean empty(ExactRelaxation.Result r, SearchBudget b, int n, int depth, SupplyTrial test,
            int[] slot) throws InterruptedException {
        if (r.status == ExactRelaxation.Status.INFEASIBLE) return true;
        if (r.status != ExactRelaxation.Status.OPTIMAL || depth >= 48 || r.reoptimization == null) return false;
        int j = -1;
        Rational best = Rational.ZERO;
        for (int i = 0; i < n; i++)
            if (!r.vector[i].isInteger()) {
                Rational q = r.vector[i], d = q.subtract(Rational.of(q.floor()));
                if (d.add(d).compareTo(Rational.ONE) > 0) d = Rational.ONE.subtract(d);
                if (d.compareTo(best) > 0) {
                    best = d;
                    j = i;
                }
            }
        if (j < 0) {
            List<IntegerPlan.Execution> jobs = new ArrayList<>();
            for (int i = 0; i < n; i++)
                if (r.vector[i].signum() > 0) {
                    SupplyGraph.Move m = test.b.moves.get(slot[i]);
                    jobs.add(new IntegerPlan.Execution(m.pattern, m.variant, r.vector[i].integerExact()));
                }
            test.check(SupplyTrial.Route.DIRECT, Collections.emptyMap(), jobs);
            return false;
        }
        for (int s = 0; s < 2; s++) {
            b.enterNode();
            Rational[] cut = new Rational[n];
            Arrays.fill(cut, Rational.ZERO);
            cut[j] = s == 0 ? Rational.ONE.negate() : Rational.ONE;
            Rational side = Rational.of(s == 0 ? r.vector[j].floor().negate() : r.vector[j].ceil());
            ExactRelaxation.Result sub =
                    ExactRelaxation.reoptimize(r.reoptimization, new Rational[][] {cut}, new Rational[] {side}, b);
            if (!empty(sub, b, n, depth + 1, test, slot)) return false;
        }
        return true;
    }
}

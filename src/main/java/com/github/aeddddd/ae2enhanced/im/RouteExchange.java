package com.github.aeddddd.ae2enhanced.im;

import appeng.api.storage.data.IAEItemStack;
import java.math.BigInteger;
import java.util.*;
import static com.github.aeddddd.ae2enhanced.im.SupplyGraph.get;
import static java.math.BigInteger.ONE;

/** 试换最后一批的生产者，再按实际剩余撤销不需要的上游批次。 */
final class RouteExchange {
    private final SupplyTrial trial;
    private final SupplyGraph b;
    private int attempts;
    private RouteExchange(SupplyTrial t) {
        trial = t;
        b = t.b;
    }
    static void improve(SupplyTrial trial) throws InterruptedException {
        if (trial.best == null || trial.best.cost.compareTo(ONE) <= 0 || trial.b.moves.size() > 256) return;
        RouteExchange p = new RouteExchange(trial);
        for (int i = 0; i < 4; i++)
            if (!p.exchange()) return;
    }
    private boolean exchange() throws InterruptedException {
        SupplyTrial.Offer old = trial.best;
        Map<SupplyGraph.Move, BigInteger> batch = new LinkedHashMap<>();
        Map<IAEItemStack, BigInteger> change = new LinkedHashMap<>(old.witness.finalStock);
        old.extra.forEach((k, q) -> change.merge(k, q.negate(), BigInteger::add));
        trial.retain.forEach((k, q) -> change.merge(k, q.negate(), BigInteger::add));
        change.merge(b.graph.root, b.target.add(get(b.stock, b.graph.root)).negate(), BigInteger::add);
        for (IntegerPlan.Execution x : old.jobs) {
            b.budget.check();
            for (SupplyGraph.Move m : b.moves)
                if (x.pattern == m.pattern && x.variantInputs.equals(m.variant)) {
                    batch.merge(m, x.count, BigInteger::add);
                    break;
                }
        }
        for (SupplyGraph.Move m : batch.keySet()) {
            for (SupplyGraph.Move alt : b.moves) {
                if (m == alt || !m.product.equals(alt.product) || get(alt.net, m.product).signum() <= 0) continue;
                if (++attempts > 128 || !b.budget.canEnterNode()) return false;
                b.budget.enterNode();
                Map<SupplyGraph.Move, BigInteger> jobs = new LinkedHashMap<>(batch);
                Map<IAEItemStack, BigInteger> left = new LinkedHashMap<>(change);
                jobs.merge(m, ONE.negate(), BigInteger::add);
                m.net.forEach((k, q) -> left.merge(k, q.negate(), BigInteger::add));
                BigInteger missing = get(left, m.product).negate();
                if (missing.signum() > 0) {
                    BigInteger n = missing.subtract(ONE).divide(alt.net.get(m.product)).add(ONE);
                    jobs.merge(alt, n, BigInteger::add);
                    alt.net.forEach((k, q) -> left.merge(k, q.multiply(n), BigInteger::add));
                }
                if (b.moves.size() <= 32 && !supply(jobs, left)) continue;
                for (int pass = 0; pass < 16; pass++) {
                    b.budget.check();
                    boolean progress = false;
                    for (SupplyGraph.Move x : jobs.keySet()) {
                        BigInteger drop = jobs.get(x);
                        for (IAEItemStack k : x.net.keySet())
                            if (x.net.get(k).signum() > 0) drop = drop.min(get(left, k).divide(x.net.get(k)));
                        if (drop.signum() > 0 && drop.equals(jobs.get(x)) && starter(x, jobs))
                            drop = drop.subtract(ONE);
                        if (drop.signum() <= 0) continue;
                        jobs.put(x, jobs.get(x).subtract(drop));
                        for (IAEItemStack k : x.net.keySet())
                            left.merge(k, x.net.get(k).multiply(drop).negate(), BigInteger::add);
                        progress = true;
                    }
                    if (!progress) break;
                }
                Map<IAEItemStack, BigInteger> add = new LinkedHashMap<>();
                boolean ok = true;
                for (IAEItemStack k : left.keySet())
                    if (left.get(k).signum() < 0) {
                        if (!trial.raw(k)) {
                            ok = false;
                            break;
                        }
                        add.put(k, left.get(k).negate());
                    }
                if (!ok) continue;
                List<IntegerPlan.Execution> next = new ArrayList<>();
                for (SupplyGraph.Move x : jobs.keySet())
                    if (jobs.get(x).signum() > 0)
                        next.add(new IntegerPlan.Execution(x.pattern, x.variant, jobs.get(x)));
                trial.check(SupplyTrial.Route.CYCLE, add, next);
                if (trial.best != old) return true;
            }
        }
        return false;
    }
    // 换生产者后，已启用的上游可以补足内部缺口。数量不收敛时舍弃这条候选。
    private boolean supply(Map<SupplyGraph.Move, BigInteger> jobs, Map<IAEItemStack, BigInteger> left)
            throws InterruptedException {
        for (int pass = 0; pass < 8; pass++) {
            b.budget.check();
            boolean changed = false;
            for (IAEItemStack k : b.keys) {
                BigInteger need = get(left, k).negate();
                if (need.signum() <= 0 || trial.raw(k)) continue;
                SupplyGraph.Move source = null;
                for (SupplyGraph.Move m : jobs.keySet())
                    if (jobs.get(m).signum() > 0 && get(m.net, k).signum() > 0
                            && (source == null || get(m.net, k).compareTo(get(source.net, k)) > 0))
                        source = m;
                if (source == null) return false;
                BigInteger amount = need.subtract(ONE).divide(source.net.get(k)).add(ONE);
                jobs.merge(source, amount, BigInteger::add);
                source.net.forEach((key, q) -> left.merge(key, q.multiply(amount), BigInteger::add));
                changed = true;
            }
            if (!changed) return true;
        }
        return false;
    }
    private boolean starter(SupplyGraph.Move m, Map<SupplyGraph.Move, BigInteger> jobs) {
        if (m.in.containsKey(m.product)) return false;
        for (SupplyGraph.Move x : jobs.keySet()) {
            if (x == m || jobs.get(x).signum() == 0 || !m.product.equals(x.product)) continue;
            if (get(x.in, m.product).compareTo(get(b.stock, m.product)) > 0 && get(x.net, m.product).signum() > 0)
                return true;
        }
        return false;
    }
}

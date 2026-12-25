package com.github.aeddddd.ae2enhanced.im;

import appeng.api.storage.data.IAEItemStack;
import java.util.*;
import java.math.BigInteger;
import static com.github.aeddddd.ae2enhanced.im.SupplyGraph.get;
import static java.math.BigInteger.ZERO;

/** 大闭包在循环入口补料后，重新计算留种和全部毛投入。 */
final class CycleSupply {
    static SupplyTrial.Offer calculate(NetworkPatternIndex ix, SupplyGraph b, IntegerPlan original)
            throws InterruptedException {
        List<IntegerPlan.Execution> jobs = original.executions;
        if (!b.emit.isEmpty() || jobs.isEmpty() || original.missing.containsKey(b.graph.root)) return null;
        Map<IAEItemStack, BigInteger> price = TurnoverScheduler.quote(ix, b, jobs, original.missing);
        return complete(ix, b, jobs, price, SupplyTrial.Route.DIRECT);
    }
    static SupplyTrial.Offer complete(NetworkPatternIndex ix, SupplyGraph b, List<IntegerPlan.Execution> jobs,
            Map<IAEItemStack, BigInteger> price, SupplyTrial.Route via) throws InterruptedException {
        if (price == null || price.isEmpty() || price.containsKey(b.graph.root)) return null;
        Map<IAEItemStack, BigInteger> retained =
                b.stock.isEmpty() ? Collections.emptyMap() : GrowthSeeds.reserves(ix, b.graph, b.stock, b.budget);
        Map<IAEItemStack, BigInteger> balance = new LinkedHashMap<>();
        for (IntegerPlan.Execution x : jobs) {
            b.budget.check();
            new SupplyGraph.Move(x.pattern, x.variantInputs)
                    .net.forEach((k, q) -> balance.merge(k, q.multiply(x.count), BigInteger::add));
        }
        for (int pass = 0; pass < 3; pass++) {
            b.budget.enterNode();
            Map<IAEItemStack, BigInteger> supplemented = new LinkedHashMap<>(b.stock);
            price.forEach((k, n) -> supplemented.merge(k, n, BigInteger::add));
            Map<IAEItemStack, BigInteger> reserve = GrowthSeeds.reserves(ix, b.graph, supplemented, b.budget);
            Map<IAEItemStack, BigInteger> all = new LinkedHashMap<>(reserve);
            retained.forEach((k, n) -> all.merge(k, n, BigInteger::max));
            Map<IAEItemStack, BigInteger> after = new LinkedHashMap<>(supplemented);
            balance.forEach((k, q) -> after.merge(k, q, BigInteger::add));
            boolean changed = false;
            for (IAEItemStack k : all.keySet()) {
                BigInteger gap = all.get(k).subtract(get(after, k));
                if (gap.signum() <= 0) continue;
                if (k.equals(b.graph.root)) return null;
                price.merge(k, gap, BigInteger::add);
                changed = true;
            }
            if (changed) continue;
            if (get(after, b.graph.root).subtract(get(b.stock, b.graph.root)).compareTo(b.target) < 0) return null;
            IntegerScheduler.Result r =
                    IntegerScheduler.schedulePrefix(ix, jobs, supplemented, b.graph.root, b.target, b.budget);
            if (r.witness == null) r = IntegerScheduler.turns(ix, jobs, supplemented, b.graph.root, b.target, b.budget);
            if (r == null || r.witness == null) return null;
            BigInteger cost = ZERO;
            for (IAEItemStack k : price.keySet()) cost = cost.add(b.price(k).multiply(price.get(k)));
            b.budget.check();
            return new SupplyTrial.Offer(via, price, r.emissions, r.witness, cost, jobs, r.used);
        }
        return null;
    }
}

package com.github.aeddddd.ae2enhanced.im;

import appeng.api.storage.data.IAEItemStack;
import java.math.BigInteger;
import java.util.*;
import static java.math.BigInteger.ZERO;
import static java.math.BigInteger.ONE;

/** 允许中间品的独立建议：仅在循环入口处尝试外部供给，普通无环需求仍展开到原料。 */
final class CycleBoundary {
    static void suggest(SupplyTrial trial, boolean allowPurchase) throws InterruptedException {
        SupplyGraph b = trial.b;
        if (!b.emit.isEmpty()) return;
        IAEItemStack root = b.graph.root;
        Map<IAEItemStack, Set<IAEItemStack>> edges = new LinkedHashMap<>();
        Map<IAEItemStack, SupplyGraph.Move> supply = new LinkedHashMap<>();
        for (SupplyGraph.Move m : b.moves) {
            b.budget.check();
            if (m.net.getOrDefault(m.product, ZERO).signum() <= 0) continue;
            edges.computeIfAbsent(m.product, k -> new LinkedHashSet<>()).addAll(m.in.keySet());
            supply.putIfAbsent(m.product, m);
        }
        Set<IAEItemStack> ring = new HashSet<>(NetworkPatternIndex.cyclicComponents(edges).keySet());
        if (!supply.containsKey(root)) return;
        ring.remove(root);
        List<IAEItemStack> order = new ArrayList<>();
        Set<IAEItemStack> ready = new HashSet<>(b.keys);
        ready.removeAll(supply.keySet());
        ready.addAll(ring);
        for (int d = 0; d < 128 && !ready.contains(root); d++) {
            b.budget.enterNode();
            int prev = ready.size();
            for (IAEItemStack k : supply.keySet()) {
                b.budget.check();
                if (ready.contains(k) || !ready.containsAll(supply.get(k).in.keySet())) continue;
                ready.add(k);
                order.add(k);
            }
            if (ready.size() == prev) return;
        }
        if (!ready.contains(root)) return;
        Map<IAEItemStack, BigInteger> need = new LinkedHashMap<>();
        Map<IAEItemStack, BigInteger> balance = new LinkedHashMap<>();
        Map<IAEItemStack, BigInteger> tools = new LinkedHashMap<>();
        need.put(root, b.target);
        List<IntegerPlan.Execution> jobs = new ArrayList<>();
        for (int i = order.size() - 1; i >= 0; i--) {
            b.budget.check();
            IAEItemStack k = order.get(i);
            BigInteger q = need.remove(k);
            if (q == null) continue;
            if (!k.equals(root)) {
                q = q.subtract(SupplyGraph.get(b.stock, k).subtract(SupplyGraph.get(trial.retain, k)).max(ZERO));
                if (q.signum() <= 0) continue;
            }
            SupplyGraph.Move m = supply.get(k);
            BigInteger n = q.subtract(ONE).divide(m.net.get(k)).add(ONE);
            m.net.forEach((v, amount) -> balance.merge(v, amount.multiply(n), BigInteger::add));
            m.in.forEach((v, amount) -> {
                BigInteger loss = m.net.get(v).negate().max(ZERO);
                if (loss.signum() == 0) {
                    need.merge(v, amount, BigInteger::max);
                    tools.merge(v, amount, BigInteger::max);
                } else
                    need.merge(v, amount.add(loss.multiply(n.subtract(ONE))), BigInteger::add);
            });
            jobs.add(new IntegerPlan.Execution(m.pattern, m.variant, n));
        }
        if (!allowPurchase) {
            // 总量已不足的固定路线无需建立调度模型。仍须尝试其他选路。
            for (IAEItemStack k : balance.keySet()) {
                if (SupplyGraph.get(b.stock, k).add(balance.get(k)).compareTo(SupplyGraph.get(trial.retain, k)) < 0)
                    return;
            }
            IntegerScheduler.Result r =
                    IntegerScheduler.schedulePrefix(trial.index, jobs, b.stock, root, b.target, b.budget);
            if (r.witness == null) r = IntegerScheduler.turns(trial.index, jobs, b.stock, root, b.target, b.budget);
            if (r == null || r.witness == null
                    || SupplyGraph.get(r.witness.finalStock, root)
                                    .subtract(SupplyGraph.get(b.stock, root))
                                    .compareTo(b.target)
                            < 0)
                return;
            for (IAEItemStack k : trial.retain.keySet())
                if (SupplyGraph.get(r.witness.finalStock, k).compareTo(trial.retain.get(k)) < 0) return;
            trial.best = new SupplyTrial.Offer(
                    SupplyTrial.Route.DIRECT, Collections.emptyMap(), r.emissions, r.witness, ZERO, jobs, r.used);
            return;
        }
        // 对跨工序返还先按净缺口试算，所有键都要过实际启动调度。
        Map<IAEItemStack, BigInteger> net = new LinkedHashMap<>();
        for (IAEItemStack k : need.keySet()) {
            BigInteger q = SupplyGraph.get(trial.retain, k)
                                   .subtract(balance.getOrDefault(k, ZERO))
                                   .max(tools.getOrDefault(k, ZERO))
                                   .subtract(SupplyGraph.get(b.stock, k));
            if (q.signum() > 0) net.put(k, q);
        }
        trial.best = CycleSupply.complete(trial.index, b, jobs, net, SupplyTrial.Route.DIRECT);
        if (trial.best == null) {
            Map<IAEItemStack, BigInteger> quote = TurnoverScheduler.quote(trial.index, b, jobs, net);
            if (quote != null) trial.best = CycleSupply.complete(trial.index, b, jobs, quote, SupplyTrial.Route.DIRECT);
        }
    }
}

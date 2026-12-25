package com.github.aeddddd.ae2enhanced.im;

import appeng.api.storage.data.IAEItemStack;
import java.math.BigInteger;
import java.util.*;

import static com.github.aeddddd.ae2enhanced.im.SupplyGraph.get;
import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/** 补料全程用独立副本，原库存与补后库存分别复核留种，禁止把补后提取量当作原单提取。 */
final class SupplyTrial {
    final SupplyGraph b;
    final NetworkPatternIndex index;
    final SearchBudget budget;
    final Map<IAEItemStack, BigInteger> retain;
    Offer best;
    // 候选来源只控制追加的调度和换路尝试，不能改变验收条件。
    enum Route { DIRECT, LAYERS, STARTUP, CYCLE, BACKTRACK, SHARED }
    static final class Offer {
        final SupplyTrial.Route via;
        final Map<IAEItemStack, BigInteger> extra, emissions;
        final ScheduleWitness witness;
        final List<IntegerPlan.Execution> jobs;
        final Map<IAEItemStack, BigInteger> used;
        final BigInteger cost;
        Offer(SupplyTrial.Route via, Map<IAEItemStack, BigInteger> extra, Map<IAEItemStack, BigInteger> emissions,
                ScheduleWitness witness, BigInteger cost, List<IntegerPlan.Execution> jobs,
                Map<IAEItemStack, BigInteger> used) {
            this.via = via;
            this.extra = new LinkedHashMap<>(extra);
            this.emissions = emissions;
            this.witness = witness;
            this.jobs = Collections.unmodifiableList(new ArrayList<>(jobs));
            this.used = Collections.unmodifiableMap(new LinkedHashMap<>(used));
            this.cost = cost;
        }
    }
    SupplyTrial(NetworkPatternIndex index, SupplyGraph b) throws InterruptedException {
        this.index = index;
        this.b = b;
        budget = b.budget;
        retain = GrowthSeeds.reserves(index, b.graph, b.stock, budget);
    }
    SupplyTrial(SupplyTrial outer, SearchBudget child) {
        b = outer.b;
        index = outer.index;
        budget = child;
        retain = outer.retain;
        best = outer.best;
    }
    boolean raw(IAEItemStack k) {
        return !b.primary.contains(k) && !k.equals(b.graph.root) && !b.emit.contains(k);
    }
    private boolean covers(Map<IAEItemStack, BigInteger> after, Map<IAEItemStack, BigInteger> seeds) {
        for (IAEItemStack k : seeds.keySet())
            if (get(after, k).compareTo(seeds.get(k)) < 0) return false;
        return get(after, b.graph.root).subtract(get(b.stock, b.graph.root)).compareTo(b.target) >= 0;
    }
    void check(Route via, Map<IAEItemStack, BigInteger> extra, List<IntegerPlan.Execution> jobs)
            throws InterruptedException {
        if (jobs.isEmpty() || extra.containsKey(b.graph.root) || b.emit.contains(b.graph.root)) return;
        BigInteger cost = ZERO;
        Map<IAEItemStack, BigInteger> supplemented = new LinkedHashMap<>(b.stock);
        for (IAEItemStack k : extra.keySet()) {
            BigInteger x = extra.get(k);
            if (x.signum() <= 0 || !raw(k)) return;
            cost = cost.add(x.multiply(b.price(k)));
            supplemented.merge(k, x, BigInteger::add);
        }
        if (best != null
                && (best.cost.compareTo(cost) < 0
                        || best.cost.equals(cost)
                                && RouteSearch.runs(best.jobs).compareTo(RouteSearch.runs(jobs)) <= 0))
            return;
        budget.enterNode();
        IntegerScheduler.Result test =
                IntegerScheduler.schedulePrefix(index, jobs, supplemented, b.graph.root, b.target, budget);
        if (test.witness == null && jobs.size() > 1
                && jobs.stream().anyMatch(x -> x.count.compareTo(BigInteger.valueOf(10000)) >= 0)) {
            IntegerScheduler.Result turns =
                    IntegerScheduler.turns(index, jobs, supplemented, b.graph.root, b.target, budget);
            if (turns != null) test = turns;
        }
        if (test.witness == null
                && (via == SupplyTrial.Route.SHARED || via == SupplyTrial.Route.CYCLE || extra.isEmpty())) {
            IntegerScheduler.Result cycles =
                    TurnoverScheduler.cycles(index, jobs, supplemented, b.graph.root, b.target, budget);
            if (cycles != null) test = cycles;
        }
        if (test.witness == null && (via == SupplyTrial.Route.BACKTRACK || via == SupplyTrial.Route.SHARED)) {
            SearchBudget sub = budget.probe(96);
            if (sub != null) {
                try {
                    test = IntegerScheduler.schedule(index, jobs, supplemented, b.graph.root, b.target, sub);
                } catch (SearchBudget.BudgetException stop) {
                    budget.check();
                } finally {
                    budget.charge(sub);
                }
            }
        }
        if (test.witness == null || !covers(test.witness.finalStock, retain)) return;
        if (!extra.isEmpty() && !covers(test.witness.finalStock, GrowthSeeds.reserves(index, b.graph, supplemented, budget)))
            return;
        budget.check();
        best = new Offer(via, extra, test.emissions, test.witness, cost, jobs, test.used);
    }

    // 先核对原路线的期末净缺口，再尝试首批需借用的工具。不能用净守恒代替调度。
    void fixed(IntegerPlan plan) throws InterruptedException {
        Map<IAEItemStack, BigInteger> balance = new LinkedHashMap<>(b.stock);
        Map<IAEItemStack, BigInteger> tools = new LinkedHashMap<>();
        for (IntegerPlan.Execution x : plan.executions) {
            budget.check();
            SupplyGraph.Move m = new SupplyGraph.Move(x.pattern, x.variantInputs);
            m.net.forEach((k, q) -> balance.merge(k, q.multiply(x.count), BigInteger::add));
            m.in.forEach((k, q) -> {
                if (raw(k) && m.net.get(k).signum() >= 0) tools.merge(k, q, BigInteger::max);
            });
        }
        retain.forEach((k, q) -> balance.merge(k, q.negate(), BigInteger::add));
        Map<IAEItemStack, BigInteger> buy = new LinkedHashMap<>();
        balance.forEach((k, q) -> {
            if (q.signum() < 0 && !b.emit.contains(k)) buy.put(k, q.negate());
        });
        check(Route.BACKTRACK, buy, plan.executions);
        check(Route.BACKTRACK, plan.missing, plan.executions);
        if (!tools.isEmpty()) {
            tools.forEach((k, q) -> {
                BigInteger extra = q.subtract(get(b.stock, k));
                if (extra.signum() > 0) buy.merge(k, extra, BigInteger::max);
            });
            check(Route.DIRECT, buy, plan.executions);
        }
    }
    // 同轮求值不相互垫资。第一个候选严格分层；后两次允许改价后重新选路。
    void forest(boolean reprice, boolean discount) throws InterruptedException {
        Map<IAEItemStack, Rational> price = new LinkedHashMap<>();
        Map<IAEItemStack, SupplyGraph.Move> selected = new LinkedHashMap<>();
        for (IAEItemStack k : b.keys) {
            if (b.emit.contains(k))
                price.put(k, Rational.ZERO);
            else if (raw(k))
                price.put(k,
                        discount && get(b.stock, k).compareTo(get(retain, k)) > 0 ? Rational.ZERO
                                                                                  : Rational.of(b.price(k)));
        }
        for (int round = 0; round < Math.min(b.moves.size(), 128); round++) {
            budget.enterNode();
            Map<IAEItemStack, Rational> next = new LinkedHashMap<>(price);
            boolean changed = false;
            for (SupplyGraph.Move m : b.moves) {
                IAEItemStack k = m.product;
                if (!reprice && price.containsKey(k) || m.in.containsKey(k) || b.emit.contains(k)
                        || !price.keySet().containsAll(m.in.keySet()) || get(m.net, k).signum() <= 0)
                    continue;
                Rational unit = Rational.ZERO;
                for (IAEItemStack i : m.in.keySet()) {
                    BigInteger q = discount ? m.net.get(i).negate().max(ZERO) : m.in.get(i);
                    unit = unit.add(price.get(i).multiply(Rational.of(q)));
                }
                unit = unit.divide(Rational.of(m.net.get(k)));
                if (!next.containsKey(k) || unit.compareTo(next.get(k)) < 0) {
                    next.put(k, unit);
                    selected.put(k, m);
                    changed = true;
                }
            }
            price = next;
            if (!changed) break;
        }
        if (!selected.containsKey(b.graph.root)) return;
        // 按选定依赖重新排序，改价产生回边即弃用本次候选。
        Set<IAEItemStack> ready = new HashSet<>(price.keySet());
        ready.removeAll(selected.keySet());
        List<SupplyGraph.Move> order = new ArrayList<>();
        while (!ready.contains(b.graph.root)) {
            budget.enterNode();
            int last = ready.size();
            for (SupplyGraph.Move m : selected.values()) {
                if (ready.containsAll(m.in.keySet()) && ready.add(m.product)) order.add(m);
            }
            if (last == ready.size()) return;
        }
        Map<IAEItemStack, BigInteger> demand = new LinkedHashMap<>();
        demand.put(b.graph.root, b.target);
        List<IntegerPlan.Execution> jobs = new ArrayList<>();
        List<SupplyGraph.Move> active = new ArrayList<>();
        for (int j = order.size() - 1; j >= 0; j--) {
            SupplyGraph.Move m = order.get(j);
            IAEItemStack k = m.product;
            BigInteger free = k.equals(b.graph.root) ? ZERO : get(b.stock, k).subtract(get(retain, k)).max(ZERO);
            BigInteger need = get(demand, k).subtract(free);
            if (need.signum() <= 0) continue;
            BigInteger count = need.subtract(ONE).divide(m.net.get(k)).add(ONE);
            active.add(m);
            jobs.add(new IntegerPlan.Execution(m.pattern, m.variant, count));
            m.in.forEach((i, q) -> demand.merge(i, q.multiply(count), BigInteger::add));
        }
        // 正序执行时各键的最大前缀开销。允许返还扣减后续用量，不改变每批首次毛投入。
        Map<IAEItemStack, BigInteger> buy = new LinkedHashMap<>(), have = new LinkedHashMap<>(b.stock);
        for (int j = jobs.size() - 1; j >= 0; j--) {
            SupplyGraph.Move m = active.get(j);
            BigInteger n = jobs.get(j).count;
            for (IAEItemStack i : m.in.keySet()) {
                if (b.emit.contains(i)) continue;
                BigInteger loss = m.net.get(i).negate().max(ZERO);
                BigInteger extra = m.in.get(i).add(loss.multiply(n.subtract(ONE))).subtract(get(have, i));
                if (extra.signum() <= 0) continue;
                if (!raw(i)) return;
                buy.merge(i, extra, BigInteger::add);
                have.merge(i, extra, BigInteger::add);
            }
            m.net.forEach((i, q) -> have.merge(i, q.multiply(n), BigInteger::add));
        }
        for (IAEItemStack i : retain.keySet()) {
            BigInteger extra = retain.get(i).subtract(get(have, i));
            if (extra.signum() > 0) buy.merge(i, extra, BigInteger::add);
        }
        check(discount || reprice ? Route.DIRECT : Route.LAYERS, buy, jobs);
    }
}

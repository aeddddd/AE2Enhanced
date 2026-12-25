package com.github.aeddddd.ae2enhanced.im;

import appeng.api.storage.data.IAEItemStack;
import java.math.BigInteger;
import java.util.*;
import static com.github.aeddddd.ae2enhanced.im.SupplyGraph.get;
import static java.math.BigInteger.ZERO;
import static java.math.BigInteger.ONE;

/** 在已知无环的选择上逐条改价，防止同时换路造成回边而丢掉可用的便宜方案。 */
final class RouteForest {
    private final SupplyTrial trial;
    private final SupplyGraph b;
    private final boolean discount;
    private final Map<IAEItemStack, Rational> price = new LinkedHashMap<>();
    private final Map<IAEItemStack, SupplyGraph.Move> selected = new LinkedHashMap<>();
    private final List<SupplyGraph.Move> order = new ArrayList<>();
    private final Map<IAEItemStack, Set<IAEItemStack>> sources = new HashMap<>();
    private final List<IntegerPlan.Execution> base;
    private final Map<IAEItemStack, BigInteger> starts;
    private RouteForest(SupplyTrial trial, boolean discount) {
        this(trial, discount, Collections.emptyList(), Collections.singletonMap(trial.b.graph.root, trial.b.target));
    }
    private RouteForest(SupplyTrial trial, boolean discount, List<IntegerPlan.Execution> base,
            Map<IAEItemStack, BigInteger> starts) {
        this.trial = trial;
        b = trial.b;
        this.discount = discount;
        this.base = base;
        this.starts = starts;
    }
    static void improve(SupplyTrial trial) throws InterruptedException {
        if (trial.b.moves.size() > 96 || trial.best == null || trial.best.cost.compareTo(BigInteger.ONE) <= 0) return;
        new RouteForest(trial, false).run();
        new RouteForest(trial, true).run();
    }
    static void bootstrap(SupplyTrial trial, List<IntegerPlan.Execution> jobs, Map<IAEItemStack, BigInteger> starts)
            throws InterruptedException {
        new RouteForest(trial, true, jobs, starts).run();
    }
    private Rational unit(SupplyGraph.Move m) {
        if (m.in.containsKey(m.product) || get(m.net, m.product).signum() <= 0) return null;
        Rational sum = Rational.ZERO;
        for (IAEItemStack k : m.in.keySet()) {
            if (!price.containsKey(k) || sources.get(k).contains(m.product)) return null;
            BigInteger q = discount ? get(m.net, k).negate().max(ZERO) : m.in.get(k);
            sum = sum.add(Rational.of(q).multiply(price.get(k)));
        }
        return sum.divide(Rational.of(m.net.get(m.product)));
    }
    private boolean refresh() throws InterruptedException {
        trial.budget.enterNode();
        order.clear();
        for (IAEItemStack k : selected.keySet()) {
            price.remove(k);
            sources.remove(k);
        }
        while (order.size() < selected.size()) {
            b.budget.check();
            int before = order.size();
            for (SupplyGraph.Move m : selected.values()) {
                if (price.containsKey(m.product)) continue;
                Rational cost = unit(m);
                if (cost == null) continue;
                Set<IAEItemStack> closure = new HashSet<>(m.in.keySet());
                for (IAEItemStack k : m.in.keySet()) closure.addAll(sources.get(k));
                order.add(m);
                price.put(m.product, cost);
                sources.put(m.product, closure);
            }
            if (before == order.size()) return false;
        }
        return true;
    }
    private void run() throws InterruptedException {
        for (IAEItemStack k : b.keys)
            if (trial.raw(k)) {
                price.put(k,
                        discount && get(b.stock, k).compareTo(get(trial.retain, k)) > 0 ? Rational.ZERO
                                                                                        : Rational.of(b.price(k)));
                sources.put(k, Collections.emptySet());
            }
        while (true) {
            b.budget.check();
            Map<IAEItemStack, Rational> wave = new HashMap<>();
            for (SupplyGraph.Move m : b.moves) {
                if (price.containsKey(m.product)) continue;
                Rational cost = unit(m);
                if (cost != null && (!wave.containsKey(m.product) || cost.compareTo(wave.get(m.product)) < 0)) {
                    selected.put(m.product, m);
                    wave.put(m.product, cost);
                }
            }
            if (wave.isEmpty()) break;
            if (!refresh()) return;
        }
        if (!price.keySet().containsAll(starts.keySet())) return;
        evaluate();
        for (int pass = 0; pass < 3; pass++) {
            boolean changed = false;
            for (SupplyGraph.Move m : b.moves) {
                if (m == selected.get(m.product) || !price.containsKey(m.product)) continue;
                Rational cost = unit(m);
                if (cost == null || cost.compareTo(price.get(m.product)) >= 0) continue;
                selected.put(m.product, m);
                if (!refresh()) return;
                changed = true;
            }
            if (!changed) break;
            evaluate();
        }
        if (base.isEmpty()) growth();
    }
    // 在独立的首批来源之后才准使用同键净增配方。
    private void growth() throws InterruptedException {
        Map<IAEItemStack, SupplyGraph.Move> loop = new LinkedHashMap<>();
        Map<IAEItemStack, Rational> best = new HashMap<>(price);
        for (SupplyGraph.Move m : b.moves) {
            b.budget.check();
            IAEItemStack out = m.product;
            if (!m.in.containsKey(out) || get(m.net, out).signum() <= 0 || !selected.containsKey(out)) continue;
            Rational cost = Rational.ZERO;
            boolean ok = true;
            for (IAEItemStack k : m.in.keySet()) {
                if (k.equals(out)) continue;
                if (!price.containsKey(k) || sources.get(k).contains(out)) {
                    ok = false;
                    break;
                }
                cost = cost.add(Rational.of(get(m.net, k).negate().max(ZERO)).multiply(price.get(k)));
            }
            if (!ok) continue;
            cost = cost.divide(Rational.of(m.net.get(out)));
            if (cost.compareTo(best.get(out)) >= 0) continue;
            loop.put(out, m);
            best.put(out, cost);
        }
        if (loop.isEmpty()) return;
        Set<IAEItemStack> known = new HashSet<>(price.keySet());
        known.removeAll(selected.keySet());
        List<SupplyGraph.Move> sorted = new ArrayList<>();
        while (sorted.size() < selected.size()) {
            b.budget.check();
            int last = known.size();
        outer:
            for (SupplyGraph.Move m : selected.values()) {
                if (known.contains(m.product) || !known.containsAll(m.in.keySet())) continue;
                SupplyGraph.Move inc = loop.get(m.product);
                if (inc != null)
                    for (IAEItemStack k : inc.in.keySet())
                        if (!k.equals(m.product) && !known.contains(k)) continue outer;
                known.add(m.product);
                sorted.add(m);
            }
            if (last == known.size()) return;
        }
        order.clear();
        order.addAll(sorted);
        evaluate(loop);
    }
    private void evaluate() throws InterruptedException {
        evaluate(Collections.emptyMap());
    }
    private void evaluate(Map<IAEItemStack, SupplyGraph.Move> loops) throws InterruptedException {
        Map<IAEItemStack, BigInteger> need = new LinkedHashMap<>();
        need.putAll(starts);
        List<IntegerPlan.Execution> jobs = new ArrayList<>();
        List<SupplyGraph.Move> active = new ArrayList<>();
        for (int j = order.size() - 1; j >= 0; j--) {
            b.budget.check();
            SupplyGraph.Move m = order.get(j);
            IAEItemStack k = m.product;
            BigInteger free = !base.isEmpty() || k.equals(b.graph.root)
                    ? ZERO
                    : get(b.stock, k).subtract(get(trial.retain, k)).max(ZERO);
            BigInteger q = get(need, k).subtract(free);
            if (q.signum() <= 0) continue;
            SupplyGraph.Move inc = loops.get(k);
            if (inc != null) {
                BigInteger gap = inc.in.get(k).subtract(get(b.stock, k)).max(ZERO);
                BigInteger initial = gap.signum() == 0
                        ? ZERO
                        : gap.subtract(ONE).divide(m.net.get(k)).add(ONE).multiply(m.net.get(k));
                BigInteger rest = q.subtract(initial);
                if (rest.signum() > 0) {
                    BigInteger grow = rest.subtract(ONE).divide(inc.net.get(k)).add(ONE);
                    jobs.add(new IntegerPlan.Execution(inc.pattern, inc.variant, grow));
                    active.add(inc);
                    inc.in.forEach((i, v) -> {
                        if (!i.equals(k))
                            need.merge(i, v.add(get(inc.net, i).negate().max(ZERO).multiply(grow.subtract(ONE))),
                                    BigInteger::add);
                    });
                    q = initial;
                }
                if (q.signum() == 0) continue;
            }
            BigInteger count = q.subtract(ONE).divide(m.net.get(k)).add(ONE);
            jobs.add(new IntegerPlan.Execution(m.pattern, m.variant, count));
            active.add(m);
            m.in.forEach((i, v) -> {
                if (get(m.net, i).signum() >= 0)
                    need.merge(i, v, BigInteger::max);
                else
                    need.merge(i, v.multiply(count), BigInteger::add);
            });
        }
        if (!base.isEmpty()) {
            for (IntegerPlan.Execution x : base) {
                int i = 0;
                while (i < jobs.size()
                        && (jobs.get(i).pattern != x.pattern || !jobs.get(i).variantInputs.equals(x.variantInputs)))
                    i++;
                if (i == jobs.size())
                    jobs.add(x);
                else
                    jobs.set(i, new IntegerPlan.Execution(x.pattern, x.variantInputs, x.count.add(jobs.get(i).count)));
            }
            // 先生产启动量，再完全按合并后的次数复核；允许补进纯原料。
            Map<IAEItemStack, BigInteger> delta = new LinkedHashMap<>(b.stock), tool = new LinkedHashMap<>(),
                                          buy = new LinkedHashMap<>();
            for (IntegerPlan.Execution x : jobs) {
                SupplyGraph.Move m = new SupplyGraph.Move(x.pattern, x.variantInputs);
                m.net.forEach((k, q) -> delta.merge(k, q.multiply(x.count), BigInteger::add));
                for (IAEItemStack k : m.in.keySet())
                    if (trial.raw(k)) tool.merge(k, m.in.get(k), BigInteger::max);
            }
            for (IAEItemStack k : tool.keySet()) {
                BigInteger gap = get(trial.retain, k).subtract(get(delta, k));
                if (gap.signum() > 0) buy.put(k, gap);
            }
            trial.check(SupplyTrial.Route.CYCLE, buy, jobs);
            for (IAEItemStack k : tool.keySet()) {
                BigInteger gap = tool.get(k).subtract(get(b.stock, k));
                if (gap.signum() > 0) buy.merge(k, gap, BigInteger::max);
            }
            trial.check(SupplyTrial.Route.CYCLE, buy, jobs);
            return;
        }
        Map<IAEItemStack, BigInteger> stock = new LinkedHashMap<>(b.stock), extra = new LinkedHashMap<>();
        for (int j = jobs.size() - 1; j >= 0; j--) {
            b.budget.check();
            SupplyGraph.Move m = active.get(j);
            BigInteger n = jobs.get(j).count;
            for (IAEItemStack k : m.in.keySet()) {
                BigInteger q = m.in.get(k)
                                       .add(get(m.net, k).negate().max(ZERO).multiply(n.subtract(ONE)))
                                       .subtract(get(stock, k));
                if (q.signum() <= 0) continue;
                if (!trial.raw(k)) return;
                extra.merge(k, q, BigInteger::add);
                stock.merge(k, q, BigInteger::add);
            }
            m.net.forEach((k, q) -> stock.merge(k, q.multiply(n), BigInteger::add));
        }
        for (IAEItemStack k : trial.retain.keySet()) {
            BigInteger q = trial.retain.get(k).subtract(get(stock, k));
            if (q.signum() > 0) extra.merge(k, q, BigInteger::add);
        }
        trial.check(loops.isEmpty() ? SupplyTrial.Route.DIRECT : SupplyTrial.Route.CYCLE, extra, jobs);
    }
}

package com.github.aeddddd.ae2enhanced.im;

import appeng.api.storage.data.IAEItemStack;
import java.math.BigInteger;
import java.util.*;
import static java.math.BigInteger.ZERO;
import static com.github.aeddddd.ae2enhanced.im.SupplyGraph.get;

/** 整单选路。只有原库存的完整见证可交付，补料候选必须另用原库存计算前缀。 */
final class RouteSearch {
    final NetworkPatternIndex ix;
    final SupplyGraph b;
    final SupplyTrial trial;
    final SearchBudget budget;
    SupplyGraph.Proof proof = SupplyGraph.Proof.NONE;
    IntegerScheduler.Partial prefix;
    IntegerPlan original;
    IntegerModel model;
    private final long started;
    RouteSearch(NetworkPatternIndex ix, IAEItemStack key, BigInteger target, Map<IAEItemStack, BigInteger> st,
            SearchBudget budget, long started) throws InterruptedException {
        this.ix = ix;
        this.started = started;
        this.budget = budget;
        b = new SupplyGraph(ix, key, target, st, budget);
        trial = new SupplyTrial(ix, b);
    }
    IntegerModel joint() {
        if (model == null) {
            Map<IAEItemStack, BigInteger> required = new LinkedHashMap<>(trial.retain);
            required.put(b.graph.root, b.target.add(get(b.stock, b.graph.root)));
            model = IntegerModelBuilder.build(ix, new ArrayList<>(b.keys), b.stock, required, Collections.emptySet(),
                    b.graph.eligible, b.graph.weights);
        }
        return model;
    }
    void candidate(boolean shortage, int width) throws InterruptedException {
        if (!budget.canRefine(b.keys.size(), b.keys.size() + b.moves.size())) return;
        SearchBudget sub = budget.probe(width);
        if (sub == null) return;
        try {
            IntegerModel m = joint();
            if (!sub.canRefine(m)) return;
            boolean[] raw = new boolean[m.keys.size()];
            for (int i = 0; i < raw.length; i++) raw[i] = trial.raw(m.keys.get(i));
            BigInteger[] v = shortage ? IntegerSolver.rawCandidate(m, raw, sub)
                                      : IntegerSolver.zeroDeficitCandidate(m, m.keys.indexOf(b.graph.root), sub, null);
            if (v == null) return;
            m.verify(v);
            List<IntegerPlan.Execution> jobs = new ArrayList<>();
            for (int j = 0; j < m.variables.size(); j++)
                if (v[j].signum() > 0) {
                    IntegerModel.Variable x = m.variables.get(j);
                    jobs.add(new IntegerPlan.Execution(x.pattern, x.variantInputs, v[j]));
                }
            Map<IAEItemStack, BigInteger> buy = new LinkedHashMap<>();
            int[] deficits = m.deficitCol();
            for (int i = 0; i < deficits.length; i++)
                if (v[deficits[i]].signum() > 0) {
                    if (!raw[i] || !shortage) return;
                    buy.put(m.keys.get(i), v[deficits[i]]);
                }
            trial.check(SupplyTrial.Route.DIRECT, buy, jobs);
        } catch (SearchBudget.BudgetException | ArithmeticException ex) {
            budget.check();
        } finally {
            budget.charge(sub);
        }
    }
    static BigInteger runs(List<IntegerPlan.Execution> jobs) {
        BigInteger n = ZERO;
        for (IntegerPlan.Execution x : jobs) n = n.add(x.count);
        return n;
    }
    private IntegerPlan delivery() {
        SupplyTrial.Offer offer = trial.best;
        if (proof != SupplyGraph.Proof.NONE || !offer.extra.isEmpty() || !b.emit.isEmpty())
            throw new IllegalStateException("IM 原库存交付见证与供料条件不一致");
        return new IntegerPlan(IntegerPlan.Status.FEASIBLE, "完整调度候选", b.graph.root, b.target, offer.jobs,
                Collections.emptyMap(), offer.used, Collections.emptyMap(), offer.witness, ZERO, b.graph.order.size(),
                budget.nodes(), budget.pivots(), elapsed(), true, null, ZERO, null);
    }
    private long elapsed() {
        return (System.nanoTime() - started) / 1000000L;
    }
    private boolean ready() {
        return trial.best != null && trial.best.extra.isEmpty();
    }
    // 单独试用缺失的可返还原料。重新分析补后可达活动，不继承补前不可达结论。
    void startup() throws InterruptedException {
        if (b.stock.isEmpty() || b.moves.size() > 96 || trial.best == null) return;
        Set<IAEItemStack> pool = new LinkedHashSet<>();
        for (SupplyGraph.Move m : b.moves)
            for (IAEItemStack k : m.in.keySet())
                if (trial.raw(k) && get(m.net, k).signum() >= 0 && get(b.stock, k).compareTo(m.in.get(k)) < 0)
                    pool.add(k);
        Map<IAEItemStack, BigInteger> options = new LinkedHashMap<>();
        for (IAEItemStack k : pool) options.put(k, BigInteger.ONE);
        for (SupplyGraph.Move m : b.moves)
            for (IAEItemStack k : pool)
                if (get(m.net, k).signum() > 0)
                    for (IAEItemStack i : m.in.keySet())
                        if (trial.raw(i) && get(b.stock, i).signum() == 0)
                            options.merge(i, m.in.get(i), BigInteger::min);
        int tried = 0;
        for (Map.Entry<IAEItemStack, BigInteger> e : options.entrySet()) {
            if (e.getValue().multiply(b.price(e.getKey())).compareTo(trial.best.cost) >= 0) continue;
            if (++tried > 3) break;
            Map<IAEItemStack, BigInteger> copy = new LinkedHashMap<>(b.stock);
            copy.merge(e.getKey(), e.getValue(), BigInteger::add);
            SupplyGraph next = new SupplyGraph(ix, b.graph.root, b.target, copy, budget);
            if (next.exclude() != SupplyGraph.Proof.NONE) continue;
            SupplyTrial fit = new SupplyTrial(ix, next);
            if (proof == SupplyGraph.Proof.NO_START) SupplyPropagation.suggest(fit);
            if (fit.best == null) SparseRouteSearch.suggest(fit, false, 640);
            if (fit.best == null) SparseRouteSearch.suggest(fit, false, 640, false);
            if (fit.best != null)
                trial.check(SupplyTrial.Route.STARTUP, Collections.singletonMap(e.getKey(), e.getValue()),
                        fit.best.jobs);
            else if (proof == SupplyGraph.Proof.NO_START && b.moves.size() <= 32) {
                SearchBudget sub = budget.probe(1024);
                if (sub == null) continue;
                try {
                    IntegerPlan plan = IntegerCraftingPlanner.solveUnits(ix, b.graph.root, b.target, copy, sub);
                    if (plan.materializable())
                        trial.check(SupplyTrial.Route.DIRECT, Collections.singletonMap(e.getKey(), e.getValue()),
                                plan.executions);
                } finally {
                    budget.charge(sub);
                }
            }
        }
    }
    IntegerPlan solve() throws InterruptedException {
        IntegerPlan result;
        try {
            result = search();
        } catch (SearchBudget.BudgetException | ArithmeticException stopped) {
            budget.check();
            if (trial.best == null) return original;
            result = finish();
        }
        budget.check();
        return result == null ? original : result;
    }
    private boolean usesRoot() {
        for (IntegerPlan.Execution x : trial.best.jobs)
            if (RecipeMathematics.condensedInputs(x.pattern, x.variantInputs).containsKey(b.graph.root)) return true;
        return false;
    }
    private IntegerPlan refine(int width) throws InterruptedException {
        SearchBudget sub = budget.probe(width);
        if (sub != null) {
            try {
                IntegerPlan other = IntegerCraftingPlanner.solveUnits(ix, b.graph.root, b.target, b.stock, sub);
                if (other.materializable() && runs(other.executions).compareTo(runs(trial.best.jobs)) < 0) {
                    return other;
                }
            } finally {
                budget.charge(sub);
            }
        }
        return delivery();
    }
    // 只处理唯一的同键自增配方。单独标记开工借种，目标必须净增，借种不算交付。
    private void seedOnly() throws InterruptedException {
        if (!b.stock.isEmpty() || b.moves.size() != 1 || proof != SupplyGraph.Proof.NO_START) return;
        IAEItemStack root = b.graph.root;
        SupplyGraph.Move m = b.moves.get(0);
        BigInteger seed = get(m.in, root), gain = get(m.net, root);
        if (m.in.size() != 1 || seed.signum() <= 0 || gain.signum() <= 0) return;
        BigInteger n = b.target.subtract(BigInteger.ONE).divide(gain).add(BigInteger.ONE);
        List<IntegerPlan.Execution> jobs =
                Collections.singletonList(new IntegerPlan.Execution(m.pattern, m.variant, n));
        Map<IAEItemStack, BigInteger> st = Collections.singletonMap(root, seed);
        budget.enterNode();
        IntegerScheduler.Result r = IntegerScheduler.schedulePrefix(ix, jobs, st, root, b.target, budget);
        if (r.witness == null || get(r.witness.finalStock, root).subtract(seed).compareTo(b.target) < 0) return;
        Map<IAEItemStack, BigInteger> reserve = GrowthSeeds.reserves(ix, b.graph, st, budget);
        for (IAEItemStack k : reserve.keySet())
            if (get(r.witness.finalStock, k).compareTo(reserve.get(k)) < 0) return;
        trial.best = new SupplyTrial.Offer(
                SupplyTrial.Route.DIRECT, st, r.emissions, r.witness, b.price(root).multiply(seed), jobs, r.used);
    }
    private void retryRaw(Map<IAEItemStack, BigInteger> add) throws InterruptedException {
        if (add.isEmpty() || trial.best == null) return;
        BigInteger cost = ZERO;
        Map<IAEItemStack, BigInteger> st = new LinkedHashMap<>(b.stock);
        for (IAEItemStack k : add.keySet()) {
            if (!trial.raw(k)) return;
            cost = cost.add(b.price(k).multiply(add.get(k)));
            st.merge(k, add.get(k), BigInteger::add);
        }
        if (cost.compareTo(trial.best.cost) >= 0) return;
        SupplyGraph next = new SupplyGraph(ix, b.graph.root, b.target, st, budget);
        if (next.exclude() != SupplyGraph.Proof.NONE) return;
        SupplyTrial fit = new SupplyTrial(ix, next);
        SparseRouteSearch.suggest(fit, false, 1024);
        if (fit.best == null) SparseRouteSearch.suggest(fit, false, 768, false);
        if (fit.best == null) SupplyPropagation.suggest(fit);
        if (fit.best != null)
            trial.check(SupplyTrial.Route.DIRECT, add, fit.best.jobs);
        else {
            SearchBudget sub = budget.probe(256);
            if (sub == null) return;
            try {
                IntegerPlan plan = IntegerCraftingPlanner.solveUnits(ix, b.graph.root, b.target, st, sub);
                if (plan.materializable()) trial.check(SupplyTrial.Route.DIRECT, add, plan.executions);
            } finally {
                budget.charge(sub);
            }
        }
    }
    private IntegerPlan search() throws InterruptedException {
        if (!b.emit.isEmpty()) {
            if (original == null) original = IntegerCraftingPlanner.solveUnits(ix, b.graph.root, b.target, b.stock, budget);

            if (original.materializable()) {
                return original;
            }
            if (b.emit.contains(b.graph.root)) return null;
            proof = b.exclude();
            if (proof == SupplyGraph.Proof.NONE && original.status != IntegerPlan.Status.INFEASIBLE) return null;
            trial.fixed(original);
            if (trial.best == null && b.moves.size() <= 512) trial.forest(false, false);
            return finish();
        }
        int n = b.moves.size();
        if (n > 512 && !b.stock.isEmpty()) {
            CycleBoundary.suggest(trial, false);
            if (ready()) return delivery();
            proof = b.reachable(true);
            if (proof == SupplyGraph.Proof.NONE && original == null) {
                original = IntegerCraftingPlanner.solveUnits(ix, b.graph.root, b.target, b.stock, budget);
                if (original.materializable()) return original;
            }
        }
        if (proof == SupplyGraph.Proof.NONE) proof = b.reachable();
        if (proof == SupplyGraph.Proof.NONE) {
            boolean probe = n >= 6 && n <= 256 && !b.stock.isEmpty();
            boolean ranked = probe && SparseRouteSearch.suggest(trial, false, 1024);
            if (trial.best == null) proof = b.balance();
            if (probe && proof == SupplyGraph.Proof.NONE) {
                if (!ranked && n <= 64) ranked = SparseRouteSearch.suggest(trial, false, n >= 64 ? 320 : 1400, false);
                if (trial.best == null && n >= 32 && n < 64) candidate(false, 260);
                if (trial.best != null && n <= 36) {
                    if (n <= 24 && runs(trial.best.jobs).compareTo(BigInteger.valueOf(256)) > 0 && usesRoot())
                        return refine(1024);
                    if (!ranked && runs(trial.best.jobs).compareTo(BigInteger.valueOf(48)) > 0)
                        return refine(n <= 24 ? 560 : 300);
                }
                if (ready()) return delivery();
            }
        }
        if (proof == SupplyGraph.Proof.NONE) {
            SupplyPropagation.suggest(trial);
            if (trial.best != null && n <= 24 && usesRoot()
                    && runs(trial.best.jobs).compareTo(BigInteger.valueOf(256)) > 0)
                return refine(1024);
            if (trial.best != null && n <= 36 && budget.pivots() < 3500) {
                // 传播只找首个调度。库存有余量时，可用它换取执行更少的长路线。
                if (runs(trial.best.jobs).compareTo(BigInteger.valueOf(512)) > 0
                        && !trial.best.used.equals(b.stock)) return refine(1024);
                return refine(n <= 24 ? 640 : 300);
            }
            if (ready()) return delivery();
            if (DeliveryExclusion.excludes(trial)) proof = SupplyGraph.Proof.INTEGER;
            if (ready()) return delivery();
        }
        if (proof == SupplyGraph.Proof.NONE) {
            if (n <= 40 && !b.stock.isEmpty()) {
                // 可调整供应的模型也可能找到费用为零的路线。带补料的结果只留在局部副本里。
                SupplyTrial flexible = new SupplyTrial(trial, budget);
                SparseRouteSearch.suggest(flexible, true, 256);
                if (flexible.best != null && flexible.best.extra.isEmpty()) {
                    trial.best = flexible.best;
                    if (ready()) return delivery();
                }
            }
            if (original == null) original = IntegerCraftingPlanner.solveUnits(ix, b.graph.root, b.target, b.stock, budget);
            if (original.materializable()) {
                return original;
            }
            if (original.status != IntegerPlan.Status.INFEASIBLE) return null;
            trial.fixed(original);
        }
        if (n <= 512) {
            trial.forest(false, false);
            trial.forest(true, false);
            trial.forest(true, true);
            if (ready()) return delivery();
            if (trial.best == null || trial.best.cost.compareTo(BigInteger.ONE) > 0) {
                boolean early = proof == SupplyGraph.Proof.NO_START && trial.best != null && !b.stock.isEmpty();
                if (early) {
                    startup();
                    if (trial.best.via == SupplyTrial.Route.STARTUP && trial.best.extra.size() == 1
                            && trial.best.extra.containsValue(BigInteger.ONE))
                        return finish();
                }
                boolean settled = SparseRouteSearch.suggest(trial, true, 512);
                if (!settled && n <= 64 && (trial.best == null || trial.best.cost.compareTo(BigInteger.TEN) > 0))
                    settled = SparseRouteSearch.suggest(trial, true, 480, false);
                if (!early) startup();
                if (n <= 28 && !settled && !b.stock.isEmpty() && trial.best != null
                        && trial.best.via == SupplyTrial.Route.LAYERS
                        && trial.best.cost.compareTo(BigInteger.valueOf(128)) > 0) {
                    SearchBudget sub = budget.probe(320);
                    if (sub != null) {
                        try {
                            IntegerPlan plan =
                                    IntegerCraftingPlanner.solveUnits(ix, b.graph.root, b.target, b.stock, sub);
                            if (plan.status == IntegerPlan.Status.INFEASIBLE) {
                                trial.fixed(plan);
                                retryRaw(plan.missing);
                            }
                        } finally {
                            budget.charge(sub);
                        }
                    }
                }
                if (!settled && n <= 32 && (trial.best == null || trial.best.cost.compareTo(BigInteger.TEN) > 0))
                    candidate(true, 80);
                if (!settled || b.stock.isEmpty() || trial.best != null && trial.best.via == SupplyTrial.Route.LAYERS)
                    RouteForest.improve(trial);
                RouteExchange.improve(trial);
                if (n > 64 && n <= 128 && !b.stock.isEmpty() && proof == SupplyGraph.Proof.UNREACHABLE
                        && trial.best != null && trial.best.extra.size() > 1) {
                    SparseRouteSearch.discount(trial);
                }
            }
        } else if (trial.best == null) {
            CycleBoundary.suggest(trial, true);
            if (trial.best == null) {
                if (original == null)
                    original = IntegerCraftingPlanner.solveUnits(ix, b.graph.root, b.target, b.stock, budget);
                if (original.materializable()) {
                    if (proof != SupplyGraph.Proof.NONE) throw new IllegalStateException("IM 可交付路线与排除证明冲突");
                    return original;
                }
                trial.best = CycleSupply.calculate(ix, b, original);
            }
        }
        if (trial.best == null) seedOnly();
        return finish();
    }
    private IntegerPlan finish() throws InterruptedException {
        if (!b.emit.isEmpty() && trial.best != null && trial.best.extra.isEmpty()) return null;
        if (ready()) return delivery();
        if (trial.best == null) return null;
        IntegerScheduler.Result p =
                IntegerScheduler.schedulePrefix(ix, trial.best.jobs, b.stock, b.graph.root, b.target, budget);
        if (p.witness != null) {
            for (IAEItemStack k : trial.retain.keySet())
                if (get(p.witness.finalStock, k).compareTo(trial.retain.get(k)) < 0) {
                    prefix = IntegerScheduler.beforeLoss(ix, trial.best.jobs, b.stock,
                            Collections.singletonMap(b.graph.root, b.target), trial.retain, p.witness, budget);
                    return diagnostic();
                }
            if (proof != SupplyGraph.Proof.NONE) throw new IllegalStateException("IM 可交付路线与排除证明冲突");
            if (!b.emit.isEmpty()
                    || get(p.witness.finalStock, b.graph.root).subtract(get(b.stock, b.graph.root)).compareTo(b.target)
                            < 0)
                return null;
            trial.best = new SupplyTrial.Offer(SupplyTrial.Route.DIRECT, Collections.emptyMap(), p.emissions, p.witness,
                    ZERO, trial.best.jobs, p.used);

            return delivery();
        }
        prefix = p.partial;
        return diagnostic();
    }
    private IntegerPlan diagnostic() throws InterruptedException {
        if (proof == SupplyGraph.Proof.NONE && (original == null || original.status != IntegerPlan.Status.INFEASIBLE))
            return null;
        if (prefix == null || proof == SupplyGraph.Proof.NONE && prefix.steps.isEmpty()) return null;
        SupplyTrial.Offer offer = trial.best;
        if (IntegerScheduler.verifyPartial(
                    ix, offer.jobs, b.stock, Collections.singletonMap(b.graph.root, b.target), prefix, budget)
                != null)
            return null;
        // 补齐后的完整路径只供诊断。展示原库存能提供的部分，缺口另列，避免重计。
        Map<IAEItemStack, BigInteger> used = new LinkedHashMap<>();
        offer.used.forEach((k, q) -> {
            BigInteger amount = q.min(get(b.stock, k));
            if (amount.signum() > 0) used.put(k, amount);
        });
        return new IntegerPlan(IntegerPlan.Status.INFEASIBLE, "近似缺料，补后调度已验证", b.graph.root, b.target,
                offer.jobs, offer.extra, Collections.emptyMap(), Collections.emptyMap(), null,
                get(offer.extra, b.graph.root), b.graph.order.size(), budget.nodes(), budget.pivots(), elapsed(), true,
                prefix, offer.cost, null, used, offer.emissions, proof, offer.witness);
    }
}

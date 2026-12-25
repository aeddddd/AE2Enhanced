package com.github.aeddddd.ae2enhanced.im;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

import java.math.BigInteger;
import java.util.*;


/** 全整数拓扑规划器；连续松弛只辅助整数搜索，最终计划与最优性均须由整数模型和调度见证复核。 */
public final class IntegerCraftingPlanner {
    private IntegerCraftingPlanner() {
    }

    public static IntegerPlan solve(NetworkPatternIndex index, IAEItemStack root, BigInteger target,
            Map<IAEItemStack, BigInteger> initialStock, SearchBudget budget) throws InterruptedException {
        if (target.signum() <= 0) throw new IllegalArgumentException("IM 根请求必须为正整数");
        long started = System.nanoTime();
        IntegerPlan local = null;
        try {
            budget.check();
            Closure closure = index.requestClosure(RecursiveCraftingHelper.canon(root), budget);
            int size = closure.eligible.size();
            // 小核、无竞争的单生产者链、发射和低预算订单保留原分单路径。
            if (size == 0 || size > 8192 || index.canEmit(closure.root) || !budget.canProbe(512)) {
                return solveUnits(index, root, target, initialStock, budget).withTotals(budget, started);
            }
            if (size <= 5 || size <= 512 && closure.unitPatterns.values().stream().allMatch(p -> p.size() <= 1)) {
                local = solveUnits(index, root, target, initialStock, budget);
                if (local.materializable() || !budget.canEnterNode()
                        || local.status == IntegerPlan.Status.INFEASIBLE && !local.approximate
                        && !local.missing.containsKey(closure.root)) return local.withTotals(budget, started);
            }
            try {
                RouteSearch routes = new RouteSearch(index, root, target, initialStock, budget, started);
                budget.recordClosure(started);
                routes.original = local;
                IntegerPlan result = routes.solve();
                if (result != null) return result.withTotals(budget, started);
            } catch (ArithmeticException | IllegalStateException | SearchBudget.BudgetException unavailable) {
                budget.check();
                if (local != null) return local.withTotals(budget, started);
            }
            return solveUnits(index, root, target, initialStock, budget).withTotals(budget, started);
        } catch (SearchBudget.BudgetException | ArithmeticException | IllegalStateException ex) {
            return IntegerPlan.unresolved(root, target, ex.getMessage(), 0, budget.nodes(), budget.pivots(), started);
        }
    }

    /** 分单路径也是候选搜索的回退入口，子预算内重算不得递归进入整单选路。 */
    static IntegerPlan solveUnits(NetworkPatternIndex index, IAEItemStack root, BigInteger target,
            Map<IAEItemStack, BigInteger> initialStock, SearchBudget budget) throws InterruptedException {
        long started = System.nanoTime();
        int unitsSeen = 0;
        try {
            IAEItemStack rootKey = RecursiveCraftingHelper.canon(root);
            if (target.signum() <= 0) {
                throw new IllegalArgumentException("IM 根请求必须为正整数");
            }
            budget.check();
            RecipeUnitPartition partition = index.requestPartition();
            Closure closure = index.requestClosure(rootKey, budget);
            Map<IAEItemStack, BigInteger> seeds = GrowthSeeds.reserves(index, closure, initialStock, budget);
            budget.recordClosure(started);
            if (closure.eligible.size() >= 64 && !initialStock.isEmpty() && !index.canEmit(rootKey)) {
                try {
                    IntegerPlan direct = trySingleProducer(index, closure, target, initialStock, seeds, budget, started);
                    if (direct != null) return direct;
                } catch (IllegalStateException | ArithmeticException ex) {
                    budget.check();
                }
                IntegerPlan early = tryJointCandidate(index, closure, initialStock, seeds, target, budget, started,
                        true, null);
                if (early != null) return early;
            }
            Map<IAEItemStack, BigInteger> stock = new LinkedHashMap<>(initialStock);
            Map<IAEItemStack, Map<IAEItemStack, BigInteger>> demands = new HashMap<>();
            BigInteger rootStock = stock.getOrDefault(rootKey, BigInteger.ZERO);
            demands.computeIfAbsent(closure.rootUnit, ignored -> new HashMap<>())
                    .put(rootKey, target.add(rootStock));
            List<IntegerPlan.Execution> executions = new ArrayList<>();
            Map<IAEItemStack, BigInteger> missing = new LinkedHashMap<>();
            Map<IAEItemStack, BigInteger> used = new LinkedHashMap<>();
            Map<IAEItemStack, BigInteger> derivedStock = new LinkedHashMap<>();
            boolean approximate = false;
            boolean uncertain = false;
            boolean externalAlternative = false;
            boolean externalVariant = false;
            for (IAEItemStack unit : closure.order) {
                budget.check();
                unitsSeen++;
                Map<IAEItemStack, BigInteger> unitDemand = demands.remove(unit);
                if (unitDemand == null || unitDemand.isEmpty()) {
                    continue;
                }
                if (closure.unitPatterns.get(unit).isEmpty()) {
                    solveRawUnit(index, unitDemand, stock, derivedStock, missing, used);
                    continue;
                }
                // 保留量是期末约束，首轮仍可从原库存取种。根库存已全额补回。
                for (IAEItemStack key : closure.unitKeys.get(unit)) {
                    if (seeds.containsKey(key)) unitDemand.merge(key, seeds.get(key), BigInteger::add);
                }
                long modelStart = System.nanoTime();
                IntegerModel model = IntegerModelBuilder.build(index, closure.unitKeys.get(unit), stock,
                        unitDemand, Collections.emptySet(), closure.eligible, closure.weights);
                List<Integer> demandRows = new ArrayList<>();
                for (int row = 0; row < model.keys.size(); row++) {
                    if (model.rhs(row).signum() > 0) {
                        demandRows.add(row);
                    }
                }
                long built = System.nanoTime();
                UnitChoice choice = solveUnit(index, unit, model, demandRows, unitDemand, stock, budget);
                budget.recordUnit(modelStart, built);
                approximate |= choice.approximate;
                if (!approximate && !uncertain && !model.seedActivations.isEmpty() && model.alternateSources(budget) != null)
                    uncertain = true;
                // 未选路线也可能从上游得到更便宜的投入，不能只检查本次实际转发的键。
                if (model.variables.size() > 1 && model.variables.stream()
                        .anyMatch(v -> v.externalInputs.keySet().stream().anyMatch(key -> !index.canEmit(key)))) {
                    if (closure.unitPatterns.get(unit).size() == 1) {
                        externalVariant = true;
                    } else {
                        externalAlternative = true;
                    }
                }
                collectChoice(model, choice.executions, choice.vector, executions, missing);
                collectStockUse(model, choice.vector, stock, derivedStock, used);
                collectDerivedSupply(model, choice.executions, stock, derivedStock);
                Map<IAEItemStack, BigInteger> external = choice.external;
                if (external == null) {
                    external = collectExternal(model, choice.executions);
                    external.keySet().removeIf(index::canEmit);
                }
                if (!external.isEmpty()) {
                    String problem = forwardCandidateBoundary(external, unit, partition::find, demands);
                    if (problem != null) {
                        return IntegerPlan.unresolved(root, target, problem, unitsSeen, budget.nodes(),
                                budget.pivots(), started);
                    }
                }
            }
            if (!demands.isEmpty()) {
                return IntegerPlan.unresolved(root, target, "IM 存在未转发的上游需求", unitsSeen, budget.nodes(),
                        budget.pivots(), started);
            }
            // 只有同一样板的替代输入时，保留已满足订单的编码变体偏好，不宣称全局最优。
            boolean coupled = externalAlternative || externalVariant;
            if (missing.isEmpty() ? externalAlternative && !approximate : coupled) {
                IntegerPlan repaired = tryJointProduction(index, closure, initialStock, seeds, target, budget, started,
                        missing, approximate, null);
                if (repaired != null) {
                    return repaired;
                }
            }
            if (uncertain && !initialStock.isEmpty() && !missing.isEmpty() && !coupled) {
                IntegerPlan retry = tryJointProduction(
                        index, closure, initialStock, seeds, target, budget, started, missing, true, null);
                if (retry != null) return retry;
            }
            if (!missing.isEmpty() && !initialStock.isEmpty() && !index.canEmit(closure.root)
                    && (coupled || uncertain || approximate)) {
                IntegerPlan retry = tryJointCandidate(index, closure, initialStock, seeds, target, budget, started,
                        false, null);
                if (retry != null) return retry;
            }
            approximate |=
                    coupled || uncertain && (missing.isEmpty() || canBegin(index, closure, initialStock, budget));
            if (!missing.isEmpty()) {
                return finishShortage(index, closure, initialStock, target, executions, missing, used, approximate,
                        budget, started);
            }
            long scheduleStart = System.nanoTime();
            IntegerScheduler.Result scheduled = approximate
                    ? IntegerScheduler.schedulePartial(index, executions, initialStock, rootKey, target, budget)
                    : IntegerScheduler.schedule(index, executions, initialStock, rootKey, target, budget);
            budget.recordSchedule(scheduleStart);
            budget.check();
            if (scheduled.witness == null) {
                IntegerPlan repaired = tryJointProduction(index, closure, initialStock, seeds, target, budget, started,
                        Collections.emptyMap(), false, executions);
                if (repaired != null) return repaired;
                Map<IAEItemStack, BigInteger> simulatedEmissions = new LinkedHashMap<>();
                collectSimulationUse(index, executions, initialStock, rootKey, used, simulatedEmissions);
                return new IntegerPlan(IntegerPlan.Status.UNRESOLVED, scheduled.diagnostic(), root, target,
                        executions, missing, Collections.emptyMap(), Collections.emptyMap(), null,
                        BigInteger.ZERO, unitsSeen, budget.nodes(), budget.pivots(), elapsedMs(started), approximate,
                        scheduled.partial, approximate ? BigInteger.ZERO : null, null, used, simulatedEmissions);
            }
            verifyDelivery(index, closure, target, initialStock, seeds, scheduled.witness);
            if (approximate && !externalVariant && closure.eligible.size() > 1 && !initialStock.isEmpty()) {
                IntegerPlan shorter = tryJointCandidate(index, closure, initialStock, seeds, target, budget,
                        started, false, executionCount(executions));
                if (shorter != null) return shorter;
            }
            budget.check();
            return new IntegerPlan(approximate ? IntegerPlan.Status.FEASIBLE : IntegerPlan.Status.OPTIMAL,
                    approximate ? "近似单元候选，完整调度见证" : null, root, target, executions, missing,
                    scheduled.used, scheduled.emissions, scheduled.witness, BigInteger.ZERO, unitsSeen,
                    budget.nodes(), budget.pivots(), elapsedMs(started), approximate, null,
                    approximate ? BigInteger.ZERO : null, null);
        } catch (SearchBudget.BudgetException | ArithmeticException | IllegalStateException e) {
            return IntegerPlan.unresolved(root, target, e.getMessage(), unitsSeen, budget.nodes(), budget.pivots(),
                    started);
        }
    }

    private static BigInteger executionCount(List<IntegerPlan.Execution> executions) {
        return executions.stream().map(x -> x.count).reduce(BigInteger.ZERO, BigInteger::add);
    }

    /** 有原路线时只接受更短的完整见证。只有大网预检可在独立排除交付后直接返回缺料诊断。 */
    private static IntegerPlan tryJointCandidate(NetworkPatternIndex index, Closure closure,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> seeds, BigInteger target,
            SearchBudget budget, long started, boolean precheck, BigInteger originalRuns) throws InterruptedException {
        int n = closure.eligible.size();
        List<IAEItemStack> keys = new ArrayList<>();
        for (IAEItemStack unit : closure.order) keys.addAll(closure.unitKeys.get(unit));
        int width = keys.size() + n;
        if (!budget.canRefine(originalRuns == null ? keys.size() : width, width)) return null;
        try {
            Map<IAEItemStack, BigInteger> required = new LinkedHashMap<>(seeds);
            required.put(closure.root, target.add(stock.getOrDefault(closure.root, BigInteger.ZERO)));
            IntegerModel joint = IntegerModelBuilder.build(index, keys, stock, required, Collections.emptySet(),
                    closure.eligible, closure.weights);
            if (precheck && joint.variables.size() >= 128 && excludesDelivery(index, closure, joint, stock, budget)) {
                // 排除交付不等于缺料已闭合。近似候选没有可执行前缀时，仍可由常规分单求出精确缺料。
                return compactShortage(index, closure, joint, stock, required, target, budget, started);
            }
            if (!joint.seedActivations.isEmpty()
                    && (originalRuns == null || originalRuns.compareTo(BigInteger.valueOf(n)) > 0)) {
                IntegerPlan retry = retryReachable(index, closure, keys, stock, seeds, required, target,
                        budget, started, joint);
                if (retry != null && (originalRuns == null
                        || executionCount(retry.executions).compareTo(originalRuns) < 0)) {
                    return retry;
                }
            }
            if (originalRuns == null) return null;
            IntegerPlan shorter = tryZeroDeficit(index, closure, stock, seeds, target, budget, started, joint, originalRuns);
            if (shorter != null) return shorter;
            IntegerModel alternate = joint.alternateSources(budget);
            return alternate == null ? null : tryZeroDeficit(index, closure, stock, seeds, target, budget, started,
                    alternate, originalRuns);
        } catch (SearchBudget.BudgetException | ArithmeticException | IllegalStateException ex) {
            budget.check();
            return null;
        }
    }

    private static List<IntegerModel.CoverRow> prefixSupplyChoices(NetworkPatternIndex index, IntegerModel m,
            List<Map<IAEItemStack, Long>> input, Map<Integer, Map<Integer, BigInteger>> net,
            Map<IAEItemStack, BigInteger> stock, BigInteger[] counts, IAEItemStack root, BigInteger demand,
            SearchBudget budget) throws InterruptedException {
        Map<IAEItemStack, BigInteger> optimistic = new HashMap<>(stock);
        BigInteger[] cap = new BigInteger[counts.length];
        Arrays.fill(cap, BigInteger.ZERO);
        Map<IAEItemStack, Integer> rows = new HashMap<>();
        for (int i = 0; i < m.keys.size(); i++) rows.put(m.keys.get(i), i);
        if (!rows.containsKey(root)) return Collections.emptyList();
        for (Map<IAEItemStack, Long> recipe : input)
            for (IAEItemStack key : recipe.keySet())
                if (!index.canEmit(key) && !rows.containsKey(key)) return Collections.emptyList();
        boolean stable = false;
        for (int round = 0; round < 16; round++) {
            budget.check();
            boolean progress = false, complete = true;
            for (int j = 0; j < cap.length; j++) {
                if ((j & 31) == 0) budget.check();
                if (counts[j].equals(cap[j])) continue;
                BigInteger limit = counts[j];
                for (Map.Entry<IAEItemStack, Long> e : input.get(j).entrySet()) {
                    if (index.canEmit(e.getKey())) continue;
                    BigInteger available = optimistic.getOrDefault(e.getKey(), BigInteger.ZERO);
                    BigInteger gross = BigInteger.valueOf(e.getValue());
                    if (available.compareTo(gross) < 0) {
                        limit = BigInteger.ZERO;
                        break;
                    }
                    BigInteger d = net.get(j).getOrDefault(rows.get(e.getKey()), BigInteger.ZERO);
                    if (d.signum() < 0)
                        limit = limit.min(available.subtract(gross).divide(d.negate()).add(BigInteger.ONE));
                }
                if (limit.compareTo(counts[j]) < 0) complete = false;
                BigInteger add = limit.subtract(cap[j]);
                if (add.signum() <= 0) continue;
                cap[j] = limit;
                progress = true;
                for (Map.Entry<Integer, BigInteger> e : net.get(j).entrySet())
                    if (e.getValue().signum() > 0)
                        optimistic.merge(m.keys.get(e.getKey()), e.getValue().multiply(add), BigInteger::add);
            }
            if (complete) return Collections.emptyList();
            if (!progress) {
                stable = true;
                break;
            }
        }
        if (!stable || optimistic.getOrDefault(root, BigInteger.ZERO).compareTo(demand) >= 0)
            return Collections.emptyList();
        Map<Integer, BigInteger> need = new LinkedHashMap<>();
        for (int j = 0; j < cap.length; j++)
            if (cap[j].compareTo(counts[j]) < 0) {
                for (Map.Entry<IAEItemStack, Long> e : input.get(j).entrySet()) {
                    if (index.canEmit(e.getKey())) continue;
                    int row = rows.get(e.getKey());
                    BigInteger loss = net.get(j).getOrDefault(row, BigInteger.ZERO).negate().max(BigInteger.ZERO);
                    BigInteger threshold = BigInteger.valueOf(e.getValue()).add(loss.multiply(cap[j]));
                    if (threshold.compareTo(optimistic.getOrDefault(e.getKey(), BigInteger.ZERO)) > 0)
                        need.merge(row, threshold, BigInteger::min);
                }
            }
        need.merge(rows.get(root), demand, BigInteger::min);
        List<IntegerModel.CoverRow> candidates = new ArrayList<>();
        for (Map.Entry<Integer, BigInteger> e : need.entrySet()) {
            int row = e.getKey();
            budget.check();
            Map<Integer, BigInteger> gains = new TreeMap<>();
            BigInteger rhs = e.getValue().subtract(stock.getOrDefault(m.keys.get(row), BigInteger.ZERO));
            for (int j = 0; j < cap.length; j++) {
                BigInteger gain = net.get(j).get(row);
                if (gain == null || gain.signum() <= 0) continue;
                if (cap[j].compareTo(counts[j]) < 0)
                    rhs = rhs.subtract(cap[j].multiply(gain));
                else
                    gains.put(j, gain);
            }
            if (!gains.isEmpty()) candidates.add(new IntegerModel.CoverRow(gains, rhs));
        }
        return candidates;
    }

    // 单活动达到整单执行次数下界时可提前返回。仍须复核毛投入、返还和期末留种，未比较平局。
    private static IntegerPlan trySingleProducer(NetworkPatternIndex index, Closure closure, BigInteger target,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> seeds, SearchBudget budget,
            long started) throws InterruptedException {
        List<ICraftingPatternDetails> roots = index.patternsFor(closure.root);
        if (roots.size() < 2) return null;
        BigInteger peak = BigInteger.ZERO;
        Set<ICraftingPatternDetails> sources = Collections.newSetFromMap(new IdentityHashMap<>());
        sources.addAll(roots);
        sources.addAll(index.secondariesOf(closure.root));
        for (ICraftingPatternDetails pattern : StableOrder.sortedPatterns(sources)) {
            if (!closure.eligible.contains(pattern)) continue;
            budget.check();
            BigInteger out =
                    BigInteger.valueOf(RecipeMathematics.returnsPerCraft(pattern).getOrDefault(closure.root, 0L));
            for (IAEItemStack item : pattern.getCondensedOutputs())
                if (item != null && item.equals(closure.root))
                    out = out.add(BigInteger.valueOf(item.getStackSize()));
            peak = peak.max(out);
        }
        if (peak.signum() <= 0) return null;
        BigInteger count = target.subtract(BigInteger.ONE).divide(peak).add(BigInteger.ONE);
        for (ICraftingPatternDetails p : StableOrder.sortedPatterns(roots)) {
            if (!closure.eligible.contains(p) || p.getPrimaryOutput() == null
                    || !p.getPrimaryOutput().equals(closure.root))
                continue;
            budget.check();
            for (Map<IAEItemStack, Long> variant : RecipeMathematics.expandVariants(p)) {
                budget.check();
                if (!canStart(index, RecipeMathematics.condensedInputs(p, variant), stock)) continue;
                List<IntegerPlan.Execution> jobs =
                        Collections.singletonList(new IntegerPlan.Execution(p, variant, count));
                IntegerScheduler.Result r =
                        IntegerScheduler.schedulePrefix(index, jobs, stock, closure.root, target, budget);
                if (r.witness == null) continue;
                try {
                    verifyDelivery(index, closure, target, stock, seeds, r.witness);
                } catch (IllegalStateException invalid) {
                    budget.check();
                    continue;
                }
                budget.check();
                return new IntegerPlan(IntegerPlan.Status.FEASIBLE, null, closure.root, target, jobs,
                        Collections.emptyMap(), r.used, r.emissions, r.witness, BigInteger.ZERO,
                        closure.order.size(), budget.nodes(), budget.pivots(), elapsedMs(started), true, null,
                        BigInteger.ZERO, null);
            }
        }
        return null;
    }

    // 从真实受阻前缀提取首批缺口，增加已选供料样板的次数，再从原始库存完整调度。
    private static IntegerPlan tryAdditionalSupply(NetworkPatternIndex index, Closure closure, IntegerModel model,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> seeds, BigInteger target,
            BigInteger[] counts, List<IntegerPlan.Execution> jobs, SearchBudget budget, long started)
            throws InterruptedException {
        IntegerScheduler.Result prefix =
                IntegerScheduler.schedulePrefix(index, jobs, stock, closure.root, target, budget);
        if (prefix.witness != null || prefix.partial == null || prefix.partial.steps.isEmpty()) return null;
        Map<IAEItemStack, Set<BigInteger>> gaps = new LinkedHashMap<>();
        for (IntegerPlan.Execution job : prefix.partial.remaining) {
            budget.check();
            for (Map.Entry<IAEItemStack, Long> e :
                    RecipeMathematics.condensedInputs(job.pattern, job.variantInputs).entrySet()) {
                IAEItemStack key = e.getKey();
                BigInteger need = BigInteger.valueOf(e.getValue())
                                          .subtract(prefix.partial.finalStock.getOrDefault(key, BigInteger.ZERO));
                if (need.signum() > 0 && !index.canEmit(key) && !key.equals(closure.root))
                    gaps.computeIfAbsent(key, k -> new TreeSet<>()).add(need);
            }
        }
        Map<Integer, Map<Integer, BigInteger>> net = model.executionChanges();
        int probes = 0;
        for (int j = 0; j < counts.length; j++) {
            budget.check();
            if (counts[j].signum() == 0) continue;
            IntegerModel.Variable v = model.variables.get(j);
            IAEItemStack key = v.pattern.getPrimaryOutput();
            if (key == null || !gaps.containsKey(key)
                    || !canStart(index, RecipeMathematics.condensedInputs(v.pattern, v.variantInputs), stock))
                continue;
            BigInteger gain = net.get(j).getOrDefault(model.keys.indexOf(key), BigInteger.ZERO);
            if (gain.signum() <= 0) continue;
            for (BigInteger amount : gaps.get(key)) {
                if (++probes > counts.length) return null;
                BigInteger[] trial = counts.clone();
                trial[j] = trial[j].add(amount.subtract(BigInteger.ONE).divide(gain).add(BigInteger.ONE));
                try {
                    BigInteger[] vector = model.complete(trial);
                    Map<IAEItemStack, BigInteger> missing = new LinkedHashMap<>();
                    List<IntegerPlan.Execution> alternative = new ArrayList<>();
                    collectChoice(model, trial, vector, alternative, missing);
                    if (!missing.isEmpty()) continue;
                    IntegerScheduler.Result result = IntegerScheduler.schedulePrefix(
                            index, alternative, stock, closure.root, target, budget);
                    if (result.witness == null) {
                        SearchBudget check = budget.probe(model.columns.size());
                        if (check == null) continue;
                        try {
                            result = IntegerScheduler.schedule(
                                    index, alternative, stock, closure.root, target, check);
                        } catch (SearchBudget.BudgetException exhausted) {
                            budget.check();
                            continue;
                        } finally {
                            budget.charge(check);
                        }
                    }
                    if (result.witness == null) continue;
                    verifyDelivery(index, closure, target, stock, seeds, result.witness);
                    return new IntegerPlan(IntegerPlan.Status.FEASIBLE, null, closure.root, target, alternative,
                            Collections.emptyMap(), result.used, result.emissions, result.witness, BigInteger.ZERO,
                            closure.order.size(), budget.nodes(), budget.pivots(), elapsedMs(started), true, null,
                            BigInteger.ZERO, null);
                } catch (ArithmeticException | IllegalStateException invalid) {
                    budget.check();
                }
            }
        }
        return null;
    }

    private static void verifyDelivery(NetworkPatternIndex index, Closure closure, BigInteger target,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> seeds, ScheduleWitness witness) {
        if (!index.canEmit(closure.root)) {
            BigInteger initial = stock.getOrDefault(closure.root, BigInteger.ZERO);
            BigInteger produced = witness.finalStock.getOrDefault(closure.root, BigInteger.ZERO).subtract(initial);
            if (produced.compareTo(target) < 0) throw new IllegalStateException("IM 调度终态未覆盖根净增量");
        }
        for (Map.Entry<IAEItemStack, BigInteger> entry : seeds.entrySet()) {
            if (witness.finalStock.getOrDefault(entry.getKey(), BigInteger.ZERO).compareTo(entry.getValue()) < 0) {
                throw new IllegalStateException("IM 调度终态未保留增殖种子: " + StableOrder.keyOf(entry.getKey()));
            }
        }
    }

    private static void collectChoice(IntegerModel model, BigInteger[] counts, BigInteger[] vector,
            List<IntegerPlan.Execution> executions, Map<IAEItemStack, BigInteger> missing) {
        for (int col = 0; col < counts.length; col++) {
            if (counts[col].signum() > 0) {
                IntegerModel.Variable variable = model.variables.get(col);
                executions.add(new IntegerPlan.Execution(variable.pattern, variable.variantInputs, counts[col]));
            }
        }
        int[] deficits = model.deficitCol();
        for (int row = 0; row < deficits.length; row++) {
            BigInteger deficit = vector[deficits[row]];
            if (deficit.signum() > 0) missing.merge(model.keys.get(row), deficit, BigInteger::add);
        }
    }

    private static IntegerPlan finishShortage(NetworkPatternIndex index, Closure closure,
            Map<IAEItemStack, BigInteger> initialStock, BigInteger target, List<IntegerPlan.Execution> executions,
            Map<IAEItemStack, BigInteger> missing, Map<IAEItemStack, BigInteger> used, boolean approximate,
            SearchBudget budget, long started) throws InterruptedException {
        IAEItemStack root = closure.root;
        BigInteger rootDeficit = missing.getOrDefault(root, BigInteger.ZERO);
        long scheduleStart = System.nanoTime();
        IntegerScheduler.Result result = approximate
                ? IntegerScheduler.schedulePrefix(index, executions, initialStock, root, target, budget)
                : IntegerScheduler.schedulePartial(index, executions, initialStock, root, target, budget);
        budget.recordSchedule(scheduleStart);
        Map<IAEItemStack, BigInteger> simulatedEmissions = new LinkedHashMap<>();
        collectSimulationUse(index, executions, initialStock, root, used, simulatedEmissions);
        budget.check();
        // 精确缺料允许空前缀。近似缺料必须有可重放的实际步骤。
        if (result.witness == null && (result.partial == null || approximate && result.partial.steps.isEmpty())) {
            return new IntegerPlan(IntegerPlan.Status.UNRESOLVED,
                    result.failure == null ? "缺料计划缺少可执行见证" : result.diagnostic(),
                    root, target, executions, missing, Collections.emptyMap(), Collections.emptyMap(), null,
                    rootDeficit, closure.order.size(), budget.nodes(), budget.pivots(), elapsedMs(started), approximate,
                    null, null, null, used, simulatedEmissions);
        }
        BigInteger upperBound = approximate ? shortageCost(closure, missing) : null;
        return new IntegerPlan(IntegerPlan.Status.INFEASIBLE, approximate ? "近似候选缺料，未证明全局不可行" : null,
                root, target, executions, missing, result.used, result.emissions, result.witness, rootDeficit,
                closure.order.size(), budget.nodes(), budget.pivots(), elapsedMs(started), approximate, result.partial,
                upperBound, null, used, simulatedEmissions);
    }

    private static long elapsedMs(long started) {
        return (System.nanoTime() - started) / 1_000_000L;
    }

    private static BigInteger shortageCost(Closure closure, Map<IAEItemStack, BigInteger> missing) {
        BigInteger total = BigInteger.ZERO;
        for (Map.Entry<IAEItemStack, BigInteger> entry : missing.entrySet()) {
            BigInteger weight = closure.weights.getOrDefault(ResourceKey.from(entry.getKey()), BigInteger.ONE);
            total = total.add(weight.multiply(entry.getValue()));
        }
        return total;
    }

    /**
     * 首批可达性只用于排除或挑选待复核的列。忽略其他活动的消耗并无限放大正净产出，
     * 不能从可达推断能交付。限定执行向量时，仅允许其中的正执行列提供启动材料。
     */
    private static final class StartupProjection {
        final List<Map<IAEItemStack, Long>> inputs = new ArrayList<>();
        final Map<Integer, Map<Integer, BigInteger>> changes;
        final Set<IAEItemStack> gains = new HashSet<>();
        final BitSet ready = new BitSet();

        StartupProjection(NetworkPatternIndex index, IntegerModel model, Map<IAEItemStack, BigInteger> stock,
                BigInteger[] selected, SearchBudget budget) throws InterruptedException {
            changes = model.executionChanges();
            for (IntegerModel.Variable variable : model.variables) {
                budget.check();
                inputs.add(RecipeMathematics.condensedInputs(variable.pattern, variable.variantInputs));
            }
            boolean progress;
            do {
                progress = false;
                for (int c = 0; c < inputs.size(); c++) {
                    if ((c & 31) == 0) budget.check();
                    if (ready.get(c) || selected != null && selected[c].signum() == 0) continue;
                    if (!canStart(index, inputs.get(c), stock, gains)) continue;
                    ready.set(c);
                    for (Map.Entry<Integer, BigInteger> e : changes.get(c).entrySet()) {
                        if (e.getValue().signum() > 0) progress |= gains.add(model.keys.get(e.getKey()));
                    }
                }
            } while (progress);
        }

        Set<ICraftingPatternDetails> patterns(IntegerModel model) {
            Set<ICraftingPatternDetails> patterns = Collections.newSetFromMap(new IdentityHashMap<>());
            for (int c = ready.nextSetBit(0); c >= 0; c = ready.nextSetBit(c + 1)) {
                patterns.add(model.variables.get(c).pattern);
            }
            return patterns;
        }

        List<IAEItemStack> retainedKeys(IntegerModel model, List<IAEItemStack> keys, Set<IAEItemStack> required,
                Set<ICraftingPatternDetails> patterns, SearchBudget budget) throws InterruptedException {
            Set<IAEItemStack> used = new HashSet<>(required);
            for (int c = 0; c < inputs.size(); c++) {
                budget.check();
                ICraftingPatternDetails pattern = model.variables.get(c).pattern;
                if (!patterns.contains(pattern)) continue;
                used.addAll(inputs.get(c).keySet());
                for (int row : changes.get(c).keySet()) used.add(model.keys.get(row));
                used.add(RecursiveCraftingHelper.canon(pattern.getPrimaryOutput()));
            }
            List<IAEItemStack> result = new ArrayList<>(keys);
            result.retainAll(used);
            return result;
        }
    }

    // 在可达样板上重建供种层次，只产生候选，未选样板仍保留在原模型中。
    private static IntegerPlan retryReachable(NetworkPatternIndex index, Closure closure, List<IAEItemStack> keys,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> seeds,
            Map<IAEItemStack, BigInteger> required, BigInteger target, SearchBudget budget, long started,
            IntegerModel joint) throws InterruptedException {
        StartupProjection projection = new StartupProjection(index, joint, stock, null, budget);
        if (!projection.gains.contains(closure.root)) return null;
        Set<ICraftingPatternDetails> usable = projection.patterns(joint);
        if (usable.size() >= closure.eligible.size()) return null;
        if (joint.variables.size() >= 64) {
            keys = projection.retainedKeys(joint, keys, required.keySet(), usable, budget);
        }
        IntegerModel m = IntegerModelBuilder.build(
                index, keys, stock, required, Collections.emptySet(), usable, closure.weights);
        return tryZeroDeficit(index, closure, stock, seeds, target, budget, started, m, null);
    }

    private static IntegerPlan tryZeroDeficit(NetworkPatternIndex index, Closure closure,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> seeds, BigInteger target,
            SearchBudget budget, long started, IntegerModel m, BigInteger runs) throws InterruptedException {
        int root = m.keys.indexOf(closure.root);
        if (root < 0 || m.variables.isEmpty()) return null;
        SearchBudget trial = budget.probe(m.columns.size() * (runs == null ? 6L : 1L));
        if (trial == null || !trial.canRefine(m)) return null;
        IntegerScheduler.Result result;
        List<IntegerPlan.Execution> jobs = new ArrayList<>();
        try {
            IntegerModel initial = m;
            boolean repair = runs == null;
            List<IntegerModel.CoverRow> cuts = new ArrayList<>();
            for (;;) {
                budget.check();
                BigInteger[] vec = IntegerSolver.zeroDeficitCandidate(m, root, trial, runs);
                if (vec == null) return null;
                if (runs != null) {
                    BigInteger total = BigInteger.ZERO;
                    for (int j = 0; j < m.variables.size(); j++) total = total.add(vec[j]);
                    if (total.compareTo(runs) >= 0) return null;
                }
                m.verify(vec);
                Map<IAEItemStack, BigInteger> missing = new LinkedHashMap<>();
                collectChoice(m, Arrays.copyOf(vec, m.variables.size()), vec, jobs, missing);
                if (!missing.isEmpty()) return null;
                if (repair) {
                    result = IntegerScheduler.schedulePrefix(index, jobs, stock, closure.root, target, trial);
                    if (result.witness == null && cuts.isEmpty()) {
                        // 改动批次数之前，先为原向量保留一次完整回溯的机会。
                        SearchBudget replay = trial.probe(m.columns.size());
                        if (replay != null) {
                            try {
                                result = IntegerScheduler.schedule(index, jobs, stock, closure.root, target, replay);
                            } catch (SearchBudget.BudgetException exhausted) {
                                trial.check();
                            } finally {
                                trial.charge(replay);
                            }
                        }
                    }
                    if (result.witness == null && cuts.size() < 4 && trial.canEnterNode()) {
                        IntegerModel.CoverRow bootstrap = externalSupplyCut(index, initial, stock, vec, trial);
                        List<IntegerModel.CoverRow> options = bootstrap != null
                                ? Collections.singletonList(bootstrap)
                                : startupChoices(index, initial, stock, jobs, closure.root,
                                          target.add(stock.getOrDefault(closure.root, BigInteger.ZERO)), trial);
                        if (options.isEmpty()) {
                            IntegerModel.CoverRow more = extraRootSupply(index, initial, stock, vec, closure.root, trial);
                            if (more != null) options = Collections.singletonList(more);
                        }
                        if (!options.isEmpty()) {
                            cuts.add(options.get(0));
                            m = initial.requiringStartup(cuts);
                            jobs.clear();
                            continue;
                        }
                    }
                    if (result.witness != null) break;
                }
                result = IntegerScheduler.schedule(index, jobs, stock, closure.root, target, trial);
                break;
            }
            if (result.witness == null) return null;
            verifyDelivery(index, closure, target, stock, seeds, result.witness);
        } catch (SearchBudget.BudgetException | IllegalStateException | ArithmeticException ex) {
            return null;
        } finally {
            budget.charge(trial);
        }
        return new IntegerPlan(IntegerPlan.Status.FEASIBLE, null, closure.root, target, jobs,
                Collections.emptyMap(), result.used, result.emissions, result.witness, BigInteger.ZERO,
                closure.order.size(), budget.nodes(), budget.pivots(), elapsedMs(started), true, null,
                BigInteger.ZERO, null);
    }

    /** 跨单元选路时复核整单目标。调度停滞后只尝试具有新启动约束的无缺料方案。 */
    private static IntegerPlan tryJointProduction(NetworkPatternIndex index, Closure closure,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> seeds,
            BigInteger target, SearchBudget budget, long started,
            Map<IAEItemStack, BigInteger> localMissing, boolean localApproximate,
            List<IntegerPlan.Execution> stalled) throws InterruptedException {
        IAEItemStack root = closure.root;
        int size = closure.unitKeys.values().stream().mapToInt(List::size).sum();
        if (!budget.canRefine(size, size + closure.eligible.size())) {
            return null;
        }
        long begin = System.nanoTime();
        List<IAEItemStack> keys = new ArrayList<>(size);
        for (IAEItemStack unit : closure.order) {
            keys.addAll(closure.unitKeys.get(unit));
        }
        BigInteger demand = target.add(stock.getOrDefault(root, BigInteger.ZERO));
        try {
            Map<IAEItemStack, BigInteger> required = new LinkedHashMap<>(seeds);
            required.put(root, demand);
            IntegerModel joint = IntegerModelBuilder.build(index, keys, stock, required,
                    Collections.emptySet(), closure.eligible, closure.weights);
            List<Integer> demandRows = Collections.singletonList(joint.keys.indexOf(root));
            // 合并只改变求解范围，所有可能跨单元转发的需求仍按直接生产约束处理。
            List<Integer> deliveryRows = new ArrayList<>(demandRows);
            for (int row = 0; row < joint.keys.size(); row++) {
                IAEItemStack key = joint.keys.get(row);
                if (!key.equals(root) && (closure.boundaryInputs.contains(key) || seeds.containsKey(key))) deliveryRows.add(row);
            }
            // 不同资源的门槛是备选条件。深度优先，只为当前路径创建联合模型。
            Deque<Iterator<IntegerModel.CoverRow>> choices = new ArrayDeque<>();
            List<IntegerModel.CoverRow> path = new ArrayList<>();
            if (stalled != null && budget.canRefine(joint)) {
                choices.push(startupChoices(index, joint, stock, stalled, root, demand, budget).iterator());
            }
            while (budget.canRefine(joint)) {
                IntegerModel candidate = joint;
                if (stalled != null) {
                    while (!choices.isEmpty() && !choices.peek().hasNext()) choices.pop();
                    if (choices.isEmpty()) return null;
                    // 保留当前层以上的条件，撤掉上一条分支的全部条件。
                    path.subList(choices.size() - 1, path.size()).clear();
                    path.add(choices.peek().next());
                    budget.enterNode();
                    candidate = joint.requiringStartup(path);
                }
                long built = System.nanoTime();
                // 精确局部缺料组合仍走完整证明（允许空前缀）；启动修复也不能提前截断。
                boolean boundedTieBreak = stalled == null && (localApproximate || localMissing.isEmpty());
                IntegerSolver.Result solution = IntegerSolver.solveProduction(candidate, demandRows, deliveryRows,
                        budget, boundedTieBreak);
                budget.recordUnit(begin, built);
                begin = System.nanoTime();
                if (solution.status != IntegerSolver.Status.OPTIMAL && solution.status != IntegerSolver.Status.FEASIBLE) {
                    if (stalled == null) return null;
                    continue;
                }
                List<IntegerPlan.Execution> jobs = new ArrayList<>();
                Map<IAEItemStack, BigInteger> missing = new LinkedHashMap<>();
                collectChoice(candidate, solution.executions, solution.vector, jobs, missing);
                if (!missing.isEmpty()) {
                    if (stalled != null) continue;
                    if (localMissing.isEmpty()) return null;
                    IntegerModel alternate = joint.alternateSources(budget);
                    if (!joint.seedActivations.isEmpty() && !stock.isEmpty() && budget.canRefine(joint)) {
                        try {
                            if (alternate != null) {
                                IntegerPlan retry = tryZeroDeficit(
                                        index, closure, stock, seeds, target, budget, started, alternate, null);
                                if (retry != null) return retry;
                            }
                            IntegerPlan rescued = retryReachable(
                                    index, closure, keys, stock, seeds, required, target, budget, started, joint);
                            if (rescued != null) return rescued;
                        } catch (SearchBudget.BudgetException | ArithmeticException | IllegalStateException ex) {
                            budget.check();
                        }
                    }
                    boolean approximate = localApproximate || solution.status != IntegerSolver.Status.OPTIMAL
                            || alternate != null && canBegin(index, closure, stock, budget);
                    if (approximate && shortageCost(closure, missing).compareTo(shortageCost(closure, localMissing)) > 0) {
                        return null;
                    }
                    joint.verify(solution.vector);
                    Map<IAEItemStack, BigInteger> used = new LinkedHashMap<>();
                    collectStockUse(joint, solution.vector, stock, Collections.emptyMap(), used);
                    IntegerPlan shortage = finishShortage(index, closure, stock, target, jobs, missing, used,
                            approximate, budget, started);
                    if (approximate && (shortage.partialWitness == null || shortage.partialWitness.steps.isEmpty()
                            || IntegerScheduler.verifyPartial(index, jobs, stock, Collections.singletonMap(root, target),
                                    shortage.partialWitness, budget) != null)) return null;
                    return shortage;
                }
                long schedule = System.nanoTime();
                IntegerPlan extra = null;
                if (stalled != null && !localMissing.isEmpty() && !stock.isEmpty()
                        && !candidate.seedActivations.isEmpty() && !index.canEmit(root)
                        && candidate.variables.size() <= 64) {
                    SearchBudget add = budget.probe(3L * candidate.columns.size());
                    if (add != null) {
                        try {
                            extra = tryAdditionalSupply(index, closure, candidate, stock, seeds, target, solution.executions,
                                    jobs, add, started);
                        } catch (SearchBudget.BudgetException | IllegalStateException | ArithmeticException exhausted) {
                            budget.check();
                        } finally {
                            budget.charge(add);
                        }
                    }
                }
                IntegerScheduler.Result result;
                if (extra == null) {
                    result = IntegerScheduler.schedule(index, jobs, stock, root, target, budget);
                } else {
                    // 已有增补路线可交付，再尝试执行次数更少的原向量。
                    SearchBudget trial = budget.probe(candidate.columns.size() * 6L);
                    result = null;
                    if (trial != null) {
                        try {
                            result = IntegerScheduler.schedule(index, jobs, stock, root, target, trial);
                            if (result.witness != null) verifyDelivery(index, closure, target, stock, seeds, result.witness);
                        } catch (SearchBudget.BudgetException | IllegalStateException | ArithmeticException exhausted) {
                            result = null;
                            budget.check();
                        } finally {
                            budget.charge(trial);
                        }
                    }
                    if (result == null || result.witness == null) {
                        budget.recordSchedule(schedule);
                        return retainedCandidate(extra, budget, started);
                    }
                }
                budget.recordSchedule(schedule);
                budget.check();
                if (result.witness != null) {
                    verifyDelivery(index, closure, target, stock, seeds, result.witness);
                    if (stalled == null && !joint.seedActivations.isEmpty() && !stock.isEmpty()
                            && budget.canRefine(joint)) {
                        try {
                            IntegerPlan retry = retryReachable(
                                    index, closure, keys, stock, seeds, required, target, budget, started, joint);
                            if (retry != null && executionCount(retry.executions).compareTo(solution.objectives.get(2)) < 0)
                                return retry;
                        } catch (SearchBudget.BudgetException | ArithmeticException | IllegalStateException ex) {
                            budget.check();
                        }
                    }
                    boolean approximate = stalled != null || solution.status != IntegerSolver.Status.OPTIMAL;
                    if (stalled == null && !joint.seedActivations.isEmpty()) {
                        IntegerModel alternate = joint.alternateSources(budget);
                        if (alternate != null) {
                            approximate = true;
                            IntegerPlan retry = tryZeroDeficit(index, closure, stock, seeds, target, budget, started,
                                    alternate, solution.objectives.get(2));
                            if (retry != null) return retry;
                        }
                    }
                    budget.check();
                    return new IntegerPlan(approximate ? IntegerPlan.Status.FEASIBLE : IntegerPlan.Status.OPTIMAL,
                            null, root, target, jobs, Collections.emptyMap(), result.used, result.emissions, result.witness,
                            BigInteger.ZERO, closure.order.size(), budget.nodes(), budget.pivots(), elapsedMs(started),
                            approximate, null, approximate ? BigInteger.ZERO : null, null);
                }
                if (stalled == null && !stock.isEmpty() && !joint.seedActivations.isEmpty()) {
                    Set<ICraftingPatternDetails> outside = Collections.newSetFromMap(new IdentityHashMap<>());
                    int rr = joint.keys.indexOf(root);
                    Map<Integer, Map<Integer, BigInteger>> net = joint.executionChanges();
                    for (int j = 0; j < joint.variables.size(); j++) {
                        IntegerModel.Variable v = joint.variables.get(j);
                        if (net.get(j).getOrDefault(rr, BigInteger.ZERO).signum() >= 0) outside.add(v.pattern);
                    }
                    if (!outside.isEmpty() && outside.size() < closure.eligible.size()) {
                        try {
                            IntegerModel limited = IntegerModelBuilder.build(
                                    index, keys, stock, required, Collections.emptySet(), outside, closure.weights);
                            IntegerPlan opened = tryZeroDeficit(
                                    index, closure, stock, seeds, target, budget, started, limited, null);
                            if (opened != null) {
                                // 保留不净耗目标的路线，在剩余子预算内尝试更短的启动分支。
                                BigInteger n = executionCount(opened.executions);
                                if (n.compareTo(solution.objectives.get(2)) <= 0) return opened;
                                SearchBudget retry = budget.probe(joint.columns.size() * 6L);
                                if (retry == null) return opened;
                                try {
                                    IntegerPlan other = tryJointProduction(index, closure, stock, seeds, target,
                                            retry, started, Collections.emptyMap(), false, jobs);
                                    if (other != null && other.materializable()
                                            && executionCount(other.executions).compareTo(n) < 0)
                                        opened = other;
                                } catch (SearchBudget.BudgetException | IllegalStateException
                                        | ArithmeticException ex) {
                                    budget.check();
                                } finally {
                                    budget.charge(retry);
                                }
                                return retainedCandidate(opened, budget, started);
                            }
                        } catch (ArithmeticException | IllegalStateException | SearchBudget.BudgetException ex) {
                            budget.check();
                        }
                    }
                }
                if (stalled == null && !localMissing.isEmpty() && joint.variables.size() >= 64
                        && !index.canEmit(root) && excludesDelivery(index, closure, joint, stock, budget))
                    return null;
                if (result.blocked == null && stalled == null) return null;
                stalled = jobs;
                begin = System.nanoTime();
                if (result.blocked != null && budget.canRefine(candidate)) {
                    choices.push(startupChoices(index, joint, stock, jobs, root, demand, budget).iterator());
                }
            }
            return null;
        } catch (SearchBudget.BudgetException | ArithmeticException exhausted) {
            budget.check();
            return null;
        }
    }

    /** 子搜索结束后以整单计数返回原来的完整见证，不能继承局部最优声明。 */
    private static IntegerPlan retainedCandidate(IntegerPlan plan, SearchBudget budget, long started) {
        if (!plan.materializable()) throw new IllegalStateException("IM 子搜索未取得完整见证");
        return new IntegerPlan(IntegerPlan.Status.FEASIBLE, null, plan.root, plan.target, plan.executions,
                plan.missing, plan.initialExtractions, plan.emissions, plan.witness, BigInteger.ZERO, plan.units,
                budget.nodes(), budget.pivots(), elapsedMs(started), true, null, BigInteger.ZERO, null);
    }

    /** 按已选次数累计可启动活动的正净产出，得到各键在首次执行受阻样板前的库存上界。 */
    private static List<IntegerModel.CoverRow> startupChoices(NetworkPatternIndex index, IntegerModel model,
            Map<IAEItemStack, BigInteger> stock, List<IntegerPlan.Execution> stalled, IAEItemStack root,
            BigInteger demand, SearchBudget budget) throws InterruptedException {
        if (index.canEmit(root)) return Collections.emptyList();
        Map<ICraftingPatternDetails, Map<Map<IAEItemStack, Long>, BigInteger>> selected = new IdentityHashMap<>();
        for (IntegerPlan.Execution job : stalled) {
            budget.check();
            selected.computeIfAbsent(job.pattern, ignored -> new HashMap<>())
                    .merge(job.variantInputs, job.count, BigInteger::add);
        }
        int size = model.variables.size();
        List<Map<IAEItemStack, Long>> inputs = new ArrayList<>(size);
        BigInteger[] counts = new BigInteger[size];
        BitSet ready = new BitSet(size);
        for (int col = 0; col < size; col++) {
            if ((col & 63) == 0) budget.check();
            IntegerModel.Variable variable = model.variables.get(col);
            inputs.add(RecipeMathematics.condensedInputs(variable.pattern, variable.variantInputs));
            // 不同替代槽组合可能折叠到相同的投入变体，总次数只分配一次。
            Map<Map<IAEItemStack, Long>, BigInteger> variants = selected.get(variable.pattern);
            BigInteger count = variants == null ? null : variants.remove(variable.variantInputs);
            counts[col] = count == null ? BigInteger.ZERO : count;
            if (canStart(index, inputs.get(col), stock)) ready.set(col);
        }
        if (ready.isEmpty()) return Collections.emptyList();
        Map<Integer, Map<Integer, BigInteger>> changes = model.executionChanges();
        Map<IAEItemStack, BigInteger> base = new HashMap<>();
        for (IAEItemStack key : model.keys) base.put(key, stock.getOrDefault(key, BigInteger.ZERO));
        // 只有一个首批选择时，任一非空调度都必须支付它的净损耗。正产出仍按总次数计入。
        if (ready.cardinality() == 1) {
            int first = ready.nextSetBit(0);
            if (counts[first].signum() == 0) {
                return Collections.singletonList(new IntegerModel.CoverRow(Collections.singletonMap(first, BigInteger.ONE),
                        BigInteger.ONE));
            }
            for (Map.Entry<Integer, BigInteger> change : changes.get(first).entrySet()) {
                if (change.getValue().signum() < 0) {
                    base.merge(model.keys.get(change.getKey()), change.getValue(), BigInteger::add);
                }
            }
        }
        Map<IAEItemStack, BigInteger> available = new HashMap<>(base);
        BitSet wave = (BitSet) ready.clone();
        BitSet suppliers = new BitSet(size);
        List<IntegerModel.CoverRow> contested = new ArrayList<>();
        while (!wave.isEmpty()) {
            budget.enterNode();
            // 同一轮的不同活动各自可启动，不代表能同时支付它们的首批净耗。
            // 只将竞争门槛作为修复候选；若产物可达性本身不足，仍优先用下方的必要条件。
            Map<Integer, BigInteger> draws = new TreeMap<>();
            for (int col = wave.nextSetBit(0); col >= 0; col = wave.nextSetBit(col + 1)) {
                if (counts[col].signum() == 0) continue;
                for (Map.Entry<Integer, BigInteger> change : changes.get(col).entrySet()) {
                    if (change.getValue().signum() < 0) draws.merge(change.getKey(), change.getValue().negate(), BigInteger::add);
                }
            }
            suppliers.or(wave);
            for (Map.Entry<Integer, BigInteger> draw : draws.entrySet()) {
                int row = draw.getKey();
                IAEItemStack key = model.keys.get(row);
                BigInteger threshold = draw.getValue().subtract(stock.getOrDefault(key, BigInteger.ZERO));
                if (threshold.signum() <= 0 || index.canEmit(key)) continue;
                Map<Integer, BigInteger> gains = new TreeMap<>();
                BigInteger supplied = BigInteger.ZERO;
                for (int col = suppliers.nextSetBit(0); col >= 0; col = suppliers.nextSetBit(col + 1)) {
                    BigInteger gain = changes.get(col).get(row);
                    if (gain == null || gain.signum() <= 0) continue;
                    gains.put(col, gain);
                    supplied = supplied.add(gain.multiply(counts[col]));
                }
                if (!gains.isEmpty() && supplied.compareTo(threshold) < 0) {
                    contested.add(new IntegerModel.CoverRow(gains, threshold));
                }
            }
            for (int col = wave.nextSetBit(0); col >= 0; col = wave.nextSetBit(col + 1)) {
                budget.check();
                if (counts[col].signum() == 0) continue;
                for (Map.Entry<Integer, BigInteger> change : changes.get(col).entrySet()) {
                    if (change.getValue().signum() <= 0) continue;
                    available.merge(model.keys.get(change.getKey()), change.getValue().multiply(counts[col]),
                            BigInteger::add);
                }
            }
            if (available.get(root).compareTo(demand) >= 0) {
                List<IntegerModel.CoverRow> probes =
                        prefixSupplyChoices(index, model, inputs, changes, stock, counts, root, demand, budget);
                if (!probes.isEmpty()) return probes;
                return contested;
            }
            wave.clear();
            for (int col = 0; col < size; col++) {
                if ((col & 63) == 0) budget.check();
                if (!ready.get(col) && canStart(index, inputs.get(col), available)) {
                    ready.set(col);
                    wave.set(col);
                }
            }
        }

        return startupCovers(index, model, ready, inputs, changes, base, available, root, demand, budget);
    }

    /** 首次执行受阻活动或交付根之前，必须由可启动活动补足至少一个门槛。
     * 各键单独分支，避免用其他键的盈余抵扣当前键的首批需求。 */
    private static List<IntegerModel.CoverRow> startupCovers(NetworkPatternIndex index, IntegerModel model,
            BitSet ready, List<Map<IAEItemStack, Long>> inputs, Map<Integer, Map<Integer, BigInteger>> changes,
            Map<IAEItemStack, BigInteger> base, Map<IAEItemStack, BigInteger> available, IAEItemStack root,
            BigInteger demand, SearchBudget budget) throws InterruptedException {
        Map<IAEItemStack, BigInteger> thresholds = new LinkedHashMap<>();
        thresholds.put(root, demand.subtract(base.get(root)));
        for (int col = 0; col < inputs.size(); col++) {
            if ((col & 63) == 0) budget.check();
            if (ready.get(col)) continue;
            for (Map.Entry<IAEItemStack, Long> input : inputs.get(col).entrySet()) {
                IAEItemStack key = input.getKey();
                BigInteger need = BigInteger.valueOf(input.getValue());
                if (!index.canEmit(key) && available.getOrDefault(key, BigInteger.ZERO).compareTo(need) < 0) {
                    thresholds.merge(key, need.subtract(base.getOrDefault(key, BigInteger.ZERO)), BigInteger::min);
                }
            }
        }
        Map<IAEItemStack, Map<Integer, BigInteger>> gains = new HashMap<>();
        for (int col = ready.nextSetBit(0); col >= 0; col = ready.nextSetBit(col + 1)) {
            budget.check();
            for (Map.Entry<Integer, BigInteger> output : changes.get(col).entrySet()) {
                IAEItemStack key = model.keys.get(output.getKey());
                if (thresholds.containsKey(key) && output.getValue().signum() > 0) {
                    gains.computeIfAbsent(key, ignored -> new TreeMap<>()).put(col, output.getValue());
                }
            }
        }
        List<IntegerModel.CoverRow> alternatives = new ArrayList<>();
        thresholds.forEach((key, amount) -> {
            if (gains.containsKey(key)) alternatives.add(new IntegerModel.CoverRow(gains.get(key), amount));
        });
        return alternatives;
    }

    // 没有可执行首批只能排除当前库存的交付，不能证明最少采购量。
    private static boolean canBegin(NetworkPatternIndex index, Closure closure, Map<IAEItemStack, BigInteger> stock,
            SearchBudget budget) throws InterruptedException {
        if (index.canEmit(closure.root)) return true;
        for (ICraftingPatternDetails p : closure.eligible) {
            budget.check();
            for (Map<IAEItemStack, Long> v : RecipeMathematics.expandVariants(p))
                if (canStart(index, RecipeMathematics.condensedInputs(p, v), stock)) return true;
        }
        return false;
    }
    // 找出已选活动无法自行启动的输入，尝试新增一个供料者。仅用于搜索候选。
    private static IntegerModel.CoverRow externalSupplyCut(NetworkPatternIndex index, IntegerModel model,
            Map<IAEItemStack, BigInteger> stock, BigInteger[] vector, SearchBudget budget)
            throws InterruptedException {
        int n = model.variables.size();
        StartupProjection projection = new StartupProjection(index, model, stock, vector, budget);
        List<Map<IAEItemStack, Long>> inputs = projection.inputs;
        Map<Integer, Map<Integer, BigInteger>> net = projection.changes;
        Set<IAEItemStack> missing = new HashSet<>();
        for (int c = 0; c < n; c++)
            if (vector[c].signum() > 0 && !projection.ready.get(c))
                for (Map.Entry<IAEItemStack, Long> e : inputs.get(c).entrySet()) {
                    if (!index.canEmit(e.getKey()) && !projection.gains.contains(e.getKey())
                            && stock.getOrDefault(e.getKey(), BigInteger.ZERO)
                                            .compareTo(BigInteger.valueOf(e.getValue()))
                                    < 0)
                        missing.add(e.getKey());
                }
        if (missing.isEmpty()) return null;
        Map<Integer, BigInteger> escape = new TreeMap<>();
        for (int c = 0; c < n; c++)
            if (vector[c].signum() == 0) {
                boolean blocked = false;
                for (IAEItemStack key : inputs.get(c).keySet())
                    if (missing.contains(key)
                            && stock.getOrDefault(key, BigInteger.ZERO)
                                            .compareTo(BigInteger.valueOf(inputs.get(c).get(key)))
                                    < 0)
                        blocked = true;
                if (!blocked)
                    for (Map.Entry<Integer, BigInteger> e : net.get(c).entrySet())
                        if (e.getValue().signum() > 0 && missing.contains(model.keys.get(e.getKey())))
                            escape.put(c, BigInteger.ONE);
            }
        return escape.isEmpty() ? null : new IntegerModel.CoverRow(escape, BigInteger.ONE);
    }

    // 按实际执行顺序归纳，可达闭包包含所有能启动的列。只在首用检查中忽略消耗；
    // 精确松弛保留原库存与全部资源净平衡，不加排名、供种层次或生产割。
    private static boolean excludesDelivery(NetworkPatternIndex index, Closure closure, IntegerModel m,
            Map<IAEItemStack, BigInteger> stock, SearchBudget parent) throws InterruptedException {
        int n = m.variables.size();
        if (n < 64 || m.seedActivations.isEmpty()) return false;
        Set<ICraftingPatternDetails> included = Collections.newSetFromMap(new IdentityHashMap<>());
        StartupProjection projection = new StartupProjection(index, m, stock, null, parent);
        Set<IAEItemStack> keys = new HashSet<>(m.keys);
        for (int c = 0; c < n; c++) {
            parent.check();
            ICraftingPatternDetails pattern = m.variables.get(c).pattern;
            included.add(pattern);
            if (pattern.isCraftable() && pattern.canSubstitute()) return false;
            for (IAEItemStack key : projection.inputs.get(c).keySet())
                if (!index.canEmit(key) && !keys.contains(key)) return false;
        }
        if (!included.containsAll(closure.eligible) || !keys.contains(closure.root)) return false;
        Map<Integer, Map<Integer, BigInteger>> net = projection.changes;
        BitSet ready = projection.ready;
        if (!projection.gains.contains(closure.root)) return true;
        int cols = ready.cardinality();
        if (cols > n / 2 + 1) return false;
        SearchBudget b = parent.probe(m.columns.size());
        if (b == null) return false;
        try {
            List<Rational[]> rows = new ArrayList<>();
            List<Rational> rhs = new ArrayList<>();
            boolean[] infinite = m.infiniteSupply();
            for (int r = 0; r < m.keys.size(); r++) {
                if (infinite[r]) continue;
                b.check();
                Rational[] a = new Rational[cols];
                boolean nonzero = false;
                int k = 0;
                for (int c = ready.nextSetBit(0); c >= 0; c = ready.nextSetBit(c + 1)) {
                    BigInteger v = net.get(c).getOrDefault(r, BigInteger.ZERO);
                    if (v.signum() != 0) nonzero = true;
                    a[k++] = Rational.of(v);
                }
                BigInteger need = m.rhs(r).subtract(m.stockLimit(r));
                if (!nonzero && need.signum() <= 0) continue;
                rows.add(a);
                rhs.add(Rational.of(need));
            }
            Rational[] price = new Rational[cols];
            Arrays.fill(price, Rational.ZERO);
            ExactRelaxation.Result result = ExactRelaxation.minimize(rows.toArray(new Rational[0][]),
                    rhs.toArray(new Rational[0]), price, cols, null, b);
            return result.status == ExactRelaxation.Status.INFEASIBLE;
        } catch (SearchBudget.BudgetException ex) {
            return false;
        } finally {
            parent.charge(b);
        }
    }

    // 已独立排除当前库存完整交付后，尝试在可启动样板上估计缺料。
    // 必须映射回原模型重新计价，并重放非空前缀。
    private static IntegerPlan compactShortage(NetworkPatternIndex index, Closure closure, IntegerModel all,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> required, BigInteger target,
            SearchBudget budget, long started) throws InterruptedException {
        int n = all.variables.size();
        StartupProjection projection = new StartupProjection(index, all, stock, null, budget);
        Map<Integer, Map<Integer, BigInteger>> net = projection.changes;
        Set<ICraftingPatternDetails> chosen = projection.patterns(all);
        if (!projection.gains.contains(closure.root) || chosen.isEmpty() || chosen.size() > Math.min(72, n - 1))
            return null;
        Map<ICraftingPatternDetails, Map<Map<IAEItemStack, Long>, Integer>> ids = new IdentityHashMap<>();
        for (int j = 0; j < n; j++) {
            IntegerModel.Variable v = all.variables.get(j);
            if (!chosen.contains(v.pattern)) continue;
            ids.computeIfAbsent(v.pattern, p -> new HashMap<>()).put(v.variantInputs, j);
        }
        List<IAEItemStack> keys = projection.retainedKeys(all, all.keys, required.keySet(), chosen, budget);
        IntegerModel m = IntegerModelBuilder.build(
                index, keys, stock, required, Collections.emptySet(), chosen, closure.weights);
        List<Integer> deliveries = new ArrayList<>();
        for (int i = 0; i < m.keys.size(); i++) {
            IAEItemStack key = m.keys.get(i);
            if (required.containsKey(key) || closure.boundaryInputs.contains(key)) deliveries.add(i);
        }
        SearchBudget trial = budget.probe(3L * m.columns.size());
        if (trial == null) return null;
        IntegerSolver.Result solution;
        try {
            IntegerModel base = m;
            List<IntegerModel.CoverRow> fixes = new ArrayList<>();
            for (;;) {
                solution = IntegerSolver.solveProduction(
                        m, Collections.singletonList(m.keys.indexOf(closure.root)), deliveries, trial, true);
                if (solution.executions == null || fixes.size() >= 3) break;
                Map<IAEItemStack, BigInteger> inventory = new HashMap<>(stock);
                int[] deficits = m.deficitCol();
                for (int row = 0; row < deficits.length; row++)
                    inventory.merge(m.keys.get(row), solution.vector[deficits[row]], BigInteger::add);
                IntegerModel.CoverRow start = externalSupplyCut(index, m, inventory, solution.executions, trial);
                if (start == null) break;
                fixes.add(start);
                m = base.requiringStartup(fixes);
            }
        } catch (SearchBudget.BudgetException ex) {
            return null;
        } finally {
            budget.charge(trial);
        }
        if (solution.executions == null) return null;
        BigInteger[] counts = new BigInteger[n];
        Arrays.fill(counts, BigInteger.ZERO);
        for (int j = 0; j < m.variables.size(); j++) {
            IntegerModel.Variable v = m.variables.get(j);
            Integer id = ids.get(v.pattern).get(v.variantInputs);
            if (id == null) return null;
            counts[id] = counts[id].add(solution.executions[j]);
        }
        BigInteger[] vector = all.previewDemand(counts);
        for (int i = 0; i < all.keys.size(); i++) {
            IAEItemStack key = all.keys.get(i);
            if (!required.containsKey(key) && !closure.boundaryInputs.contains(key)) continue;
            BigInteger supply = all.stockLimit(i);
            boolean produces = false;
            for (int c = 0; c < n; c++) {
                produces |= all.columns.get(c).getOrDefault(i, BigInteger.ZERO).signum() > 0;
                supply = supply.add(counts[c].multiply(net.get(c).getOrDefault(i, BigInteger.ZERO)));
            }
            if (produces && supply.compareTo(all.rhs(i)) < 0) return null;
        }
        List<IntegerPlan.Execution> jobs = new ArrayList<>();
        Map<IAEItemStack, BigInteger> missing = new LinkedHashMap<>(), usedStock = new LinkedHashMap<>();
        collectChoice(all, counts, vector, jobs, missing);
        if (missing.isEmpty() || jobs.isEmpty()) return null;
        collectStockUse(all, vector, stock, Collections.emptyMap(), usedStock);
        IntegerPlan p =
                finishShortage(index, closure, stock, target, jobs, missing, usedStock, true, budget, started);
        return p.partialWitness != null && !p.partialWitness.steps.isEmpty()
                        && IntegerScheduler.verifyPartial(index, jobs, stock,
                                   Collections.singletonMap(closure.root, target), p.partialWitness, budget)
                                == null
                ? p
                : null;
    }

    // 尝试从环外多供一件目标，避免最后一份种子被用于制造其他启动材料。
    private static IntegerModel.CoverRow extraRootSupply(NetworkPatternIndex index, IntegerModel model,
            Map<IAEItemStack, BigInteger> stock, BigInteger[] vector, IAEItemStack root, SearchBudget budget)
            throws InterruptedException {
        int row = model.keys.indexOf(root);
        boolean growth = false;
        for (IntegerModel.SeedActivation seed : model.seedActivations)
            if (seed.resourceRow == row && vector[seed.executionColumn].signum() > 0) growth = true;
        if (!growth) return null;
        Map<Integer, Map<Integer, BigInteger>> net = model.executionChanges();
        Set<IAEItemStack> gain = new HashSet<>();
        Map<Integer, BigInteger> gains = new TreeMap<>();
        boolean changed;
        do {
            changed = false;
            for (int c = 0; c < model.variables.size(); c++) {
                if ((c & 31) == 0) budget.check();
                IntegerModel.Variable v = model.variables.get(c);
                boolean ready = true;
                for (Map.Entry<IAEItemStack, Long> e :
                        RecipeMathematics.condensedInputs(v.pattern, v.variantInputs).entrySet()) {
                    if (e.getKey().equals(root)
                            || !index.canEmit(e.getKey()) && !gain.contains(e.getKey())
                                    && stock.getOrDefault(e.getKey(), BigInteger.ZERO)
                                                    .compareTo(BigInteger.valueOf(e.getValue()))
                                            < 0) {
                        ready = false;
                        break;
                    }
                }
                if (ready)
                    for (Map.Entry<Integer, BigInteger> e : net.get(c).entrySet()) {
                        if (e.getValue().signum() <= 0) continue;
                        if (e.getKey() == row)
                            gains.put(c, e.getValue());
                        else
                            changed |= gain.add(model.keys.get(e.getKey()));
                    }
            }
        } while (changed);
        if (gains.isEmpty()) return null;
        BigInteger need = BigInteger.ONE;
        for (Map.Entry<Integer, BigInteger> e : gains.entrySet())
            need = need.add(vector[e.getKey()].multiply(e.getValue()));
        return new IntegerModel.CoverRow(gains, need);
    }

    private static boolean canStart(NetworkPatternIndex index, Map<IAEItemStack, Long> inputs,
            Map<IAEItemStack, BigInteger> available) {
        return canStart(index, inputs, available, Collections.emptySet());
    }

    private static boolean canStart(NetworkPatternIndex index, Map<IAEItemStack, Long> inputs,
            Map<IAEItemStack, BigInteger> available, Set<IAEItemStack> gains) {
        for (Map.Entry<IAEItemStack, Long> input : inputs.entrySet()) {
            if (gains.contains(input.getKey())) continue;
            if (!index.canEmit(input.getKey()) && available.getOrDefault(input.getKey(), BigInteger.ZERO)
                    .compareTo(BigInteger.valueOf(input.getValue())) < 0) return false;
        }
        return true;
    }

    private static void solveRawUnit(NetworkPatternIndex index, Map<IAEItemStack, BigInteger> demands,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> derivedStock,
            Map<IAEItemStack, BigInteger> missing, Map<IAEItemStack, BigInteger> used) {
        for (IAEItemStack key : StableOrder.sortedKeys(demands.keySet())) {
            BigInteger demand = demands.get(key);
            if (demand.signum() <= 0 || index.canEmit(key)) {
                continue;
            }
            BigInteger available = stock.getOrDefault(key, BigInteger.ZERO);
            BigInteger fromStock = available.min(demand);
            BigInteger fromDerived = consumeDerived(key, fromStock, stock, derivedStock);
            BigInteger fromNetwork = fromStock.subtract(fromDerived);
            if (fromNetwork.signum() > 0) {
                used.merge(key, fromNetwork, BigInteger::add);
            }
            BigInteger deficit = demand.subtract(available).max(BigInteger.ZERO);
            if (deficit.signum() > 0) {
                missing.merge(key, deficit, BigInteger::add);
            }
        }
    }

    private static void collectStockUse(IntegerModel model, BigInteger[] vector,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> derivedStock,
            Map<IAEItemStack, BigInteger> used) {
        int[] sources = model.sourceCol();
        for (int row = 0; row < sources.length; row++) {
            if (sources[row] < 0) {
                continue;
            }
            BigInteger consumed = vector[sources[row]];
            if (consumed.signum() == 0) {
                continue;
            }
            IAEItemStack key = model.keys.get(row);
            BigInteger fromDerived = consumeDerived(key, consumed, stock, derivedStock);
            BigInteger fromNetwork = consumed.subtract(fromDerived);
            if (fromNetwork.signum() > 0) {
                used.merge(key, fromNetwork, BigInteger::add);
            }
        }
    }

    private static void collectDerivedSupply(IntegerModel model, BigInteger[] executions,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> derivedStock) {
        for (int col = 0; col < executions.length; col++) {
            BigInteger count = executions[col];
            if (count.signum() <= 0) {
                continue;
            }
            ICraftingPatternDetails pattern = model.variables.get(col).pattern;
            IAEItemStack primary = pattern.getPrimaryOutput();
            IAEItemStack primaryKey = primary == null ? null : RecursiveCraftingHelper.canon(primary);
            for (IAEItemStack output : pattern.getCondensedOutputs()) {
                if (output == null) {
                    continue;
                }
                IAEItemStack key = RecursiveCraftingHelper.canon(output);
                if (!key.equals(primaryKey) && !isConsumed(model, key)) {
                    BigInteger amount = BigInteger.valueOf(output.getStackSize()).multiply(count);
                    stock.merge(key, amount, BigInteger::add);
                    derivedStock.merge(key, amount, BigInteger::add);
                }
            }
            for (Map.Entry<IAEItemStack, Long> returned : RecipeMathematics.returnsPerCraft(pattern).entrySet()) {
                IAEItemStack key = returned.getKey();
                if (!key.equals(primaryKey) && !isConsumed(model, key)) {
                    BigInteger amount = BigInteger.valueOf(returned.getValue()).multiply(count);
                    stock.merge(key, amount, BigInteger::add);
                    derivedStock.merge(key, amount, BigInteger::add);
                }
            }
        }
    }

    private static boolean isConsumed(IntegerModel model, IAEItemStack key) {
        int row = model.keys.indexOf(key);
        if (row < 0) {
            return false;
        }
        for (int col = 0; col < model.variables.size(); col++) {
            BigInteger coefficient = model.columns.get(col).get(row);
            if (coefficient != null && coefficient.signum() < 0) {
                return true;
            }
        }
        return false;
    }

    private static BigInteger consumeDerived(IAEItemStack key, BigInteger consumed,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> derivedStock) {
        BigInteger amount = derivedStock.getOrDefault(key, BigInteger.ZERO).min(consumed);
        if (amount.signum() > 0) {
            derivedStock.merge(key, amount.negate(), BigInteger::add);
            stock.merge(key, amount.negate(), BigInteger::add);
        }
        return amount;
    }

    private static Map<IAEItemStack, BigInteger> collectExternal(IntegerModel model, BigInteger[] executions) {
        Map<IAEItemStack, BigInteger> external = new LinkedHashMap<>();
        for (int col = 0; col < executions.length; col++) {
            BigInteger count = executions[col];
            if (count.signum() == 0) {
                continue;
            }
            IntegerModel.Variable variable = model.variables.get(col);
            for (Map.Entry<IAEItemStack, BigInteger> input : variable.externalInputs.entrySet()) {
                external.merge(input.getKey(), input.getValue().multiply(count), BigInteger::add);
            }
            for (Map.Entry<IAEItemStack, BigInteger> seed : variable.activationInputs.entrySet()) {
                external.merge(seed.getKey(), seed.getValue(), BigInteger::add);
            }
        }
        return external;
    }

    /**
     * 候选外部边界转发：键必须归属到另一个单元；归属当前单元时明确失败，避免静默丢失需求。
     * 返回 null 表示全部转发成功。
     */
    static String forwardCandidateBoundary(Map<IAEItemStack, BigInteger> external, IAEItemStack currentUnit,
            java.util.function.Function<IAEItemStack, IAEItemStack> unitOf,
            Map<IAEItemStack, Map<IAEItemStack, BigInteger>> demands) {
        List<Map.Entry<IAEItemStack, BigInteger>> ordered = StableOrder.sortedEntries(external);
        for (Map.Entry<IAEItemStack, BigInteger> entry : ordered) {
            if (entry.getValue().signum() <= 0) {
                continue;
            }
            IAEItemStack upstream = unitOf.apply(entry.getKey());
            if (upstream == null) {
                return "外部输入没有归属单元: " + StableOrder.keyOf(entry.getKey());
            }
            if (upstream.equals(currentUnit)) {
                return "候选外部输入归属当前单元，无法转发: " + StableOrder.keyOf(entry.getKey());
            }
        }
        for (Map.Entry<IAEItemStack, BigInteger> entry : ordered) {
            if (entry.getValue().signum() <= 0) {
                continue;
            }
            IAEItemStack upstream = unitOf.apply(entry.getKey());
            demands.computeIfAbsent(upstream, ignored -> new HashMap<>())
                    .merge(entry.getKey(), entry.getValue(), BigInteger::add);
        }
        return null;
    }

    /**
     * 候选优先门控：行图存在真实反馈环（含种子自环）且同一行有多个不同样板生产者或活动列多于资源行
     * 时才先走结构候选。无环 DAG（含多样板替代、多产出）与无替代的单活动纯种子保持原 CycleKernel/
     * 整数精确路径。检测只用模型列做一次 Kahn，O(非零项)，不调用昂贵的 Leontief 分析，不读物品名/
     * 快照，也不使用 topK 或数值阈值。
     */
    private static UnitShape analyzeUnit(IntegerModel model) {
        boolean seedLoop = !model.seedActivations.isEmpty();
        int rows = model.keys.size();
        List<Set<Integer>> outgoing = new ArrayList<>(rows);
        int[] indegree = new int[rows];
        boolean[] selfLoop = new boolean[rows];
        for (int row = 0; row < rows; row++) {
            outgoing.add(new java.util.HashSet<>());
        }
        Map<Integer, Set<ICraftingPatternDetails>> producers = new HashMap<>();
        boolean alternative = false;
        for (int column = 0; column < model.variables.size(); column++) {
            ICraftingPatternDetails pattern = model.variables.get(column).pattern;
            List<Integer> positives = new ArrayList<>();
            List<Integer> negatives = new ArrayList<>();
            for (Map.Entry<Integer, BigInteger> entry : model.columns.get(column).entrySet()) {
                if (entry.getValue().signum() > 0) {
                    positives.add(entry.getKey());
                    Set<ICraftingPatternDetails> owners = producers.computeIfAbsent(entry.getKey(),
                            ignored -> Collections.newSetFromMap(new IdentityHashMap<>()));
                    if (owners.add(pattern)) {
                        alternative |= owners.size() > 1;
                    }
                } else if (entry.getValue().signum() < 0) {
                    negatives.add(entry.getKey());
                }
            }
            for (int positive : positives) {
                for (int negative : negatives) {
                    if (positive == negative) {
                        selfLoop[positive] = true;
                    } else if (outgoing.get(positive).add(negative)) {
                        indegree[negative]++;
                    }
                }
            }
        }
        boolean cycle = seedLoop;
        for (int row = 0; row < rows && !cycle; row++) {
            cycle = selfLoop[row];
        }
        if (!cycle) {
            java.util.ArrayDeque<Integer> ready = new java.util.ArrayDeque<>();
            int touched = 0;
            for (int row = 0; row < rows; row++) {
                if (!outgoing.get(row).isEmpty() || indegree[row] > 0) {
                    touched++;
                    if (indegree[row] == 0) {
                        ready.add(row);
                    }
                }
            }
            int processed = 0;
            while (!ready.isEmpty()) {
                int row = ready.poll();
                processed++;
                for (int target : outgoing.get(row)) {
                    if (--indegree[target] == 0) {
                        ready.add(target);
                    }
                }
            }
            cycle = processed != touched;
        }
        if (!cycle) {
            return new UnitShape(false, false);
        }
        // 单活动纯种子/单环若没有替代也不比闭式精确更便宜，仍走原精确路径；有替代或活动列更多才候选优先。
        return new UnitShape(alternative || model.variables.size() > model.keys.size(), true);
    }

    private static final class UnitShape {
        final boolean candidateFirst;
        final boolean cyclic;

        UnitShape(boolean candidateFirst, boolean cyclic) {
            this.candidateFirst = candidateFirst;
            this.cyclic = cyclic;
        }
    }

    private static UnitChoice solveUnit(NetworkPatternIndex index, IAEItemStack unit, IntegerModel model,
            List<Integer> demandRows, Map<IAEItemStack, BigInteger> unitDemand, Map<IAEItemStack, BigInteger> stock,
            SearchBudget budget) throws InterruptedException {
        UnitShape shape = model.variables.size() > 1 ? analyzeUnit(model) : new UnitShape(false, false);
        UnitDemandPathGenerator.Result candidate = null;
        if (shape.candidateFirst && (model.variables.size() > 4 || !budget.canEnterNode())) {
            candidate = UnitDemandPathGenerator.generate(model, index, budget);
            // 可恢复的缺料向量不是“无解”证明；有预算时让整数求解比较其余路线。
            if (candidate.ready() && (candidate.recovery.deficitFree || !budget.canRefine(model))) {
                return candidateChoice(model, candidate);
            }
        }
        String failure;
        try {
            CycleKernel kernel = shape.cyclic && model.variables.size() <= 4
                    ? CycleKernel.buildForUnit(index, unit, stock, unitDemand, 4) : null;
            if (kernel != null && kernel.status == CycleKernel.Status.READY && sameUnitModel(kernel.model(), model)) {
                CycleKernel.Resolution resolution = kernel.resolve(budget);
                if (resolution.status == CycleKernel.Resolution.Status.READY) {
                    return new UnitChoice(resolution.result.executions, resolution.result.vector, null, false);
                }
                failure = resolution.reason;
            } else {
                IntegerSolver.Result result = IntegerSolver.solveProduction(model, demandRows, budget);
                if (result.status == IntegerSolver.Status.OPTIMAL || result.status == IntegerSolver.Status.FEASIBLE) {
                    return new UnitChoice(result.executions, result.vector, null,
                            result.status == IntegerSolver.Status.FEASIBLE);
                }
                failure = result.status + "/" + result.reason;
            }
        } catch (SearchBudget.BudgetException e) {
            budget.check();
            failure = e.getMessage();
        }
        if (candidate == null) {
            candidate = UnitDemandPathGenerator.generate(model, index, budget);
        }
        if (!candidate.ready()) {
            throw new IllegalStateException("IM 单元未达到整数最优: " + StableOrder.keyOf(unit) + " " + failure
                    + "；候选不可用: " + candidate.reason);
        }
        return candidateChoice(model, candidate);
    }

    private static UnitChoice candidateChoice(IntegerModel model, UnitDemandPathGenerator.Result candidateResult) {
        BigInteger[] executions = new BigInteger[model.variables.size()];
        java.util.Arrays.fill(executions, BigInteger.ZERO);
        for (int index = 0; index < candidateResult.assignment.columns().size(); index++) {
            executions[candidateResult.assignment.columns().get(index)] = candidateResult.assignment.counts()
                    .get(index);
        }
        Map<IAEItemStack, BigInteger> external = new LinkedHashMap<>(candidateResult.externalBoundary);
        for (Map.Entry<IAEItemStack, BigInteger> entry : candidateResult.activationBoundary.entrySet()) {
            external.merge(entry.getKey(), entry.getValue(), BigInteger::add);
        }
        return new UnitChoice(executions, candidateResult.recovery.vector, external, true);
    }

    private static final class UnitChoice {
        final BigInteger[] executions;
        final BigInteger[] vector;
        final Map<IAEItemStack, BigInteger> external;
        final boolean approximate;

        UnitChoice(BigInteger[] executions, BigInteger[] vector, Map<IAEItemStack, BigInteger> external,
                boolean approximate) {
            this.approximate = approximate;
            this.executions = executions;
            this.vector = vector;
            this.external = external;
        }
    }

    private static void collectSimulationUse(NetworkPatternIndex index, List<IntegerPlan.Execution> executions,
            Map<IAEItemStack, BigInteger> stock, IAEItemStack root, Map<IAEItemStack, BigInteger> used,
            Map<IAEItemStack, BigInteger> emissions) {
        Map<IAEItemStack, BigInteger> required = new LinkedHashMap<>();
        BigInteger rootInput = BigInteger.ZERO;
        for (IntegerPlan.Execution execution : executions) {
            for (Map.Entry<IAEItemStack, Long> input : RecipeMathematics
                    .condensedInputs(execution.pattern, execution.variantInputs).entrySet()) {
                if (index.canEmit(input.getKey())) {
                    required.merge(input.getKey(), BigInteger.valueOf(input.getValue()).multiply(execution.count),
                            BigInteger::add);
                } else if (root.equals(input.getKey())) {
                    BigInteger gross = BigInteger.valueOf(input.getValue());
                    BigInteger returned = BigInteger.valueOf(RecipeMathematics.returnsPerCraft(execution.pattern)
                            .getOrDefault(root, 0L));
                    for (IAEItemStack output : execution.pattern.getCondensedOutputs()) {
                        if (root.equals(output)) {
                            returned = returned.add(BigInteger.valueOf(output.getStackSize()));
                        }
                    }
                    BigInteger rate = gross.subtract(returned).max(BigInteger.ZERO);
                    rootInput = rootInput.add(gross).add(rate.multiply(execution.count.subtract(BigInteger.ONE)));
                }
            }
        }
        // 根库存补回量不是实际提取；自增只取首轮种子。
        if (rootInput.signum() == 0) {
            used.remove(root);
        } else {
            used.put(root, rootInput.min(stock.getOrDefault(root, BigInteger.ZERO)));
        }
        for (Map.Entry<IAEItemStack, BigInteger> entry : required.entrySet()) {
            BigInteger fromStock = stock.getOrDefault(entry.getKey(), BigInteger.ZERO).min(entry.getValue());
            if (fromStock.signum() > 0) {
                used.merge(entry.getKey(), fromStock, BigInteger::add);
            }
            BigInteger emitted = entry.getValue().subtract(fromStock);
            if (emitted.signum() > 0) {
                emissions.merge(entry.getKey(), emitted, BigInteger::add);
            }
        }
    }

    /**
     * 小核只在其模型与规划器单元模型完全等价时采用：行键、b、成本、界、无限供给、主活动与变体一致。
     * 任何差异都回退到原 IntegerSolver 路径，避免改变物料流/派生库存语义。
     */
    private static boolean sameUnitModel(IntegerModel candidate, IntegerModel reference) {
        if (candidate == reference) {
            return true;
        }
        if (candidate == null || reference == null || candidate.structuralColumns != reference.structuralColumns
                || candidate.columns.size() != reference.columns.size()
                || candidate.variables.size() != reference.variables.size()) {
            return false;
        }
        if (!candidate.keys.equals(reference.keys)) {
            return false;
        }
        if (!java.util.Arrays.equals(candidate.b(), reference.b())
                || !java.util.Arrays.equals(candidate.cost(), reference.cost())
                || !java.util.Arrays.equals(candidate.lower(), reference.lower())
                || !java.util.Arrays.equals(candidate.upper(), reference.upper())
                || !java.util.Arrays.equals(candidate.infiniteSupply(), reference.infiniteSupply())) {
            return false;
        }
        for (int column = 0; column < candidate.variables.size(); column++) {
            IntegerModel.Variable left = candidate.variables.get(column);
            IntegerModel.Variable right = reference.variables.get(column);
            if (left.pattern != right.pattern || !left.variantInputs.equals(right.variantInputs)) {
                return false;
            }
        }
        return true;
    }

    static Closure closure(NetworkPatternIndex index, IAEItemStack rootKey,
            RecipeUnitPartition partition, SearchBudget budget) throws InterruptedException {
        IAEItemStack rootUnit = partition.find(rootKey);
        Set<ICraftingPatternDetails> eligible = index.primaryDemandClosure(Collections.singleton(rootKey));
        Set<IAEItemStack> boundaryInputs = new HashSet<>();
        Map<IAEItemStack, List<IAEItemStack>> unitKeys = new LinkedHashMap<>();
        Map<IAEItemStack, Set<IAEItemStack>> upstream = new LinkedHashMap<>();
        Map<IAEItemStack, Integer> remainingDownstream = new HashMap<>();
        Map<IAEItemStack, List<ICraftingPatternDetails>> unitPatterns = new HashMap<>();
        ArrayDeque<IAEItemStack> queue = new ArrayDeque<>();
        queue.add(rootUnit);
        Set<IAEItemStack> seen = new java.util.HashSet<>();
        seen.add(rootUnit);
        while (!queue.isEmpty()) {
            budget.check();
            IAEItemStack unit = queue.poll();
            List<IAEItemStack> keys = partition.members(unit);
            unitKeys.put(unit, keys);
            List<ICraftingPatternDetails> patterns = patterns(index, keys, eligible);
            unitPatterns.put(unit, patterns);
            Set<IAEItemStack> unitUpstream = new LinkedHashSet<>();
            for (ICraftingPatternDetails pattern : patterns) {
                for (IAEItemStack input : index.inputsFor(pattern)) {
                    IAEItemStack upstreamUnit = partition.find(input);
                    if (upstreamUnit.equals(unit)) continue;
                    boundaryInputs.add(input);
                    if (unitUpstream.add(upstreamUnit)) {
                        remainingDownstream.merge(upstreamUnit, 1, Integer::sum);
                        if (seen.add(upstreamUnit)) {
                            queue.add(upstreamUnit);
                        }
                    }
                }
            }
            upstream.put(unit, unitUpstream);
        }
        List<IAEItemStack> order = new ArrayList<>(upstream.size());
        Set<IAEItemStack> listed = new java.util.HashSet<>();
        queue.add(rootUnit);
        while (!queue.isEmpty()) {
            budget.check();
            IAEItemStack unit = queue.poll();
            if (!listed.add(unit)) {
                continue;
            }
            order.add(unit);
            for (IAEItemStack upstreamUnit : upstream.getOrDefault(unit, Collections.emptySet())) {
                if (remainingDownstream.merge(upstreamUnit, -1, Integer::sum) == 0) {
                    queue.add(upstreamUnit);
                }
            }
        }
        if (order.size() != upstream.size()) {
            throw new IllegalStateException("IM 完整配方图存在未划分单元环");
        }
        Map<ResourceKey, BigInteger> weights = IntegerModelBuilder.shortageWeights(index, eligible,
                Collections.singleton(rootKey), budget);
        budget.check();
        return new Closure(rootKey, rootUnit, order, unitKeys, unitPatterns, eligible, weights, boundaryInputs);
    }

    private static List<ICraftingPatternDetails> patterns(NetworkPatternIndex index, List<IAEItemStack> keys,
            Set<ICraftingPatternDetails> eligible) {
        Set<ICraftingPatternDetails> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<ICraftingPatternDetails> result = new ArrayList<>();
        for (IAEItemStack key : keys) {
            for (ICraftingPatternDetails pattern : index.patternsFor(key)) {
                if (eligible.contains(pattern) && seen.add(pattern)) {
                    result.add(pattern);
                }
            }
        }
        return StableOrder.sortedPatterns(result);
    }

    static final class Closure {
        final IAEItemStack root;
        final IAEItemStack rootUnit;
        final List<IAEItemStack> order;
        final Map<IAEItemStack, List<IAEItemStack>> unitKeys;
        final Map<IAEItemStack, List<ICraftingPatternDetails>> unitPatterns;
        final Set<ICraftingPatternDetails> eligible;
        final Map<ResourceKey, BigInteger> weights;
        final Set<IAEItemStack> boundaryInputs;
        volatile GrowthSeeds growth;

        Closure(IAEItemStack root, IAEItemStack rootUnit, List<IAEItemStack> order,
                Map<IAEItemStack, List<IAEItemStack>> unitKeys,
                Map<IAEItemStack, List<ICraftingPatternDetails>> unitPatterns,
                Set<ICraftingPatternDetails> eligible, Map<ResourceKey, BigInteger> weights, Set<IAEItemStack> boundaryInputs) {
            this.root = root;
            this.rootUnit = rootUnit;
            this.order = order;
            this.unitKeys = unitKeys;
            this.unitPatterns = unitPatterns;
            this.eligible = eligible;
            this.weights = weights;
            this.boundaryInputs = Collections.unmodifiableSet(boundaryInputs);
        }
    }
}

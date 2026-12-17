package com.github.aeddddd.ae2enhanced.im;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import java.math.BigInteger;
import java.util.*;


/** 全整数拓扑规划器；连续松弛只辅助整数搜索，最终计划与最优性均须由整数模型和调度见证复核。 */
public final class IntegerCraftingPlanner {
    private IntegerCraftingPlanner() {
    }

    public static IntegerPlan solve(NetworkPatternIndex index, IAEItemStack root, BigInteger target,
            Map<IAEItemStack, BigInteger> stock, SearchBudget budget) throws InterruptedException {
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
            budget.recordClosure(started);
            Map<IAEItemStack, BigInteger> initialStock = new LinkedHashMap<>(stock);
            Map<IAEItemStack, Map<IAEItemStack, BigInteger>> demands = new HashMap<>();
            BigInteger rootStock = stock.getOrDefault(rootKey, BigInteger.ZERO);
            demands.computeIfAbsent(closure.rootUnit, ignored -> new HashMap<>())
                    .put(rootKey, target.add(rootStock));
            List<IntegerPlan.Execution> executions = new ArrayList<>();
            Map<IAEItemStack, BigInteger> missing = new LinkedHashMap<>();
            Map<IAEItemStack, BigInteger> used = new LinkedHashMap<>();
            Map<IAEItemStack, BigInteger> derivedStock = new LinkedHashMap<>();
            boolean approximate = false;
            boolean externalAlternative = false;
            BigInteger totalObjective = BigInteger.ZERO;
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
                long modelStart = System.nanoTime();
                IntegerModel model = IntegerModelBuilder.build(index, closure.unitKeys.get(unit), stock,
                        unitDemand, Collections.emptySet(), closure.eligible);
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
                totalObjective = totalObjective.add(model.shortageCost(choice.vector));
                for (int col = 0; col < choice.executions.length; col++) {
                    if (choice.executions[col].signum() > 0) {
                        IntegerModel.Variable variable = model.variables.get(col);
                        executions.add(new IntegerPlan.Execution(variable.pattern, variable.variantInputs,
                                choice.executions[col]));
                    }
                }
                int[] deficitColumns = model.deficitCol();
                for (int row = 0; row < deficitColumns.length; row++) {
                    BigInteger deficit = choice.vector[deficitColumns[row]];
                    if (deficit.signum() > 0) {
                        missing.merge(model.keys.get(row), deficit, BigInteger::add);
                    }
                }
                collectStockUse(model, choice.vector, stock, derivedStock, used);
                collectDerivedSupply(model, choice.executions, stock, derivedStock);
                Map<IAEItemStack, BigInteger> external = choice.external;
                if (external == null) {
                    external = collectExternal(model, choice.executions);
                    external.keySet().removeIf(index::canEmit);
                }
                if (!external.isEmpty()) {
                    externalAlternative |= model.hasOrdinarySeedProvider();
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
            BigInteger rootDeficit = missing.getOrDefault(rootKey, BigInteger.ZERO);
            if (externalAlternative && !missing.isEmpty()) {
                IntegerPlan repaired = tryJointProduction(index, closure, initialStock, rootKey, target, budget, started);
                if (repaired != null) {
                    return repaired;
                }
            }
            long scheduleStart = System.nanoTime();
            if (!missing.isEmpty()) {
                IntegerScheduler.Result partialSchedule = approximate
                        ? IntegerScheduler.schedulePrefix(index, executions, initialStock, rootKey, target, budget)
                        : IntegerScheduler.schedulePartial(index, executions, initialStock, rootKey, target, budget);
                budget.recordSchedule(scheduleStart);
                Map<IAEItemStack, BigInteger> simulatedUsed = new LinkedHashMap<>(used);
                Map<IAEItemStack, BigInteger> simulatedEmissions = new LinkedHashMap<>();
                collectSimulationUse(index, executions, initialStock, rootKey, simulatedUsed, simulatedEmissions);
                budget.check();
                boolean hasWitness = partialSchedule.witness != null;
                boolean hasPrefix = partialSchedule.partial != null && !partialSchedule.partial.steps.isEmpty();
                if (!hasWitness && !hasPrefix) {
                    if (!approximate && partialSchedule.partial != null) {
                        // 精确缺料保留既有 INFEASIBLE 语义；空前缀只作诊断，不冒充执行。
                        return new IntegerPlan(IntegerPlan.Status.INFEASIBLE, null, root, target, executions, missing,
                                Collections.emptyMap(), Collections.emptyMap(), null, rootDeficit, unitsSeen,
                                budget.nodes(), budget.pivots(), elapsedMs(started), false, partialSchedule.partial, null, null,
                                simulatedUsed, simulatedEmissions);
                    }
                    return new IntegerPlan(IntegerPlan.Status.UNRESOLVED,
                            partialSchedule.failure == null ? "缺料计划缺少可执行见证" : partialSchedule.diagnostic(),
                            root, target, executions, missing, Collections.emptyMap(), Collections.emptyMap(), null,
                            rootDeficit, unitsSeen, budget.nodes(), budget.pivots(), elapsedMs(started), approximate,
                            null, null, null, simulatedUsed, simulatedEmissions);
                }
                if (hasPrefix) {
                    return new IntegerPlan(IntegerPlan.Status.INFEASIBLE,
                            approximate ? "近似候选缺料，未证明全局不可行" : null, root, target, executions, missing,
                            Collections.emptyMap(), Collections.emptyMap(), null, rootDeficit, unitsSeen,
                            budget.nodes(), budget.pivots(), elapsedMs(started), approximate, partialSchedule.partial,
                            approximate ? totalObjective : null, null, simulatedUsed, simulatedEmissions);
                }
                return new IntegerPlan(IntegerPlan.Status.INFEASIBLE,
                        approximate ? "近似候选缺料，未证明全局不可行" : null, root, target, executions, missing,
                        partialSchedule.used, partialSchedule.emissions, partialSchedule.witness, rootDeficit,
                        unitsSeen, budget.nodes(), budget.pivots(), elapsedMs(started), approximate, null,
                        approximate ? totalObjective : null, null, simulatedUsed, simulatedEmissions);
            }
            IntegerScheduler.Result scheduled = approximate
                    ? IntegerScheduler.schedulePartial(index, executions, initialStock, rootKey, target, budget)
                    : IntegerScheduler.schedule(index, executions, initialStock, rootKey, target, budget);
            budget.recordSchedule(scheduleStart);
            budget.check();
            if (scheduled.witness == null) {
                Map<IAEItemStack, BigInteger> simulatedEmissions = new LinkedHashMap<>();
                collectSimulationUse(index, executions, initialStock, rootKey, used, simulatedEmissions);
                return new IntegerPlan(IntegerPlan.Status.UNRESOLVED, scheduled.diagnostic(), root, target,
                        executions, missing, Collections.emptyMap(), Collections.emptyMap(), null,
                        BigInteger.ZERO, unitsSeen, budget.nodes(), budget.pivots(), elapsedMs(started), approximate,
                        scheduled.partial, approximate ? totalObjective : null, null, used, simulatedEmissions);
            }
            return new IntegerPlan(approximate ? IntegerPlan.Status.FEASIBLE : IntegerPlan.Status.OPTIMAL,
                    approximate ? "近似单元候选；完整调度见证" : null, root, target, executions, missing,
                    scheduled.used, scheduled.emissions, scheduled.witness, BigInteger.ZERO, unitsSeen,
                    budget.nodes(), budget.pivots(), elapsedMs(started), approximate, null,
                    approximate ? totalObjective : null, null);
        } catch (SearchBudget.BudgetException | ArithmeticException | IllegalStateException e) {
            return IntegerPlan.unresolved(root, target, e.getMessage(), unitsSeen, budget.nodes(), budget.pivots(),
                    started);
        }
    }

    private static long elapsedMs(long started) {
        return (System.nanoTime() - started) / 1_000_000L;
    }

    /** 局部同成本的普通生产可能耗尽上游原料。仅在预算足够时合并原闭包，
     * 用同一库存、种子和交付约束寻找可完整重放的替代方案。 */
    private static IntegerPlan tryJointProduction(NetworkPatternIndex index, Closure closure,
            Map<IAEItemStack, BigInteger> stock, IAEItemStack root, BigInteger target,
            SearchBudget budget, long started) throws InterruptedException {
        int size = closure.unitKeys.values().stream().mapToInt(List::size).sum();
        if (closure.order.size() <= 1 || !budget.canRefine(size, size + closure.eligible.size())) {
            return null;
        }
        long begin = System.nanoTime();
        List<IAEItemStack> keys = new ArrayList<>(size);
        for (IAEItemStack unit : closure.order) {
            keys.addAll(closure.unitKeys.get(unit));
        }
        BigInteger demand = target.add(stock.getOrDefault(root, BigInteger.ZERO));
        IntegerModel joint = IntegerModelBuilder.build(index, keys, stock, Collections.singletonMap(root, demand),
                Collections.emptySet(), closure.eligible);
        if (!budget.canRefine(joint)) {
            return null;
        }
        long built = System.nanoTime();
        try {
            IntegerSolver.Result solution = IntegerSolver.solveProduction(joint,
                    Collections.singletonList(joint.keys.indexOf(root)), budget);
            budget.recordUnit(begin, built);
            if (solution.status != IntegerSolver.Status.OPTIMAL && solution.status != IntegerSolver.Status.FEASIBLE) {
                return null;
            }
            for (int deficit : joint.deficitCol()) {
                if (solution.vector[deficit].signum() != 0) return null;
            }
            List<IntegerPlan.Execution> jobs = new ArrayList<>();
            for (int col = 0; col < solution.executions.length; col++) {
                if (solution.executions[col].signum() > 0) {
                    IntegerModel.Variable variable = joint.variables.get(col);
                    jobs.add(new IntegerPlan.Execution(variable.pattern, variable.variantInputs, solution.executions[col]));
                }
            }
            long schedule = System.nanoTime();
            IntegerScheduler.Result result = IntegerScheduler.schedule(index, jobs, stock, root, target, budget);
            budget.recordSchedule(schedule);
            if (result.witness == null) return null;
            boolean approximate = solution.status != IntegerSolver.Status.OPTIMAL;
            return new IntegerPlan(approximate ? IntegerPlan.Status.FEASIBLE : IntegerPlan.Status.OPTIMAL,
                    null, root, target, jobs, Collections.emptyMap(), result.used, result.emissions, result.witness,
                    BigInteger.ZERO, closure.order.size(), budget.nodes(), budget.pivots(), elapsedMs(started),
                    approximate, null, approximate ? BigInteger.ZERO : null, null);
        } catch (SearchBudget.BudgetException exhausted) {
            budget.check();
            return null;
        }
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
                    if (!upstreamUnit.equals(unit) && unitUpstream.add(upstreamUnit)) {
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
        return new Closure(rootKey, rootUnit, order, unitKeys, unitPatterns, eligible);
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

        Closure(IAEItemStack root, IAEItemStack rootUnit, List<IAEItemStack> order,
                Map<IAEItemStack, List<IAEItemStack>> unitKeys,
                Map<IAEItemStack, List<ICraftingPatternDetails>> unitPatterns,
                Set<ICraftingPatternDetails> eligible) {
            this.root = root;
            this.rootUnit = rootUnit;
            this.order = order;
            this.unitKeys = unitKeys;
            this.unitPatterns = unitPatterns;
            this.eligible = eligible;
        }
    }
}

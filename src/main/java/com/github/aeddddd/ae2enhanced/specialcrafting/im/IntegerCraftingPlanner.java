package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecipeMathematics;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecipeUnitPartition;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;

/** 全整数拓扑规划器；连续松弛只辅助整数搜索，最终计划与最优性均须由整数模型和调度见证复核。 */
public final class IntegerCraftingPlanner {
    private IntegerCraftingPlanner() {
    }

    public static IntegerPlan solve(NetworkPatternIndex index, IAEItemStack root, BigInteger target,
            Map<IAEItemStack, BigInteger> stock, SearchBudget budget) throws InterruptedException {
        return solve(index, root, target, stock, budget, null);
    }

    public static IntegerPlan solve(NetworkPatternIndex index, IAEItemStack root, BigInteger target,
            Map<IAEItemStack, BigInteger> stock, SearchBudget budget, ImProfile profile) throws InterruptedException {
        return solve(index, root, target, stock, budget, profile, profile == null ? null : profile.arithmetic);
    }

    public static IntegerPlan solve(NetworkPatternIndex index, IAEItemStack root, BigInteger target,
            Map<IAEItemStack, BigInteger> stock, SearchBudget budget, ImProfile profile,
            ArithmeticProfile arithmetic) throws InterruptedException {
        long started = System.nanoTime();
        int unitsSeen = 0;
        // gcd 追踪的唯一开关来源：同一对象既交给 GcdTrace.enter，也决定是否计算单元键串。
        GcdTrace gcdTrace = profile == null ? null : profile.gcdTrace;
        try (ArithmeticProfile.Scope arithmeticScope = ArithmeticProfile.enter(arithmetic);
                GcdTrace.Scope gcdScope = GcdTrace.enter(gcdTrace)) {
            IAEItemStack rootKey = RecursiveCraftingHelper.canon(root);
            if (target.signum() <= 0) {
                throw new IllegalArgumentException("IM 根请求必须为正整数");
            }
            long partitionStarted = profile == null ? 0L : System.nanoTime();
            RecipeUnitPartition partition;
            try {
                partition = index.requestPartition();
            } finally {
                if (profile != null) {
                    profile.partitionNanos = System.nanoTime() - partitionStarted;
                }
            }
            long closureStarted = profile == null ? 0L : System.nanoTime();
            Closure closure;
            try {
                closure = closure(index, rootKey, partition);
            } finally {
                if (profile != null) {
                    profile.closureNanos = System.nanoTime() - closureStarted;
                }
            }
            Map<IAEItemStack, BigInteger> initialStock = new LinkedHashMap<>(stock);
            Map<IAEItemStack, Map<IAEItemStack, BigInteger>> demands = new HashMap<>();
            // 与 GcdTrace.enter 同一判据：仅当本次 solve 真的打开了 gcd 追踪时才计算键串，
            // 避免在诊断关闭的默认路径上为每个单元白付一次键规范化。
            boolean gcdTraceEnabled = gcdTrace != null;
            BigInteger rootStock = stock.getOrDefault(rootKey, BigInteger.ZERO);
            demands.computeIfAbsent(closure.rootUnit, ignored -> new HashMap<>())
                    .put(rootKey, target.add(rootStock));
            List<IntegerPlan.Execution> executions = new ArrayList<>();
            Map<IAEItemStack, BigInteger> missing = new LinkedHashMap<>();
            Map<IAEItemStack, BigInteger> used = new LinkedHashMap<>();
            Map<IAEItemStack, BigInteger> derivedStock = new LinkedHashMap<>();
            List<IntegerModel> unitModels = new ArrayList<>();
            boolean approximate = false;
            BigInteger totalObjective = BigInteger.ZERO;
            for (IAEItemStack unit : closure.order) {
                if (gcdTraceEnabled) {
                    GcdTrace.unit(StableOrder.keyOf(unit));
                }
                ImProfile.Unit unitProfile = profile == null ? null : profile.startUnit(unit);
                long unitStarted = unitProfile == null ? 0L : System.nanoTime();
                try {
                    budget.check();
                    unitsSeen++;
                    Map<IAEItemStack, BigInteger> unitDemand = demands.getOrDefault(unit, Collections.emptyMap());
                    if (unitDemand.isEmpty()) {
                        if (unitProfile != null) {
                            unitProfile.outcome = "IDLE";
                        }
                        continue;
                    }
                    List<ICraftingPatternDetails> patterns = closure.unitPatterns.getOrDefault(unit,
                            Collections.emptyList());
                    if (patterns.isEmpty()) {
                        long rawStarted = unitProfile == null ? 0L : System.nanoTime();
                        try {
                            solveRawUnit(index, unitDemand, stock, derivedStock, missing, used);
                            if (unitProfile != null) {
                                unitProfile.outcome = "RAW";
                            }
                        } finally {
                            if (unitProfile != null) {
                                unitProfile.rawNanos = System.nanoTime() - rawStarted;
                            }
                        }
                        continue;
                    }
                    List<IAEItemStack> keys = closure.unitKeys.get(unit);
                    long modelStarted = unitProfile == null ? 0L : System.nanoTime();
                    IntegerModel model;
                    try {
                        model = IntegerModelBuilder.build(index, keys, stock, unitDemand, Collections.emptySet(),
                                closure.eligible);
                    } finally {
                        if (unitProfile != null) {
                            unitProfile.modelNanos = System.nanoTime() - modelStarted;
                        }
                    }
                    unitModels.add(model);
                    List<Integer> demandRows = new ArrayList<>();
                    for (int row = 0; row < model.keys.size(); row++) {
                        if (unitDemand.getOrDefault(model.keys.get(row), BigInteger.ZERO).signum() > 0) {
                            demandRows.add(row);
                        }
                    }
                    if (unitProfile != null) {
                        unitProfile.model = model;
                        unitProfile.modelDemandRows = new ArrayList<>(demandRows);
                        unitProfile.rows = model.keys.size();
                        unitProfile.structuralVariables = model.variables.size();
                        unitProfile.variables = model.columns.size();
                        unitProfile.rawRows = model.rawRows;
                        unitProfile.demandRows = demandRows.size();
                        boolean[] infinite = model.infiniteSupply();
                        for (boolean value : infinite) {
                            if (!value) {
                                unitProfile.finiteRows++;
                            }
                        }
                        for (Map<Integer, BigInteger> column : model.columns) {
                            for (BigInteger value : column.values()) {
                                if (value.signum() != 0) {
                                    unitProfile.nonzeroCoefficients++;
                                }
                            }
                        }
                        long analysisStarted = System.nanoTime();
                        try {
                            IntegerModelAnalysis.Structure structure = IntegerModelAnalysis.analyze(model, demandRows);
                            unitProfile.relevantRows = structure.relevantRows;
                            unitProfile.relevantColumns = structure.relevantColumns;
                            unitProfile.coreRows = structure.coreRows;
                            unitProfile.relevantCoreRows = structure.relevantCoreRows;
                            unitProfile.rhsPositive = structure.rhsPositive;
                            unitProfile.rhsZero = structure.rhsZero;
                            unitProfile.rhsNegative = structure.rhsNegative;
                            unitProfile.variantColumns = structure.variantColumns;
                        } finally {
                            unitProfile.analysisNanos = System.nanoTime() - analysisStarted;
                        }
                        unitProfile.solver = new ImProfile.Solve();
                    }
                    UnitDemandPathGenerator.Result candidateResult = null;
                    UnitShape unitShape = analyzeUnit(model);
                    boolean complex = unitShape.candidateFirst;
                    // 现有 2–4 活动小核仍先精确闭合；大回路或精确分支无法启动时才让结构候选优先。
                    BigInteger[] unitExecutions = null;
                    BigInteger[] unitVector = null;
                    Map<IAEItemStack, BigInteger> unitExternal = null;
                    if (complex && (model.variables.size() > 4 || !budget.canEnterNode())) {
                        candidateResult = UnitDemandPathGenerator.generate(model, index, budget);
                        if (candidateResult.ready()) {
                            UnitChoice choice = candidateChoice(model, candidateResult);
                            unitExecutions = choice.executions;
                            unitVector = choice.vector;
                            unitExternal = choice.external;
                            approximate = true;
                            if (unitProfile != null) {
                                unitProfile.outcome = "PATH";
                                unitProfile.kernelUsed = true;
                                unitProfile.kernelKind = "PATH";
                            }
                        }
                    }
                    IntegerSolver.Result result = null;
                    String solverFailure = null;
                    if (unitExecutions == null) {
                        try {
                            CycleKernel candidate = unitShape.cyclic && model.variables.size() >= 2
                                    && model.variables.size() <= 4
                                            ? CycleKernel.buildForUnit(index, unit, stock, unitDemand, 4)
                                            : null;
                            if (candidate != null && candidate.status == CycleKernel.Status.READY
                                    && sameUnitModel(candidate.model(), model)) {
                                CycleKernel.Resolution resolution = candidate.resolve(budget,
                                        unitProfile == null ? null : unitProfile.solver);
                                if (resolution.status == CycleKernel.Resolution.Status.READY) {
                                    model = resolution.model;
                                    result = resolution.result;
                                    if (unitProfile != null) {
                                        unitProfile.kernelUsed = true;
                                        unitProfile.kernelKind = "CYCLE";
                                    }
                                }
                            }
                            if (result == null) {
                                result = IntegerSolver.solve(model, demandRows, budget,
                                        unitProfile == null ? null : unitProfile.solver);
                            }
                        } catch (SearchBudget.BudgetException e) {
                            // 节点/主元/表格预算耗尽不是墙钟超时；墙钟仍有效时允许候选旁路。
                            budget.check();
                            solverFailure = e.getMessage();
                        }
                        if (unitProfile != null && unitExecutions == null) {
                            unitProfile.outcome = result == null ? "BUDGET" : result.status.name();
                            unitProfile.reason = result == null ? solverFailure : result.reason;
                        }
                        if (result != null && result.status == IntegerSolver.Status.OPTIMAL
                                && result.executions != null && result.vector != null) {
                            unitExecutions = result.executions;
                            unitVector = result.vector;
                        } else {
                            if (candidateResult == null) {
                                candidateResult = UnitDemandPathGenerator.generate(model, index, budget);
                            }
                            if (candidateResult.ready()) {
                                UnitChoice choice = candidateChoice(model, candidateResult);
                                unitExecutions = choice.executions;
                                unitVector = choice.vector;
                                unitExternal = choice.external;
                                approximate = true;
                                if (unitProfile != null) {
                                    unitProfile.outcome = "PATH";
                                    unitProfile.kernelUsed = true;
                                    unitProfile.kernelKind = "PATH";
                                }
                            } else if (result != null && result.status == IntegerSolver.Status.FEASIBLE
                                    && result.executions != null && result.vector != null) {
                                unitExecutions = result.executions;
                                unitVector = result.vector;
                                approximate = true;
                            } else {
                                Map<IAEItemStack, BigInteger> reagentMissing = seedDeficits(unitModels);
                                if (reagentMissing.isEmpty()) {
                                    reagentMissing = returnedInputDeficits(unitModels, initialStock);
                                }
                                if (!reagentMissing.isEmpty()) {
                                    Map<IAEItemStack, BigInteger> merged = new LinkedHashMap<>(missing);
                                    reagentMissing.forEach((key, amount) ->
                                            merged.merge(key, amount, BigInteger::add));
                                    return new IntegerPlan(IntegerPlan.Status.INFEASIBLE,
                                            "缺少催化/种子", root, target, executions, merged,
                                            Collections.emptyMap(), Collections.emptyMap(), null, BigInteger.ZERO,
                                            unitsSeen, budget.nodes(), budget.pivots(),
                                            (System.nanoTime() - started) / 1_000_000L);
                                }
                                return IntegerPlan.unresolved(root, target,
                                        "IM 单元未达到整数最优: "
                                                + (result == null ? solverFailure
                                                        : result.status + "/" + result.reason)
                                                + "；候选不可用: " + candidateResult.reason,
                                        unitsSeen, budget.nodes(), budget.pivots(), started);
                            }
                        }
                    }
                    totalObjective = totalObjective.add(objective0(model, demandRows, unitVector));
                    long postsolveStarted = unitProfile == null ? 0L : System.nanoTime();
                    try {
                        for (int col = 0; col < unitExecutions.length; col++) {
                            if (unitExecutions[col].signum() > 0) {
                                IntegerModel.Variable variable = model.variables.get(col);
                                executions.add(new IntegerPlan.Execution(variable.pattern, variable.variantInputs,
                                        unitExecutions[col]));
                            }
                        }
                        int[] deficitColumns = model.deficitCol();
                        for (int row = 0; row < deficitColumns.length; row++) {
                            BigInteger deficit = unitVector[deficitColumns[row]];
                            if (deficit.signum() > 0) {
                                missing.merge(model.keys.get(row), deficit, BigInteger::add);
                            }
                        }
                        collectStockUse(model, unitVector, stock, derivedStock, used);
                        collectDerivedSupply(model, unitExecutions, stock, derivedStock);
                        if (unitExternal != null) {
                            String problem = forwardCandidateBoundary(unitExternal, unit, partition::find, demands);
                            if (problem != null) {
                                return IntegerPlan.unresolved(root, target, problem, unitsSeen, budget.nodes(),
                                        budget.pivots(), started);
                            }
                        } else {
                            Map<IAEItemStack, BigInteger> external = collectExternal(model, unitExecutions);
                            for (Map.Entry<IAEItemStack, BigInteger> entry : external.entrySet()) {
                                if (entry.getValue().signum() == 0 || index.canEmit(entry.getKey())) {
                                    continue;
                                }
                                IAEItemStack upstream = partition.find(entry.getKey());
                                demands.computeIfAbsent(upstream, ignored -> new HashMap<>())
                                        .merge(entry.getKey(), entry.getValue(), BigInteger::add);
                            }
                        }
                    } finally {
                        if (unitProfile != null) {
                            unitProfile.postsolveNanos = System.nanoTime() - postsolveStarted;
                        }
                    }
                } finally {
                    if (unitProfile != null) {
                        unitProfile.totalNanos = System.nanoTime() - unitStarted;
                    }
                }
            }
            BigInteger rootDeficit = missing.getOrDefault(rootKey, BigInteger.ZERO);
            long elapsed = (System.nanoTime() - started) / 1000000L;
            if (!missing.isEmpty()) {
                long prefixSchedulerStarted = profile == null ? 0L : System.nanoTime();
                IntegerScheduler.Result partialSchedule;
                try {
                    partialSchedule = approximate
                            ? IntegerScheduler.schedulePrefix(index, executions, initialStock, rootKey, target, budget)
                            : IntegerScheduler.schedulePartial(index, executions, initialStock, rootKey, target, budget);
                } finally {
                    if (profile != null) {
                        // 缺料分支与下方完整调度互斥，这里只累加本段耗时，不会重复计入。
                        long prefixSchedulerNanos = System.nanoTime() - prefixSchedulerStarted;
                        profile.schedulerNanos += prefixSchedulerNanos;
                        profile.prefixSchedulerNanos += prefixSchedulerNanos;
                    }
                }
                Map<IAEItemStack, BigInteger> simulatedUsed = new LinkedHashMap<>(used);
                Map<IAEItemStack, BigInteger> simulatedEmissions = new LinkedHashMap<>();
                collectEmitterUse(index, executions, initialStock, simulatedUsed, simulatedEmissions);
                boolean hasWitness = partialSchedule.witness != null;
                boolean hasPrefix = partialSchedule.partial != null && !partialSchedule.partial.steps.isEmpty();
                if (!hasWitness && !hasPrefix) {
                    if (!approximate && partialSchedule.partial != null) {
                        // 精确缺料保留既有 INFEASIBLE 语义；空前缀只作诊断，不冒充执行。
                        return new IntegerPlan(IntegerPlan.Status.INFEASIBLE, null, root, target, executions, missing,
                                Collections.emptyMap(), Collections.emptyMap(), null, rootDeficit, unitsSeen,
                                budget.nodes(), budget.pivots(), elapsed, false, partialSchedule.partial, null, null,
                                simulatedUsed, simulatedEmissions);
                    }
                    return IntegerPlan.unresolved(root, target,
                            partialSchedule.failure == null ? "缺料计划缺少可执行见证" : partialSchedule.failure,
                            unitsSeen, budget.nodes(), budget.pivots(), started);
                }
                if (hasPrefix) {
                    return new IntegerPlan(IntegerPlan.Status.INFEASIBLE,
                            approximate ? "近似候选缺料，未证明全局不可行" : null, root, target, executions, missing,
                            Collections.emptyMap(), Collections.emptyMap(), null, rootDeficit, unitsSeen,
                            budget.nodes(), budget.pivots(), elapsed, approximate, partialSchedule.partial,
                            approximate ? totalObjective : null, null, simulatedUsed, simulatedEmissions);
                }
                return new IntegerPlan(IntegerPlan.Status.INFEASIBLE,
                        approximate ? "近似候选缺料，未证明全局不可行" : null, root, target, executions, missing,
                        partialSchedule.used, partialSchedule.emissions, partialSchedule.witness, rootDeficit,
                        unitsSeen, budget.nodes(), budget.pivots(), elapsed, approximate, null,
                        approximate ? totalObjective : null, null, simulatedUsed, simulatedEmissions);
            }
            long schedulerStarted = profile == null ? 0L : System.nanoTime();
            try {
                if (approximate) {
                    IntegerScheduler.Result scheduled = IntegerScheduler.schedulePartial(index, executions,
                            initialStock, rootKey, target, budget);
                    if (scheduled.witness != null) {
                        budget.check();
                        return new IntegerPlan(IntegerPlan.Status.FEASIBLE, "近似单元候选；完整调度见证", root, target,
                                executions, missing, scheduled.used, scheduled.emissions, scheduled.witness,
                                BigInteger.ZERO, unitsSeen, budget.nodes(), budget.pivots(), elapsed, true, null,
                                totalObjective, null);
                    }
                    if (scheduled.partial != null) {
                        return new IntegerPlan(IntegerPlan.Status.UNRESOLVED, "近似单元候选；调度未闭合", root, target,
                                executions, missing, Collections.emptyMap(), Collections.emptyMap(), null,
                                BigInteger.ZERO, unitsSeen, budget.nodes(), budget.pivots(), elapsed, true,
                                scheduled.partial, totalObjective, null);
                    }
                    return IntegerPlan.unresolved(root, target, "近似单元候选无法调度: " + scheduled.failure,
                            unitsSeen, budget.nodes(), budget.pivots(), started);
                }
                IntegerScheduler.Result scheduled = IntegerScheduler.schedule(index, executions, initialStock,
                        rootKey, target, budget);
                if (scheduled.witness == null) {
                    Map<IAEItemStack, BigInteger> seedMissing = seedDeficits(unitModels);
                    if (seedMissing.isEmpty()) {
                        seedMissing = returnedInputDeficits(unitModels, initialStock);
                    }
                    if (!seedMissing.isEmpty()) {
                        Map<IAEItemStack, BigInteger> merged = new LinkedHashMap<>(missing);
                        seedMissing.forEach((key, amount) -> merged.merge(key, amount, BigInteger::add));
                        return new IntegerPlan(IntegerPlan.Status.INFEASIBLE, "缺少催化种子", root, target,
                                executions, merged, Collections.emptyMap(), Collections.emptyMap(), null,
                                rootDeficit, unitsSeen, budget.nodes(), budget.pivots(), elapsed);
                    }
                    return IntegerPlan.unresolved(root, target, scheduled.failure, unitsSeen, budget.nodes(),
                            budget.pivots(), started);
                }
                budget.check();
                return new IntegerPlan(IntegerPlan.Status.OPTIMAL, null, root, target, executions, missing,
                        scheduled.used, scheduled.emissions, scheduled.witness, BigInteger.ZERO, unitsSeen,
                        budget.nodes(), budget.pivots(), elapsed);
            } finally {
                if (profile != null) {
                    profile.schedulerNanos += System.nanoTime() - schedulerStarted;
                }
            }
        } catch (SearchBudget.BudgetException | ArithmeticException | IllegalStateException e) {
            return IntegerPlan.unresolved(root, target, e.getMessage(), unitsSeen, budget.nodes(), budget.pivots(),
                    started);
        } finally {
            if (profile != null) {
                profile.totalNanos = System.nanoTime() - started;
            }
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

    /** 种子激活所需库存不足时，把差额作为缺料；只在调度失败时用于把 UNRESOLVED 转成可解释的 INFEASIBLE. */
    private static Map<IAEItemStack, BigInteger> seedDeficits(List<IntegerModel> models) {
        Map<IAEItemStack, BigInteger> deficits = new LinkedHashMap<>();
        for (IntegerModel model : models) {
            int[] sources = model.sourceCol();
            BigInteger[] upper = model.upper();
            for (IntegerModel.SeedActivation seed : model.seedActivations) {
                int source = sources[seed.resourceRow];
                BigInteger stock = source < 0 || upper[source] == null ? BigInteger.ZERO : upper[source];
                BigInteger deficit = seed.amount.subtract(stock);
                if (deficit.signum() > 0 && seed.resourceRow < model.keys.size()) {
                    deficits.merge(model.keys.get(seed.resourceRow), deficit, BigInteger::max);
                }
            }
        }
        return deficits;
    }

    /** 返还物同时也是输入（催化剂/容器）且库存不足时，调度失败可解释为该返还物的缺料。 */
    private static Map<IAEItemStack, BigInteger> returnedInputDeficits(List<IntegerModel> models,
            Map<IAEItemStack, BigInteger> stock) {
        Map<IAEItemStack, BigInteger> deficits = new LinkedHashMap<>();
        for (IntegerModel model : models) {
            for (IntegerModel.Variable variable : model.variables) {
                Map<IAEItemStack, Long> inputs = RecipeMathematics.condensedInputs(
                        variable.pattern, variable.variantInputs);
                for (Map.Entry<IAEItemStack, Long> returned
                        : RecipeMathematics.returnsPerCraft(variable.pattern).entrySet()) {
                    if (!inputs.containsKey(returned.getKey()) || returned.getValue() == null
                            || returned.getValue() <= 0L) {
                        continue;
                    }
                    BigInteger available = stock.getOrDefault(returned.getKey(), BigInteger.ZERO)
                            .max(BigInteger.ZERO);
                    BigInteger deficit = BigInteger.valueOf(returned.getValue()).subtract(available);
                    if (deficit.signum() > 0) {
                        deficits.merge(returned.getKey(), deficit, BigInteger::max);
                    }
                }
            }
        }
        return deficits;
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
        return new UnitChoice(executions, candidateResult.recovery.vector, external);
    }

    private static final class UnitChoice {
        final BigInteger[] executions;
        final BigInteger[] vector;
        final Map<IAEItemStack, BigInteger> external;

        UnitChoice(BigInteger[] executions, BigInteger[] vector, Map<IAEItemStack, BigInteger> external) {
            this.executions = executions;
            this.vector = vector;
            this.external = external;
        }
    }

    /** 单元候选/精确结果的主目标段 0；不合成下界或最优性。 */
    private static BigInteger objective0(IntegerModel model, List<Integer> demandRows, BigInteger[] vector) {
        boolean[] demand = new boolean[model.keys.size()];
        for (int row : demandRows) {
            demand[row] = true;
        }
        return IntegerSolver.evaluateObjectives(model, demand, vector).get(0);
    }

    private static void collectEmitterUse(NetworkPatternIndex index, List<IntegerPlan.Execution> executions,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> used,
            Map<IAEItemStack, BigInteger> emissions) {
        Map<IAEItemStack, BigInteger> required = new LinkedHashMap<>();
        for (IntegerPlan.Execution execution : executions) {
            for (Map.Entry<IAEItemStack, Long> input : RecipeMathematics
                    .condensedInputs(execution.pattern, execution.variantInputs).entrySet()) {
                if (index.canEmit(input.getKey())) {
                    required.merge(input.getKey(), BigInteger.valueOf(input.getValue()).multiply(execution.count),
                            BigInteger::add);
                }
            }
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

    private static Closure closure(NetworkPatternIndex index, IAEItemStack rootKey,
            RecipeUnitPartition partition) {
        IAEItemStack rootUnit = partition.find(rootKey);
        Set<ICraftingPatternDetails> eligible = index.primaryDemandClosure(Collections.singleton(rootKey));
        Map<IAEItemStack, List<IAEItemStack>> unitKeys = new LinkedHashMap<>();
        Map<IAEItemStack, Set<IAEItemStack>> upstream = new LinkedHashMap<>();
        Map<IAEItemStack, Set<IAEItemStack>> downstream = new LinkedHashMap<>();
        Map<IAEItemStack, List<ICraftingPatternDetails>> unitPatterns = new HashMap<>();
        ArrayDeque<IAEItemStack> queue = new ArrayDeque<>();
        queue.add(rootUnit);
        Set<IAEItemStack> seen = new java.util.HashSet<>();
        seen.add(rootUnit);
        while (!queue.isEmpty()) {
            IAEItemStack unit = queue.poll();
            List<IAEItemStack> keys = partition.members(unit);
            unitKeys.put(unit, keys);
            List<ICraftingPatternDetails> patterns = patterns(index, keys, eligible);
            unitPatterns.put(unit, patterns);
            Set<IAEItemStack> unitUpstream = new LinkedHashSet<>();
            for (ICraftingPatternDetails pattern : patterns) {
                for (IAEItemStack input : NetworkPatternIndex.graphInputs(pattern)) {
                    IAEItemStack upstreamUnit = partition.find(input);
                    if (!upstreamUnit.equals(unit) && unitUpstream.add(upstreamUnit)) {
                        downstream.computeIfAbsent(upstreamUnit, ignored -> new LinkedHashSet<>()).add(unit);
                        if (seen.add(upstreamUnit)) {
                            queue.add(upstreamUnit);
                        }
                    }
                }
            }
            upstream.put(unit, unitUpstream);
        }
        Map<IAEItemStack, Integer> remainingDownstream = new HashMap<>();
        for (IAEItemStack unit : upstream.keySet()) {
            remainingDownstream.put(unit, downstream.getOrDefault(unit, Collections.emptySet()).size());
        }
        List<IAEItemStack> order = new ArrayList<>();
        Set<IAEItemStack> listed = new java.util.HashSet<>();
        queue.add(rootUnit);
        while (!queue.isEmpty()) {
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
        return new Closure(rootUnit, order, unitKeys, unitPatterns, eligible);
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

    private static final class Closure {
        final IAEItemStack rootUnit;
        final List<IAEItemStack> order;
        final Map<IAEItemStack, List<IAEItemStack>> unitKeys;
        final Map<IAEItemStack, List<ICraftingPatternDetails>> unitPatterns;
        final Set<ICraftingPatternDetails> eligible;

        Closure(IAEItemStack rootUnit, List<IAEItemStack> order, Map<IAEItemStack, List<IAEItemStack>> unitKeys,
                Map<IAEItemStack, List<ICraftingPatternDetails>> unitPatterns,
                Set<ICraftingPatternDetails> eligible) {
            this.rootUnit = rootUnit;
            this.order = order;
            this.unitKeys = unitKeys;
            this.unitPatterns = unitPatterns;
            this.eligible = eligible;
        }
    }
}

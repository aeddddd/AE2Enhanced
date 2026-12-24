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
            approximate |= coupled;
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
            verifySeeds(seeds, scheduled.witness);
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

    private static void verifySeeds(Map<IAEItemStack, BigInteger> seeds, ScheduleWitness witness) {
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
                    boolean approximate = localApproximate || solution.status != IntegerSolver.Status.OPTIMAL;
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
                IntegerScheduler.Result result = IntegerScheduler.schedule(index, jobs, stock, root, target, budget);
                budget.recordSchedule(schedule);
                budget.check();
                if (result.witness != null) {
                    verifySeeds(seeds, result.witness);
                    boolean approximate = stalled != null || solution.status != IntegerSolver.Status.OPTIMAL;
                    return new IntegerPlan(approximate ? IntegerPlan.Status.FEASIBLE : IntegerPlan.Status.OPTIMAL,
                            null, root, target, jobs, Collections.emptyMap(), result.used, result.emissions, result.witness,
                            BigInteger.ZERO, closure.order.size(), budget.nodes(), budget.pivots(), elapsedMs(started),
                            approximate, null, approximate ? BigInteger.ZERO : null, null);
                }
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
            if (available.get(root).compareTo(demand) >= 0) return contested;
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

    private static boolean canStart(NetworkPatternIndex index, Map<IAEItemStack, Long> inputs,
            Map<IAEItemStack, BigInteger> available) {
        for (Map.Entry<IAEItemStack, Long> input : inputs.entrySet()) {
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

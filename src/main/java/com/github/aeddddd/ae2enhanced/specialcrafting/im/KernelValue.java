package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;

/**
 * 双活动循环核的局部取值。
 *
 * <p>{@link Status#EXACT_LOCAL} 只表示"对该核的子模型精确最优"，不表示全局计划最优：
 * 同一根键可能存在核外替代配方，本值不能当作整单最优证书使用。五段目标沿用
 * {@link IntegerSolver} 的定义，缺料与执行都来自 {@code IntegerModel.complete/verify}。</p>
 */
public final class KernelValue {
    public enum Status { EXACT_LOCAL, UNRESOLVED }

    public final Status status;
    public final String reason;
    public final List<BigInteger> objectives;
    public final List<IntegerPlan.Execution> executions;
    public final Map<IAEItemStack, BigInteger> deficits;
    public final BigInteger rootDeficit;
    public final Map<IAEItemStack, BigInteger> initialStock;
    /** 实际从库存取出的数量（来自原模型 INVENTORY_SOURCE 列，不依赖见证终态）。 */
    public final Map<IAEItemStack, BigInteger> stockUse;
    /** 无可信见证时为 null，避免把净流量当成终态库存。 */
    public final Map<IAEItemStack, BigInteger> finalStock;
    public final ScheduleWitness witness;
    /** 见证缺失原因；有见证时为 null。 */
    public final String witnessFailure;
    public final BigInteger lowerBound;
    public final BigInteger upperBound;
    public final BigInteger gap;
    public final List<IAEItemStack> keys;
    public final List<IAEItemStack> domain;
    public final List<PatternCount> patternCounts;
    public final int nodes;
    public final int pivots;

    KernelValue(Status status, String reason, List<BigInteger> objectives,
            List<IntegerPlan.Execution> executions, Map<IAEItemStack, BigInteger> deficits,
            Map<IAEItemStack, BigInteger> initialStock, Map<IAEItemStack, BigInteger> stockUse,
            Map<IAEItemStack, BigInteger> finalStock, ScheduleWitness witness, String witnessFailure,
            BigInteger lowerBound, BigInteger upperBound, BigInteger gap, List<IAEItemStack> keys,
            List<IAEItemStack> domain, List<PatternCount> patternCounts, int nodes, int pivots) {
        this.status = status;
        this.reason = reason;
        this.objectives = Collections.unmodifiableList(new ArrayList<>(objectives));
        this.executions = Collections.unmodifiableList(new ArrayList<>(executions));
        this.deficits = immutable(deficits);
        this.rootDeficit = objectives.isEmpty() ? null : objectives.get(1);
        this.initialStock = immutable(initialStock);
        this.stockUse = immutable(stockUse);
        this.finalStock = finalStock == null ? null : immutable(finalStock);
        this.witness = witness;
        this.witnessFailure = witnessFailure;
        this.lowerBound = lowerBound;
        this.upperBound = upperBound;
        this.gap = gap;
        this.keys = immutableKeys(keys);
        this.domain = immutableKeys(domain);
        this.patternCounts = Collections.unmodifiableList(new ArrayList<>(patternCounts));
        this.nodes = nodes;
        this.pivots = pivots;
    }

    static KernelValue unresolved(String reason, List<IAEItemStack> keys, List<IAEItemStack> domain) {
        return new KernelValue(Status.UNRESOLVED, reason, Collections.emptyList(), Collections.emptyList(),
                Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), null, null, null, null, null,
                null, keys, domain, Collections.emptyList(), 0, 0);
    }

    /** 该键实际从库存取出的数量；没有来源列或未取用时为 0。 */
    public BigInteger stockUse(IAEItemStack key) {
        return this.stockUse.getOrDefault(com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper
                .canon(key), BigInteger.ZERO);
    }

    /**
     * 由原模型与一次精确求解结果构造局部取值（执行/缺料/stockUse/五段目标/秩计数）。
     * {@link CycleKernel#evaluate} 与 {@link ModelCycleKernel#evaluate} 共用，避免第二套口径。
     */
    static KernelValue of(IntegerModel model, IntegerSolver.Result result, List<IAEItemStack> keys,
            List<IAEItemStack> domain, Map<IAEItemStack, BigInteger> initialStock, ScheduleWitness witness,
            String witnessFailure) {
        List<PatternCount> patternCounts = new ArrayList<>(model.variables.size());
        List<IntegerPlan.Execution> executions = new ArrayList<>();
        for (int column = 0; column < model.variables.size(); column++) {
            IntegerModel.Variable variable = model.variables.get(column);
            BigInteger count = result.vector[column];
            patternCounts.add(new PatternCount(variable.pattern, count));
            if (count.signum() > 0) {
                executions.add(new IntegerPlan.Execution(variable.pattern, variable.variantInputs, count));
            }
        }
        Map<IAEItemStack, BigInteger> deficits = new LinkedHashMap<>();
        for (int row = 0; row < model.keys.size(); row++) {
            if (result.deficits[row].signum() > 0) {
                deficits.put(model.keys.get(row), result.deficits[row]);
            }
        }
        BigInteger[] executionsArray = new BigInteger[model.variables.size()];
        for (int column = 0; column < executionsArray.length; column++) {
            executionsArray[column] = result.vector[column];
        }
        BigInteger[] completed = model.complete(executionsArray);
        Map<IAEItemStack, BigInteger> stockUse = new LinkedHashMap<>();
        int[] sourceColumns = model.sourceCol();
        for (int row = 0; row < model.keys.size(); row++) {
            int source = sourceColumns[row];
            if (source < 0) {
                continue;
            }
            BigInteger used = completed[source];
            if (used.signum() > 0) {
                stockUse.put(model.keys.get(row), used);
            }
        }
        BigInteger total = result.objectives.get(0);
        return new KernelValue(Status.EXACT_LOCAL, null, result.objectives, executions, deficits, initialStock,
                stockUse, witness == null ? null : witness.finalStock, witness, witnessFailure, total, total,
                BigInteger.ZERO, keys, domain, patternCounts, result.nodes, result.pivots);
    }

    public boolean hasWitnessForTest() {
        return this.witness != null;
    }

    public BigInteger totalForTest() {
        return this.objectives.isEmpty() ? null : this.objectives.get(0);
    }

    private static Map<IAEItemStack, BigInteger> immutable(Map<IAEItemStack, BigInteger> source) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        if (source == null) {
            return Collections.unmodifiableMap(result);
        }
        for (Map.Entry<IAEItemStack, BigInteger> entry : StableOrder.sortedEntries(source)) {
            if (entry.getValue() == null || entry.getValue().signum() == 0) {
                continue;
            }
            result.put(RecursiveCraftingHelper.canon(entry.getKey()), entry.getValue());
        }
        return Collections.unmodifiableMap(result);
    }

    private static List<IAEItemStack> immutableKeys(List<IAEItemStack> keys) {
        List<IAEItemStack> result = new ArrayList<>(keys.size());
        for (IAEItemStack key : keys) {
            result.add(RecursiveCraftingHelper.canon(key));
        }
        return Collections.unmodifiableList(result);
    }

    /** 单个主活动在局部向量中的执行次数（可以为 0）。 */
    public static final class PatternCount {
        public final ICraftingPatternDetails pattern;
        public final BigInteger count;

        PatternCount(ICraftingPatternDetails pattern, BigInteger count) {
            if (count == null || count.signum() < 0) {
                throw new IllegalArgumentException("主活动计数不能为负");
            }
            this.pattern = pattern;
            this.count = count;
        }
    }
}

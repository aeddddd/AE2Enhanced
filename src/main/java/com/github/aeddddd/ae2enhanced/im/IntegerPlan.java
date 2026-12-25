package com.github.aeddddd.ae2enhanced.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;


/** 整单 IM 结果；缺料、执行和库存数量始终为整数。 */
public final class IntegerPlan {
    public final Status status;
    public final String reason;
    public final IAEItemStack root;
    public final BigInteger target;
    public final List<Execution> executions;
    public final Map<IAEItemStack, BigInteger> missing;
    public final Map<IAEItemStack, BigInteger> initialExtractions;
    public final Map<IAEItemStack, BigInteger> emissions;
    public final ScheduleWitness witness;
    public final BigInteger rootDeficit;
    public final int units;
    public final int nodes;
    public final int pivots;
    public final long wallMs;
    /** 是否使用了近似单元候选；true 时不得把结果表述为全局最优或全局不可行。 */
    public final boolean approximate;
    /** 仅有部分调度见证时的前缀证据；与完整 {@link #witness} 互斥，不得用于物化。 */
    public final IntegerScheduler.Partial partialWitness;
    /** 候选方案的主目标上界；纯精确结果或未知时为 null。 */
    public final BigInteger upperBound;
    /** 合法的全局下界；没有认证下界时为 null。 */
    public final BigInteger lowerBound;
    /** 缺料模拟的整单模型用量；不代表可提交的实际提取或发射。 */
    public final Map<IAEItemStack, BigInteger> simulatedExtractions;
    public final Map<IAEItemStack, BigInteger> simulatedEmissions;
    /** 仅供 IM 复核补料建议。补齐后的独立路线不得进入原库存的执行序列。 */
    final ScheduleWitness replenishedWitness;
    final SupplyGraph.Proof exclusion;

    IntegerPlan(Status status, String reason, IAEItemStack root, BigInteger target, List<Execution> executions,
            Map<IAEItemStack, BigInteger> missing, Map<IAEItemStack, BigInteger> initialExtractions,
            Map<IAEItemStack, BigInteger> emissions, ScheduleWitness witness, BigInteger rootDeficit, int units,
            int nodes, int pivots, long wallMs) {
        this(status, reason, root, target, executions, missing, initialExtractions, emissions, witness, rootDeficit,
                units, nodes, pivots, wallMs, false, null, null, null);
    }

    IntegerPlan(Status status, String reason, IAEItemStack root, BigInteger target, List<Execution> executions,
            Map<IAEItemStack, BigInteger> missing, Map<IAEItemStack, BigInteger> initialExtractions,
            Map<IAEItemStack, BigInteger> emissions, ScheduleWitness witness, BigInteger rootDeficit, int units,
            int nodes, int pivots, long wallMs, boolean approximate, IntegerScheduler.Partial partialWitness,
            BigInteger upperBound, BigInteger lowerBound) {
        this(status, reason, root, target, executions, missing, initialExtractions, emissions, witness, rootDeficit,
                units, nodes, pivots, wallMs, approximate, partialWitness, upperBound, lowerBound,
                initialExtractions, emissions);
    }

    IntegerPlan(Status status, String reason, IAEItemStack root, BigInteger target, List<Execution> executions,
            Map<IAEItemStack, BigInteger> missing, Map<IAEItemStack, BigInteger> initialExtractions,
            Map<IAEItemStack, BigInteger> emissions, ScheduleWitness witness, BigInteger rootDeficit, int units,
            int nodes, int pivots, long wallMs, boolean approximate, IntegerScheduler.Partial partialWitness,
            BigInteger upperBound, BigInteger lowerBound, Map<IAEItemStack, BigInteger> simulatedExtractions,
            Map<IAEItemStack, BigInteger> simulatedEmissions) {
        this(status, reason, root, target, executions, missing, initialExtractions, emissions, witness, rootDeficit,
                units, nodes, pivots, wallMs, approximate, partialWitness, upperBound, lowerBound, simulatedExtractions,
                simulatedEmissions, SupplyGraph.Proof.NONE, null);
    }

    IntegerPlan(Status status, String reason, IAEItemStack root, BigInteger target, List<Execution> executions,
            Map<IAEItemStack, BigInteger> missing, Map<IAEItemStack, BigInteger> initialExtractions,
            Map<IAEItemStack, BigInteger> emissions, ScheduleWitness witness, BigInteger rootDeficit, int units,
            int nodes, int pivots, long wallMs, boolean approximate, IntegerScheduler.Partial partialWitness,
            BigInteger upperBound, BigInteger lowerBound, Map<IAEItemStack, BigInteger> simulatedExtractions,
            Map<IAEItemStack, BigInteger> simulatedEmissions, SupplyGraph.Proof exclusion,
            ScheduleWitness replenishedWitness) {
        if (replenishedWitness != null && (status != Status.INFEASIBLE || missing.isEmpty() || witness != null
                || partialWitness == null || partialWitness.steps.isEmpty() && exclusion == SupplyGraph.Proof.NONE)) {
            throw new IllegalArgumentException("补料建议缺少原库存证据或混入原单见证");
        }
        this.exclusion = exclusion;
        this.replenishedWitness = replenishedWitness;
        if (witness != null && partialWitness != null) {
            throw new IllegalArgumentException("完整见证与部分见证互斥");
        }
        this.status = status;
        this.reason = reason;
        this.root = RecursiveCraftingHelper.canon(root);
        this.target = target;
        this.executions = Collections.unmodifiableList(new ArrayList<>(executions));
        this.missing = immutableAmounts(missing);
        this.initialExtractions = immutableAmounts(initialExtractions);
        this.emissions = immutableAmounts(emissions);
        this.witness = witness;
        this.rootDeficit = rootDeficit;
        this.units = units;
        this.nodes = nodes;
        this.pivots = pivots;
        this.wallMs = wallMs;
        this.approximate = approximate;
        this.partialWitness = partialWitness;
        this.upperBound = upperBound;
        this.lowerBound = lowerBound;
        this.simulatedExtractions = immutableAmounts(simulatedExtractions);
        this.simulatedEmissions = immutableAmounts(simulatedEmissions);
    }

    /** 有完整见证且无缺料时才是可物化的候选；部分见证或未完成结果一律不可物化。 */
    public boolean materializable() {
        return (this.status == Status.OPTIMAL || this.status == Status.FEASIBLE)
                && this.witness != null && this.missing.isEmpty() && this.replenishedWitness == null;
    }

    IntegerPlan withTotals(SearchBudget budget, long started) {
        return new IntegerPlan(status, reason, root, target, executions, missing, initialExtractions, emissions,
                witness, rootDeficit, units, budget.nodes(), budget.pivots(), (System.nanoTime() - started) / 1000000L,
                approximate, partialWitness, upperBound, lowerBound, simulatedExtractions, simulatedEmissions,
                exclusion, replenishedWitness);
    }

    public int partialStepsForTest() {
        return partialWitness == null ? 0 : partialWitness.steps.size();
    }

    public int partialRemainingForTest() {
        return partialWitness == null ? 0 : partialWitness.remaining.size();
    }

    /** 用本计划的根目标重放部分见证；返回 null 表示一致，不表示剩余执行或整单可完成。 */
    public String verifyPartialWitnessForTest(NetworkPatternIndex index, Map<IAEItemStack, BigInteger> stock)
            throws InterruptedException {
        return IntegerScheduler.verifyPartial(index, executions, stock, Collections.singletonMap(root, target),
                partialWitness);
    }

    /** 仅当上界与合法下界都存在时给出差值；否则为 null（UNKNOWN），不伪造 0。 */
    public BigInteger gapForTest() {
        if (this.upperBound == null || this.lowerBound == null) {
            return null;
        }
        return this.upperBound.subtract(this.lowerBound);
    }

    static IntegerPlan unresolved(IAEItemStack root, BigInteger target, String reason, int units, int nodes,
            int pivots, long started) {
        return new IntegerPlan(Status.UNRESOLVED, reason, root, target, Collections.emptyList(), Collections.emptyMap(),
                Collections.emptyMap(), Collections.emptyMap(), null, BigInteger.ZERO, units, nodes, pivots,
                (System.nanoTime() - started) / 1000000L);
    }

    private static Map<IAEItemStack, BigInteger> immutableAmounts(Map<IAEItemStack, BigInteger> source) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : source.entrySet()) {
            if (entry.getValue().signum() > 0) {
                result.put(RecursiveCraftingHelper.canon(entry.getKey()), entry.getValue());
            }
        }
        return Collections.unmodifiableMap(result);
    }

    public enum Status { OPTIMAL, FEASIBLE, INFEASIBLE, UNRESOLVED }

    public static final class Execution {
        public final ICraftingPatternDetails pattern;
        public final Map<IAEItemStack, Long> variantInputs;
        public final BigInteger count;

        public Execution(ICraftingPatternDetails pattern, Map<IAEItemStack, Long> variantInputs, BigInteger count) {
            if (count.signum() <= 0) {
                throw new IllegalArgumentException("IM 执行次数必须为正");
            }
            this.pattern = pattern;
            this.variantInputs = Collections.unmodifiableMap(new LinkedHashMap<>(variantInputs));
            this.count = count;
        }
    }
}

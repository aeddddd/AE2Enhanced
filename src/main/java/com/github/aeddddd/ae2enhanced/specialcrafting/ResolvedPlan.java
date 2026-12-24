package com.github.aeddddd.ae2enhanced.specialcrafting;

import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.im.RecipeMathematics;
import com.github.aeddddd.ae2enhanced.im.NetworkPatternIndex;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.im.IntegerPlan;
import com.github.aeddddd.ae2enhanced.im.ScheduleWitness;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import com.github.aeddddd.ae2enhanced.storage.HugeProjection;

import java.math.BigInteger;
import java.util.*;

/**
 * 已解决 IM 的不可变物化契约。
 *
 * <p>数量权威为 {@link HugeCount}，允许超过 {@link Long#MAX_VALUE} 的执行次数与
 * 初始提取/发射义务/缺料。{@code initialExtractions()} 等 long 取景器只是有界投影，
 * 无损性由 {@link #longProjectionAvailable()} 声明；超界计划不得据此投影物化原生树。</p>
 */
public final class ResolvedPlan {
    private final IAEItemStack rootDemand;
    private final List<ExecutionRecord> executions;
    private final Map<IAEItemStack, HugeCount> initialExtractions;
    private final HugeCount initialExtractedBytes;
    private final HugeCount byteTotal;
    private final Map<IAEItemStack, HugeCount> emissionObligations;
    private final Map<IAEItemStack, HugeCount> missing;
    private final List<ScheduleStep> schedule;
    private final int unresolvedUnits;
    private final boolean cycleBoundary;
    private final boolean longProjectionAvailable;
    private final IntegerPlan.Status status;
    private final boolean materializable;

    private ResolvedPlan(IAEItemStack rootDemand, List<ExecutionRecord> executions,
            Map<IAEItemStack, HugeCount> initialExtractions, HugeCount initialExtractedBytes,
            Map<IAEItemStack, HugeCount> emissionObligations, Map<IAEItemStack, HugeCount> missing,
            int unresolvedUnits, boolean cycleBoundary) {
        this(rootDemand, executions, initialExtractions, initialExtractedBytes, emissionObligations, missing,
                Collections.emptyList(), unresolvedUnits, cycleBoundary, IntegerPlan.Status.FEASIBLE, true);
    }

    private ResolvedPlan(IAEItemStack rootDemand, List<ExecutionRecord> executions,
            Map<IAEItemStack, HugeCount> initialExtractions, HugeCount initialExtractedBytes,
            Map<IAEItemStack, HugeCount> emissionObligations, Map<IAEItemStack, HugeCount> missing,
            List<ScheduleStep> schedule, int unresolvedUnits, boolean cycleBoundary,
            IntegerPlan.Status status, boolean materializable) {
        this.rootDemand = rootDemand.copy();
        this.executions = Collections.unmodifiableList(new ArrayList<>(executions));
        this.initialExtractions = immutableHugeAmounts(initialExtractions);
        this.initialExtractedBytes = initialExtractedBytes;
        // IM 直接构造 process，不调用原生 request，process.bytes 保持为零。
        // 对应 UEL dive 的根提取量与每次样板调用的 8 字节。
        HugeCount total = initialExtractedBytes;
        for (ExecutionRecord execution : this.executions) {
            total = total.add(execution.count().multiply(8L));
        }
        this.byteTotal = total;
        this.emissionObligations = immutableHugeAmounts(emissionObligations);
        this.missing = immutableHugeAmounts(missing);
        this.schedule = Collections.unmodifiableList(new ArrayList<>(schedule));
        this.unresolvedUnits = unresolvedUnits;
        this.cycleBoundary = cycleBoundary;
        this.status = status;
        this.materializable = materializable;
        this.longProjectionAvailable = !this.byteTotal.exceedsLong()
                && fitsLong(this.initialExtractions) && fitsLong(this.emissionObligations)
                && fitsLong(this.missing) && executionsFitLong(this.executions)
                && !HugeProjection.fromStack(this.rootDemand).exceedsLong();
    }

    static ResolvedPlan of(IAEItemStack rootDemand, IntegerPlan plan, NetworkPatternIndex index) {
        if (plan.status == IntegerPlan.Status.UNRESOLVED
                || (plan.status == IntegerPlan.Status.FEASIBLE || plan.status == IntegerPlan.Status.OPTIMAL)
                        && !plan.materializable()) {
            throw new IllegalArgumentException("无完整见证或无缺料保证的 IM 结果不能生成 ResolvedPlan");
        }
        List<ExecutionRecord> executions = new ArrayList<>();
        boolean cycleBoundary = false;
        for (IntegerPlan.Execution execution : plan.executions) {
            executions.add(new ExecutionRecord(execution.pattern, execution.variantInputs,
                    HugeCount.of(execution.count)));
            cycleBoundary |= index.isCycleStep(execution.pattern);
        }
        boolean shortagePrefix = plan.status == IntegerPlan.Status.INFEASIBLE && plan.witness == null;
        Map<IAEItemStack, BigInteger> extractionSource = shortagePrefix
                ? plan.simulatedExtractions
                : plan.initialExtractions;
        Map<IAEItemStack, BigInteger> emissionSource = shortagePrefix
                ? plan.simulatedEmissions
                : plan.emissions;
        Map<IAEItemStack, HugeCount> extracted = hugeAmounts(extractionSource);
        HugeCount bytes = HugeCount.ZERO;
        for (HugeCount amount : extracted.values()) {
            bytes = bytes.add(amount);
        }
        return new ResolvedPlan(rootDemand, executions, extracted, bytes, hugeAmounts(emissionSource),
                hugeAmounts(plan.missing), scheduleOf(plan, executions), 0, cycleBoundary,
                plan.status, plan.materializable());
    }

    /**
     * 把调度见证转换为不可变执行序列；见证顺序即前缀库存已证明的推进顺序。
     * 见证缺失（仅缺料展示）时返回空序列，调用方不得据此执行。
     */
    private static List<ScheduleStep> scheduleOf(IntegerPlan plan, List<ExecutionRecord> executions) {
        if (plan.witness == null) {
            return Collections.emptyList();
        }
        Map<IntegerPlan.Execution, ExecutionRecord> byExecution = new java.util.IdentityHashMap<>();
        for (int i = 0; i < plan.executions.size(); i++) {
            byExecution.put(plan.executions.get(i), executions.get(i));
        }
        List<ScheduleStep> steps = new ArrayList<>();
        Map<ExecutionRecord, HugeCount> totals = new java.util.IdentityHashMap<>();
        int remaining = 0;
        BigInteger repetitions = BigInteger.ONE;
        for (ScheduleWitness.Step step : plan.witness.steps) {
            if (remaining == 0) {
                remaining = step.roundSize;
                repetitions = step.repetitions;
                if (remaining <= 0 || repetitions.signum() <= 0) {
                    throw new IllegalArgumentException("调度见证的轮长和轮数必须为正");
                }
            } else if (step.roundSize != 1 || !BigInteger.ONE.equals(step.repetitions)) {
                throw new IllegalArgumentException("调度见证的重复段不得嵌套");
            }
            remaining--;
            ExecutionRecord record = byExecution.get(step.execution);
            if (record == null) {
                for (int i = 0; i < plan.executions.size(); i++) {
                    IntegerPlan.Execution candidate = plan.executions.get(i);
                    if (!sameExecution(candidate, step.execution)) {
                        continue;
                    }
                    if (record != null) {
                        throw new IllegalArgumentException("调度见证的执行匹配不唯一");
                    }
                    record = executions.get(i);
                }
            }
            if (record == null) {
                throw new IllegalArgumentException("调度见证引用了计划外执行");
            }
            HugeCount count = HugeCount.of(step.count);
            if (count.isZero()) {
                throw new IllegalArgumentException("调度见证的步数必须为正");
            }
            steps.add(new ScheduleStep(record, count, step.roundSize, HugeCount.of(step.repetitions)));
            totals.merge(record, HugeCount.of(step.count.multiply(repetitions)), HugeCount::add);
        }
        if (remaining != 0) throw new IllegalArgumentException("调度见证的重复段不完整");
        for (ExecutionRecord record : executions) {
            HugeCount total = totals.getOrDefault(record, HugeCount.ZERO);
            if (!total.equals(record.count())) {
                throw new IllegalArgumentException("调度见证汇总与执行次数不一致: plan="
                        + record.count() + ", witness=" + total);
            }
        }
        return steps;
    }

    private static boolean sameExecution(IntegerPlan.Execution left, IntegerPlan.Execution right) {
        return left != null && right != null && left.pattern == right.pattern
                && left.count.equals(right.count) && left.variantInputs.equals(right.variantInputs);
    }

    private static Map<IAEItemStack, HugeCount> hugeAmounts(Map<IAEItemStack, BigInteger> source) {
        Map<IAEItemStack, HugeCount> result = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : source.entrySet()) {
            result.put(RecursiveCraftingHelper.canon(entry.getKey()), HugeCount.of(entry.getValue()));
        }
        return result;
    }

    private static Map<IAEItemStack, HugeCount> immutableHugeAmounts(Map<IAEItemStack, HugeCount> source) {
        return Collections.unmodifiableMap(copyHugeAmounts(source));
    }

    private static Map<IAEItemStack, HugeCount> copyHugeAmounts(Map<IAEItemStack, HugeCount> source) {
        Map<IAEItemStack, HugeCount> copy = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, HugeCount> entry : source.entrySet()) {
            IAEItemStack key = RecursiveCraftingHelper.canon(entry.getKey()).copy();
            key.setStackSize(1L);
            copy.put(key, entry.getValue());
        }
        return copy;
    }

    /** long 有界投影（饱和），仅当 {@link #longProjectionAvailable()} 时无损。 */
    private static Map<IAEItemStack, Long> project(Map<IAEItemStack, HugeCount> source) {
        Map<IAEItemStack, Long> projected = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, HugeCount> entry : source.entrySet()) {
            IAEItemStack key = entry.getKey().copy();
            key.setStackSize(1L);
            projected.put(key, entry.getValue().toLongSaturated());
        }
        return projected;
    }

    private static boolean fitsLong(Map<IAEItemStack, HugeCount> amounts) {
        for (HugeCount amount : amounts.values()) {
            if (amount.exceedsLong()) {
                return false;
            }
        }
        return true;
    }

    private static boolean executionsFitLong(List<ExecutionRecord> executions) {
        Map<ResourceKey, BigInteger> totals = new HashMap<>();
        for (ExecutionRecord execution : executions) {
            if (execution.count().exceedsLong()) {
                return false;
            }
            long count = execution.count().toLongSaturated();
            for (IAEItemStack output : execution.pattern.getCondensedOutputs()) {
                if (output != null && !addProduct(totals, output, count)) {
                    return false;
                }
            }
            Map<IAEItemStack, Long> inputs;
            try {
                for (Map.Entry<IAEItemStack, Long> returned : RecipeMathematics.returnsPerCraft(execution.pattern).entrySet()) {
                    if (!addProduct(totals, returned.getKey(), count, returned.getValue())) return false;
                }
                inputs = RecipeMathematics.condensedInputs(execution.pattern, execution.variantInputs);
            } catch (ArithmeticException exception) {
                return false;
            }
            for (Map.Entry<IAEItemStack, Long> input : inputs.entrySet()) {
                if (!addProduct(totals, input.getKey(), count, input.getValue())) {
                    return false;
                }
            }
        }
        return true;
    }

    static ExecutionRecord executionRecordForTest(ICraftingPatternDetails pattern,
            Map<IAEItemStack, Long> variantInputs, HugeCount count) {
        return new ExecutionRecord(pattern, variantInputs, count);
    }

    static boolean executionsFitLongForTest(List<ExecutionRecord> executions) {
        return executionsFitLong(executions);
    }

    private static boolean addProduct(Map<ResourceKey, BigInteger> totals, IAEItemStack stack, long count) {
        return addProduct(totals, stack, count, stack.getStackSize());
    }

    private static boolean addProduct(Map<ResourceKey, BigInteger> totals, IAEItemStack stack,
            long count, long perCraft) {
        ResourceKey key = ResourceKey.from(stack);
        if (key == null || perCraft < 0L) {
            return false;
        }
        BigInteger product = BigInteger.valueOf(count).multiply(BigInteger.valueOf(perCraft));
        BigInteger total = totals.computeIfAbsent(key, ignored -> BigInteger.ZERO).add(product);
        if (total.compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
            return false;
        }
        totals.put(key, total);
        return true;
    }

    public IAEItemStack rootDemand() {
        return this.rootDemand.copy();
    }

    public List<ExecutionRecord> executions() {
        return this.executions;
    }

    /** 从每个段首取 roundSize 步依序执行 repetitions 轮；空列表表示没有可执行见证。 */
    public List<ScheduleStep> schedule() {
        return this.schedule;
    }

    /** long 有界投影；权威数量见 {@link #initialExtractionsHuge()}。 */
    public Map<IAEItemStack, Long> initialExtractionsForTest() {
        return Collections.unmodifiableMap(project(this.initialExtractions));
    }

    /** 初始提取的 Huge 权威视图。 */
    public Map<IAEItemStack, HugeCount> initialExtractionsHuge() {
        return Collections.unmodifiableMap(copyHugeAmounts(this.initialExtractions));
    }

    /** long 有界投影（饱和）。 */
    public long initialExtractedBytes() {
        return this.initialExtractedBytes.toLongSaturated();
    }

    public HugeCount byteTotal() {
        return this.byteTotal;
    }

    /** long 有界投影；权威数量见 {@link #emissionObligationsHuge()}。 */
    public Map<IAEItemStack, Long> emissionObligationsForTest() {
        return Collections.unmodifiableMap(project(this.emissionObligations));
    }

    /** 发射义务的 Huge 权威视图。 */
    public Map<IAEItemStack, HugeCount> emissionObligationsHuge() {
        return Collections.unmodifiableMap(copyHugeAmounts(this.emissionObligations));
    }

    /** long 有界投影；权威数量见 {@link #missingHuge()}。 */
    public Map<IAEItemStack, Long> missingForTest() {
        return Collections.unmodifiableMap(project(this.missing));
    }

    /** 全部数量（含执行次数与提取字节数）是否都能无损投影为 long。 */
    public boolean longProjectionAvailable() {
        return this.longProjectionAvailable;
    }

    public int unresolvedUnits() {
        return this.unresolvedUnits;
    }

    public boolean hasCycleBoundary() {
        return this.cycleBoundary;
    }

    public IntegerPlan.Status status() {
        return this.status;
    }

    public boolean materializable() {
        return this.materializable;
    }

    /** 缺料的 Huge 权威视图；可提交计划为空。 */
    public Map<IAEItemStack, HugeCount> missingHuge() {
        return this.missing;
    }

    Map<IAEItemStack, Long> initialExtractionsView() {
        return project(this.initialExtractions);
    }

    Map<IAEItemStack, Long> emissionObligationsView() {
        return project(this.emissionObligations);
    }

    Map<IAEItemStack, Long> missingView() {
        return project(this.missing);
    }

    /** 见证中的一步：单次推进可执行一个或多个同样的配方调用。 */
    public static final class ScheduleStep {
        private final ExecutionRecord execution;
        private final HugeCount count;
        public final int roundSize;
        public final HugeCount repetitions;

        private ScheduleStep(ExecutionRecord execution, HugeCount count, int roundSize, HugeCount repetitions) {
            this.execution = execution;
            this.count = count;
            this.roundSize = roundSize;
            this.repetitions = repetitions;
        }

        public HugeCount count() {
            return this.count;
        }
    }

    public static final class ExecutionRecord {
        private final ICraftingPatternDetails pattern;
        private final Map<IAEItemStack, Long> variantInputs;
        private final HugeCount count;

        private ExecutionRecord(ICraftingPatternDetails pattern, Map<IAEItemStack, Long> variantInputs,
                HugeCount count) {
            this.pattern = pattern;
            this.variantInputs = immutableLongAmounts(variantInputs);
            this.count = count;
        }

        private static Map<IAEItemStack, Long> immutableLongAmounts(Map<IAEItemStack, Long> source) {
            Map<IAEItemStack, Long> copy = new LinkedHashMap<>();
            for (Map.Entry<IAEItemStack, Long> entry : source.entrySet()) {
                IAEItemStack key = RecursiveCraftingHelper.canon(entry.getKey()).copy();
                key.setStackSize(1L);
                copy.put(key, entry.getValue());
            }
            return Collections.unmodifiableMap(copy);
        }

        public ICraftingPatternDetails pattern() {
            return this.pattern;
        }

        public Map<IAEItemStack, Long> variantInputs() {
            return this.variantInputs;
        }

        public Map<IAEItemStack, Long> variantInputsForTest() {
            Map<IAEItemStack, Long> copy = new LinkedHashMap<>();
            for (Map.Entry<IAEItemStack, Long> entry : this.variantInputs.entrySet()) {
                IAEItemStack key = entry.getKey().copy();
                key.setStackSize(1L);
                copy.put(key, entry.getValue());
            }
            return Collections.unmodifiableMap(copy);
        }

        /** 执行次数的 Huge 权威值。 */
        public HugeCount count() {
            return this.count;
        }

        /** long 有界投影（饱和），仅当 {@link ResolvedPlan#longProjectionAvailable()} 时无损。 */
        public long longCount() {
            return this.count.toLongSaturated();
        }

        Map<IAEItemStack, Long> variantInputsView() {
            return this.variantInputs;
        }
    }
}

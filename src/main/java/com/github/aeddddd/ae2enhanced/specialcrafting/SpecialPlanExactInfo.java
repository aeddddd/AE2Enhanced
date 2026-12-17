package com.github.aeddddd.ae2enhanced.specialcrafting;

import appeng.api.storage.data.IAEItemStack;
import appeng.crafting.CraftingJob;
import com.github.aeddddd.ae2enhanced.im.IntegerPlan;
import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;

import javax.annotation.Nullable;
import java.math.BigInteger;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * IM 计划的精确数量快照（超过 long 也不截断）。
 *
 * <p>旧 {@link SpecialPlanInfo} 与 48 号包继续携带 long 投影，保证旧协议冻结；
 * 本类只随附加分片包发送，供确认窗口在列表、悬停与汇总里显示真实数量。
 * 键仍是 canonical 物品身份，数量权威是 {@link HugeCount}。汇总独立于条目保存：
 * 附加包条目被长度上限截断时，窗口仍能显示完整汇总。</p>
 */
public final class SpecialPlanExactInfo {

    public static final SpecialPlanExactInfo EMPTY = new SpecialPlanExactInfo(
            Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(),
            true, false);
    /** FromStorage：实际可提取的库存用量。 */
    public final Map<IAEItemStack, HugeCount> stored;
    /** ToCraft：计划产出与发射义务。 */
    public final Map<IAEItemStack, HugeCount> pending;
    /** 缺料。 */
    public final Map<IAEItemStack, HugeCount> missing;
    /** 各主产出键的样板调用次数。 */
    public final Map<IAEItemStack, HugeCount> calls;
    public final HugeCount storedTotal;
    public final HugeCount pendingTotal;
    public final HugeCount missingTotal;
    /** false 表示没有可用的原生字节统计，可能尚未解出或无法无损投影到 long。 */
    public final boolean bytesAvailable;
    /** 条目或字节预算超限时的显式标记；汇总仍保留。 */
    public final boolean truncated;
    public SpecialPlanExactInfo(Map<IAEItemStack, HugeCount> stored, Map<IAEItemStack, HugeCount> pending,
            Map<IAEItemStack, HugeCount> missing, Map<IAEItemStack, HugeCount> calls,
            boolean bytesAvailable, boolean truncated) {
        this(stored, pending, missing, calls, sum(stored), sum(pending), sum(missing),
                bytesAvailable, truncated);
    }

    public SpecialPlanExactInfo(Map<IAEItemStack, HugeCount> stored, Map<IAEItemStack, HugeCount> pending,
            Map<IAEItemStack, HugeCount> missing, Map<IAEItemStack, HugeCount> calls,
            HugeCount storedTotal, HugeCount pendingTotal, HugeCount missingTotal,
            boolean bytesAvailable, boolean truncated) {
        this.stored = immutable(stored);
        this.pending = immutable(pending);
        this.missing = immutable(missing);
        this.calls = immutable(calls);
        this.storedTotal = storedTotal == null ? HugeCount.ZERO : storedTotal;
        this.pendingTotal = pendingTotal == null ? HugeCount.ZERO : pendingTotal;
        this.missingTotal = missingTotal == null ? HugeCount.ZERO : missingTotal;
        this.bytesAvailable = bytesAvailable;
        this.truncated = truncated;
    }

    /**
     * 从 IM 的整数计划取权威数量；原生计划没有精确附加信息。
     * 仅 {@link ImCraftingJob#displayPlan()} 包内可见，因此本类必须留在 specialcrafting 包。
     * 字节可用性严格跟随 {@link ResolvedPlan#longProjectionAvailable()}。
     */
    public static SpecialPlanExactInfo compute(CraftingJob job) {
        if (!(job instanceof ImCraftingJob)) {
            return EMPTY;
        }
        ImCraftingJob imJob = (ImCraftingJob) job;
        IntegerPlan plan = imJob.displayPlan();
        if (plan == null) {
            return EMPTY;
        }
        Map<IAEItemStack, BigInteger> pending = new LinkedHashMap<>(plan.simulatedEmissions);
        Map<IAEItemStack, BigInteger> calls = new LinkedHashMap<>();
        for (IntegerPlan.Execution execution : plan.executions) {
            IAEItemStack primary = execution.pattern.getPrimaryOutput();
            if (primary != null) {
                calls.merge(RecursiveCraftingHelper.canon(primary), execution.count, BigInteger::add);
            }
            for (IAEItemStack output : execution.pattern.getOutputs()) {
                if (output != null && output.getStackSize() > 0L) {
                    BigInteger amount = execution.count.multiply(BigInteger.valueOf(output.getStackSize()));
                    pending.merge(RecursiveCraftingHelper.canon(output), amount, BigInteger::add);
                }
            }
        }
        ResolvedPlan resolved = imJob.resolvedPlan();
        boolean bytesAvailable = resolved != null && resolved.longProjectionAvailable();
        return new SpecialPlanExactInfo(amounts(plan.simulatedExtractions), amounts(pending),
                amounts(plan.missing), amounts(calls), bytesAvailable, false);
    }

    private static Map<IAEItemStack, HugeCount> amounts(Map<IAEItemStack, BigInteger> source) {
        Map<IAEItemStack, HugeCount> result = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : source.entrySet()) {
            if (entry.getValue() != null && entry.getValue().signum() > 0) {
                result.put(RecursiveCraftingHelper.canon(entry.getKey()), HugeCount.of(entry.getValue()));
            }
        }
        return result;
    }

    private static Map<IAEItemStack, HugeCount> immutable(Map<IAEItemStack, HugeCount> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<IAEItemStack, HugeCount> result = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, HugeCount> entry : source.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null && !entry.getValue().isZero()) {
                result.put(RecursiveCraftingHelper.canon(entry.getKey()), entry.getValue());
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static HugeCount sum(Map<IAEItemStack, HugeCount> source) {
        HugeCount total = HugeCount.ZERO;
        if (source == null) {
            return total;
        }
        for (HugeCount amount : source.values()) {
            total = total.add(amount);
        }
        return total;
    }

    private static boolean anyExceeds(Map<IAEItemStack, HugeCount> source) {
        for (HugeCount amount : source.values()) {
            if (exceedsLong(amount)) {
                return true;
            }
        }
        return false;
    }

    private static boolean exceedsLong(@Nullable HugeCount amount) {
        return amount != null && amount.exceedsLong();
    }

    /** 只有超 long 数量或不可信字节统计才需要附加包。 */
    public boolean requiresTransfer() {
        return !this.bytesAvailable || exceedsLong(this.storedTotal) || exceedsLong(this.pendingTotal)
                || exceedsLong(this.missingTotal) || anyExceeds(this.stored) || anyExceeds(this.pending)
                || anyExceeds(this.missing) || anyExceeds(this.calls);
    }

    /** 直接按 canonical 键取值；不做线性遍历。 */
    @Nullable
    public HugeCount amountFor(IAEItemStack key, Kind kind) {
        if (key == null) {
            return null;
        }
        return mapFor(kind).get(RecursiveCraftingHelper.canon(key));
    }

    /** 精确调用次数；无该键时返回 null。 */
    @Nullable
    public HugeCount callCountOf(IAEItemStack key) {
        return amountFor(key, Kind.CALLS);
    }

    private Map<IAEItemStack, HugeCount> mapFor(Kind kind) {
        switch (kind) {
            case STORED:
                return this.stored;
            case PENDING:
                return this.pending;
            case MISSING:
                return this.missing;
            case CALLS:
                return this.calls;
            default:
                return Collections.emptyMap();
        }
    }

    public enum Kind {
        STORED,
        PENDING,
        MISSING,
        CALLS
    }
}

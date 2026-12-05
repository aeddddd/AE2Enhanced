package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;

import javax.annotation.Nullable;

/**
 * {@link HugeCount} 到 AE2 long 投影的唯一出口.
 *
 * <p>调用点不得自行选择 {@link HugeCount#toLongViewCapped()} 或
 * {@link HugeCount#toLongSaturated()}：聚合视图保留 long 范围，超过 long 时饱和到
 * {@link Long#MAX_VALUE}，多来源加减由饱和 {@code incStackSize/decStackSize} 保护；
 * 单次提取/交付同样饱和到 long 上限。</p>
 *
 * <p>{@link #apply}/{@link #toStack} 仍写入 {@link HugeStackView} 兼容载体，
 * 供尚未迁移到 {@link HugeStock} 的读取点使用；移除载体写入时只改本类。</p>
 */
public final class HugeProjection {

    public enum Mode {
        /** 网络存储列表等聚合上报：保留 long 范围，超过 long 饱和。 */
        AGGREGATE_VIEW,
        /** 单次提取/注入/交付：饱和到 Long.MAX_VALUE。 */
        SINGLE_OPERATION
    }

    private HugeProjection() {
    }

    public static long toLong(HugeCount count, Mode mode) {
        if (count == null) {
            throw new IllegalArgumentException("数量不能为 null");
        }
        if (mode == null) {
            throw new IllegalArgumentException("投影模式不能为 null");
        }
        switch (mode) {
            case AGGREGATE_VIEW:
                return count.toLongViewCapped();
            case SINGLE_OPERATION:
                return count.toLongSaturated();
            default:
                throw new IllegalArgumentException("未知投影模式: " + mode);
        }
    }

    /** 就地写入 long 投影，返回同一实例；需要保留原值请先 {@link IAEItemStack#copy()}。 */
    public static IAEItemStack apply(IAEItemStack template, HugeCount count, Mode mode) {
        if (template == null) {
            throw new IllegalArgumentException("目标栈不能为 null");
        }
        template.setStackSize(toLong(count, mode));
        return template;
    }

    /** 由资源键新建 AE2 栈；channel 无法建栈时返回 null。 */
    public static IAEItemStack toStack(ResourceKey key, HugeCount count, IItemStorageChannel channel, Mode mode) {
        if (key == null) {
            throw new IllegalArgumentException("资源键不能为 null");
        }
        if (channel == null) {
            throw new IllegalArgumentException("存储通道不能为 null");
        }
        IAEItemStack stack = channel.createStack(key.toItemStack());
        return stack == null ? null : apply(stack, count, mode);
    }

    /**
     * 兼容读：{@link HugeStackView} 载体非空且非零时以载体为准，
     * {@code stackSize == 0} 时也采用载体（零栈仍可携带精确值），否则回落到 long。
     */
    public static HugeCount fromStack(@Nullable IAEItemStack stack) {
        if (stack == null) {
            return HugeCount.ZERO;
        }
        long size = stack.getStackSize();
        HugeCount carrier = stack instanceof HugeStackView
                ? ((HugeStackView) stack).ae2e$hugeCount() : null;
        if (carrier != null && (!carrier.isZero() || size == 0L)) {
            return carrier;
        }
        return HugeCount.of(Math.max(0L, size));
    }
}

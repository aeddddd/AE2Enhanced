package com.github.aeddddd.ae2enhanced.storage;

import java.math.BigInteger;

/**
 * 混合精度非负计数器：long 快路径 + BigInteger 溢出升级.
 *
 * <p>相对较优, 但是实际上并不是0分配, 此外不要在复杂运算中使用, 设计出来是服务于库存显示的
 * 此时加减法是零分配的原始运算；只有超过 {@link Long#MAX_VALUE} 才升级为 BigInteger。</p>
 *
 * <p>不可变对象。语义约束：值域为非负整数（存储计数语义），{@link #subtract} 结果
 * 为负时抛 {@link IllegalArgumentException}（与 NeoECOAE HugeAmount 一致）。</p>
 *
 * <p>持久化编码通过 {@link #toByteArray()} 与 BigInteger 二进制兼容（二进制补码
 * 大端最小字节序），磁盘格式不因本类而改变。</p>
 */
public final class HugeCount implements Comparable<HugeCount> {

    public static final HugeCount ZERO = new HugeCount(0L, null);
    private static final BigInteger BI_LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE);

    private final long longValue;
    private final BigInteger bigValue; // 非 null 当且仅当值超过 Long.MAX_VALUE

    private HugeCount(long longValue, BigInteger bigValue) {
        this.longValue = longValue;
        this.bigValue = bigValue;
    }

    public static HugeCount of(long value) {
        if (value < 0L) {
            throw new IllegalArgumentException("HugeCount 不允许负数: " + value);
        }
        return value == 0L ? ZERO : new HugeCount(value, null);
    }

    public static HugeCount of(BigInteger value) {
        if (value == null || value.signum() < 0) {
            throw new IllegalArgumentException("HugeCount 不允许负数: " + value);
        }
        if (value.signum() == 0) {
            return ZERO;
        }
        if (value.compareTo(BI_LONG_MAX) <= 0) {
            return of(value.longValue());
        }
        return new HugeCount(0L, value);
    }

    /** 从 BigInteger 二进制补码字节（含符号位）读取，与 BigInteger(byte[]) 语义一致。 */
    public static HugeCount fromByteArray(byte[] bytes) {
        return of(new BigInteger(bytes));
    }

    public boolean isZero() {
        return bigValue == null && longValue == 0L;
    }

    public boolean isBigForTest() {
        return bigValue != null;
    }

    /** 兼容旧代码的 signum 语义：本类值域非负，只会返回 0 或 1。 */
    public int signum() {
        return isZero() ? 0 : 1;
    }

    public HugeCount add(HugeCount other) {
        if (other == null || other.isZero()) {
            return this;
        }
        if (isZero()) {
            return other;
        }
        if (this.bigValue == null && other.bigValue == null && Long.MAX_VALUE - this.longValue >= other.longValue) {
            return of(this.longValue + other.longValue);
        }
        return of(this.toBigInteger().add(other.toBigInteger()));
    }

    public HugeCount add(long other) {
        if (other < 0L) {
            throw new IllegalArgumentException("add 参数必须非负: " + other);
        }
        if (other == 0L) {
            return this;
        }
        if (this.bigValue == null && Long.MAX_VALUE - this.longValue >= other) {
            return of(this.longValue + other);
        }
        return of(toBigInteger().add(BigInteger.valueOf(other)));
    }

    public HugeCount subtract(HugeCount other) {
        if (other == null || other.isZero()) {
            return this;
        }
        if (compareTo(other) < 0) {
            throw new IllegalArgumentException("HugeCount 减法结果为负: " + this + " - " + other);
        }
        if (this.bigValue == null && other.bigValue == null) {
            return of(this.longValue - other.longValue);
        }
        return of(toBigInteger().subtract(other.toBigInteger()));
    }

    public HugeCount subtract(long other) {
        if (other < 0L) {
            throw new IllegalArgumentException("subtract 参数必须非负: " + other);
        }
        if (other == 0L) {
            return this;
        }
        if (this.bigValue == null) {
            if (this.longValue < other) {
                throw new IllegalArgumentException("HugeCount 减法结果为负: " + this + " - " + other);
            }
            return of(this.longValue - other);
        }
        return of(bigValue.subtract(BigInteger.valueOf(other)));
    }

    public HugeCount multiply(long other) {
        if (other < 0L) {
            throw new IllegalArgumentException("multiply 参数必须非负: " + other);
        }
        if (other == 0L || isZero()) return ZERO;
        if (other == 1L) return this;
        if (bigValue == null && longValue <= Long.MAX_VALUE / other) {
            return of(longValue * other);
        }
        return of(toBigInteger().multiply(BigInteger.valueOf(other)));
    }

    public HugeCount multiply(HugeCount other) {
        if (other == null || other.isZero() || isZero()) {
            return ZERO;
        }
        if (bigValue == null && other.bigValue == null && longValue <= Long.MAX_VALUE / other.longValue) {
            return of(longValue * other.longValue);
        }
        return of(toBigInteger().multiply(other.toBigInteger()));
    }

    public HugeCount divide(HugeCount divisor) {
        if (divisor == null || divisor.isZero()) {
            throw new ArithmeticException("数量除数不能为零");
        }
        if (bigValue == null && divisor.bigValue == null) return of(longValue / divisor.longValue);
        return of(toBigInteger().divide(divisor.toBigInteger()));
    }

    public HugeCount min(HugeCount other) {
        return other == null || compareTo(other) <= 0 ? this : other;
    }

    /** 非负计数的饱和加法：上溢封顶 {@link Long#MAX_VALUE}，下溢钳到 0。 */
    public static long saturatingAdd(long current, long delta) {
        long base = Math.max(0L, current);
        long result = base + delta;
        if (delta > 0L && result < base) {
            return Long.MAX_VALUE;
        }
        if (delta < 0L && result > base) {
            return 0L;
        }
        return Math.max(0L, result);
    }

    /** 非负计数的饱和减法：结果不小于 0。 */
    public static long saturatingSubtract(long current, long amount) {
        if (amount < 0L) {
            return saturatingAdd(current, amount == Long.MIN_VALUE ? Long.MAX_VALUE : -amount);
        }
        long base = Math.max(0L, current);
        return base <= amount ? 0L : base - amount;
    }

    /** 精确载体的有符号增量；载体为 null 时保持 null。 */
    public static HugeCount applyDelta(HugeCount current, long delta) {
        if (current == null || delta == 0L) {
            return current;
        }
        BigInteger value = BigInteger.valueOf(delta);
        if (value.signum() > 0) {
            return current.add(HugeCount.of(value));
        }
        HugeCount amount = HugeCount.of(value.negate());
        return current.compareTo(amount) <= 0 ? ZERO : current.subtract(amount);
    }

    /** 精确载体的有符号扣减；结果为负时钳到 0。 */
    public static HugeCount applySubtract(HugeCount current, long amount) {
        if (current == null || amount == 0L) {
            return current;
        }
        BigInteger value = BigInteger.valueOf(amount);
        if (value.signum() < 0) {
            return current.add(HugeCount.of(value.negate()));
        }
        HugeCount sub = HugeCount.of(value);
        return current.compareTo(sub) <= 0 ? ZERO : current.subtract(sub);
    }

    /**
     * 向 AE2 网络聚合视图上报的数量上限（{@code Long.MAX_VALUE / 2}）.
     *
     * <p>AE2 的聚合缓存对同一物品做多来源<b>裸 long 加法且无溢出保护</b>
     * （ItemVariantList.addStorage → AEStack.incStackSize）。若上报值达到
     * {@link Long#MAX_VALUE}，只要网络中还存在第二个来源（普通存储元件、另一个中枢），
     * 聚合结果即回绕为负数，导致电平维持器（如 AE2-PowerTools 的缓存指令器）等设备
     * 误判缺口并无限发起合成。取半可保证两个满额来源聚合后仍不溢出
     * （与 EMCInventoryHandler.MAX_TERMINAL_STACK 的既有约定一致）。</p>
     */
    /**
     * 聚合视图上报的数量上限：保留完整 long 语义。
     *
     * <p>AE2 的聚合缓存对同一物品做多次 {@code incStackSize/decStackSize}；
     * {@link com.github.aeddddd.ae2enhanced.mixin.late.ae2.MixinAEStackSaturation}
     * 已把它们改为饱和加减，多来源求和不会回绕成负数。超过 long 的精确值仍由
     * {@link HugeCount} 载体和终端精确快照承载，不能只靠 long 视图。</p>
     */
    public static final long AE2_VIEW_CAP = Long.MAX_VALUE;

    /** 超过 Long.MAX_VALUE 时截断为 Long.MAX_VALUE（提取结果等以请求量为天然上限的场景）。 */
    public long toLongSaturated() {
        return bigValue != null ? Long.MAX_VALUE : longValue;
    }

    /**
     * 聚合视图上报用截断：long 范围保持原值，超过 long 时饱和到 {@link Long#MAX_VALUE}。
     * 仅 getAvailableItems（网络存储列表）使用；提取结果仍用 {@link #toLongSaturated()}。
     */
    public long toLongViewCapped() {
        return toLongSaturated();
    }

    /** 是否超过 long 表示范围（替代旧代码的 compareTo(StorageConstants.LONG_MAX) > 0）。 */
    public boolean exceedsLong() {
        return bigValue != null;
    }

    public BigInteger toBigInteger() {
        return bigValue != null ? bigValue : BigInteger.valueOf(longValue);
    }

    /**
     * 序列化为 BigInteger 兼容的二进制补码大端字节数组.
     * 对同一数值，返回字节与 {@code new BigInteger(...).toByteArray()} 完全一致，
     * 保证磁盘格式（v1: sign 字节 + magnitude）前后兼容。
     */
    public byte[] toByteArray() {
        if (bigValue != null) {
            return bigValue.toByteArray();
        }
        long v = longValue;
        // 最小字节数：循环条件保证去掉前导零后最高字节的符号位仍为 0（正数语义）
        int len = 1;
        long tmp = v;
        while (tmp >>> 7 != 0) {
            tmp >>>= 8;
            len++;
        }
        byte[] out = new byte[len];
        for (int i = len - 1; i >= 0; i--) {
            out[i] = (byte) (v & 0xFF);
            v >>>= 8;
        }
        return out;
    }

    @Override
    public int compareTo(HugeCount other) {
        if (other == null) {
            return 1;
        }
        if (this.bigValue == null && other.bigValue == null) {
            return Long.compare(this.longValue, other.longValue);
        }
        return toBigInteger().compareTo(other.toBigInteger());
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof HugeCount && compareTo((HugeCount) obj) == 0;
    }

    @Override
    public int hashCode() {
        // 与 BigInteger.hashCode 保持一致，保证 long/BigInteger 两种表示同 hash
        return toBigInteger().hashCode();
    }

    @Override
    public String toString() {
        return bigValue != null ? bigValue.toString() : Long.toString(longValue);
    }
}

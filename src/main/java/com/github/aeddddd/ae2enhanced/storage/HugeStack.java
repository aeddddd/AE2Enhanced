package com.github.aeddddd.ae2enhanced.storage;

/** 资源键与精确数量的不可变二元组；数量为零允许存在，由 {@link HugeStock} 决定是否保留。 */
public final class HugeStack {

    private final ResourceKey key;
    private final HugeCount count;

    public HugeStack(ResourceKey key, HugeCount count) {
        if (key == null) {
            throw new IllegalArgumentException("资源键不能为 null");
        }
        if (count == null) {
            throw new IllegalArgumentException("数量不能为 null");
        }
        this.key = key;
        this.count = count;
    }

    public ResourceKey key() {
        return key;
    }

    public HugeCount count() {
        return count;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof HugeStack)) {
            return false;
        }
        HugeStack that = (HugeStack) other;
        return key.equals(that.key) && count.equals(that.count);
    }

    @Override
    public int hashCode() {
        return 31 * key.hashCode() + count.hashCode();
    }

    @Override
    public String toString() {
        return key + "x" + count;
    }
}

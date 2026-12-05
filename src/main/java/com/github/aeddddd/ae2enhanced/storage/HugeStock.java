package com.github.aeddddd.ae2enhanced.storage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;

/**
 * 以 {@link ResourceKey} 为键的精确库存快照.
 *
 * <p>不可变对象：所有变更返回新实例，零值条目不保留，负数由 {@link HugeCount} 拒绝。
 * 内部固定使用 {@link TreeMap}，保证 {@link #keys()} 与 {@link #asMap()} 的迭代顺序稳定。</p>
 */
public final class HugeStock {

    public static final HugeStock EMPTY = new HugeStock(new TreeMap<ResourceKey, HugeCount>());

    private final NavigableMap<ResourceKey, HugeCount> entries;

    private HugeStock(NavigableMap<ResourceKey, HugeCount> entries) {
        this.entries = Collections.unmodifiableNavigableMap(entries);
    }

    /** 复制源映射并丢弃零值条目；源映射之后的变化不影响本实例。 */
    public static HugeStock of(Map<ResourceKey, HugeCount> source) {
        if (source == null) {
            throw new IllegalArgumentException("库存映射不能为 null");
        }
        if (source.isEmpty()) {
            return EMPTY;
        }
        TreeMap<ResourceKey, HugeCount> copy = new TreeMap<>();
        for (Map.Entry<ResourceKey, HugeCount> entry : source.entrySet()) {
            ResourceKey key = entry.getKey();
            HugeCount count = entry.getValue();
            if (key == null) {
                throw new IllegalArgumentException("资源键不能为 null");
            }
            if (count == null) {
                throw new IllegalArgumentException("数量不能为 null: " + key);
            }
            if (!count.isZero()) {
                copy.put(key, count);
            }
        }
        return copy.isEmpty() ? EMPTY : new HugeStock(copy);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** 缺失键返回 null。 */
    public HugeCount get(ResourceKey key) {
        return key == null ? null : entries.get(key);
    }

    /** 缺失键返回 {@link HugeCount#ZERO}。 */
    public HugeCount getOrDefault(ResourceKey key) {
        HugeCount count = key == null ? null : entries.get(key);
        return count != null ? count : HugeCount.ZERO;
    }

    public boolean contains(ResourceKey key) {
        return key != null && entries.containsKey(key);
    }

    public int size() {
        return entries.size();
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /** 只读的键集合，顺序与 {@link TreeMap} 一致。 */
    public Set<ResourceKey> keys() {
        return entries.navigableKeySet();
    }

    /** 只读的有序视图；尝试修改会抛 {@link UnsupportedOperationException}。 */
    public Map<ResourceKey, HugeCount> asMap() {
        return entries;
    }

    /** 不可变的 {@link HugeStack} 列表，顺序与 {@link #asMap()} 一致。 */
    public List<HugeStack> stacks() {
        List<HugeStack> result = new ArrayList<>(entries.size());
        for (Map.Entry<ResourceKey, HugeCount> entry : entries.entrySet()) {
            result.add(new HugeStack(entry.getKey(), entry.getValue()));
        }
        return Collections.unmodifiableList(result);
    }

    public HugeStock add(ResourceKey key, HugeCount amount) {
        if (key == null) {
            throw new IllegalArgumentException("资源键不能为 null");
        }
        if (amount == null) {
            throw new IllegalArgumentException("数量不能为 null");
        }
        if (amount.isZero()) {
            return this;
        }
        HugeCount current = entries.get(key);
        return with(key, current == null ? amount : current.add(amount));
    }

    /** 逐键求和后并入本库存；同一键的精确值相加，不做截断。 */
    public HugeStock addAll(HugeStock other) {
        return merge(other);
    }

    /** 合并两个库存快照；同一键的数量相加，等同 {@link #addAll}。 */
    public HugeStock merge(HugeStock other) {
        if (other == null || other.isEmpty()) {
            return this;
        }
        if (isEmpty()) {
            return other;
        }
        TreeMap<ResourceKey, HugeCount> copy = new TreeMap<>(entries);
        for (Map.Entry<ResourceKey, HugeCount> entry : other.entries.entrySet()) {
            HugeCount current = copy.get(entry.getKey());
            copy.put(entry.getKey(), current == null ? entry.getValue() : current.add(entry.getValue()));
        }
        return new HugeStock(copy);
    }

    /**
     * 扣减指定键的数量；结果为零时移除该键。
     * 缺失键或扣减过量由 {@link HugeCount#subtract(HugeCount)} 抛 {@link IllegalArgumentException}。
     */
    public HugeStock subtract(ResourceKey key, HugeCount amount) {
        if (key == null) {
            throw new IllegalArgumentException("资源键不能为 null");
        }
        if (amount == null) {
            throw new IllegalArgumentException("数量不能为 null");
        }
        if (amount.isZero()) {
            return this;
        }
        HugeCount remaining = getOrDefault(key).subtract(amount);
        return with(key, remaining);
    }

    public HugeStock remove(ResourceKey key) {
        if (key == null || !entries.containsKey(key)) {
            return this;
        }
        TreeMap<ResourceKey, HugeCount> copy = new TreeMap<>(entries);
        copy.remove(key);
        return copy.isEmpty() ? EMPTY : new HugeStock(copy);
    }

    private HugeStock with(ResourceKey key, HugeCount count) {
        TreeMap<ResourceKey, HugeCount> copy = new TreeMap<>(entries);
        if (count.isZero()) {
            copy.remove(key);
        } else {
            copy.put(key, count);
        }
        return copy.isEmpty() ? EMPTY : new HugeStock(copy);
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof HugeStock && entries.equals(((HugeStock) other).entries);
    }

    @Override
    public int hashCode() {
        return entries.hashCode();
    }

    @Override
    public String toString() {
        return entries.toString();
    }

    /** 逐项累加的构建器；零值同样被丢弃。 */
    public static final class Builder {

        private final TreeMap<ResourceKey, HugeCount> entries = new TreeMap<>();

        private Builder() {
        }

        public Builder add(ResourceKey key, HugeCount amount) {
            if (key == null) {
                throw new IllegalArgumentException("资源键不能为 null");
            }
            if (amount == null) {
                throw new IllegalArgumentException("数量不能为 null");
            }
            if (amount.isZero()) {
                return this;
            }
            HugeCount current = entries.get(key);
            entries.put(key, current == null ? amount : current.add(amount));
            return this;
        }

        public HugeStock build() {
            return entries.isEmpty() ? EMPTY : new HugeStock(new TreeMap<>(entries));
        }
    }
}

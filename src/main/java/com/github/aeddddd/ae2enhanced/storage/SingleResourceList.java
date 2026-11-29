package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.config.FuzzyMode;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IItemList;

import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;

/**
 * 单一资源类型的 {@link IItemList} 实现.
 *
 * <p>资源无子类型，内部只维护一个堆叠实例（数量聚合、请求量分离）.</p>
 */
public class SingleResourceList<T extends IAEStack<T>> implements IItemList<T> {

    private final T stack;

    public SingleResourceList(T emptyStack) {
        this.stack = emptyStack;
    }

    @Override
    public void addStorage(T s) {
        if (s != null && s.isMeaningful()) {
            this.stack.incStackSize(s.getStackSize());
        }
    }

    @Override
    public void addCrafting(T s) {
        if (s != null && s.isMeaningful()) {
            this.stack.incCountRequestable(s.getCountRequestable());
        }
    }

    @Override
    public void addRequestable(T s) {
        addCrafting(s);
    }

    @Override
    public T getFirstItem() {
        return this.stack.isMeaningful() ? this.stack.copy() : null;
    }

    @Override
    public int size() {
        return this.stack.isMeaningful() ? 1 : 0;
    }

    @Override
    public Iterator<T> iterator() {
        return this.stack.isMeaningful()
                ? Collections.singletonList(this.stack.copy()).iterator()
                : Collections.emptyIterator();
    }

    @Override
    public void add(T s) {
        addStorage(s);
    }

    @Override
    public void resetStatus() {
        this.stack.setCountRequestable(0);
        this.stack.setCraftable(false);
    }

    @Override
    public T findPrecise(T item) {
        return this.stack.isMeaningful() ? this.stack.copy() : null;
    }

    @Override
    public Collection<T> findFuzzy(T input, FuzzyMode mode) {
        T first = getFirstItem();
        return first != null ? Collections.singletonList(first) : Collections.emptyList();
    }

    @Override
    public boolean isEmpty() {
        return !this.stack.isMeaningful();
    }
}

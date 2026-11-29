package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.config.AccessRestriction;
import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.IMEInventoryHandler;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.IMEMonitorHandlerReceiver;
import appeng.api.storage.IStorageChannel;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IItemList;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * 超维度仓储中枢的泛型存储适配器基类.
 *
 * 统一物品/流体/气体/源质四种存储类型的公共逻辑：
 * - injectItems / extractItems 的 SIMULATE/MODULATE 事务
 * - getAvailableItems / getStorageList 的遍历与数量转换
 * - recalcTotal / getTotalCount / isSafeMode 等状态查询
 * - Listener 管理与 postChange 通知
 *
 * 子类只需实现：
 * - {@link #createDescriptor(T)}：从 AE 堆叠构造描述符
 * - {@link #createResult(T, HugeCount)}：从请求堆叠 + 提取量构造结果
 * - {@link #getAETemplate(D)}：从描述符获取 AE 模板(stackSize=1)
 * - {@link #getChannel()}：返回对应的 IStorageChannel
 *
 * @param <T> AE 堆叠类型,如 IAEItemStack / IAEFluidStack / IAEGasStack / IAEEssentiaStack
 * @param <D> 描述符类型,如 ItemDescriptor / FluidDescriptor / GasDescriptor / EssentiaDescriptor
 */
public abstract class AbstractStorageAdapter<T extends IAEStack<T>, D extends Descriptor>
        implements IMEMonitor<T>, IMEInventoryHandler<T>, IStorageAdapter {

    protected final Map<D, HugeCount> storage = new ConcurrentHashMap<>();
    protected IStorageChannel<T> channel;
    protected final HyperdimensionalStorageFile file;
    protected final List<IMEMonitorHandlerReceiver<T>> listeners = new CopyOnWriteArrayList<>();
    protected final AtomicReference<HugeCount> totalCount = new AtomicReference<>(HugeCount.ZERO);
    private final Object localMutationLock = new Object();
    private final List<ChangeSubscription<T>> subscriptions = new CopyOnWriteArrayList<>();
    private volatile AttachmentToken legacyOnChange;
    private volatile AttachmentToken legacyPostChange;

    @Override
    public T injectItems(T input, Actionable type, IActionSource src) {
        if (file != null) file.awaitLoaded();
        if (input == null || input.getStackSize() <= 0) return null;
        if (isSectionSafeMode()) return input;
        if (type != Actionable.MODULATE) return null;
        D key = createDescriptor(input);
        if (key == null) return input;

        inMutation(() -> {
            HugeCount amount = HugeCount.of(input.getStackSize());
            HugeCount old = storage.get(key);
            HugeCount next = old == null ? amount : old.add(amount);
            storage.put(key, next);
            if (old == null) onDescriptorAdded(key);
            totalCount.updateAndGet(total -> total.add(amount));
            if (file != null) file.recordChangeLocked(getStorageSection(), key, next);
            return null;
        });
        if (hasChangeConsumers()) notifyPostChange(input.copy(), src);
        return null;
    }

    protected AbstractStorageAdapter(HyperdimensionalStorageFile file) {
        this.file = file;
    }

    // ---- 子类必须实现 ----

    /**
     * 从输入 AE 堆叠构造描述符,用于 Map 的 Key.
     */
    protected abstract D createDescriptor(T input);

    /**
     * 从请求堆叠和实际提取量构造结果堆叠.
     * 实现方式因类型而异：
     * - 物品/流体：通常通过 channel.createStack(...) 创建后设置 size
     * - 气体/源质：通常直接 request.copy() 后设置 size
     */
    protected abstract T createResult(T request, HugeCount amount);

    /**
     * 从描述符获取缓存的 AE 模板(stackSize=1).
     */
    protected abstract T getAETemplate(D descriptor);

    @Override
    public abstract IStorageChannel<T> getChannel();

    /**
     * 返回本适配器对应的存储分区，用于 section 级脏标记。
     */
    protected abstract StorageSection getStorageSection();

    // ---- 核心存储操作(通用实现) ----

    @Override
    public T extractItems(T request, Actionable type, IActionSource src) {
        if (file != null) file.awaitLoaded();
        if (request == null || request.getStackSize() <= 0) return null;
        if (isSectionSafeMode()) return null;
        D key = createDescriptor(request);
        if (key == null) return null;

        T result = inMutation(() -> {
            HugeCount requested = HugeCount.of(request.getStackSize());
            HugeCount available = storage.get(key);
            if (available == null) return null;
            HugeCount toExtract = available.min(requested);
            if (toExtract.isZero()) return null;
            if (type == Actionable.MODULATE) {
                HugeCount remaining = available.subtract(toExtract);
                if (remaining.isZero()) {
                    storage.remove(key);
                    onDescriptorRemoved(key);
                } else {
                    storage.put(key, remaining);
                }
                totalCount.updateAndGet(total -> total.subtract(toExtract));
                if (file != null) file.recordChangeLocked(getStorageSection(), key, remaining);
            }
            return createResult(request, toExtract);
        });
        if (result != null && type == Actionable.MODULATE && hasChangeConsumers()) {
            T change = request.copy();
            change.setStackSize(-result.getStackSize());
            notifyPostChange(change, src);
        }
        return result;
    }

    @Override
    public IItemList<T> getAvailableItems(IItemList<T> out) {
        if (file != null) file.awaitLoaded(); // 首加载闸门：避免终端/合成在加载窗口内看到空存储
        for (Map.Entry<D, HugeCount> entry : storage.entrySet()) {
            D desc = entry.getKey();
            if (desc instanceof PreservedDescriptor) continue;
            T aeStack = getAETemplate(desc);
            if (aeStack == null) continue;

            T copy = aeStack.copy();
            // 聚合视图上报封顶 AE2_VIEW_CAP：AE2 多来源聚合为裸 long 加法，
            // 上报满 long 会与第二个来源回绕为负数（详见 HugeCount.AE2_VIEW_CAP）
            copy.setStackSize(entry.getValue().toLongViewCapped());
            if (copy instanceof HugeStackView) {
                ((HugeStackView) copy).ae2e$setHugeCount(entry.getValue());
            }
            out.add(copy);
        }
        return out;
    }

    public void recalcTotal() {
        HugeCount sum = HugeCount.ZERO;
        for (Map.Entry<D, HugeCount> entry : storage.entrySet()) {
            if (!(entry.getKey() instanceof PreservedDescriptor)) {
                sum = sum.add(entry.getValue());
            }
        }
        totalCount.set(sum);
    }

    // ---- 状态查询(通用实现) ----

    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public AttachmentToken attachSubscriber(Runnable onChange, BiConsumer<?, IActionSource> postChange) {
        ChangeSubscription<T> subscription = new ChangeSubscription<>(onChange, (BiConsumer) postChange);
        subscriptions.add(subscription);
        return new AttachmentToken(() -> subscriptions.remove(subscription));
    }

    @Override
    public Map<D, HugeCount> getStorageMap() {
        return storage;
    }

    @Override
    public HugeCount getTotalCount() {
        return totalCount.get();
    }

    @Override
    public boolean isSafeMode() {
        return file != null && file.isSafeMode();
    }

    /**
     * 判断本适配器对应的分区是否处于安全模式（该分区加载失败或全局锁定）。
     * 按分区细化：某一分区加载失败只锁定该分区，不影响其他分区。
     */
    protected boolean isSectionSafeMode() {
        return file != null && file.isSectionFailed(getStorageSection());
    }

    @Override
    public AccessRestriction getAccess() {
        return AccessRestriction.READ_WRITE;
    }

    @Override
    public boolean isPrioritized(T input) {
        return false;
    }

    @Override
    public boolean canAccept(T input) {
        return true;
    }

    @Override
    public int getPriority() {
        return 0;
    }

    @Override
    public int getSlot() {
        return 0;
    }

    @Override
    public boolean validForPass(int i) {
        return true;
    }

    @Override
    public IItemList<T> getStorageList() {
        IItemList<T> list = channel.createList();
        return getAvailableItems(list);
    }

    @Override
    public void addListener(IMEMonitorHandlerReceiver<T> l, Object verificationToken) {
        listeners.add(l);
    }

    @Override
    public void removeListener(IMEMonitorHandlerReceiver<T> l) {
        listeners.remove(l);
    }

    @Override
    public void setOnChangeCallback(Runnable callback) {
        AttachmentToken previous = legacyOnChange;
        legacyOnChange = callback == null ? null : attachSubscriber(callback, null);
        if (previous != null) previous.close();
    }

    public void setPostChangeCallback(BiConsumer<T, IActionSource> callback) {
        AttachmentToken previous = legacyPostChange;
        legacyPostChange = callback == null ? null : attachSubscriber(null, callback);
        if (previous != null) previous.close();
    }

    protected final <R> R inMutation(Supplier<R> mutation) {
        if (file != null) return file.mutateAtomically(getStorageSection(), mutation);
        synchronized (localMutationLock) {
            return mutation.get();
        }
    }

    // ---- 索引 Hook（子类可覆盖） ----

    protected void onDescriptorAdded(D descriptor) {
    }

    protected void onDescriptorRemoved(D descriptor) {
    }

    // ---- 内部辅助 ----

    protected final boolean hasChangeConsumers() {
        return !listeners.isEmpty() || !subscriptions.isEmpty();
    }

    protected void notifyPostChange(T change, IActionSource src) {
        for (IMEMonitorHandlerReceiver<T> listener : listeners) {
            listener.postChange(this, SingleItemIterable.of(change), src);
        }
        for (ChangeSubscription<T> subscription : subscriptions) {
            if (subscription.postChange != null) subscription.postChange.accept(change, src);
            if (subscription.onChange != null) subscription.onChange.run();
        }
    }

    private static final class ChangeSubscription<T> {
        final Runnable onChange;
        final BiConsumer<T, IActionSource> postChange;

        ChangeSubscription(Runnable onChange, BiConsumer<T, IActionSource> postChange) {
            this.onChange = onChange;
            this.postChange = postChange;
        }
    }

    /**
     * 单元素不可变 Iterable，替代 {@link java.util.Collections#singletonList(Object)}，
     * 避免每次通知都创建 List 与 Iterator 对象。
     */
    private static final class SingleItemIterable<E> implements Iterable<E> {
        private final E item;

        private SingleItemIterable(E item) {
            this.item = item;
        }

        @SuppressWarnings("unchecked")
        static <E> SingleItemIterable<E> of(E item) {
            return new SingleItemIterable<>(item);
        }

        @Override
        public Iterator<E> iterator() {
            return new SingleItemIterator<>(item);
        }
    }

    private static final class SingleItemIterator<E> implements Iterator<E> {
        private final E item;
        private boolean hasNext = true;

        private SingleItemIterator(E item) {
            this.item = item;
        }

        @Override
        public boolean hasNext() {
            return hasNext;
        }

        @Override
        public E next() {
            if (!hasNext) {
                throw new java.util.NoSuchElementException();
            }
            hasNext = false;
            return item;
        }

        @Override
        public void remove() {
            throw new UnsupportedOperationException();
        }
    }
}

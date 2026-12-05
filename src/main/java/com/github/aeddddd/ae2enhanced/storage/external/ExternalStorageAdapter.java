package com.github.aeddddd.ae2enhanced.storage.external;

import appeng.api.config.AccessRestriction;
import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.IMEInventoryHandler;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.IMEMonitorHandlerReceiver;
import appeng.api.storage.IStorageChannel;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IItemList;
import com.github.aeddddd.ae2enhanced.storage.*;
import net.minecraft.nbt.NBTTagCompound;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * 外部存储通道适配器.
 * <p>
 * 当 Flux_Applied / Botania_Applie 等外部模组已注册对应资源的存储通道时,
 * 本适配器将超维度仓储中枢的 BigInteger 数量通过外部通道的 {@code createFromNBT} 转换为外部 AE 堆叠,
 * 从而参与到外部通道的 ME 网络存储体系中.
 * </p>
 * <p>
 * 由于外部通道的具体堆叠类型在编译期不可见,本类直接以原始类型实现
 * {@link IMEMonitor} 与 {@link IMEInventoryHandler},避免 AE2 泛型 API 对
 * {@code IAEStack<T extends IAEStack<T>>} 的自引用约束.
 * </p>
 *
 * @param <D> 描述符类型,如 {@link com.github.aeddddd.ae2enhanced.storage.EnergyDescriptor}
 */
@SuppressWarnings({"rawtypes", "unchecked"})
public class ExternalStorageAdapter<D extends Descriptor> implements IMEMonitor, IMEInventoryHandler, IStorageAdapter {

    protected final Map<D, HugeCount> storage = new ConcurrentHashMap<>();
    protected final IStorageChannel<?> channel;
    protected final HyperdimensionalStorageFile file;
    protected final List<IMEMonitorHandlerReceiver> listeners = new CopyOnWriteArrayList<>();
    protected final AtomicReference<HugeCount> totalCount = new AtomicReference<>(HugeCount.ZERO);
    protected final D descriptor;
    protected final String nbtKey;

    private final Object localMutationLock = new Object();
    private final List<ChangeSubscription> subscriptions = new CopyOnWriteArrayList<>();
    private volatile AttachmentToken legacyOnChange;
    private volatile AttachmentToken legacyPostChange;

    @Override
    public IAEStack injectItems(IAEStack input, Actionable type, IActionSource src) {
        if (file != null) file.awaitLoaded();
        if (input == null || input.getStackSize() <= 0) return null;
        if (file != null && file.isSectionFailed(getStorageSection())) return input;
        if (type != Actionable.MODULATE) return null;
        D key = createDescriptor(input);
        if (key == null) return input;

        inMutation(() -> {
            HugeCount amount = HugeCount.of(input.getStackSize());
            HugeCount old = storage.get(key);
            HugeCount next = old == null ? amount : old.add(amount);
            storage.put(key, next);
            totalCount.updateAndGet(total -> total.add(amount));
            if (file != null) file.recordChangeLocked(getStorageSection(), key, next);
            return null;
        });
        if (hasChangeConsumers()) {
            IAEStack change = createChangeStack(HugeCount.of(input.getStackSize()), true);
            if (change != null) notifyPostChange(change, src);
        }
        return null;
    }

    /**
     * 构造外部存储通道适配器.
     *
     * @param file       超维度仓储中枢持久化文件
     * @param channel    外部存储通道实例
     * @param nbtKey     用于 {@code createFromNBT} 的数量 NBT 键
     * @param descriptor 该资源类型的单例描述符
     */
    public ExternalStorageAdapter(HyperdimensionalStorageFile file, IStorageChannel<?> channel, String nbtKey, D descriptor) {
        this.file = file;
        this.channel = channel;
        this.nbtKey = nbtKey;
        this.descriptor = descriptor;
    }

    /**
     * 返回本适配器对应的存储分区，用于 section 级脏标记。
     */
    protected StorageSection getStorageSection() {
        if (descriptor instanceof EnergyDescriptor) {
            return StorageSection.ENERGY;
        }
        if (descriptor instanceof ManaDescriptor) {
            return StorageSection.MANA;
        }
        throw new IllegalStateException("Unsupported external storage descriptor: " + descriptor
            + "; add an explicit StorageSection mapping");
    }

    protected D createDescriptor(IAEStack input) {
        return descriptor;
    }

    protected IAEStack createResult(IAEStack request, HugeCount amount) {
        return createChannelStack(amount.toLongSaturated());
    }

    protected IAEStack getAETemplate(D descriptor) {
        return createChannelStack(1L);
    }

    /**
     * 创建当前外部通道类型的 AE 堆叠，数量使用 nbtKey 编码.
     */
    protected IAEStack createChannelStack(long size) {
        NBTTagCompound nbt = new NBTTagCompound();
        nbt.setLong(nbtKey, size);

        IAEStack result = ExternalStackFactory.createFromNBT(channel, nbt);
        if (result == null) {
            result = ExternalStackFactory.createStack(channel, size);
        }
        if (result != null) {
            result.setStackSize(size);
        }
        return result;
    }

    /**
     * 为变更通知创建带符号数量的通道堆叠.
     */
    protected IAEStack createChangeStack(HugeCount amount, boolean isInjection) {
        long size = amount.toLongSaturated();
        IAEStack stack = createChannelStack(size);
        if (stack != null) {
            stack.setStackSize(isInjection ? size : -size);
        }
        return stack;
    }

    @Override
    public IStorageChannel getChannel() {
        return channel;
    }

    @Override
    public IAEStack extractItems(IAEStack request, Actionable type, IActionSource src) {
        if (file != null) file.awaitLoaded();
        if (request == null || request.getStackSize() <= 0) return null;
        if (file != null && file.isSectionFailed(getStorageSection())) return null;
        D key = createDescriptor(request);
        if (key == null) return null;

        IAEStack result = inMutation(() -> {
            HugeCount requested = HugeCount.of(request.getStackSize());
            HugeCount available = storage.get(key);
            if (available == null) return null;
            HugeCount toExtract = available.min(requested);
            if (toExtract.isZero()) return null;
            if (type == Actionable.MODULATE) {
                HugeCount remaining = available.subtract(toExtract);
                if (remaining.isZero()) storage.remove(key);
                else storage.put(key, remaining);
                totalCount.updateAndGet(total -> total.subtract(toExtract));
                if (file != null) file.recordChangeLocked(getStorageSection(), key, remaining);
            }
            return createResult(request, toExtract);
        });
        if (result != null && type == Actionable.MODULATE && hasChangeConsumers()) {
            IAEStack change = createChangeStack(HugeCount.of(result.getStackSize()), false);
            if (change != null) notifyPostChange(change, src);
        }
        return result;
    }

    @Override
    public IItemList getAvailableItems(IItemList out) {
        if (file != null) file.awaitLoaded(); // 首加载闸门
        for (Map.Entry<D, HugeCount> entry : storage.entrySet()) {
            D desc = entry.getKey();
            if (desc instanceof com.github.aeddddd.ae2enhanced.storage.PreservedDescriptor) continue;
            IAEStack aeStack = getAETemplate(desc);
            if (aeStack == null) continue;

            IAEStack copy = aeStack.copy();
            // 聚合视图上报封顶 AE2_VIEW_CAP：AE2 多来源聚合为裸 long 加法，
            // 上报满 long 会与第二个来源回绕为负数（详见 HugeCount.AE2_VIEW_CAP）
            copy.setStackSize(entry.getValue().toLongViewCapped());
            out.add(copy);
        }
        return out;
    }

    @Override
    public AttachmentToken attachSubscriber(Runnable onChange, BiConsumer<?, IActionSource> postChange) {
        ChangeSubscription subscription = new ChangeSubscription(onChange, (BiConsumer) postChange);
        subscriptions.add(subscription);
        return new AttachmentToken(() -> subscriptions.remove(subscription));
    }

    @Override
    public AccessRestriction getAccess() {
        return AccessRestriction.READ_WRITE;
    }

    @Override
    public boolean isPrioritized(IAEStack input) {
        return false;
    }

    @Override
    public boolean canAccept(IAEStack input) {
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
    public IItemList getStorageList() {
        IItemList list = channel.createList();
        return getAvailableItems(list);
    }

    @Override
    public void addListener(IMEMonitorHandlerReceiver l, Object verificationToken) {
        listeners.add(l);
    }

    @Override
    public void removeListener(IMEMonitorHandlerReceiver l) {
        listeners.remove(l);
    }

    public void recalcTotal() {
        HugeCount sum = HugeCount.ZERO;
        for (HugeCount v : storage.values()) {
            sum = sum.add(v);
        }
        totalCount.set(sum);
    }

    public Map<D, HugeCount> getStorageMap() {
        return storage;
    }

    public HugeCount getTotalCount() {
        return totalCount.get();
    }

    public boolean isSafeMode() {
        return file != null && file.isSafeMode();
    }

    @Override
    public void setOnChangeCallback(Runnable callback) {
        AttachmentToken previous = legacyOnChange;
        legacyOnChange = callback == null ? null : attachSubscriber(callback, null);
        if (previous != null) previous.close();
    }

    public void setPostChangeCallback(BiConsumer<IAEStack, IActionSource> callback) {
        AttachmentToken previous = legacyPostChange;
        legacyPostChange = callback == null ? null : attachSubscriber(null, callback);
        if (previous != null) previous.close();
    }

    private <R> R inMutation(Supplier<R> mutation) {
        if (file != null) return file.mutateAtomically(getStorageSection(), mutation);
        synchronized (localMutationLock) {
            return mutation.get();
        }
    }

    private boolean hasChangeConsumers() {
        return !listeners.isEmpty() || !subscriptions.isEmpty();
    }

    protected void notifyPostChange(IAEStack change, IActionSource src) {
        for (IMEMonitorHandlerReceiver listener : listeners) {
            listener.postChange(this, SingleItemIterable.of(change), src);
        }
        for (ChangeSubscription subscription : subscriptions) {
            if (subscription.postChange != null) subscription.postChange.accept(change, src);
            if (subscription.onChange != null) subscription.onChange.run();
        }
    }

    private static final class ChangeSubscription {
        final Runnable onChange;
        final BiConsumer<IAEStack, IActionSource> postChange;

        ChangeSubscription(Runnable onChange, BiConsumer<IAEStack, IActionSource> postChange) {
            this.onChange = onChange;
            this.postChange = postChange;
        }
    }

    /**
     * 单元素不可变 Iterable.
     */
    private static final class SingleItemIterable<E> implements Iterable<E> {
        private final E item;

        private SingleItemIterable(E item) {
            this.item = item;
        }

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

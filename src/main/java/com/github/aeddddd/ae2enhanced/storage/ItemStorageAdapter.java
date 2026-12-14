package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.AEApi;
import appeng.api.storage.IStorageChannel;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import net.minecraft.item.ItemStack;
import java.util.Map;

/** 超维度物品存储适配器；终端查询与网络订阅由容器级 TerminalQueryService 持有。 */
public class ItemStorageAdapter extends AbstractStorageAdapter<IAEItemStack, ItemDescriptor>
        implements HugeStockSource, HugeStockView {

    public ItemStorageAdapter(HyperdimensionalStorageFile file) {
        super(file);
        this.channel = AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
        file.load(storage);
        file.registerPostLoadHook(this::recalcTotal);
    }

    @Override
    protected StorageSection getStorageSection() {
        return StorageSection.ITEM;
    }

    @Override
    protected ItemDescriptor createDescriptor(IAEItemStack input) {
        ItemStack definition = input.getDefinition();
        return new ItemDescriptor(definition != null ? definition : input.createItemStack());
    }

    @Override
    protected IAEItemStack createResult(IAEItemStack request, HugeCount amount) {
        IAEItemStack result = ((IItemStorageChannel) channel).createStack(request.createItemStack());
        if (result == null) return null;
        result.setStackSize(amount.toLongSaturated());
        return result;
    }

    @Override
    protected IAEItemStack getAETemplate(ItemDescriptor descriptor) {
        return descriptor.getAETemplate((IItemStorageChannel) channel);
    }

    @Override
    public IStorageChannel<IAEItemStack> getChannel() {
        return (IStorageChannel<IAEItemStack>) channel;
    }

    public Map<ItemDescriptor, HugeCount> hugeStockSnapshotForTest() {
        if (file != null) file.awaitLoaded();
        Map<ItemDescriptor, HugeCount> snapshot = new java.util.LinkedHashMap<>();
        // storage 的键是擦除后的 Map：未知条目会塞入 PreservedDescriptor，
        // 直接按 ItemDescriptor 迭代会抛 ClassCastException，这里按 Object 过滤.
        for (Map.Entry<Object, HugeCount> entry : rawEntries()) {
            if (!(entry.getKey() instanceof ItemDescriptor)) {
                continue;
            }
            snapshot.put((ItemDescriptor) entry.getKey(), entry.getValue());
        }
        return java.util.Collections.unmodifiableMap(snapshot);
    }

    @Override
    public HugeStock snapshot() {
        if (file != null) file.awaitLoaded();
        try {
            return readSnapshot(() -> {});
        } catch (InterruptedException impossible) {
            throw new AssertionError(impossible);
        }
    }

    @Override
    public HugeStock snapshot(Checkpoint checkpoint) throws InterruptedException {
        if (checkpoint == null) return snapshot();
        if (file != null) file.awaitLoaded(checkpoint);
        return readSnapshot(checkpoint);
    }

    private HugeStock readSnapshot(Checkpoint checkpoint) throws InterruptedException {
        HugeStock.Builder builder = HugeStock.builder();
        int visited = 0;
        for (Map.Entry<Object, HugeCount> entry : rawEntries()) {
            if ((visited++ & 255) == 0) checkpoint.check();
            if (!(entry.getKey() instanceof ItemDescriptor)) {
                continue;
            }
            if (entry.getValue().isZero()) {
                continue;
            }
            builder.add(ResourceKey.of(((ItemDescriptor) entry.getKey()).toItemStack()), entry.getValue());
        }
        return builder.build();
    }

    @SuppressWarnings("unchecked")
    private java.util.Set<Map.Entry<Object, HugeCount>> rawEntries() {
        // 保留条目（PreservedDescriptor）不可映射为物品，必须在读取前过滤.
        return ((Map<Object, HugeCount>) (Map<?, ?>) storage).entrySet();
    }

    @Override
    public HugeCount stock(ResourceKey key) {
        if (key == null) {
            return HugeCount.ZERO;
        }
        if (file != null) file.awaitLoaded();
        if (isSectionSafeMode()) {
            return HugeCount.ZERO;
        }
        return storage.getOrDefault(key.descriptor(), HugeCount.ZERO);
    }

    @Override
    public HugeCount extract(ResourceKey key, HugeCount amount,
            appeng.api.config.Actionable mode, appeng.api.networking.security.IActionSource source) {
        IAEItemStack template = templateFor(key);
        return template == null ? HugeCount.ZERO : extractStock(template, amount, mode, source);
    }

    @Override
    public HugeCount inject(ResourceKey key, HugeCount amount,
            appeng.api.networking.security.IActionSource source) {
        IAEItemStack template = templateFor(key);
        return template == null ? amount : injectStock(template, amount, source);
    }

    private IAEItemStack templateFor(ResourceKey key) {
        return key == null ? null : HugeProjection.toStack(key, HugeCount.of(1L),
                (IItemStorageChannel) channel, HugeProjection.Mode.SINGLE_OPERATION);
    }

    @Override
    public HugeCount stock(IAEItemStack template) {
        if (file != null) file.awaitLoaded();
        if (template == null || isSectionSafeMode()) return HugeCount.ZERO;
        ItemDescriptor key = createDescriptor(template);
        return key == null ? HugeCount.ZERO : storage.getOrDefault(key, HugeCount.ZERO);
    }

    @Override
    public HugeCount extractStock(IAEItemStack template, HugeCount amount,
            appeng.api.config.Actionable mode, appeng.api.networking.security.IActionSource source) {
        if (file != null) file.awaitLoaded();
        if (template == null || amount == null || amount.isZero() || isSectionSafeMode()) return HugeCount.ZERO;
        ItemDescriptor key = createDescriptor(template);
        if (key == null) return HugeCount.ZERO;
        HugeCount extracted = inMutation(() -> {
            HugeCount current = storage.getOrDefault(key, HugeCount.ZERO);
            HugeCount actual = current.min(amount);
            if (mode == appeng.api.config.Actionable.MODULATE && !actual.isZero()) {
                HugeCount remaining = current.subtract(actual);
                if (remaining.isZero()) {
                    storage.remove(key);
                    onDescriptorRemoved(key);
                } else {
                    storage.put(key, remaining);
                }
                totalCount.updateAndGet(total -> total.subtract(actual));
                if (file != null) file.recordChangeLocked(getStorageSection(), key, remaining);
            }
            return actual;
        });
        if (mode == appeng.api.config.Actionable.MODULATE && !extracted.isZero() && hasChangeConsumers()) {
            IAEItemStack change = template.copy();
            change.setStackSize(-extracted.toLongViewCapped());
            notifyPostChange(change, source);
        }
        return extracted;
    }

    @Override
    public HugeCount injectStock(IAEItemStack template, HugeCount amount,
            appeng.api.networking.security.IActionSource source) {
        if (file != null) file.awaitLoaded();
        if (amount == null || amount.isZero()) return HugeCount.ZERO;
        if (template == null || isSectionSafeMode()) return amount;
        ItemDescriptor key = createDescriptor(template);
        if (key == null) return amount;
        inMutation(() -> {
            HugeCount previous = storage.get(key);
            HugeCount next = previous == null ? amount : previous.add(amount);
            storage.put(key, next);
            if (previous == null) onDescriptorAdded(key);
            totalCount.updateAndGet(total -> total.add(amount));
            if (file != null) file.recordChangeLocked(getStorageSection(), key, next);
            return null;
        });
        if (hasChangeConsumers()) {
            IAEItemStack change = template.copy();
            change.setStackSize(amount.toLongViewCapped());
            notifyPostChange(change, source);
        }
        return HugeCount.ZERO;
    }
}

package com.github.aeddddd.ae2enhanced.integration.drawer.sd;

import appeng.api.config.AccessRestriction;
import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.integration.drawer.IDrawerIndexAdapter;
import com.jaquadro.minecraft.storagedrawers.api.capabilities.IItemRepository;
import com.jaquadro.minecraft.storagedrawers.api.storage.IDrawer;
import com.jaquadro.minecraft.storagedrawers.api.storage.IDrawerGroup;
import com.jaquadro.minecraft.storagedrawers.block.tile.TileEntityController;
import com.jaquadro.minecraft.storagedrawers.util.ItemMetaCollectionRegistry;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.NonNullList;

import java.lang.reflect.Field;
import java.util.Collection;
import java.util.Map;
import java.util.Set;

/**
 * StorageDrawers Hash 索引适配器, 包装 {@link IItemRepository}. 对 TileEntityController
 * 利用内置的 drawerPrimaryLookup Hash 索引加速 {@link #getAvailableItems}, 跳过空槽位遍历.
 * 所有反射和类加载风险封装在本类内部, 外部调用者无需考虑 NPE.
 */
public class StorageDrawersAdapter implements IDrawerIndexAdapter {

    private final IItemRepository repository;
    private final IItemStorageChannel channel;
    private final TileEntityController controller;
    private final Object lookup;

    // SlotRecord 反射缓存
    private static final Field SLOT_RECORD_GROUP_FIELD;
    private static final Field SLOT_RECORD_SLOT_FIELD;

    static {
        Field groupField = null;
        Field slotField = null;
        try {
            Class<?> clazz = Class.forName("com.jaquadro.minecraft.storagedrawers.block.tile.TileEntityController$SlotRecord");
            groupField = clazz.getDeclaredField("group");
            groupField.setAccessible(true);
            slotField = clazz.getDeclaredField("slot");
            slotField.setAccessible(true);
        } catch (Exception ignored) {}
        SLOT_RECORD_GROUP_FIELD = groupField;
        SLOT_RECORD_SLOT_FIELD = slotField;
    }

    public StorageDrawersAdapter(IItemRepository repository, TileEntity tile, IItemStorageChannel channel) {
        this.repository = repository;
        this.channel = channel;
        if (tile instanceof TileEntityController) {
            this.controller = (TileEntityController) tile;
            Object lk = null;
            try {
                Field lookupField = TileEntityController.class.getDeclaredField("drawerPrimaryLookup");
                lookupField.setAccessible(true);
                lk = lookupField.get(this.controller);
            } catch (Exception ignored) {}
            this.lookup = lk;
        } else {
            this.controller = null;
            this.lookup = null;
        }
    }

    @Override
    public IAEItemStack injectItems(IAEItemStack input, Actionable type, IActionSource src) {
        if (input == null || input.getStackSize() <= 0) {
            return null;
        }
        ItemStack stack = input.getDefinition().copy();
        stack.setCount((int) Math.min(input.getStackSize(), Integer.MAX_VALUE));
        ItemStack remaining = this.repository.insertItem(stack, type == Actionable.SIMULATE);
        if (remaining == stack) {
            return input;
        }
        if (remaining.isEmpty()) {
            return null;
        }
        IAEItemStack result = input.copy();
        result.setStackSize(remaining.getCount());
        return result;
    }

    @Override
    public IAEItemStack extractItems(IAEItemStack request, Actionable mode, IActionSource src) {
        if (request == null || request.getStackSize() <= 0) {
            return null;
        }
        int amount = (int) Math.min(request.getStackSize(), Integer.MAX_VALUE);
        ItemStack extracted = this.repository.extractItem(request.getDefinition(), amount, mode == Actionable.SIMULATE);
        if (extracted.isEmpty()) {
            return null;
        }
        IAEItemStack result = AEItemStack.fromItemStack(extracted);
        if (result != null) {
            result.setStackSize(extracted.getCount());
        }
        return result;
    }

    @Override
    public IItemList<IAEItemStack> getAvailableItems(IItemList<IAEItemStack> out) {
        Set<Map.Entry<Item, Map<Integer, Collection<?>>>> lookupEntries = this.primaryLookupEntries();
        if (lookupEntries != null) {
            int sizeBefore = out.size();
            try {
                this.collectLookupEntries(lookupEntries, out);
                return out;
            } catch (Exception ignored) {
                // 反射读取失败: 已写入部分时直接使用局部结果, 避免与默认路径重复累加
                if (out.size() != sizeBefore) {
                    return out;
                }
            }
        }
        return this.collectRepositoryItems(out);
    }

    /**
     * drawerPrimaryLookup 是 StorageDrawers 的 ItemMetaCollectionRegistry, 其 entrySet() 直接
     * 返回底层 {@code Map<Item, Map<Integer, Collection<SlotRecord>>>} 的 entrySet, 因此可以按普通
     * Map 迭代, 不需要反射 invoke entrySet().
     */
    @SuppressWarnings("unchecked")
    private Set<Map.Entry<Item, Map<Integer, Collection<?>>>> primaryLookupEntries() {
        if (!(this.lookup instanceof ItemMetaCollectionRegistry)
                || SLOT_RECORD_GROUP_FIELD == null || SLOT_RECORD_SLOT_FIELD == null) {
            return null;
        }
        Set<?> entries = ((ItemMetaCollectionRegistry<?>) this.lookup).entrySet();
        return (Set<Map.Entry<Item, Map<Integer, Collection<?>>>>) entries;
    }

    /**
     * 逐槽位把抽屉内容累加进 out, 由 {@link IItemList#add} 按 Item+meta+NBT 完成合并,
     * 不再手写分组表, 也不逐格复制原型 (createStack 内部按 count=1 的副本注册).
     */
    private void collectLookupEntries(Set<Map.Entry<Item, Map<Integer, Collection<?>>>> lookupEntries,
                                      IItemList<IAEItemStack> out) throws IllegalAccessException {
        for (Map.Entry<Item, Map<Integer, Collection<?>>> itemEntry : lookupEntries) {
            Item item = itemEntry.getKey();
            Map<Integer, Collection<?>> metaEntries = itemEntry.getValue();
            if (item == null || metaEntries == null) {
                continue;
            }
            for (Map.Entry<Integer, Collection<?>> metaEntry : metaEntries.entrySet()) {
                Collection<?> records = metaEntry.getValue();
                if (records == null) {
                    continue;
                }
                for (Object record : records) {
                    this.collectDrawer(item, metaEntry.getKey(), record, out);
                }
            }
        }
    }

    private void collectDrawer(Item item, Integer meta, Object record, IItemList<IAEItemStack> out)
            throws IllegalAccessException {
        IDrawerGroup group = (IDrawerGroup) SLOT_RECORD_GROUP_FIELD.get(record);
        if (group == null) {
            return;
        }
        IDrawer drawer = group.getDrawer(SLOT_RECORD_SLOT_FIELD.getInt(record));
        if (drawer == null || !drawer.isEnabled() || drawer.isEmpty()) {
            return;
        }
        long count = drawer.getStoredItemCount();
        if (count <= 0) {
            return;
        }
        ItemStack prototype = drawer.getStoredItemPrototype();
        if (prototype == null || prototype.isEmpty()) {
            prototype = new ItemStack(item, 1, meta == null ? 0 : meta);
        }
        IAEItemStack aeStack = this.channel.createStack(prototype);
        if (aeStack != null) {
            aeStack.setStackSize(count);
            out.add(aeStack);
        }
    }

    private IItemList<IAEItemStack> collectRepositoryItems(IItemList<IAEItemStack> out) {
        NonNullList<IItemRepository.ItemRecord> records = this.repository.getAllItems();
        for (IItemRepository.ItemRecord record : records) {
            if (record == null || record.itemPrototype == null) continue;
            IAEItemStack aeStack = this.channel.createStack(record.itemPrototype);
            if (aeStack != null) {
                aeStack.setStackSize(record.count);
                out.add(aeStack);
            }
        }
        return out;
    }

    @Override
    public AccessRestriction getAccess() {
        return AccessRestriction.READ_WRITE;
    }

    @Override
    public boolean isPrioritized(IAEItemStack input) {
        return false;
    }

    @Override
    public boolean canAccept(IAEItemStack input) {
        if (input == null) {
            return false;
        }
        return this.repository.getRemainingItemCapacity(input.getDefinition()) > 0;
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
    public boolean validForPass(int pass) {
        return true;
    }
}

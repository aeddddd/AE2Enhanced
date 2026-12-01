package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStockSource;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.Constants;

import java.util.*;

/** CPU 的精确物品库存；类型数决定内存规模，而不是订单的十进制位数。 */
public final class HugeCpuInventory implements HugeStockSource {
    public static final int MAX_ENTRY_BYTES = 256;
    public static final int MAX_ENTRIES = 4096;
    private final Map<ResourceKey, HugeCount> contents = new TreeMap<>();
    private final List<NBTTagCompound> preservedEntries = new ArrayList<>();
    private NBTTagCompound unknownRoot = new NBTTagCompound();

    @Override
    public HugeCount stock(IAEItemStack template) {
        ResourceKey key = ResourceKey.from(template);
        return key == null ? HugeCount.ZERO : contents.getOrDefault(key, HugeCount.ZERO);
    }

    @Override
    public HugeCount extractStock(IAEItemStack template, HugeCount amount, Actionable mode,
            IActionSource source) {
        ResourceKey key = ResourceKey.from(template);
        if (key == null || amount == null || amount.isZero()) return HugeCount.ZERO;
        HugeCount current = contents.getOrDefault(key, HugeCount.ZERO);
        HugeCount extracted = current.min(amount);
        if (mode == Actionable.MODULATE && !extracted.isZero()) {
            HugeCount remaining = current.subtract(extracted);
            if (remaining.isZero()) contents.remove(key);
            else contents.put(key, remaining);
        }
        return extracted;
    }

    @Override
    public HugeCount injectStock(IAEItemStack template, HugeCount amount, IActionSource source) {
        ResourceKey key = ResourceKey.from(template);
        if (key == null) return amount;
        if (amount == null || amount.isZero()) return HugeCount.ZERO;
        contents.merge(key, amount, HugeCount::add);
        return HugeCount.ZERO;
    }

    public boolean isEmpty() {
        return contents.isEmpty() && preservedEntries.isEmpty();
    }

    public void mergeFrom(HugeCpuInventory other) {
        if (other == null) {
            return;
        }
        for (Map.Entry<ResourceKey, HugeCount> entry : other.contents.entrySet()) {
            contents.merge(entry.getKey(), entry.getValue(), HugeCount::add);
        }
        preservedEntries.addAll(other.preservedEntries);
    }

    public Map<ResourceKey, HugeCount> snapshot() {
        return Collections.unmodifiableMap(new TreeMap<>(contents));
    }

    public NBTTagCompound writeNbt() {
        NBTTagCompound root = unknownRoot.copy();
        root.setInteger("ae2eHugeCpuVersion", 1);
        NBTTagList entries = new NBTTagList();
        for (Map.Entry<ResourceKey, HugeCount> entry : contents.entrySet()) {
            NBTTagCompound item = new NBTTagCompound();
            ItemStack stack = entry.getKey().toItemStack();
            stack.writeToNBT(item);
            item.setInteger("Count", 1);
            item.setByteArray("HugeAmount", entry.getValue().toByteArray());
            entries.appendTag(item);
        }
        for (NBTTagCompound preserved : preservedEntries) entries.appendTag(preserved.copy());
        root.setTag("HugeInventory", entries);
        return root;
    }

    public void readNbt(NBTTagCompound root) {
        contents.clear();
        preservedEntries.clear();
        unknownRoot = root.copy();
        unknownRoot.removeTag("ae2eHugeCpuVersion");
        unknownRoot.removeTag("HugeInventory");
        if (root.getInteger("ae2eHugeCpuVersion") != 1) {
            throw new IllegalArgumentException("未知 Huge CPU 库存版本");
        }
        NBTTagList entries = root.getTagList("HugeInventory", Constants.NBT.TAG_COMPOUND);
        if (entries.tagCount() > MAX_ENTRIES) throw new IllegalArgumentException("Huge CPU 库存条目超限");
        for (int i = 0; i < entries.tagCount(); i++) {
            NBTTagCompound item = entries.getCompoundTagAt(i);
            byte[] amount = item.getByteArray("HugeAmount");
            if (amount.length == 0 || amount.length > MAX_ENTRY_BYTES) {
                throw new IllegalArgumentException("Huge CPU 数量长度非法");
            }
            HugeCount count = HugeCount.fromByteArray(amount);
            ItemStack stack = new ItemStack(item);
            if (stack.isEmpty()) {
                preservedEntries.add(item.copy());
            } else {
                contents.merge(ResourceKey.of(stack), count, HugeCount::add);
            }
        }
    }

    public List<NBTTagCompound> preservedEntriesForTest() {
        List<NBTTagCompound> result = new ArrayList<>();
        for (NBTTagCompound entry : preservedEntries) result.add(entry.copy());
        return Collections.unmodifiableList(result);
    }
}

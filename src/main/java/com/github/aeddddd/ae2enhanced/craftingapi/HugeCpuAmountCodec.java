package com.github.aeddddd.ae2enhanced.craftingapi;

import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.Constants;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/** 供执行与恢复两侧共用的 Huge 数量映射 codec。 */
public final class HugeCpuAmountCodec {
    public static final int MAX_ENTRY_BYTES = 256;
    public static final int MAX_ENTRIES = 4096;

    private HugeCpuAmountCodec() {
    }

    public static NBTTagList write(Map<ResourceKey, HugeCount> amounts) {
        validateForWrite(amounts);
        NBTTagList list = new NBTTagList();
        for (Map.Entry<ResourceKey, HugeCount> entry : amounts.entrySet()) {
            NBTTagCompound item = new NBTTagCompound();
            entry.getKey().toItemStack().writeToNBT(item);
            item.setInteger("Count", 1);
            item.setByteArray("HugeAmount", entry.getValue().toByteArray());
            list.appendTag(item);
        }
        return list;
    }

    public static void validateForWrite(Map<ResourceKey, HugeCount> amounts) {
        if (amounts == null || amounts.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("Huge 数量条目数不可持久化: " + (amounts == null ? "null" : amounts.size()));
        }
        for (Map.Entry<ResourceKey, HugeCount> entry : amounts.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null || entry.getValue().isZero()) {
                throw new IllegalArgumentException("Huge 数量条目缺少资源或数量");
            }
            validateAmountForWrite(entry.getValue());
        }
    }

    public static void validateAmountForWrite(HugeCount amount) {
        if (amount == null || amount.toByteArray().length > MAX_ENTRY_BYTES) {
            throw new IllegalArgumentException("Huge 数量编码超过 " + MAX_ENTRY_BYTES + " 字节");
        }
    }

    public static Map<ResourceKey, HugeCount> read(NBTTagCompound data, String key) {
        if (data == null || !data.hasKey(key)) {
            return Collections.emptyMap();
        }
        if (!data.hasKey(key, 9)) {
            return null;
        }
        NBTTagList list = data.getTagList(key, Constants.NBT.TAG_COMPOUND);
        if (list.tagCount() > MAX_ENTRIES) {
            return null;
        }
        Map<ResourceKey, HugeCount> result = new TreeMap<>();
        for (int i = 0; i < list.tagCount(); i++) {
            NBTTagCompound entry = list.getCompoundTagAt(i);
            byte[] bytes = entry.getByteArray("HugeAmount");
            if (bytes.length == 0 || bytes.length > MAX_ENTRY_BYTES) {
                return null;
            }
            try {
                HugeCount count = HugeCount.fromByteArray(bytes);
                ItemStack stack = new ItemStack(entry);
                if (count.isZero() || stack.isEmpty()) {
                    return null;
                }
                ResourceKey resource = ResourceKey.of(stack);
                if (result.put(resource, count) != null) {
                    return null;
                }
            } catch (RuntimeException exception) {
                return null;
            }
        }
        return result;
    }
}

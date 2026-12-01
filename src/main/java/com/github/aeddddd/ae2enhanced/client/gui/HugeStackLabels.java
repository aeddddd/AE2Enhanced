package com.github.aeddddd.ae2enhanced.client.gui;

import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.network.packet.PacketTerminalHugeResult;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import com.github.aeddddd.ae2enhanced.storage.ItemDescriptor;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 当前渲染帧内超 long 数量的客户端索引。
 *
 * <p>绘制物品时记录精确值，Tooltip 阶段按资源身份回查；只保存超过 long 的条目，
 * 不缓存分页或业务状态。</p>
 */
public final class HugeStackLabels {

    private static final int MAX_CACHED_DESCRIPTORS = 4096;
    private static final Map<ItemDescriptor, HugeCount> LABELS = new HashMap<>();
    private static final Map<ItemDescriptor, HugeCount> SESSION = new HashMap<>();
    // AEItemStack.getDefinition() 返回共享定义对象，按引用复用描述符（含 NBT 拷贝），
    // 避免每帧 × 每个可见物品重复构造 ItemDescriptor。
    private static final Map<ItemStack, ItemDescriptor> DESCRIPTORS =
            new LinkedHashMap<ItemStack, ItemDescriptor>(64, 0.75F, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<ItemStack, ItemDescriptor> eldest) {
                    return size() > MAX_CACHED_DESCRIPTORS;
                }
            };
    private static int sessionWindow = Integer.MIN_VALUE;

    private HugeStackLabels() {
    }

    /** 每帧绘制开始时清空，避免上一界面的精确值泄漏到其它界面。 */
    public static void beginFrame() {
        LABELS.clear();
    }

    public static void remember(IAEItemStack stack) {
        if (!(stack instanceof HugeStackView)) {
            return;
        }
        HugeCount count = ((HugeStackView) stack).ae2e$hugeCount();
        boolean huge = count != null && count.exceedsLong();
        // 非超 long 条目只需撤销可能的旧值；beginFrame 已清空时无需再建描述符。
        if (!huge && LABELS.isEmpty()) {
            return;
        }
        ItemStack definition = stack.getDefinition();
        if (definition == null || definition.isEmpty()) {
            return;
        }
        ItemDescriptor key = descriptorOf(definition);
        if (huge) {
            LABELS.put(key, count);
        } else {
            LABELS.remove(key);
        }
    }

    /** 服务端按窗口会话下发的精确值；窗口变化时清空。 */
    public static void acceptSession(int windowId, List<PacketTerminalHugeResult.Entry> entries) {
        if (windowId != sessionWindow) {
            SESSION.clear();
            sessionWindow = windowId;
        }
        for (PacketTerminalHugeResult.Entry entry : entries) {
            ItemStack definition = entry.stack().getDefinition();
            if (definition != null && !definition.isEmpty()) {
                SESSION.put(descriptorOf(definition), entry.count());
            }
        }
    }

    public static boolean hasSession() {
        return !SESSION.isEmpty();
    }

    public static void clearSession() {
        SESSION.clear();
        sessionWindow = Integer.MIN_VALUE;
    }

    public static HugeCount lookup(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        ItemDescriptor key = descriptorOf(stack);
        HugeCount count = LABELS.get(key);
        return count != null ? count : SESSION.get(key);
    }

    private static ItemDescriptor descriptorOf(ItemStack definition) {
        ItemDescriptor descriptor = DESCRIPTORS.get(definition);
        // 同一个 ItemStack 对象可能被复用并改写 NBT（如悬停槽位），命中后必须按当前定义校验。
        if (descriptor != null && !sameDefinition(descriptor, definition)) {
            DESCRIPTORS.remove(definition);
            descriptor = null;
        }
        if (descriptor == null) {
            descriptor = new ItemDescriptor(definition);
            DESCRIPTORS.put(definition, descriptor);
        }
        return descriptor;
    }

    private static boolean sameDefinition(ItemDescriptor descriptor, ItemStack stack) {
        if (descriptor.getItem() != stack.getItem() || descriptor.getMeta() != stack.getMetadata()) {
            return false;
        }
        NBTTagCompound nbt = stack.getTagCompound();
        NBTTagCompound cached = descriptor.getNbtRaw();
        return nbt == null ? cached == null : nbt.equals(cached);
    }
}

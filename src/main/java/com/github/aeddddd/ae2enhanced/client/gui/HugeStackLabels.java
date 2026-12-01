package com.github.aeddddd.ae2enhanced.client.gui;

import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.network.packet.PacketTerminalHugeResult;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import com.github.aeddddd.ae2enhanced.storage.ItemDescriptor;
import net.minecraft.item.ItemStack;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 当前渲染帧内超 long 数量的客户端索引。
 *
 * <p>绘制物品时记录精确值，Tooltip 阶段按资源身份回查；只保存超过 long 的条目，
 * 不缓存分页或业务状态。</p>
 */
public final class HugeStackLabels {

    private static final Map<ItemDescriptor, HugeCount> LABELS = new HashMap<>();
    private static final Map<ItemDescriptor, HugeCount> SESSION = new HashMap<>();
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
        ItemStack definition = stack.getDefinition();
        if (definition == null || definition.isEmpty()) {
            return;
        }
        ItemDescriptor key = new ItemDescriptor(definition);
        HugeCount count = ((HugeStackView) stack).ae2e$hugeCount();
        if (count == null || !count.exceedsLong()) {
            LABELS.remove(key);
        } else {
            LABELS.put(key, count);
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
                SESSION.put(new ItemDescriptor(definition), entry.count());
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
        ItemDescriptor key = new ItemDescriptor(stack);
        HugeCount count = LABELS.get(key);
        return count != null ? count : SESSION.get(key);
    }
}

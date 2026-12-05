package com.github.aeddddd.ae2enhanced.client.gui;

import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import net.minecraft.item.ItemStack;

import java.util.LinkedHashMap;
import java.util.Map;

/** 终端精确库存快照；同一窗口按 snapshotId 整体替换，旧代际直接丢弃。 */
public final class HugeStockClientCache {

    private static final Map<ResourceKey, HugeCount> ENTRIES = new LinkedHashMap<>();
    private static int windowId = Integer.MIN_VALUE;
    private static int snapshotId = Integer.MIN_VALUE;
    private static boolean truncated;

    private HugeStockClientCache() {
    }

    public static void accept(int window, int snapshot, boolean truncatedFlag,
            Map<ResourceKey, HugeCount> entries) {
        if (window != windowId) {
            windowId = window;
            snapshotId = Integer.MIN_VALUE;
        }
        if (snapshot <= snapshotId) {
            return;
        }
        snapshotId = snapshot;
        truncated = truncatedFlag;
        ENTRIES.clear();
        if (entries != null) {
            ENTRIES.putAll(entries);
        }
    }

    public static HugeCount lookup(ItemStack definition) {
        if (definition == null || definition.isEmpty()) {
            return null;
        }
        return ENTRIES.get(ResourceKey.of(definition));
    }

    public static boolean hasData() {
        return !ENTRIES.isEmpty();
    }

    public static boolean isTruncated() {
        return truncated;
    }

    public static void clear() {
        ENTRIES.clear();
        windowId = Integer.MIN_VALUE;
        snapshotId = Integer.MIN_VALUE;
        truncated = false;
    }
}

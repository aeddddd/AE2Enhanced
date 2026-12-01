package com.github.aeddddd.ae2enhanced.client.crafting;

import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.crafting.CraftingResourceStatus;
import com.github.aeddddd.ae2enhanced.network.packet.PacketCraftingResourceSync;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 当前原生 CPU 界面的不可变快照；打开新界面或切换 CPU 时旧快照失效。 */
public final class CraftingResourceClientCache {
    private static long session;
    private static long revision = -1L;
    private static Map<ResourceKey, CraftingResourceStatus> statuses = Collections.emptyMap();

    private CraftingResourceClientCache() {
    }

    public static synchronized void open() {
        session = 0L;
        revision = -1L;
        statuses = Collections.emptyMap();
    }

    public static synchronized void accept(PacketCraftingResourceSync packet) {
        if (packet.getContainerSession() == session && packet.getRevision() < revision) return;
        Map<ResourceKey, CraftingResourceStatus> next = new LinkedHashMap<>();
        for (CraftingResourceStatus status : packet.getStatuses()) {
            next.put(status.key, status);
        }
        session = packet.getContainerSession();
        revision = packet.getRevision();
        statuses = Collections.unmodifiableMap(next);
    }

    @Nullable
    public static synchronized CraftingResourceStatus find(IAEItemStack stack) {
        ResourceKey key = ResourceKey.from(stack);
        return key == null ? null : statuses.get(key);
    }

    public static synchronized long sessionForTest() {
        return session;
    }

    public static synchronized long revision() {
        return revision;
    }
}

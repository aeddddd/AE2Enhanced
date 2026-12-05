package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.AEApi;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.CraftingItemList;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeProjection;
import com.github.aeddddd.ae2enhanced.storage.HugeStock;
import com.github.aeddddd.ae2enhanced.storage.HugeStockViews;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

import java.util.*;

/** 从 CPU 只读 API 产生状态；显示不反向修改任务、库存或计划。 */
public final class CraftingResourceStatusService {
    private CraftingResourceStatusService() {
    }

    public static void submitted(CraftingCPUCluster cpu, ICraftingLink link) {
        if (link == null) return;
        IItemList<IAEItemStack> plan = AEApi.instance().storage()
                .getStorageChannel(IItemStorageChannel.class).createList();
        cpu.getListOfItem(plan, CraftingItemList.ALL);
        CraftingCpuAdapter.of(cpu).context().resources().capturePlan(plan);
    }

    public static void finished(CraftingCpuExecutionContext context) {
        context.resources().clear();
    }

    public static List<CraftingResourceStatus> snapshot(CraftingCPUCluster cpu, IGrid grid) {
        IItemStorageChannel channel = AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
        IItemList<IAEItemStack> resources = channel.createList();
        cpu.getListOfItem(resources, CraftingItemList.ALL);
        IItemList<IAEItemStack> available = channel.createList();
        if (grid != null) {
            IStorageGrid storage = grid.getCache(IStorageGrid.class);
            if (storage != null) {
                IMEMonitor<IAEItemStack> monitor = storage.getInventory(channel);
                if (monitor != null) available = monitor.getStorageList();
            }
        }
        Map<ResourceKey, IAEItemStack> ordered = new TreeMap<>();
        for (IAEItemStack stack : resources) {
            ResourceKey key = ResourceKey.from(stack);
            if (key != null) ordered.put(key, stack);
        }
        CraftingCpuExecutionContext context = CraftingCpuAdapter.of(cpu).context();
        long tick = CraftingCpuAdapter.of(cpu).world() == null ? 0L
                : CraftingCpuAdapter.of(cpu).world().getTotalWorldTime();
        long revision = context.resources().revision();
        Map<ResourceKey, HugeCount> pending = new HashMap<>();
        IItemList<IAEItemStack> pendingList = channel.createList();
        cpu.getListOfItem(pendingList, CraftingItemList.PENDING);
        for (IAEItemStack stack : pendingList) {
            ResourceKey key = ResourceKey.from(stack);
            if (key != null) {
                pending.merge(key, HugeCount.of(Math.max(0L, stack.getStackSize())), HugeCount::add);
            }
        }
        HugeStock exact = HugeStockViews.snapshot(grid);
        List<CraftingResourceStatus> result = new ArrayList<>(ordered.size());
        for (Map.Entry<ResourceKey, IAEItemStack> entry : ordered.entrySet()) {
            ResourceKey key = entry.getKey();
            IAEItemStack template = entry.getValue();
            HugeCount availableCount = exact.get(key);
            if (availableCount == null) {
                availableCount = HugeProjection.fromStack(available.findPrecise(template));
            }
            result.add(new CraftingResourceStatus(key, availableCount,
                    CreativeSourceService.isInfinite(grid, key),
                    count(cpu.getItemStack(template, CraftingItemList.STORAGE)),
                    count(cpu.getItemStack(template, CraftingItemList.ACTIVE)),
                    context.resources().planned(key),
                    pending.getOrDefault(key, HugeCount.ZERO), HugeCount.ZERO,
                    context.resources().reason(key, tick), revision));
        }
        return Collections.unmodifiableList(result);
    }

    private static HugeCount count(IAEItemStack stack) {
        return stack == null ? HugeCount.ZERO : HugeCount.of(Math.max(0L, stack.getStackSize()));
    }
}

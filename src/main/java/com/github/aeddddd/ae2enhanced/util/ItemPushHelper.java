package com.github.aeddddd.ae2enhanced.util;

import appeng.api.config.Actionable;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.networking.security.IActionSource;
import appeng.util.InventoryAdaptor;
import appeng.util.Platform;
import net.minecraft.item.ItemStack;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * E2b-2：通用物品推送帮助类.
 * 封装“从网络提取并插入目标容器”的完整事务流程.
 */
public final class ItemPushHelper {

    private ItemPushHelper() {}

    public static long pushCandidates(InventoryAdaptor adaptor, IEnergyGrid energy, IMEMonitor<IAEItemStack> inv,
                                         Supplier<Iterable<IAEItemStack>> candidates, Predicate<IAEItemStack> filter,
                                         long limit, IActionSource source, Consumer<ItemStack> spill) {
        long remaining = limit;
        // Commit only after leaving the live iterator. Usually one type covers the whole budget.
        IAEItemStack first = null;
        long firstCapacity = 0;
        for (IAEItemStack candidate : candidates.get()) {
            if (candidate == null || candidate.getStackSize() <= 0 || !filter.test(candidate)) continue;
            firstCapacity = capacity(adaptor, candidate, remaining);
            if (firstCapacity > 0) {
                first = candidate.copy();
                break;
            }
        }
        if (first == null) return 0;
        remaining -= commit(adaptor, energy, inv, first, firstCapacity, source, spill);
        if (remaining <= 0) return limit;
        List<IAEItemStack> rest = new ArrayList<>();
        for (IAEItemStack candidate : candidates.get()) {
            if (candidate != null && candidate.getStackSize() > 0 && !first.equals(candidate)
                    && filter.test(candidate)) rest.add(candidate);
        }
        for (IAEItemStack candidate : rest) {
            remaining -= pushItemIntoTarget(adaptor, energy, inv, candidate, remaining, source, spill);
            if (remaining <= 0) break;
        }
        return limit - remaining;
    }

    private static long capacity(InventoryAdaptor adaptor, IAEItemStack org, long maxSend) {
        int count = (int) Math.min(Integer.MAX_VALUE, Math.min(maxSend, org.getStackSize()));
        if (count <= 0) return 0;
        ItemStack probe = org.createItemStack();
        probe.setCount(count);
        return count - (long) adaptor.simulateAdd(probe).getCount();
    }

    /**
     * 将指定物品从网络推送到目标容器.
     *
     * @param adaptor 目标容器的 InventoryAdaptor
     * @param energy  能量网格(用于驱动提取)
     * @param inv     网络物品存储
     * @param org     要推送的物品原型(含目标类型与数量信息)
     * @param maxSend 最大推送数量
     * @param source  动作来源
     * @return 实际推送的数量
     */
    public static long pushItemIntoTarget(InventoryAdaptor adaptor, IEnergyGrid energy,
                                          IMEMonitor<IAEItemStack> inv, IAEItemStack org,
                                          long maxSend, IActionSource source, Consumer<ItemStack> spill) {
        return commit(adaptor, energy, inv, org, capacity(adaptor, org, maxSend), source, spill);
    }

    private static long commit(InventoryAdaptor adaptor, IEnergyGrid energy, IMEMonitor<IAEItemStack> inv,
                               IAEItemStack org, long canFit, IActionSource source, Consumer<ItemStack> spill) {
        if (canFit <= 0) return 0;

        IAEItemStack ais = org.copy();
        ais.setStackSize(canFit);
        IAEItemStack itemsToAdd = Platform.poweredExtraction(energy, inv, ais, source);
        if (itemsToAdd != null) {
            ItemStack inputStack = itemsToAdd.createItemStack();
            ItemStack failed = adaptor.addItems(inputStack);
            if (!failed.isEmpty()) {
                IAEItemStack refund = itemsToAdd.copy();
                refund.setStackSize(failed.getCount());
                IAEItemStack rejected = inv.injectItems(refund, Actionable.MODULATE, source);
                if (rejected != null && rejected.getStackSize() > 0) spill.accept(rejected.createItemStack());
                return itemsToAdd.getStackSize() - failed.getCount();
            }
            return itemsToAdd.getStackSize();
        } else {
            return 0;
        }
    }
}

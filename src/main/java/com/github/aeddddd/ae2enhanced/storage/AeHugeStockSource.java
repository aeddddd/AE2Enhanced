package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 普通 AE 库存的 long 分块事务适配；精确快照只覆盖截断读数，不重复相加。 */
public final class AeHugeStockSource implements HugeStockSource {
    private final IMEMonitor<IAEItemStack> inventory;
    private final Map<ResourceKey, HugeCount> exactStock;
    private final List<HugeStockSource> exactSources;

    public AeHugeStockSource(IMEMonitor<IAEItemStack> inventory, Map<ResourceKey, HugeCount> exactStock) {
        this(inventory, exactStock, Collections.emptyList());
    }

    public AeHugeStockSource(IMEMonitor<IAEItemStack> inventory, Map<ResourceKey, HugeCount> exactStock,
            List<HugeStockSource> exactSources) {
        this.inventory = inventory;
        this.exactStock = Collections.unmodifiableMap(new TreeMap<>(exactStock));
        this.exactSources = exactSources == null
                ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(exactSources));
    }

    @Override
    public HugeCount stock(IAEItemStack template) {
        IItemList<IAEItemStack> list = inventory.getStorageList();
        IAEItemStack stack = list.findPrecise(template);
        HugeCount legacy = stack == null ? HugeCount.ZERO : HugeCount.of(stack.getStackSize());
        HugeCount aggregate = stack instanceof HugeStackView
                ? ((HugeStackView) stack).ae2e$hugeCount() : null;
        if (aggregate != null && aggregate.isZero() && stack.getStackSize() != 0L) {
            aggregate = null;
        }
        HugeCount exact = exactStock.get(ResourceKey.from(template));
        HugeCount best = legacy;
        if (aggregate != null && aggregate.compareTo(best) > 0) {
            best = aggregate;
        }
        if (exact != null && exact.compareTo(best) > 0) {
            best = exact;
        }
        return best;
    }

    @Override
    public HugeCount extractStock(IAEItemStack template, HugeCount amount, Actionable mode,
            IActionSource source) {
        HugeCount remaining = amount;
        HugeCount extracted = HugeCount.ZERO;
        // 精确来源先整单提取，避免把 2^64 以上库存拆成天文数量的 long 块。
        for (HugeStockSource exactSource : this.exactSources) {
            if (remaining.isZero()) {
                break;
            }
            HugeCount got = exactSource.extractStock(template, remaining, mode, source);
            if (got != null && !got.isZero()) {
                extracted = extracted.add(got);
                remaining = remaining.subtract(got);
            }
        }
        while (!remaining.isZero()) {
            HugeCount chunk = remaining.min(HugeCount.of(Long.MAX_VALUE));
            IAEItemStack request = template.copy();
            request.setStackSize(chunk.toLongSaturated());
            IAEItemStack result = inventory.extractItems(request, mode, source);
            long actual = result == null ? 0L : result.getStackSize();
            if (actual < 0L || actual > chunk.toLongSaturated()) {
                throw new IllegalStateException("AE 库存返回了非法提取数量");
            }
            if (actual == 0L) break;
            extracted = extracted.add(actual);
            remaining = remaining.subtract(actual);
            if (actual < chunk.toLongSaturated()) break;
        }
        return extracted;
    }

    @Override
    public HugeCount injectStock(IAEItemStack template, HugeCount amount, IActionSource source) {
        HugeCount remaining = amount;
        for (HugeStockSource exactSource : this.exactSources) {
            if (remaining.isZero()) {
                break;
            }
            HugeCount left = exactSource.injectStock(template, remaining, source);
            if (left == null) {
                left = HugeCount.ZERO;
            }
            remaining = left;
        }
        while (!remaining.isZero()) {
            HugeCount chunk = remaining.min(HugeCount.of(Long.MAX_VALUE));
            IAEItemStack request = template.copy();
            request.setStackSize(chunk.toLongSaturated());
            IAEItemStack rejected = inventory.injectItems(request, Actionable.MODULATE, source);
            long rejectedCount = rejected == null ? 0L : rejected.getStackSize();
            if (rejectedCount < 0L || rejectedCount > chunk.toLongSaturated()) {
                throw new IllegalStateException("AE 库存返回了非法拒收数量");
            }
            HugeCount accepted = chunk.subtract(rejectedCount);
            remaining = remaining.subtract(accepted);
            if (rejectedCount != 0L) break;
        }
        return remaining;
    }
}

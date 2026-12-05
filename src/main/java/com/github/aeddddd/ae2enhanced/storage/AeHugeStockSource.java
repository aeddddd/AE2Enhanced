package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** 普通 AE 库存的 long 分块事务适配；精确快照只覆盖截断读数，不重复相加。 */
public final class AeHugeStockSource implements HugeStockSource, HugeStockView {
    /**
     * 单次注入上限。AE2 的 InventoryAdaptor 型 handler 经 {@code AEItemStack.createItemStack()}
     * 把数量截到 int，若直接请求 Long.MAX 会被截断后仍回报“全部接受”，造成余量高估和物品丢失。
     */
    private static final long MAX_SINGLE_INJECT = Integer.MAX_VALUE;
    /** 单次调用最多推进的分块数；余量交给退款队列下一轮重试，避免超大数量卡死主线程。 */
    private static final int MAX_INJECT_CHUNKS_PER_CALL = 4096;

    private final IMEMonitor<IAEItemStack> inventory;
    private final HugeStock exactStock;
    private final List<HugeStockSource> exactSources;

    public AeHugeStockSource(IMEMonitor<IAEItemStack> inventory, Map<ResourceKey, HugeCount> exactStock) {
        this(inventory, HugeStock.of(exactStock), Collections.emptyList());
    }

    public AeHugeStockSource(IMEMonitor<IAEItemStack> inventory, HugeStock exactStock) {
        this(inventory, exactStock, Collections.emptyList());
    }

    public AeHugeStockSource(IMEMonitor<IAEItemStack> inventory, Map<ResourceKey, HugeCount> exactStock,
            List<HugeStockSource> exactSources) {
        this(inventory, HugeStock.of(exactStock), exactSources);
    }

    public AeHugeStockSource(IMEMonitor<IAEItemStack> inventory, HugeStock exactStock,
            List<HugeStockSource> exactSources) {
        this.inventory = inventory;
        this.exactStock = exactStock == null ? HugeStock.EMPTY : exactStock;
        this.exactSources = exactSources == null
                ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(exactSources));
    }

    @Override
    public HugeCount stock(IAEItemStack template) {
        ResourceKey key = ResourceKey.from(template);
        HugeCount exact = key == null ? null : exactStock.get(key);
        if (exact != null) {
            return exact;
        }
        IItemList<IAEItemStack> list = inventory.getStorageList();
        IAEItemStack stack = list.findPrecise(template);
        return stack == null ? HugeCount.ZERO : HugeCount.of(Math.max(0L, stack.getStackSize()));
    }

    @Override
    public HugeCount stock(ResourceKey key) {
        if (key == null) {
            return HugeCount.ZERO;
        }
        if (exactStock.keys().contains(key)) {
            return exactStock.get(key);
        }
        IAEItemStack template = templateFor(key);
        return template == null ? HugeCount.ZERO : stock(template);
    }

    @Override
    public HugeCount extract(ResourceKey key, HugeCount amount, Actionable mode, IActionSource source) {
        IAEItemStack template = templateFor(key);
        return template == null ? HugeCount.ZERO : extractStock(template, amount, mode, source);
    }

    @Override
    public HugeCount inject(ResourceKey key, HugeCount amount, IActionSource source) {
        IAEItemStack template = templateFor(key);
        return template == null ? amount : injectStock(template, amount, source);
    }

    @Override
    public HugeStock snapshot() {
        return HugeStock.of(exactStock.asMap());
    }

    private IAEItemStack templateFor(ResourceKey key) {
        return HugeProjection.toStack(key, HugeCount.of(1L),
                AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class),
                HugeProjection.Mode.SINGLE_OPERATION);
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
        int injectChunks = 0;
        for (HugeStockSource exactSource : this.exactSources) {
            if (remaining.isZero()) {
                break;
            }
            HugeCount left;
            try {
                left = exactSource.injectStock(template, remaining, source);
            } catch (RuntimeException exception) {
                // 失败前已接受的分块不回滚；保留当前余量，避免整单重试造成重复注入。
                AE2Enhanced.LOGGER.error("[HugeStock] 精确来源注入失败，保留余量待重试", exception);
                break;
            }
            if (left == null) {
                left = HugeCount.ZERO;
            }
            remaining = left;
        }
        while (!remaining.isZero()) {
            if (injectChunks++ >= MAX_INJECT_CHUNKS_PER_CALL) {
                break;
            }
            HugeCount chunk = remaining.min(HugeCount.of(MAX_SINGLE_INJECT));
            IAEItemStack request = template.copy();
            request.setStackSize(chunk.toLongSaturated());
            IAEItemStack rejected;
            try {
                rejected = inventory.injectItems(request, Actionable.MODULATE, source);
            } catch (RuntimeException exception) {
                AE2Enhanced.LOGGER.error("[HugeStock] AE 库存注入失败，保留当前分块余量待重试", exception);
                break;
            }
            long rejectedCount = rejected == null ? 0L : rejected.getStackSize();
            if (rejectedCount < 0L || rejectedCount > chunk.toLongSaturated()) {
                AE2Enhanced.LOGGER.error("[HugeStock] AE 库存返回非法拒收数量 {}（请求 {}），保留余量待重试",
                        rejectedCount, chunk);
                break;
            }
            HugeCount accepted = chunk.subtract(rejectedCount);
            remaining = remaining.subtract(accepted);
            if (rejectedCount != 0L) break;
        }
        return remaining;
    }
}

package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/** 服务器主线程上的精确库存视图注册表；规划器不直接依赖 integration/tile。 */
public final class HugeStockViews {

    private static final Object LOCK = new Object();
    private static final Map<IGrid, Set<HugeStockView>> VIEWS = new WeakHashMap<>();

    private HugeStockViews() {
    }

    public static void register(IGrid grid, HugeStockView view) {
        if (grid == null || view == null) {
            return;
        }
        synchronized (LOCK) {
            VIEWS.computeIfAbsent(grid,
                    ignored -> Collections.newSetFromMap(new IdentityHashMap<>())).add(view);
        }
    }

    public static void unregister(IGrid grid, HugeStockView view) {
        if (grid == null || view == null) {
            return;
        }
        synchronized (LOCK) {
            Set<HugeStockView> views = VIEWS.get(grid);
            if (views == null) {
                return;
            }
            views.remove(view);
            if (views.isEmpty()) {
                VIEWS.remove(grid);
            }
        }
    }

    /** 向已注册的精确来源注入；返回未被接受的余量。 */
    public static HugeCount inject(IGrid grid, ResourceKey key, HugeCount amount, IActionSource source) {
        if (grid == null || key == null || amount == null || amount.isZero()) {
            return amount == null ? HugeCount.ZERO : amount;
        }
        List<HugeStockView> views;
        synchronized (LOCK) {
            Set<HugeStockView> registered = VIEWS.get(grid);
            views = registered == null ? Collections.emptyList() : new ArrayList<>(registered);
        }
        HugeCount remaining = amount;
        Set<HugeStockView> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (HugeStockView view : views) {
            if (!seen.add(view)) {
                continue;
            }
            remaining = view.inject(key, remaining, source);
            if (remaining.isZero()) {
                break;
            }
        }
        return remaining;
    }

    /** 合并所有已注册来源；同一 view 只计一次。 */
    public static HugeStock snapshot(IGrid grid) {
        if (grid == null) {
            return HugeStock.EMPTY;
        }
        List<HugeStockView> views;
        synchronized (LOCK) {
            Set<HugeStockView> registered = VIEWS.get(grid);
            views = registered == null ? Collections.emptyList() : new ArrayList<>(registered);
        }
        HugeStock result = HugeStock.EMPTY;
        Set<HugeStockView> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (HugeStockView view : views) {
            if (seen.add(view)) {
                result = result.merge(view.snapshot());
            }
        }
        return result;
    }
}

package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionSource;

import java.util.*;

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
        try {
            return snapshot(grid, null);
        } catch (InterruptedException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public static HugeStock snapshot(IGrid grid, HugeStockView.Checkpoint checkpoint) throws InterruptedException {
        return capture(grid, checkpoint).stock;
    }

    /** 同一次采集的精确量与上报损失。未完成采集时两者都不得发布。 */
    public static final class Snapshot {
        public final HugeStock stock;
        private final HugeStock unreported;

        private Snapshot(HugeStock stock, HugeStock unreported) {
            this.stock = stock;
            this.unreported = unreported;
        }

        /** AE 汇总包含中枢的逐来源投影。只替换这部分，保留普通元件、EMC 等来源的余量。 */
        public HugeCount networkAmount(ResourceKey key, HugeCount aggregate) {
            HugeCount registered = stock.getOrDefault(key);
            HugeCount loss = unreported.getOrDefault(key);
            HugeCount projected = registered.subtract(loss);
            if (aggregate.compareTo(projected) <= 0) return registered;
            return aggregate.add(loss);
        }
    }

    public static Snapshot capture(IGrid grid, HugeStockView.Checkpoint checkpoint) throws InterruptedException {
        if (checkpoint != null) checkpoint.check();
        if (grid == null) {
            return new Snapshot(HugeStock.EMPTY, HugeStock.EMPTY);
        }
        List<HugeStockView> views;
        synchronized (LOCK) {
            Set<HugeStockView> registered = VIEWS.get(grid);
            views = registered == null ? Collections.emptyList() : new ArrayList<>(registered);
        }
        HugeStock.Builder result = HugeStock.builder();
        HugeStock.Builder unreported = HugeStock.builder();
        Set<HugeStockView> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (HugeStockView view : views) {
            if (seen.add(view)) {
                HugeStock snapshot = checkpoint == null ? view.snapshot() : view.snapshot(checkpoint);
                if (snapshot == null) continue;
                int visited = 0;
                for (Map.Entry<ResourceKey, HugeCount> entry : snapshot.asMap().entrySet()) {
                    if (checkpoint != null && (visited++ & 255) == 0) checkpoint.check();
                    result.add(entry.getKey(), entry.getValue());
                    // 必须逐来源计算，两个未截断的 long 相加也可能超过 long。
                    if (entry.getValue().exceedsLong()) {
                        unreported.add(entry.getKey(), entry.getValue().subtract(entry.getValue().toLongViewCapped()));
                    }
                }
            }
        }
        if (checkpoint != null) checkpoint.check();
        return new Snapshot(result.build(), unreported.build());
    }
}

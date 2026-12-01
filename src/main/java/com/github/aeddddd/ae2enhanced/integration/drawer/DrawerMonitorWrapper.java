package com.github.aeddddd.ae2enhanced.integration.drawer;

import appeng.api.config.AccessRestriction;
import appeng.api.config.Actionable;
import appeng.api.networking.IGridNode;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.IMEMonitorHandlerReceiver;
import appeng.api.storage.IStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.me.GridAccessException;
import appeng.me.helpers.AENetworkProxy;
import appeng.me.helpers.IGridProxyable;
import appeng.me.storage.ITickingMonitor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 抽屉模组监视器包装器, 将 {@link IDrawerIndexAdapter} 包装为 AE2 的 {@link IMEMonitor} 与
 * {@link ITickingMonitor}, 统一处理 onTick() 差异检测, listener 通知和主动操作后的增量更新.
 * 本类无条件加载, 不引用任何第三方抽屉模组类, 常量池安全.
 *
 * <p>缓存语义对齐 AE2 原生 {@code ItemRepositoryAdapter.InventoryCache}: 只有 {@link #onTick()}
 * 会全量扫描适配器, {@link #getAvailableItems(IItemList)} 与 {@link #getStorageList()} 只复制
 * {@link #currentlyCached}; {@link #injectItems} / {@link #extractItems} 在 MODULATE 后增量修正缓存,
 * 并 alert 网格 ticker 让下一次全量校准尽快发生.</p>
 */
public class DrawerMonitorWrapper implements IMEMonitor<IAEItemStack>, ITickingMonitor {

    private final IDrawerIndexAdapter adapter;
    private final IStorageChannel<IAEItemStack> channel;
    private final IGridProxyable proxyable;
    private final Map<IMEMonitorHandlerReceiver<IAEItemStack>, Object> listeners = new ConcurrentHashMap<>();
    private IActionSource mySource;
    private IItemList<IAEItemStack> currentlyCached;

    public DrawerMonitorWrapper(IDrawerIndexAdapter adapter, IStorageChannel<IAEItemStack> channel,
                                IGridProxyable proxyable) {
        this.adapter = adapter;
        this.channel = channel;
        this.proxyable = proxyable;
        this.currentlyCached = channel.createList();
        this.adapter.getAvailableItems(this.currentlyCached);
    }

    // ---- IBaseMonitor ----

    @Override
    public void addListener(IMEMonitorHandlerReceiver<IAEItemStack> l, Object verificationToken) {
        this.listeners.put(l, verificationToken);
    }

    @Override
    public void removeListener(IMEMonitorHandlerReceiver<IAEItemStack> l) {
        this.listeners.remove(l);
    }

    private void postDifference(Iterable<IAEItemStack> changes) {
        for (Map.Entry<IMEMonitorHandlerReceiver<IAEItemStack>, Object> entry : this.listeners.entrySet()) {
            IMEMonitorHandlerReceiver<IAEItemStack> receiver = entry.getKey();
            if (receiver.isValid(entry.getValue())) {
                receiver.postChange(this, changes, this.mySource);
            }
        }
    }

    /**
     * 让网格 ticker 尽快再次调用 {@link #onTick()}, 使全量校准不等到 SLOWER 后的最大间隔.
     * 与原生 {@code ItemRepositoryAdapter} 的 alertDevice 行为一致, 网格不可用时静默跳过.
     */
    private void alertDevice() {
        if (this.proxyable == null) {
            return;
        }
        try {
            AENetworkProxy proxy = this.proxyable.getProxy();
            if (proxy == null) {
                return;
            }
            IGridNode node = proxy.getNode();
            if (node == null) {
                return;
            }
            proxy.getTick().alertDevice(node);
        } catch (GridAccessException ignored) {
            // 网格不可用, 下次 tick 自然校准
        }
    }

    // ---- ITickingMonitor ----

    @Override
    public TickRateModulation onTick() {
        IItemList<IAEItemStack> currentList = this.channel.createList();
        this.adapter.getAvailableItems(currentList);

        for (IAEItemStack cached : this.currentlyCached) {
            cached.setStackSize(-cached.getStackSize());
        }
        for (IAEItemStack current : currentList) {
            this.currentlyCached.add(current);
        }

        List<IAEItemStack> changes = new ArrayList<>();
        for (IAEItemStack entry : this.currentlyCached) {
            if (entry.getStackSize() != 0) {
                changes.add(entry);
            }
        }
        this.currentlyCached = currentList;

        if (!changes.isEmpty()) {
            this.postDifference(changes);
            return TickRateModulation.URGENT;
        }
        return TickRateModulation.SLOWER;
    }

    @Override
    public void setActionSource(IActionSource source) {
        this.mySource = source;
    }

    // ---- IMEInventoryHandler (via IMEMonitor) ----

    @Override
    public IAEItemStack injectItems(IAEItemStack input, Actionable type, IActionSource src) {
        IAEItemStack result = this.adapter.injectItems(input, type, src);
        if (type == Actionable.MODULATE && result != null && result.getStackSize() < input.getStackSize()) {
            long injected = input.getStackSize() - result.getStackSize();
            IAEItemStack diff = input.copy();
            diff.setStackSize(injected);
            this.currentlyCached.add(diff);
            this.postDifference(Collections.singletonList(diff));
            this.alertDevice();
        } else if (type == Actionable.MODULATE && result == null) {
            IAEItemStack diff = input.copy();
            this.currentlyCached.add(diff);
            this.postDifference(Collections.singletonList(diff));
            this.alertDevice();
        }
        return result;
    }

    @Override
    public IAEItemStack extractItems(IAEItemStack request, Actionable mode, IActionSource src) {
        IAEItemStack result = this.adapter.extractItems(request, mode, src);
        if (mode == Actionable.MODULATE && result != null) {
            // 与原生一致: 已在缓存中的条目直接扣减, 不向 IItemList 追加负数量条目.
            IAEItemStack cached = this.currentlyCached.findPrecise(request);
            if (cached != null) {
                cached.decStackSize(result.getStackSize());
            }
            IAEItemStack diff = result.copy();
            diff.setStackSize(-result.getStackSize());
            this.postDifference(Collections.singletonList(diff));
            this.alertDevice();
        }
        return result;
    }

    @Override
    public IItemList<IAEItemStack> getAvailableItems(IItemList<IAEItemStack> out) {
        IItemList<IAEItemStack> cached = this.currentlyCached;
        for (IAEItemStack stack : cached) {
            if (stack.getStackSize() <= 0) {
                continue;
            }
            out.add(stack);
        }
        return out;
    }

    @Override
    public IStorageChannel<IAEItemStack> getChannel() {
        return this.channel;
    }

    @Override
    public AccessRestriction getAccess() {
        return this.adapter.getAccess();
    }

    @Override
    public boolean isPrioritized(IAEItemStack input) {
        return this.adapter.isPrioritized(input);
    }

    @Override
    public boolean canAccept(IAEItemStack input) {
        return this.adapter.canAccept(input);
    }

    @Override
    public int getPriority() {
        return this.adapter.getPriority();
    }

    @Override
    public int getSlot() {
        return this.adapter.getSlot();
    }

    @Override
    public boolean validForPass(int pass) {
        return this.adapter.validForPass(pass);
    }

    @Override
    public IItemList<IAEItemStack> getStorageList() {
        return this.getAvailableItems(this.channel.createList());
    }
}

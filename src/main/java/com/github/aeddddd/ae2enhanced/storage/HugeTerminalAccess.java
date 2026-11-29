package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.storage.IMEMonitor;
import appeng.api.storage.data.IAEItemStack;

import javax.annotation.Nullable;

/** 容器对精确库存查询的最小暴露面；由 ME 终端容器实现。 */
public interface HugeTerminalAccess {

    /** 当前终端的整单库存来源；无网络（便携元件等）时为 null。 */
    @Nullable
    HugeStockSource ae2e$hugeStockSource();

    /** 当前终端展示的聚合物品列表来源。 */
    @Nullable
    IMEMonitor<IAEItemStack> ae2e$terminalMonitor();
}

package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.data.IAEItemStack;

/** 大数量库存的中性端口；原生 AE 来源可在实现内部使用有界分块。 */
public interface HugeStockSource {
    HugeCount stock(IAEItemStack template);

    HugeCount extractStock(IAEItemStack template, HugeCount amount, Actionable mode, IActionSource source);

    /** 返回未能接受的余量，绝不以 long 截断真实库存。 */
    HugeCount injectStock(IAEItemStack template, HugeCount amount, IActionSource source);
}

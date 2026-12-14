package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;

/**
 * 以 {@link ResourceKey} 为身份的精确库存视图；mod 自有来源直接走精确值，
 * AE2/第三方来源在实现内部做有界 long 分块。
 */
public interface HugeStockView {

    HugeCount stock(ResourceKey key);

    HugeCount extract(ResourceKey key, HugeCount amount, Actionable mode, IActionSource source);

    HugeCount inject(ResourceKey key, HugeCount amount, IActionSource source);

    HugeStock snapshot();

    /** 兼容已有来源：调用前后检查取消，长时间等待的来源另在等待期间检查。 */
    default HugeStock snapshot(Checkpoint checkpoint) throws InterruptedException {
        if (checkpoint == null) return snapshot();
        checkpoint.check();
        HugeStock result = snapshot();
        checkpoint.check();
        return result;
    }

    @FunctionalInterface
    interface Checkpoint {
        void check() throws InterruptedException;
    }
}

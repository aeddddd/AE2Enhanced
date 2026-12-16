package com.github.aeddddd.ae2enhanced.container;

import java.util.function.BooleanSupplier;

/**
 * 无线终端距离/节点检查的短暂失败宽限。
 *
 * <p>AE2 的 {@code rangeCheck()} 在 WAP 短暂失活、区块切换或 TPS 抖动时可能瞬时返回 false；
 * 原先的容器每 tick 校验失败就立即提示 OutOfRange 并关面。这里保留原语义，但给短暂失联一个
 * 有界宽限窗口（默认 5 秒），窗口内暂停同步、不扣电；仅连续失败超过窗口才真正关闭。
 * 同时按固定间隔探测一次“刷新缓存后的链路”，避免量子链接卡被旧 WAP 缓存挡掉。</p>
 */
final class WirelessRangeGrace {

    static final int GRACE_TICKS = 100;
    private static final int PROBE_INTERVAL_TICKS = 10;

    static final int STATUS_REACHABLE = 0;
    static final int STATUS_WAIT = 1;
    static final int STATUS_EXPIRED = 2;

    private int missedTicks;
    private int probeCooldown;

    int classify(boolean directReachable, BooleanSupplier refreshedCheck) {
        if (directReachable) {
            reset();
            return STATUS_REACHABLE;
        }
        if (probeCooldown > 0) {
            probeCooldown--;
        } else {
            probeCooldown = PROBE_INTERVAL_TICKS;
            if (refreshedCheck.getAsBoolean()) {
                missedTicks = 0;
                return STATUS_REACHABLE;
            }
        }
        missedTicks++;
        return missedTicks <= GRACE_TICKS ? STATUS_WAIT : STATUS_EXPIRED;
    }

    void reset() {
        missedTicks = 0;
        probeCooldown = 0;
    }
}

package com.github.aeddddd.ae2enhanced.platform.energy.adapter;

import net.minecraftforge.energy.IEnergyStorage;

/**
 * 标准 Forge {@link IEnergyStorage} 的 int 上限多调用回退.
 *
 * <p>各专用适配器在反射路径不可用时统一回退到这里，避免每个适配器复制同一段循环.</p>
 */
public final class ForgeEnergyFallback {

    private ForgeEnergyFallback() {
    }

    public static long receiveable(IEnergyStorage cap) {
        if (cap == null || !cap.canReceive()) {
            return 0;
        }
        return cap.receiveEnergy(Integer.MAX_VALUE, true);
    }

    public static long inject(IEnergyStorage cap, long amount, boolean simulate) {
        if (cap == null || !cap.canReceive() || amount <= 0) {
            return 0;
        }
        if (simulate) {
            return cap.receiveEnergy((int) Math.min(amount, Integer.MAX_VALUE), true);
        }
        long total = 0;
        while (amount > 0) {
            int toReceive = (int) Math.min(amount, Integer.MAX_VALUE);
            int injected = cap.receiveEnergy(toReceive, false);
            if (injected <= 0) {
                break;
            }
            total += injected;
            amount -= injected;
        }
        return total;
    }
}

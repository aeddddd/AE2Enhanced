package com.github.aeddddd.ae2enhanced.platform.energy.adapter;

import com.github.aeddddd.ae2enhanced.platform.energy.IEnergyAdapter;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.energy.IEnergyStorage;

/**
 * 标准 Forge IEnergyStorage 适配器(fallback).
 *
 * <p>使用多调用策略突破机器单次 {@link IEnergyStorage#receiveEnergy} 上限,
 * 但无法突破模组自定义的 tick 级限流(如 EIO 的 EnergyOverflowProtection).</p>
 */
public class ForgeEnergyAdapter implements IEnergyAdapter {

    @Override
    public boolean canHandle(String blockId) {
        return true; // fallback,最后匹配
    }

    @Override
    public long getReceiveableEnergy(TileEntity tile, IEnergyStorage cap) {
        return ForgeEnergyFallback.receiveable(cap);
    }

    @Override
    public long injectEnergy(TileEntity tile, IEnergyStorage cap, long amount, boolean simulate) {
        return ForgeEnergyFallback.inject(cap, amount, simulate);
    }
}

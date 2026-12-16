package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingJob;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.data.IAEItemStack;
import net.minecraft.world.World;

import java.util.concurrent.Future;

/** 仅允许 IM 接单，禁用时返回 null，禁止用饱和值启动原生计算。 */
public interface ExactCraftingGrid {
    Future<ICraftingJob> ae2e$beginExact(World world, IGrid grid, IActionSource source, IAEItemStack request);
}

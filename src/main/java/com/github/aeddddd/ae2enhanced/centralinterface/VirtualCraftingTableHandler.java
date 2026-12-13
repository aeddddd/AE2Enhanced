package com.github.aeddddd.ae2enhanced.centralinterface;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

/** 纯虚拟工作台的调度策略；具体配方和可选模组反射由子类负责。 */
public abstract class VirtualCraftingTableHandler implements IVirtualBatchCraftingHandler {

    @Override
    public EnumSet<HandlerCapabilities> getCapabilities() {
        return HandlerCapabilities.virtualOnly();
    }

    @Override
    public long getDefaultParallel() {
        return 8;
    }

    @Override
    public boolean skipCooldownOnSingleBatch() {
        // 如果最终只处理了 1 份（自带并行和虚拟卡均不生效），
        // 表现得像普通物理发配，不进入虚拟冷却，允许 CPU 继续调度。
        return true;
    }

    // ---- IRemoteHandler 物理模式（纯虚拟设备，空实现） ----

    @Override
    public boolean canStart(World world, BlockPos pos, InventoryCrafting ingredients, TargetSession session) {
        return true;
    }

    @Override
    public boolean pushMaterials(World world, BlockPos pos, InventoryCrafting ingredients, IActionSource source, TargetSession session) {
        return true;
    }

    @Override
    public boolean startProcess(World world, BlockPos pos, IActionSource source, TargetSession session) {
        return true;
    }

    @Override
    public boolean isIdle(World world, BlockPos pos, List<ItemStack> inputs, TargetSession session) {
        return true;
    }

    @Override
    public List<ItemStack> collectProducts(World world, BlockPos pos, IAEItemStack[] expectedOutputs,
                                           List<ItemStack> inputs, IActionSource source, TargetSession session) {
        return Collections.emptyList();
    }

    // 强制子类实现带样板的入口，避免接口默认实现与下方兼容重载互相调用。
    @Override
    public abstract boolean canCraftVirtually(World world, BlockPos pos, InventoryCrafting ingredients,
                                     IAEItemStack[] outputs, ICraftingPatternDetails details);

    @Override
    public abstract List<IAEStack> getVirtualCost(World world, BlockPos pos, InventoryCrafting ingredients,
                                         IAEItemStack[] outputs, long count, ICraftingPatternDetails details);

    @Override
    public abstract List<ItemStack> virtualCraftBatch(World world, BlockPos pos, InventoryCrafting ingredients,
                                             IAEItemStack[] outputs, long count, IActionSource source,
                                             ICraftingPatternDetails details);

    @Override
    public boolean canCraftVirtually(World world, BlockPos pos, InventoryCrafting ingredients, IAEItemStack[] outputs) {
        return canCraftVirtually(world, pos, ingredients, outputs, null);
    }

    @Override
    public List<IAEStack> getVirtualCost(World world, BlockPos pos, InventoryCrafting ingredients,
                                         IAEItemStack[] outputs, long count) {
        return getVirtualCost(world, pos, ingredients, outputs, count, null);
    }

    @Override
    public List<ItemStack> virtualCraftBatch(World world, BlockPos pos, InventoryCrafting ingredients,
                                             IAEItemStack[] outputs, long count, IActionSource source) {
        return virtualCraftBatch(world, pos, ingredients, outputs, count, source, null);
    }

    @Override
    public List<EnumParticleTypes> getVirtualCraftingParticles(World world, BlockPos pos) {
        return Arrays.asList(
                EnumParticleTypes.PORTAL,
                EnumParticleTypes.ENCHANTMENT_TABLE,
                EnumParticleTypes.SPELL_WITCH,
                EnumParticleTypes.END_ROD
        );
    }
}

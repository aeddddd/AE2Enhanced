package com.github.aeddddd.ae2enhanced.mixin.late.world;

import com.github.aeddddd.ae2enhanced.collector.CollectorRegistry;
import com.github.aeddddd.ae2enhanced.collector.CollectorDropService;
import com.github.aeddddd.ae2enhanced.collector.TileAdvancedMECollector;
import com.github.aeddddd.ae2enhanced.drop.DropSink;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 拦截容器破坏时掉落物品的总入口 InventoryHelper.dropInventoryItems.
 *
 * 覆盖箱子、漏斗、熔炉、投掷器、发射器等所有 IInventory 容器.
 * 先交给统一的掉落出站路由，再回退到先进 ME 收集器.
 */
@Mixin(value = net.minecraft.inventory.InventoryHelper.class, remap = true)
public class MixinInventoryHelperDropItems {

    @Inject(method = "dropInventoryItems", at = @At("HEAD"), cancellable = true)
    private static void ae2e$onDropInventoryItems(World worldIn, BlockPos pos, IInventory inventory, CallbackInfo ci) {
        if (worldIn == null || worldIn.isRemote || inventory == null) return;

        TileAdvancedMECollector collector = CollectorRegistry.findBestCollector(worldIn, pos);
        boolean allHandled = true;
        for (int i = 0; i < inventory.getSizeInventory(); i++) {
            ItemStack stack = inventory.getStackInSlot(i);
            if (stack.isEmpty()) continue;

            if (DropSink.tryRouteStack(worldIn, pos, stack)) {
                inventory.setInventorySlotContents(i, ItemStack.EMPTY);
                continue;
            }

            if (collector == null) {
                allHandled = false;
                continue;
            }

            ItemStack remaining = CollectorDropService.collectRemaining(worldIn,
                    pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, collector, stack);
            if (remaining.isEmpty()) {
                inventory.setInventorySlotContents(i, ItemStack.EMPTY);
            } else {
                inventory.setInventorySlotContents(i, remaining);
                allHandled = false;
            }
        }

        if (allHandled) {
            ci.cancel();
        }
    }
}

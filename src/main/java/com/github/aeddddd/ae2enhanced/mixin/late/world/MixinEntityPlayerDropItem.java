package com.github.aeddddd.ae2enhanced.mixin.late.world;

import com.github.aeddddd.ae2enhanced.collector.CollectorRegistry;
import com.github.aeddddd.ae2enhanced.collector.CollectorDropService;
import com.github.aeddddd.ae2enhanced.collector.TileAdvancedMECollector;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 拦截玩家丢物品 (EntityPlayer.dropItem).
 *
 * 在 EntityItem 加入世界之前,直接把物品交给先进 ME 收集器处理.
 */
@Mixin(value = EntityPlayer.class, remap = true)
public class MixinEntityPlayerDropItem {

    // 带完整描述符,避免构建期 refmap 将同名重载 dropItem(boolean) 错误映射到 func_71040_bB
    @Inject(method = "dropItem(Lnet/minecraft/item/ItemStack;ZZ)Lnet/minecraft/entity/item/EntityItem;", at = @At("HEAD"), cancellable = true)
    private void ae2e$onDropItem(ItemStack droppedItem, boolean dropAround, boolean traceItem, CallbackInfoReturnable<EntityItem> cir) {
        ae2e$collectPlayerDrop((EntityPlayer) (Object) this, droppedItem, cir);
    }

    private static void ae2e$collectPlayerDrop(EntityPlayer player, ItemStack droppedItem,
                                               CallbackInfoReturnable<EntityItem> cir) {
        // Forge 在捕获期间尚未清空背包槽。死亡掉落交给已有的 PlayerDropsEvent 监听处理。
        if (player.captureDrops || player.world.isRemote || droppedItem.isEmpty()) return;
        if (!CollectorRegistry.hasCollectors(player.world)) return;

        TileAdvancedMECollector collector = CollectorRegistry.findBestCollector(player.world, player.posX, player.posY, player.posZ);
        if (collector == null) return;

        ItemStack remaining = CollectorDropService.collectRemaining(player.world, player.posX, player.posY, player.posZ,
                collector, droppedItem);
        if (remaining.isEmpty()) {
            cir.setReturnValue(null);
        } else {
            droppedItem.setCount(remaining.getCount());
        }
    }
}

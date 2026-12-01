package com.github.aeddddd.ae2enhanced.event;

import com.github.aeddddd.ae2enhanced.collector.CollectorDropService;
import com.github.aeddddd.ae2enhanced.drop.DropRoute;
import com.github.aeddddd.ae2enhanced.drop.DropSession;
import com.github.aeddddd.ae2enhanced.drop.DropSessions;
import com.github.aeddddd.ae2enhanced.omnitool.ItemAdvancedMEOmniTool;
import com.github.aeddddd.ae2enhanced.omnitool.OmniToolUpgrades;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.player.PlayerDropsEvent;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

public final class CollectorEventHandler {
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onHarvestDrops(BlockEvent.HarvestDropsEvent event) {
        if (event.getWorld().isRemote || event.isCanceled() || event.getDrops().isEmpty()) return;
        EntityPlayer player = event.getHarvester();
        if (player != null) {
            ItemStack held = player.getHeldItemMainhand();
            if (held.getItem() instanceof ItemAdvancedMEOmniTool
                    && OmniToolUpgrades.getDropMode(held) != ItemAdvancedMEOmniTool.DROP_NORMAL) {
                return;
            }
        }
        CollectorDropService.collectItemDrops(event.getWorld(), event.getPos(), event.getDrops());
        if (event.getDrops().isEmpty()) event.setDropChance(0.0f);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onLivingDrops(LivingDropsEvent event) {
        if (event.getEntityLiving().world.isRemote || event.isCanceled() || event.getDrops().isEmpty()) return;
        DropSession session = DropSessions.forEntity(event.getEntityLiving());
        if (session != null && session.getRoute() != DropRoute.NORMAL) {
            return;
        }
        CollectorDropService.collectEntityDrops(event.getEntityLiving().world, event.getEntityLiving().getPosition(), event.getDrops());
        if (event.getDrops().isEmpty()) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onPlayerDrops(PlayerDropsEvent event) {
        if (event.getDrops().isEmpty()) return;
        CollectorDropService.collectEntityDrops(event.getEntityPlayer().world, event.getEntityPlayer().getPosition(), event.getDrops());
        if (event.getDrops().isEmpty()) event.setCanceled(true);
    }
}

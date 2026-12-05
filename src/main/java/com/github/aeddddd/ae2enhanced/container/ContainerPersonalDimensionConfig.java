package com.github.aeddddd.ae2enhanced.container;

import com.github.aeddddd.ae2enhanced.dimension.DimensionOwner;
import com.github.aeddddd.ae2enhanced.dimension.PersonalDimensionData;
import com.github.aeddddd.ae2enhanced.dimension.PersonalDimensionManager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;

import java.util.UUID;

/**
 * 个人维度配置 GUI 的 Container（无物品槽）。
 */
public class ContainerPersonalDimensionConfig extends Container {

    private final UUID playerId;
    private final net.minecraft.util.math.BlockPos managerPos;

    public ContainerPersonalDimensionConfig(UUID playerId) {
        this(playerId, null);
    }

    public ContainerPersonalDimensionConfig(UUID playerId, net.minecraft.util.math.BlockPos managerPos) {
        this.playerId = playerId;
        this.managerPos = managerPos;
    }

    public static void sendRulesToPlayer(EntityPlayerMP player) {
        DimensionOwner owner = PersonalDimensionManager.resolveManagerOwner(player,
                PersonalDimensionData.get(player.world));
        if (owner != null) {
            PersonalDimensionManager.sendRulesToPlayer(owner.rules, player);
        }
    }

    @Override
    public boolean canInteractWith(EntityPlayer player) {
        if (managerPos == null) return player.getUniqueID().equals(playerId);
        return player.world.getBlockState(managerPos).getBlock()
                instanceof com.github.aeddddd.ae2enhanced.dimension.BlockPersonalDimensionManager
                && player.getDistanceSq(managerPos) <= 64.0D;
    }
}

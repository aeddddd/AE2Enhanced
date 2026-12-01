package com.github.aeddddd.ae2enhanced.omnitool.network;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.drop.DropDestination;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

import java.util.Optional;
import java.util.UUID;

/**
 * 工具绑定 AE 网络的掉落接收方。
 *
 * <p>只保存工具副本与玩家 UUID，不保存实体或网络引用；每次插入时重新解析发射器与网络，
 * 网络失效时把物品原样返回，由上层回退到收集器或地面。</p>
 */
public final class AeDropDestination implements DropDestination {

    private final ItemStack tool;
    private final UUID playerId;

    public AeDropDestination(ItemStack tool, EntityPlayer player) {
        this.tool = tool.copy();
        this.playerId = player.getUniqueID();
    }

    @Override
    public ItemStack insert(World world, ItemStack stack) {
        if (world == null || stack == null || stack.isEmpty()) {
            return stack;
        }
        try {
            IMEMonitor<IAEItemStack> monitor = WirelessTransmitterNetworkLink.getItemMonitor(tool, world);
            if (monitor == null) {
                return stack;
            }
            IAEItemStack aeStack = AEApi.instance().storage()
                    .getStorageChannel(IItemStorageChannel.class).createStack(stack);
            if (aeStack == null) {
                return stack;
            }
            EntityPlayer player = world.getPlayerEntityByUUID(playerId);
            IAEItemStack remaining = monitor.injectItems(aeStack, Actionable.MODULATE, new SessionSource(player));
            if (remaining == null || remaining.getStackSize() <= 0) {
                return ItemStack.EMPTY;
            }
            return remaining.createItemStack();
        } catch (Throwable ignored) {
            return stack;
        }
    }

    private static final class SessionSource implements IActionSource {
        private final EntityPlayer player;

        private SessionSource(EntityPlayer player) {
            this.player = player;
        }

        @Override
        public Optional<EntityPlayer> player() {
            return Optional.ofNullable(player);
        }

        @Override
        public Optional<IActionHost> machine() {
            return Optional.empty();
        }

        @Override
        public <T> Optional<T> context(Class<T> key) {
            return Optional.empty();
        }
    }
}

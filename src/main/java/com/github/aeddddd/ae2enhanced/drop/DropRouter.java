package com.github.aeddddd.ae2enhanced.drop;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

import javax.annotation.Nullable;

/** 把单个物品按会话目标分发到背包、AE 或保留给原版。 */
public final class DropRouter {

    private DropRouter() {
    }

    /**
     * 按会话目标处理物品。
     *
     * @return 未能接收的剩余物；{@link ItemStack#EMPTY} 表示全部处理
     */
    public static ItemStack route(World world, @Nullable DropSession session, ItemStack stack) {
        if (world == null || session == null || stack == null || stack.isEmpty()) {
            return stack;
        }
        try {
            switch (session.getRoute()) {
                case INVENTORY:
                    return routeInventory(world, session, stack);
                case AE:
                    return routeAe(world, session, stack);
                case NORMAL:
                default:
                    return stack;
            }
        } catch (Throwable ignored) {
            return stack;
        }
    }

    private static ItemStack routeInventory(World world, DropSession session, ItemStack stack) {
        EntityPlayer player = world.getPlayerEntityByUUID(session.getPlayerId());
        if (player == null) {
            return stack;
        }
        ItemStack copy = stack.copy();
        if (player.inventory.addItemStackToInventory(copy)) {
            return ItemStack.EMPTY;
        }
        return copy;
    }

    private static ItemStack routeAe(World world, DropSession session, ItemStack stack) {
        DropDestination destination = session.getDestination();
        if (destination == null) {
            return stack;
        }
        ItemStack remaining = destination.insert(world, stack.copy());
        return remaining == null ? stack : remaining;
    }
}

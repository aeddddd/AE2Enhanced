package com.github.aeddddd.ae2enhanced.drop;

import net.minecraft.entity.item.EntityItem;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** 统一的物品出站入口；Mixin 只调用本类，不直接实现路由逻辑。 */
public final class DropSink {

    private DropSink() {
    }

    /**
     * 尝试接管一个物品实体。
     *
     * @return true 表示已全部处理，调用方应取消实体生成
     */
    public static boolean tryRoute(EntityItem item) {
        if (item == null || item.world == null || item.world.isRemote) {
            return false;
        }
        DropSession session = resolveSession(item.world, item.posX, item.posY, item.posZ);
        if (session == null || session.getRoute() == DropRoute.NORMAL) {
            return false;
        }
        ItemStack remaining = DropRouter.route(item.world, session, item.getItem());
        if (remaining.isEmpty()) {
            item.setItem(ItemStack.EMPTY);
            return true;
        }
        item.setItem(remaining);
        return false;
    }

    /**
     * 尝试接管一个已构造但尚未生成的物品堆。
     *
     * @return true 表示已全部处理，调用方应取消原版生成
     */
    public static boolean tryRouteStack(World world, BlockPos pos, ItemStack stack) {
        if (world == null || world.isRemote || stack == null || stack.isEmpty()) {
            return false;
        }
        DropSession session = resolveSession(world, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        if (session == null || session.getRoute() == DropRoute.NORMAL) {
            return false;
        }
        ItemStack remaining = DropRouter.route(world, session, stack);
        if (remaining.isEmpty()) {
            stack.setCount(0);
            return true;
        }
        stack.setCount(remaining.getCount());
        return false;
    }

    private static DropSession resolveSession(World world, double x, double y, double z) {
        DropSession current = DropContext.current();
        if (current != null && !current.isExpired(world)
                && world.provider != null
                && current.getDimension() == world.provider.getDimension()) {
            return current;
        }
        return DropSessions.findNear(world, x, y, z);
    }
}

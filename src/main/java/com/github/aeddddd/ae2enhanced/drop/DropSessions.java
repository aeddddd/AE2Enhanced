package com.github.aeddddd.ae2enhanced.drop;

import com.github.aeddddd.ae2enhanced.runtime.RuntimeScopes;
import com.github.aeddddd.ae2enhanced.runtime.ServerScope;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;

import javax.annotation.Nullable;

/** 掉落会话的服务端门面；无服务器作用域时返回 null，不创建跨作用域状态。 */
public final class DropSessions {

    private static volatile DropSessionRegistry hotRegistry;

    private DropSessions() {
    }

    @Nullable
    public static DropSession openEntitySession(EntityLivingBase target, EntityPlayer player,
                                                DropRoute route, @Nullable DropDestination destination) {
        ServerScope scope = RuntimeScopes.currentServer().orElse(null);
        if (scope == null || !scope.acceptingWork()) {
            return null;
        }
        DropSessionRegistry registry = scope.service(DropSessionRegistry.class, DropSessionRegistry::new);
        hotRegistry = registry;
        registry.openEntitySession(target, player, route, destination);
        return registry.forEntity(target);
    }

    @Nullable
    public static DropSession forEntity(Entity entity) {
        DropSessionRegistry registry = hotRegistry;
        return registry == null ? null : registry.forEntity(entity);
    }

    public static void closeEntity(Entity entity) {
        DropSessionRegistry registry = hotRegistry;
        if (registry != null) {
            registry.removeEntity(entity);
        }
    }

    @Nullable
    public static DropSession findNear(World world, double x, double y, double z) {
        DropSessionRegistry registry = hotRegistry;
        return registry == null ? null : registry.findNear(world, x, y, z);
    }

    @Nullable
    public static DropSession current() {
        return DropContext.current();
    }

    public static void runWith(@Nullable DropSession session, Runnable action) {
        DropContext.enter(session);
        try {
            action.run();
        } finally {
            DropContext.exit(session);
        }
    }

    /**
     * 为同步方块/容器动作创建临时会话；不进入登记表，只在当前调用栈生效。
     */
    @Nullable
    public static DropSession actionSession(EntityPlayer player, DropRoute route,
                                            @Nullable DropDestination destination,
                                            World world, double x, double y, double z) {
        if (player == null || world == null || world.isRemote || route == DropRoute.NORMAL) {
            return null;
        }
        int dimension = world.provider == null ? 0 : world.provider.getDimension();
        return new DropSession(player.getUniqueID(), route, destination, dimension, x, y, z, -1,
                null, world.getTotalWorldTime() + 5, false);
    }

    public static void tick(MinecraftServer server) {
        DropSessionRegistry registry = hotRegistry;
        if (registry != null) {
            registry.tick(server);
        }
    }

    static void registryClosed(DropSessionRegistry registry) {
        if (hotRegistry == registry) {
            hotRegistry = null;
        }
    }
}

package com.github.aeddddd.ae2enhanced.drop;

import net.minecraft.entity.Entity;
import net.minecraft.world.World;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * 一次工具动作产生的掉落归属会话。
 *
 * <p>会话只保存定位信息和接收方，不持有实体引用；实体 ID 或坐标 + 过期时间用于把后续
 * 生成的物品归回本次动作。会话生命周期由 {@link DropSessionRegistry} 管理。</p>
 */
public final class DropSession {

    private final UUID playerId;
    private final DropRoute route;
    @Nullable
    private final DropDestination destination;
    private final int dimension;
    private final double x;
    private final double y;
    private final double z;
    private final int entityId;
    @Nullable
    private final Class<?> entityType;
    private final long expireTick;
    private final boolean deathSession;

    DropSession(UUID playerId, DropRoute route, @Nullable DropDestination destination,
                int dimension, double x, double y, double z, int entityId,
                @Nullable Class<?> entityType, long expireTick, boolean deathSession) {
        this.playerId = playerId;
        this.route = route;
        this.destination = destination;
        this.dimension = dimension;
        this.x = x;
        this.y = y;
        this.z = z;
        this.entityId = entityId;
        this.entityType = entityType;
        this.expireTick = expireTick;
        this.deathSession = deathSession;
    }

    public UUID getPlayerId() {
        return playerId;
    }

    public DropRoute getRoute() {
        return route;
    }

    @Nullable
    public DropDestination getDestination() {
        return destination;
    }

    public int getDimension() {
        return dimension;
    }

    public int getEntityId() {
        return entityId;
    }

    public boolean isDeathSession() {
        return deathSession;
    }

    public boolean isExpired(World world) {
        return world == null || world.getTotalWorldTime() > expireTick;
    }

    public boolean matchesEntity(Entity entity) {
        return deathSession && entity != null
                && entityId >= 0 && entity.getEntityId() == entityId
                && entity.dimension == dimension
                && (entityType == null || entity.getClass() == entityType);
    }

    public double distanceSq(World world, double px, double py, double pz) {
        if (world == null || world.provider == null || world.provider.getDimension() != dimension) {
            return Double.MAX_VALUE;
        }
        double dx = x - px;
        double dy = y - py;
        double dz = z - pz;
        return dx * dx + dy * dy + dz * dz;
    }
}

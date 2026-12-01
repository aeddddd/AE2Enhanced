package com.github.aeddddd.ae2enhanced.drop;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;

import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * 服务端作用域内的掉落归属会话表。
 *
 * <p>只为工具击杀等短生命周期动作保留会话；会话按维度 + 实体 ID 精确匹配，
 * 并以坐标 + 过期时间作为异步掉落的兜底归属。表内不持实体引用。</p>
 */
public final class DropSessionRegistry implements AutoCloseable {

    private static final int ENTITY_SESSION_TICKS = 400;
    private static final int MAX_SESSIONS = 256;
    private static final double SPATIAL_RADIUS = 4.0D;

    private final Map<Key, DropSession> entitySessions = new HashMap<>();

    public void openEntitySession(EntityLivingBase target, EntityPlayer player,
                                  DropRoute route, @Nullable DropDestination destination) {
        if (target == null || target.world == null || target.world.isRemote || player == null) {
            return;
        }
        World world = target.world;
        int dimension = world.provider == null ? 0 : world.provider.getDimension();
        Key key = new Key(dimension, target.getEntityId());
        if (entitySessions.size() >= MAX_SESSIONS && !entitySessions.containsKey(key)) {
            evictOne(world);
        }
        entitySessions.put(key, new DropSession(
                player.getUniqueID(), route, destination, dimension,
                target.posX, target.posY, target.posZ, target.getEntityId(),
                target.getClass(), world.getTotalWorldTime() + ENTITY_SESSION_TICKS, true));
    }

    @Nullable
    public DropSession forEntity(Entity entity) {
        if (entity == null || entity.world == null || entity.world.isRemote || entitySessions.isEmpty()) {
            return null;
        }
        DropSession session = entitySessions.get(new Key(entity.dimension, entity.getEntityId()));
        if (session == null || !session.matchesEntity(entity)) {
            return null;
        }
        if (entity.world != null && session.isExpired(entity.world)) {
            entitySessions.remove(new Key(entity.dimension, entity.getEntityId()));
            return null;
        }
        return session;
    }

    public void removeEntity(Entity entity) {
        if (entity != null) {
            entitySessions.remove(new Key(entity.dimension, entity.getEntityId()));
        }
    }

    @Nullable
    public DropSession findNear(World world, double x, double y, double z) {
        if (world == null || world.isRemote || entitySessions.isEmpty()) {
            return null;
        }
        double radiusSq = SPATIAL_RADIUS * SPATIAL_RADIUS;
        DropSession best = null;
        double bestDistance = Double.MAX_VALUE;
        for (DropSession session : entitySessions.values()) {
            if (!session.isDeathSession() || session.isExpired(world)
                    || session.getRoute() == DropRoute.NORMAL) {
                continue;
            }
            double distance = session.distanceSq(world, x, y, z);
            if (distance <= radiusSq && distance < bestDistance) {
                best = session;
                bestDistance = distance;
            }
        }
        return best;
    }

    /** 服务器 tick 清理过期会话；不创建新会话。 */
    public void tick(MinecraftServer server) {
        if (server == null || entitySessions.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<Key, DropSession>> iterator = entitySessions.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Key, DropSession> entry = iterator.next();
            World world = server.getWorld(entry.getKey().dimension);
            if (world == null || entry.getValue().isExpired(world)) {
                iterator.remove();
            }
        }
    }

    @Override
    public void close() {
        entitySessions.clear();
        DropSessions.registryClosed(this);
    }

    private void evictOne(World world) {
        Iterator<Map.Entry<Key, DropSession>> iterator = entitySessions.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Key, DropSession> entry = iterator.next();
            if (entry.getValue().isExpired(world)) {
                iterator.remove();
                return;
            }
        }
        iterator = entitySessions.entrySet().iterator();
        if (iterator.hasNext()) {
            iterator.next();
            iterator.remove();
        }
    }

    private static final class Key {
        private final int dimension;
        private final int entityId;

        private Key(int dimension, int entityId) {
            this.dimension = dimension;
            this.entityId = entityId;
        }

        @Override
        public int hashCode() {
            return dimension * 31 + entityId;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Key)) {
                return false;
            }
            Key key = (Key) other;
            return dimension == key.dimension && entityId == key.entityId;
        }
    }
}

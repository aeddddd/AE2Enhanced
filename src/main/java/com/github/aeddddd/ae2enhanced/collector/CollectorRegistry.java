package com.github.aeddddd.ae2enhanced.collector;

import com.github.aeddddd.ae2enhanced.runtime.RuntimeScopes;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import javax.annotation.Nullable;
import java.util.*;

/**
 * 先进 ME 收集器全局索引.
 *
 * 按维度维护所有已加载的收集器,使事件/Mixin 能快速定位到可能覆盖某位置的收集器,
 * 避免每次扫描全世界 TileEntity.
 */
public final class CollectorRegistry implements AutoCloseable {

    private final Map<Integer, Set<TileAdvancedMECollector>> dimensionalCollectors = new HashMap<>();

    public CollectorRegistry() {
    }

    @Nullable
    private static CollectorRegistry instance() {
        com.github.aeddddd.ae2enhanced.runtime.ServerScope scope = RuntimeScopes.currentServer().orElse(null);
        if (scope == null || !scope.acceptingWork()) {
            return null;
        }
        return scope.service(CollectorRegistry.class, CollectorRegistry::new);
    }

    private static Map<Integer, Set<TileAdvancedMECollector>> collectors() {
        CollectorRegistry registry = instance();
        return registry == null ? Collections.emptyMap() : registry.dimensionalCollectors;
    }

    public static void register(TileAdvancedMECollector collector) {
        if (instance() == null || collector.getWorld() == null) return;
        int dim = collector.getWorld().provider.getDimension();
        collectors().computeIfAbsent(dim, k -> Collections.newSetFromMap(new java.util.WeakHashMap<>())).add(collector);
    }

    public static void unregister(TileAdvancedMECollector collector) {
        if (collector.getWorld() == null) return;
        int dim = collector.getWorld().provider.getDimension();
        Set<TileAdvancedMECollector> set = collectors().get(dim);
        if (set != null) {
            set.remove(collector);
        }
    }

    /**
     * 返回覆盖指定坐标的所有可用收集器,按距离从近到远排序.
     */
    public static List<TileAdvancedMECollector> findCollectorsFor(World world, double x, double y, double z) {
        return findCollectorsFor(world, x, y, z, null);
    }

    private static List<TileAdvancedMECollector> findCollectorsFor(World world, double x, double y, double z,
                                                                   @Nullable AxisAlignedBB bounds) {
        int dim = world.provider.getDimension();
        Set<TileAdvancedMECollector> all = collectors().get(dim);
        if (all == null || all.isEmpty()) {
            return Collections.emptyList();
        }

        List<TileAdvancedMECollector> result = new ArrayList<>();
        Vec3d point = new Vec3d(x, y, z);
        for (TileAdvancedMECollector collector : all) {
            if (collector.isInvalid() || collector.getWorld() != world) continue;
            if (!collector.isActive()) continue;
            AxisAlignedBB area = collector.getCollectionArea();
            if (bounds == null ? area.contains(point) : area.intersects(bounds)) {
                result.add(collector);
            }
        }

        result.sort(Comparator.comparingDouble(c -> {
            BlockPos pos = c.getPos();
            double dx = pos.getX() + 0.5 - x;
            double dy = pos.getY() + 0.5 - y;
            double dz = pos.getZ() + 0.5 - z;
            return dx * dx + dy * dy + dz * dz;
        }));

        return result;
    }

    /**
     * 快速检查指定世界是否注册了任何收集器.
     */
    public static boolean hasCollectors(World world) {
        if (world == null) return false;
        int dim = world.provider.getDimension();
        Set<TileAdvancedMECollector> set = collectors().get(dim);
        return set != null && !set.isEmpty();
    }

    /**
     * 查找能够收集指定物品实体的最佳收集器(最近优先).
     */
    @Nullable
    public static TileAdvancedMECollector findBestCollector(EntityItem item) {
        if (item == null || item.world == null || item.world.isRemote) return null;
        return findNearest(item.world, item.posX, item.posY, item.posZ);
    }

    /**
     * 查找指定位置的最佳收集器.
     */
    @Nullable
    public static TileAdvancedMECollector findBestCollector(World world, BlockPos pos) {
        if (world == null || world.isRemote) return null;
        return findNearest(world, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
    }

    /**
     * 查找指定坐标的最佳收集器.
     */
    @Nullable
    public static TileAdvancedMECollector findBestCollector(World world, double x, double y, double z) {
        if (world == null || world.isRemote) return null;
        return findNearest(world, x, y, z);
    }

    /** 单遍取最近收集器；保持 findCollectorsFor 的过滤条件，但省掉建表与全排序。 */
    @Nullable
    private static TileAdvancedMECollector findNearest(World world, double x, double y, double z) {
        Set<TileAdvancedMECollector> all = collectors().get(world.provider.getDimension());
        if (all == null || all.isEmpty()) return null;
        Vec3d point = new Vec3d(x, y, z);
        TileAdvancedMECollector best = null;
        double bestDistance = Double.MAX_VALUE;
        for (TileAdvancedMECollector collector : all) {
            if (collector.isInvalid() || collector.getWorld() != world) continue;
            if (!collector.isActive()) continue;
            if (!collector.getCollectionArea().contains(point)) continue;
            BlockPos pos = collector.getPos();
            double dx = pos.getX() + 0.5 - x;
            double dy = pos.getY() + 0.5 - y;
            double dz = pos.getZ() + 0.5 - z;
            double distance = dx * dx + dy * dy + dz * dz;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = collector;
            }
        }
        return best;
    }

    /**
     * 返回覆盖指定物品实体位置的所有可用收集器,按距离从近到远排序.
     */
    public static List<TileAdvancedMECollector> findCollectorsFor(EntityItem item) {
        return findCollectorsFor(item.world, item.posX, item.posY, item.posZ, item.getEntityBoundingBox());
    }

    /**
     * 返回覆盖指定方块位置的所有可用收集器,按距离从近到远排序.
     */
    public static List<TileAdvancedMECollector> findCollectorsFor(World world, BlockPos pos) {
        return findCollectorsFor(world, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
    }

    @Override
    public void close() {
        dimensionalCollectors.clear();
    }

    public int registeredCollectorCountForTest() {
        int count = 0;
        for (Set<TileAdvancedMECollector> collectors : dimensionalCollectors.values()) {
            count += collectors.size();
        }
        return count;
    }
}

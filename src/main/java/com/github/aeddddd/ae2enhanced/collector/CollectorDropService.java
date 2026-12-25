package com.github.aeddddd.ae2enhanced.collector;

import net.minecraft.entity.item.EntityItem;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.Iterator;
import java.util.List;

public final class CollectorDropService {
    private CollectorDropService() {
    }

    public static ItemStack collectRemaining(World world, double x, double y, double z,
                                             TileAdvancedMECollector first, ItemStack stack) {
        ItemStack left = first.tryCollectStackForced(stack);
        if (left.isEmpty()) return left;
        // 后续查询或注网可能抛错。先扣掉已明确接收的部分，避免调用方重试时再次投递。
        if (left.getCount() < stack.getCount()) stack.setCount(left.getCount());
        for (TileAdvancedMECollector other : CollectorRegistry.findCollectorsFor(world, x, y, z)) {
            if (other == first) continue;
            left = other.tryCollectStackForced(left);
            if (left.isEmpty()) break;
            if (left.getCount() < stack.getCount()) stack.setCount(left.getCount());
        }
        return left;
    }

    public static void collectItemDrops(World world, BlockPos pos, List<ItemStack> drops) {
        List<TileAdvancedMECollector> collectors = CollectorRegistry.findCollectorsFor(world, pos);
        if (collectors.isEmpty()) return;
        Iterator<ItemStack> iterator = drops.iterator();
        while (iterator.hasNext()) {
            ItemStack drop = iterator.next();
            if (drop.isEmpty()) { iterator.remove(); continue; }
            for (TileAdvancedMECollector collector : collectors) {
                ItemStack leftover = collector.tryCollectStackForced(drop);
                if (leftover.isEmpty()) { iterator.remove(); break; }
                if (leftover.getCount() < drop.getCount()) drop.setCount(leftover.getCount());
            }
        }
    }

    public static void collectEntityDrops(World world, BlockPos pos, List<EntityItem> drops) {
        List<TileAdvancedMECollector> collectors = CollectorRegistry.findCollectorsFor(world, pos);
        if (collectors.isEmpty()) return;
        Iterator<EntityItem> iterator = drops.iterator();
        while (iterator.hasNext()) {
            EntityItem drop = iterator.next();
            if (drop == null || drop.getItem().isEmpty()) { iterator.remove(); continue; }
            for (TileAdvancedMECollector collector : collectors) {
                ItemStack leftover = collector.tryCollectStackForced(drop.getItem());
                if (leftover.isEmpty()) { iterator.remove(); break; }
                if (leftover.getCount() < drop.getItem().getCount()) drop.setItem(leftover);
            }
        }
    }
}

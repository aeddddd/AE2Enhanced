package com.github.aeddddd.ae2enhanced.api.dimension;

import net.minecraft.block.Block;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 外部内容注册地板角色配色时使用的方块映射入口。 */
public final class FloorColorMappings {
    private static final Map<Block, Block> MAPPINGS = new ConcurrentHashMap<>();

    private FloorColorMappings() {
    }

    public static void register(Block source, Block target) {
        if (source == null || target == null) {
            throw new IllegalArgumentException("Color block mapping must not be null");
        }
        MAPPINGS.put(source, target);
    }

    public static Block get(Block source) {
        return MAPPINGS.get(source);
    }
}

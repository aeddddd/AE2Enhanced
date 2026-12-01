package com.github.aeddddd.ae2enhanced.drop;

import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

/**
 * 掉落物的最终接收方。
 *
 * <p>实现由具体功能提供（例如工具绑定的 AE 网络），{@link DropRouter} 只负责调用，
 * 不依赖工具或收集器实现，避免包依赖成环。</p>
 */
@FunctionalInterface
public interface DropDestination {

    /**
     * 尝试接收物品。
     *
     * @return 未接收的剩余物；全部接收时返回 {@link ItemStack#EMPTY}
     */
    ItemStack insert(World world, ItemStack stack);
}

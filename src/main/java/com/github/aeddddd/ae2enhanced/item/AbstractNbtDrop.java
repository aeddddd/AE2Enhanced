package com.github.aeddddd.ae2enhanced.item;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.NonNullList;

/**
 * NBT 编码假物品的抽象基类.
 * 封装通用构造与默认 getSubItems 行为.
 *
 * 子类(ItemEnergyDrop / ItemManaDrop / ItemStarlightDrop 等)提供 createStack / getAmount 与各自的 isXxxDrop 判断.
 */
public abstract class AbstractNbtDrop extends Item {

    protected AbstractNbtDrop(String name) {
        setRegistryName(AE2Enhanced.MOD_ID, name);
        setTranslationKey(AE2Enhanced.MOD_ID + "." + name);
        setCreativeTab(null);
    }

    @Override
    public void getSubItems(CreativeTabs tab, NonNullList<ItemStack> items) {
        // 默认不返回任何子类型,避免创造模式物品栏 / JEI 索引
    }
}

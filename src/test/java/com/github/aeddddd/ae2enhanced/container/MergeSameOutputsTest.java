package com.github.aeddddd.ae2enhanced.container;

import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 处理样板“合并相同物品”只改变编码 out 列表，不改变样板 NBT 结构。 */
class MergeSameOutputsTest {

    @BeforeAll
    public static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void identicalOutputsAreSummedAndDistinctOutputsRemain() {
        ItemStack[] merged = ContainerOmniTerm.mergeSameStacks(new ItemStack[] {
                new ItemStack(Items.IRON_INGOT, 3),
                new ItemStack(Items.GOLD_INGOT, 2),
                new ItemStack(Items.IRON_INGOT, 4),
                ItemStack.EMPTY});
        assertEquals(2, merged.length);
        assertEquals(Items.IRON_INGOT, merged[0].getItem());
        assertEquals(7, merged[0].getCount());
        assertEquals(Items.GOLD_INGOT, merged[1].getItem());
        assertEquals(2, merged[1].getCount());
    }

    @Test
    void differentTagsAreNotMerged() {
        ItemStack first = new ItemStack(Items.DYE, 1, 1);
        ItemStack second = new ItemStack(Items.DYE, 1, 2);
        ItemStack[] merged = ContainerOmniTerm.mergeSameStacks(new ItemStack[] {first, second});
        assertEquals(2, merged.length);
    }
}

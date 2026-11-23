package com.github.aeddddd.ae2enhanced.storage;

import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ResourceKeyTest {
    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void keyIgnoresCountButRetainsAIndependentNbtCopy() {
        ItemStack first = new ItemStack(Items.IRON_INGOT, 17);
        first.setTagInfo("FluidStack", new NBTTagCompound());
        ResourceKey key = ResourceKey.of(first);
        first.getTagCompound().setString("kind", "water");
        ItemStack second = new ItemStack(Items.IRON_INGOT, 1);
        second.setTagInfo("FluidStack", new NBTTagCompound());
        ResourceKey same = ResourceKey.of(second);

        assertThat(key).isEqualTo(same);
        assertThat(key.toItemStack().getCount()).isEqualTo(1);
        assertThat(key.toItemStack().hasTagCompound()).isTrue();
    }

    @Test
    void differentNbtAndItemsDoNotShareIdentity() {
        ResourceKey iron = ResourceKey.of(new ItemStack(Items.IRON_INGOT));
        ResourceKey gold = ResourceKey.of(new ItemStack(Items.GOLD_INGOT));
        ItemStack tagged = new ItemStack(Items.IRON_INGOT);
        tagged.setTagInfo("kind", new net.minecraft.nbt.NBTTagString("fluid"));
        assertThat(iron).isNotEqualTo(gold).isNotEqualTo(ResourceKey.of(tagged));
    }

    @Test
    void packetBatchAmountIsNotPartOfFluidIdentity() {
        ItemStack first = new ItemStack(Items.IRON_INGOT);
        NBTTagCompound fluid = new NBTTagCompound();
        fluid.setString("FluidName", "water");
        fluid.setInteger("Amount", 1000);
        first.setTagInfo("FluidStack", fluid);
        ItemStack second = first.copy();
        second.getTagCompound().getCompoundTag("FluidStack").setInteger("Amount", 8000);
        ItemStack normalized = ResourceKey.canonicalStack(first,
                "com.glodblock.github.common.item.ItemFluidPacket");
        ItemStack normalizedOther = ResourceKey.canonicalStack(second,
                "com.glodblock.github.common.item.ItemFluidPacket");
        assertThat(ResourceKey.of(normalized)).isEqualTo(ResourceKey.of(normalizedOther));
        assertThat(normalized.getTagCompound().getCompoundTag("FluidStack").getInteger("Amount"))
                .isEqualTo(1);
        assertThat(first.getTagCompound().getCompoundTag("FluidStack").getInteger("Amount"))
                .isEqualTo(1000);
    }
}

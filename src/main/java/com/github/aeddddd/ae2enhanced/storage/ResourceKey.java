package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.storage.data.IAEItemStack;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;

/** 不带数量的物品资源身份；ae2fc 假物品按其真实 NBT 保留资源类型。 */
public final class ResourceKey implements Comparable<ResourceKey> {
    private final ItemDescriptor descriptor;
    private final String canonical;

    private ResourceKey(ItemDescriptor descriptor) {
        this.descriptor = descriptor;
        ResourceLocation id = descriptor.getItem().getRegistryName();
        this.canonical = String.valueOf(id) + '@' + descriptor.getMeta() + '#'
                + NbtCanonicalizer.canonical(descriptor.getNbtRaw());
    }

    public static ResourceKey of(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            throw new IllegalArgumentException("空物品不能作为资源键");
        }
        return new ResourceKey(new ItemDescriptor(canonicalStack(stack)));
    }

    private static ItemStack canonicalStack(ItemStack stack) {
        return canonicalStack(stack, stack.getItem().getClass().getName());
    }

    static ItemStack canonicalStack(ItemStack stack, String itemClass) {
        if (!"com.glodblock.github.common.item.ItemFluidPacket".equals(itemClass)
                && !"com.glodblock.github.common.item.ItemGasPacket".equals(itemClass)) {
            return stack;
        }
        ItemStack copy = stack.copy();
        copy.setCount(1);
        if (copy.hasTagCompound()) {
            if ("com.glodblock.github.common.item.ItemFluidPacket".equals(itemClass)) {
                copy.getTagCompound().getCompoundTag("FluidStack").setInteger("Amount", 1);
            } else {
                copy.getTagCompound().getCompoundTag("GasStack").setInteger("amount", 1);
            }
        }
        return copy;
    }

    @Nullable
    public static ResourceKey from(@Nullable IAEItemStack stack) {
        return stack == null || stack.getDefinition().isEmpty() ? null : of(stack.getDefinition());
    }

    public ItemStack toItemStack() {
        return descriptor.toItemStack();
    }

    public ItemDescriptor descriptor() {
        return descriptor;
    }

    public String canonicalForTest() {
        return canonical;
    }

    @Override
    public int compareTo(ResourceKey other) {
        return canonical.compareTo(other.canonical);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ResourceKey && canonical.equals(((ResourceKey) other).canonical);
    }

    @Override
    public int hashCode() {
        return canonical.hashCode();
    }

    @Override
    public String toString() {
        return canonical;
    }
}

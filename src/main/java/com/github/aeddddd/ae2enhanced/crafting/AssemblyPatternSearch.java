package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;

/** 装配枢纽样板搜索文本：样板名、模组名、输入与产出的显示名。 */
public final class AssemblyPatternSearch {

    private AssemblyPatternSearch() {
    }

    public static String text(ItemStack pattern, @Nullable ICraftingPatternDetails details,
            @Nullable AssemblyPatternRecord record) {
        StringBuilder builder = new StringBuilder(pattern.getDisplayName());
        ResourceLocation registry = pattern.getItem().getRegistryName();
        if (registry != null) {
            builder.append('\u0000').append(registry);
        }
        if (record != null) {
            append(builder, record.condensedInputs());
            append(builder, record.outputs());
        } else if (details != null) {
            append(builder, details.getCondensedInputs());
            append(builder, details.getCondensedOutputs());
        }
        return builder.toString();
    }

    private static void append(StringBuilder builder, @Nullable IAEItemStack[] stacks) {
        if (stacks == null) {
            return;
        }
        for (IAEItemStack stack : stacks) {
            if (stack == null || stack.getDefinition() == null) {
                continue;
            }
            builder.append('\u0000').append(stack.getDefinition().getDisplayName());
        }
    }
}

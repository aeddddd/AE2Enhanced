package com.github.aeddddd.ae2enhanced.crafting.smartpattern;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;

class SmartRecipeReturnsTest {

    @org.junit.jupiter.api.BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void returnsSurviveSmartRecipeNbt() {
        IAEItemStack input = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        IAEItemStack output = AEItemStack.fromItemStack(new ItemStack(Items.GOLD_INGOT));
        IAEItemStack catalyst = AEItemStack.fromItemStack(new ItemStack(Items.DIAMOND));
        Map<IAEItemStack, Long> returns = new LinkedHashMap<>();
        returns.put(catalyst, 1L);
        SmartRecipe recipe = new SmartRecipe(new IAEItemStack[] {input}, new IAEItemStack[] {output},
                false, returns);

        SmartRecipe restored = SmartRecipe.fromNBT(recipe.toNBT());

        assertThat(restored.getReturns()).containsKey(RecursiveCraftingHelper.canon(catalyst));
        SmartPatternSubDetails details = new SmartPatternSubDetails(new ItemStack(Items.PAPER), restored);
        assertThat(details.returnsPerCraft()).containsKey(RecursiveCraftingHelper.canon(catalyst));
    }
}

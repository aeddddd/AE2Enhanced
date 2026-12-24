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

import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;

class SmartRecipeReturnsTest {

    @org.junit.jupiter.api.BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void scaleChecksEverySlotAndReturnBeforeCommit() {
        IAEItemStack input = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT, 2));
        IAEItemStack output = AEItemStack.fromItemStack(new ItemStack(Items.GOLD_INGOT, 2));
        IAEItemStack jar = AEItemStack.fromItemStack(new ItemStack(Items.GLASS_BOTTLE));
        SmartRecipe recipe = new SmartRecipe(new IAEItemStack[]{input, null}, new IAEItemStack[]{output},
                false, Collections.singletonMap(jar, 1L));
        SmartPatternSubDetails original = new SmartPatternSubDetails(ItemStack.EMPTY, SmartRecipe.fromNBT(recipe.toNBT()));
        assertThat(recipe.divideAmounts(2)).isFalse();
        assertThat(recipe.getInputs()[0].getStackSize()).isEqualTo(2);
        assertThat(recipe.multiplyAmounts(3)).isTrue();
        assertThat(recipe.getInputs()[0].getStackSize()).isEqualTo(6);
        assertThat(recipe.getOutputs()[0].getStackSize()).isEqualTo(6);
        assertThat(recipe.getReturns()).containsEntry(jar, 3L);
        assertThat(new SmartPatternSubDetails(ItemStack.EMPTY, recipe)).isNotEqualTo(original);
        assertThat(recipe.divideAmounts(3)).isTrue();
        assertThat(new SmartPatternSubDetails(ItemStack.EMPTY, recipe)).isEqualTo(original);
        recipe.getOutputs()[0].setStackSize(Integer.MAX_VALUE / 2L + 1);
        assertThat(recipe.multiplyAmounts(2)).isFalse();
        assertThat(recipe.getInputs()[0].getStackSize()).isEqualTo(2);
        assertThat(recipe.getOutputs()[0].getStackSize()).isEqualTo(1073741824L);
        assertThat(recipe.getReturns()).containsEntry(jar, 1L);
    }

    @Test
    void overflowingReturnsAndInvalidFactorsLeaveSlotsAlone() {
        IAEItemStack jar = AEItemStack.fromItemStack(new ItemStack(Items.GLASS_BOTTLE));
        SmartRecipe recipe = new SmartRecipe(new IAEItemStack[]{jar}, new IAEItemStack[]{jar}, false,
                Collections.singletonMap(jar, Long.MAX_VALUE / 2 + 1));
        assertThat(recipe.multiplyAmounts(2)).isFalse();
        assertThat(recipe.multiplyAmounts(0)).isFalse();
        assertThat(recipe.divideAmounts(0)).isFalse();
        assertThat(recipe.getInputs()[0].getStackSize()).isOne();
        assertThat(recipe.getOutputs()[0].getStackSize()).isOne();
        assertThat(recipe.getReturns()).containsEntry(jar, Long.MAX_VALUE / 2 + 1);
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

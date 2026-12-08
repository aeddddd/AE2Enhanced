package com.github.aeddddd.ae2enhanced.im;

import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.ReusePatternBuilder;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RecipeRemainingResolverTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void returnsNullForPatternsWithoutRecipeAccess() {
        IAEItemStack iron = stack(Items.IRON_INGOT);
        ICraftingPatternDetails processing = new ProcessingPatternBuilder(output())
                .addPreciseInput(1, iron)
                .build();

        assertThat(RecipeRemainingResolver.remainingPerCraft(processing)).isNull();
    }

    @Test
    void returnsEmptyTableForAPureConsumptionRecipe() {
        IAEItemStack iron = stack(Items.IRON_INGOT);
        ICraftingPatternDetails pattern = new ReusePatternBuilder(output())
                .addPreciseInput(1, iron)
                .build();

        Map<IAEItemStack, Long> table = RecipeRemainingResolver.remainingPerCraft(pattern);

        assertThat(table).isNotNull();
        assertThat(table).isEmpty();
    }

    @Test
    void returnsReusedInputPerCraftAndCachesItForThePattern() {
        IAEItemStack iron = stack(Items.IRON_INGOT);
        ICraftingPatternDetails pattern = new ReusePatternBuilder(output())
                .addPreciseInput(1, iron)
                .reused(iron)
                .build();

        Map<IAEItemStack, Long> first = RecipeRemainingResolver.remainingPerCraft(pattern);
        Map<IAEItemStack, Long> second = RecipeRemainingResolver.remainingPerCraft(pattern);

        assertThat(first).containsEntry(RecursiveCraftingHelper.canon(iron), 1L);
        assertThat(second).isSameAs(first);
    }

    private static IAEItemStack output() {
        return AEItemStack.fromItemStack(new ItemStack(Items.REDSTONE));
    }

    private static IAEItemStack stack(Item item) {
        return AEItemStack.fromItemStack(new ItemStack(item));
    }
}

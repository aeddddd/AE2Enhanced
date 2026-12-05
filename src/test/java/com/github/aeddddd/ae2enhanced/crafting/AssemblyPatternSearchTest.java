package com.github.aeddddd.ae2enhanced.crafting;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/** 装配搜索必须覆盖输入、产出和模组名，而不只是样板自身显示名。 */
class AssemblyPatternSearchTest {

    @org.junit.jupiter.api.BeforeAll
    static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    @Test
    void searchTextIncludesInputsAndOutputs() {
        IAEItemStack input = SimulationEnv.block(Blocks.STONE);
        IAEItemStack output = SimulationEnv.block(Blocks.DIRT);
        ICraftingPatternDetails details = new ProcessingPatternBuilder(output)
                .addPreciseInput(2, input)
                .build();

        String text = AssemblyPatternSearch.text(new ItemStack(Items.PAPER), details, null);

        assertThat(text).contains(input.getDefinition().getDisplayName());
        assertThat(text).contains(output.getDefinition().getDisplayName());
        assertThat(text).contains("minecraft");
    }
}

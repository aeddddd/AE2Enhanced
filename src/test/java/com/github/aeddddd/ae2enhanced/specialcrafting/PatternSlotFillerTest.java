package com.github.aeddddd.ae2enhanced.specialcrafting;

import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.test.support.ReusePatternBuilder;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PatternSlotFillerTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void returnsNullWhenNetInputCannotCoverTheEncodedSlot() {
        IAEItemStack iron = stack(Items.IRON_INGOT);
        ICraftingPatternDetails pattern = new ReusePatternBuilder(output())
                .addPreciseInput(2, iron)
                .build();
        Map<IAEItemStack, Long> variants = new HashMap<IAEItemStack, Long>();
        variants.put(RecursiveCraftingHelper.canon(iron), -2L);

        assertThat(PatternSlotFiller.fillSlots(pattern, variants)).isNull();
    }

    @Test
    void fallsBackToASubstituteWhenTheEncodedInputIsExhausted() {
        IAEItemStack iron = stack(Items.IRON_INGOT);
        IAEItemStack gold = stack(Items.GOLD_INGOT);
        ICraftingPatternDetails pattern = new ReusePatternBuilder(output())
                .addPreciseInput(1, iron)
                .nativeStyleSubstituteList()
                .substituteAlternatives(iron, gold)
                .build();
        Map<IAEItemStack, Long> variants = new HashMap<IAEItemStack, Long>();
        variants.put(RecursiveCraftingHelper.canon(iron), -1L);
        variants.put(RecursiveCraftingHelper.canon(gold), 1L);

        IAEItemStack[] selected = PatternSlotFiller.fillSlots(pattern, variants);

        assertThat(selected).isNotNull();
        assertThat(selected).hasSize(1);
        assertThat(selected[0]).isEqualTo(RecursiveCraftingHelper.canon(gold));
    }

    private static IAEItemStack output() {
        return AEItemStack.fromItemStack(new ItemStack(Items.REDSTONE));
    }

    private static IAEItemStack stack(Item item) {
        return AEItemStack.fromItemStack(new ItemStack(item));
    }
}

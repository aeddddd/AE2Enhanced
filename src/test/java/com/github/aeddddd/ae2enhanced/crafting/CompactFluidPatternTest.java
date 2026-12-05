package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.items.misc.ItemEncodedPattern;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecipeMathematics;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.ReusePatternBuilder;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import com.github.aeddddd.ae2enhanced.tile.TileAssemblyController;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagByte;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 流体类样板的“是否真正需要替换”与普通合成视图的契约. */
class CompactFluidPatternTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    private static ItemStack patternStack() {
        ItemStack stack = new ItemStack(new ItemEncodedPattern());
        stack.setTagInfo("crafting", new NBTTagByte((byte) 1));
        return stack;
    }

    private static ICraftingPatternDetails details() {
        return new ReusePatternBuilder(AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT))).build();
    }

    @Test
    void compactDetailsCarryTheFluidFlagForPushPattern() {
        AssemblyPatternRecord fluidRecord = AssemblyPatternRecord.create(
                patternStack(), details(), false, true);
        assertThat(new TileAssemblyController()
                .isFluidPattern(new CompactPatternDetails(fluidRecord))).isTrue();
    }

    @Test
    void nonFluidRecordIsNotTreatedAsFluid() {
        AssemblyPatternRecord normalRecord = AssemblyPatternRecord.create(
                patternStack(), details(), false, false);
        assertThat(new TileAssemblyController()
                .isFluidPattern(new CompactPatternDetails(normalRecord))).isFalse();
    }

    @Test
    void compactDetailsExposeSourceRecipeReturns() {
        IAEItemStack output = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        IAEItemStack catalyst = AEItemStack.fromItemStack(new ItemStack(Items.GOLD_INGOT));
        IAEItemStack low = AEItemStack.fromItemStack(new ItemStack(Items.STICK));
        ICraftingPatternDetails source = new ReusePatternBuilder(output)
                .addPreciseInput(1, catalyst)
                .addPreciseInput(4, low)
                .reused(catalyst)
                .build();
        AssemblyPatternRecord record = AssemblyPatternRecord.create(
                patternStack(), source, false, false);

        Map<IAEItemStack, Long> returns = RecipeMathematics.returnsPerCraft(record.details());

        assertThat(returns).containsKey(RecursiveCraftingHelper.canon(catalyst));
    }

    @Test
    void craftableViewForcesCraftableAndDelegatesInputsOutputs() {
        ICraftingPatternDetails source = details();
        CraftablePatternView view = new CraftablePatternView(source);

        assertThat(view.isCraftable()).isTrue();
        assertThat(view.getPattern()).isSameAs(source.getPattern());
        assertThat(view.getOutputs()).isEqualTo(source.getOutputs());
        assertThat(view.getInputs()).isEqualTo(source.getInputs());
    }

    @Test
    void craftableViewForwardsRecipeReturns() {
        IAEItemStack output = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        IAEItemStack catalyst = AEItemStack.fromItemStack(new ItemStack(Items.GOLD_INGOT));
        IAEItemStack low = AEItemStack.fromItemStack(new ItemStack(Items.STICK));
        ICraftingPatternDetails source = new ReusePatternBuilder(output)
                .addPreciseInput(1, catalyst)
                .addPreciseInput(4, low)
                .reused(catalyst)
                .build();

        Map<IAEItemStack, Long> returns = RecipeMathematics.returnsPerCraft(
                new CraftablePatternView(source));

        assertThat(returns).containsKey(RecursiveCraftingHelper.canon(catalyst));
    }
}

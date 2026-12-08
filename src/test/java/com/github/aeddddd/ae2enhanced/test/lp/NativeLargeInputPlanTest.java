package com.github.aeddddd.ae2enhanced.test.lp;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import appeng.helpers.PatternHelper;

import com.github.aeddddd.ae2enhanced.test.support.PlanView;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

class NativeLargeInputPlanTest {
    @org.junit.jupiter.api.BeforeAll
    static void boot() { com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot(); }

    @Test
    void nativePatternWithTenInputsPlans() {
        SimulationEnv env = new SimulationEnv();
        ItemStack patternStack = new ItemStack(Items.PAPER);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setBoolean("crafting", false);
        NBTTagList in = new NBTTagList();
        net.minecraft.block.Block[] blocks = {Blocks.STONE, Blocks.DIRT, Blocks.COBBLESTONE,
                Blocks.GRAVEL, Blocks.SAND, Blocks.LOG, Blocks.PLANKS, Blocks.GLASS,
                Blocks.WOOL, Blocks.BRICK_BLOCK};
        for (net.minecraft.block.Block block : blocks) {
            in.appendTag(new ItemStack(block).writeToNBT(new NBTTagCompound()));
            env.addStoredItem(SimulationEnv.block(block));
        }
        NBTTagList out = new NBTTagList();
        out.appendTag(new ItemStack(Blocks.GOLD_BLOCK).writeToNBT(new NBTTagCompound()));
        tag.setTag("in", in);
        tag.setTag("out", out);
        patternStack.setTagCompound(tag);
        PatternHelper details = new PatternHelper(patternStack, null);
        env.addPattern(details);

        PlanView plan = PlanView.of(env.runIm(SimulationEnv.block(Blocks.GOLD_BLOCK)));

        assertThat(plan.simulation()).isFalse();
        assertThat(plan.missingItems()).isEmpty();
        assertThat(plan.patternTimes()).isNotEmpty();
    }
}

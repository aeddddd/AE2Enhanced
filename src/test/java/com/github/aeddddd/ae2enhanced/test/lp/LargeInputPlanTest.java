package com.github.aeddddd.ae2enhanced.test.lp;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import net.minecraft.init.Blocks;

import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.test.support.PlanView;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

class LargeInputPlanTest {
    @org.junit.jupiter.api.BeforeAll
    static void boot() { com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot(); }

    @Test
    void tenInputPatternIsPlanned() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack output = SimulationEnv.block(Blocks.GOLD_BLOCK);
        ProcessingPatternBuilder builder = new ProcessingPatternBuilder(output);
        net.minecraft.block.Block[] inputs = {Blocks.STONE, Blocks.DIRT, Blocks.COBBLESTONE,
                Blocks.GRAVEL, Blocks.SAND, Blocks.LOG, Blocks.PLANKS, Blocks.GLASS,
                Blocks.WOOL, Blocks.BRICK_BLOCK};
        for (net.minecraft.block.Block block : inputs) {
            IAEItemStack input = SimulationEnv.block(block);
            builder.addPreciseInput(1, input);
            env.addStoredItem(input);
        }
        env.addPattern(builder.build());

        PlanView plan = PlanView.of(env.runIm(output));

        assertThat(plan.simulation()).isFalse();
        assertThat(plan.missingItems()).isEmpty();
        assertThat(plan.patternTimes()).isNotEmpty();
    }
}

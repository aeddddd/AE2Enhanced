package com.github.aeddddd.ae2enhanced.specialcrafting;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;

import org.junit.jupiter.api.Test;

import net.minecraft.init.Blocks;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/** long 投影必须同时约束每样板输入，不能只看替代变体的增量。 */
class ResolvedPlanLongProjectionTest {

    @org.junit.jupiter.api.BeforeAll
    static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    @Test
    void aggregateInputsAcrossExecutionsMustFitLong() {
        IAEItemStack input = SimulationEnv.block(Blocks.STONE);
        IAEItemStack output = SimulationEnv.block(Blocks.DIRT);
        ICraftingPatternDetails pattern = new ProcessingPatternBuilder(output)
                .addPreciseInput(2, input)
                .build();
        long count = Long.MAX_VALUE / 2 + 1;

        ResolvedPlan.ExecutionRecord execution = ResolvedPlan.executionRecordForTest(
                pattern, Collections.emptyMap(), HugeCount.of(count));

        assertThat(ResolvedPlan.executionsFitLongForTest(Collections.singletonList(execution))).isFalse();
        ResolvedPlan.ExecutionRecord single = ResolvedPlan.executionRecordForTest(
                pattern, Collections.emptyMap(), HugeCount.of(1L));
        assertThat(ResolvedPlan.executionsFitLongForTest(Collections.singletonList(single))).isTrue();
    }
}

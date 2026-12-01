package com.github.aeddddd.ae2enhanced.test.lp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecipeCycleAnalysis;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.ImTestSupport;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.ReusePatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

import net.minecraft.init.Blocks;
import net.minecraft.item.Item;

public class RecipeGraphContractTest {
    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static PlanSnapshot.StackRef ref(String id, int count) {
        PlanSnapshot.StackRef ref = new PlanSnapshot.StackRef();
        ref.id = id;
        ref.count = count;
        return ref;
    }

    @Test
    public void substituteInputsParticipateInInitialSccComputation() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = SimulationEnv.block(Blocks.STONE);
        IAEItemStack b = SimulationEnv.block(Blocks.COBBLESTONE);
        IAEItemStack c = SimulationEnv.block(Blocks.DIRT);
        IAEItemStack d = SimulationEnv.block(Blocks.STONEBRICK);
        env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(1, b).build());
        env.addPattern(new ProcessingPatternBuilder(b).addPreciseInput(1, c).build());
        env.addPattern(new ReusePatternBuilder(c).addPreciseInput(1, d)
                .nativeStyleSubstituteList().substituteAlternatives(d, a).canSubstitute(true).build());

        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Integer scc = index.sccIdOf(RecursiveCraftingHelper.canon(a));
        assertEquals(3, index.sccSizeOf(a));
        assertEquals(scc, index.sccIdOf(RecursiveCraftingHelper.canon(b)));
        assertEquals(scc, index.sccIdOf(RecursiveCraftingHelper.canon(c)));
        org.junit.jupiter.api.Assertions.assertNotEquals(scc, index.sccIdOf(RecursiveCraftingHelper.canon(d)));
        RecipeCycleAnalysis.Summary analysis = RecipeCycleAnalysis.analyze(index);
        assertEquals(3, analysis.fullLargest);
        assertEquals(1, analysis.returnBaseLargest);
        assertTrue(analysis.classify(index.patternsFor(RecursiveCraftingHelper.canon(c)).get(0))
                .has(RecipeCycleAnalysis.CycleRole.SUBSTITUTE));
    }

    @Test
    public void byproductCycleIsNotPrimaryOrSubstituteCycle() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = ImTestSupport.key(1);
        IAEItemStack b = ImTestSupport.key(2);
        IAEItemStack c = ImTestSupport.key(3);
        ICraftingPatternDetails coproduct = env.addPattern(new ProcessingPatternBuilder(a, b)
                .addPreciseInput(1, c).build());
        ICraftingPatternDetails primary = env.addPattern(new ProcessingPatternBuilder(c)
                .addPreciseInput(1, b).build());
        RecipeCycleAnalysis.Summary analysis = RecipeCycleAnalysis.analyze(NetworkPatternIndex.of(env.craftingGrid()));
        assertEquals(1, analysis.primaryBaseLargest);
        assertEquals(2, analysis.coproductBaseLargest);
        assertTrue(analysis.classify(coproduct).has(RecipeCycleAnalysis.CycleRole.BYPRODUCT));
        assertTrue(analysis.classify(coproduct).has(RecipeCycleAnalysis.CycleRole.SHARED_OUTPUT));
        assertFalse(analysis.classify(coproduct).has(RecipeCycleAnalysis.CycleRole.SUBSTITUTE));
        assertTrue(analysis.classify(primary).has(RecipeCycleAnalysis.CycleRole.PRIMARY));
    }

    @Test
    public void containerReturnCanCreateRealCrossPatternCycle() {
        PlanSnapshot snap = new PlanSnapshot();
        PlanSnapshot.StackRef x = ref("minecraft:stone", 1);
        PlanSnapshot.StackRef y = ref("minecraft:dirt", 1);
        PlanSnapshot.StackRef z = ref("minecraft:cobblestone", 1);
        PlanSnapshot.PatternEntry container = new PlanSnapshot.PatternEntry();
        container.outputs.add(x);
        container.inputs.add(y);
        container.returns = new java.util.ArrayList<>();
        container.returns.add(z);
        PlanSnapshot.PatternEntry yProducer = new PlanSnapshot.PatternEntry();
        yProducer.outputs.add(y);
        yProducer.inputs.add(z);
        snap.patterns.add(container);
        snap.patterns.add(yProducer);

        Map<String, Item> items = new HashMap<>();
        SimulationEnv env = SnapshotPlanSupport.envOf(snap, items);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        RecipeCycleAnalysis.Summary analysis = RecipeCycleAnalysis.analyze(index);
        ICraftingPatternDetails restored = index.patternsFor(RecursiveCraftingHelper
                .canon(SnapshotPlanSupport.toAe(x, items))).get(0);
        assertEquals(1, analysis.coproductBaseLargest);
        assertEquals(2, analysis.returnBaseLargest);
        assertTrue(analysis.classify(restored).has(RecipeCycleAnalysis.CycleRole.RETURN_CONTAINER));
        assertTrue(analysis.classify(restored).has(RecipeCycleAnalysis.CycleRole.SHARED_OUTPUT));
    }

    @Test
    public void inputReturnAndSelfLoopsUseNetAmounts() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack x = ImTestSupport.key(4);
        IAEItemStack y = ImTestSupport.key(5);
        IAEItemStack gainKey = ImTestSupport.key(6);
        IAEItemStack consumingKey = ImTestSupport.key(7);
        ICraftingPatternDetails reused = env.addPattern(new ReusePatternBuilder(x)
                .addPreciseInput(1, y).reused(y).build());
        ICraftingPatternDetails gain = env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(gainKey, 2))
                .addPreciseInput(1, gainKey).build());
        ICraftingPatternDetails consuming = env.addPattern(new ProcessingPatternBuilder(consumingKey)
                .addPreciseInput(2, consumingKey).build());
        RecipeCycleAnalysis.Summary analysis = RecipeCycleAnalysis.analyze(NetworkPatternIndex.of(env.craftingGrid()));
        assertTrue(analysis.classify(reused).has(RecipeCycleAnalysis.CycleRole.RETURN_INPUT));
        assertTrue(analysis.classify(reused).has(RecipeCycleAnalysis.CycleRole.SELF_PRESERVING));
        assertTrue(analysis.classify(reused).isReducibleSelfOnlyForTest());
        assertTrue(analysis.classify(gain).has(RecipeCycleAnalysis.CycleRole.SELF_GAIN));
        assertFalse(analysis.classify(gain).isReducibleSelfOnlyForTest());
        assertTrue(analysis.classify(consuming).has(RecipeCycleAnalysis.CycleRole.SELF_CONSUMING));
        assertTrue(analysis.classify(consuming).isReducibleSelfOnlyForTest());
    }
}

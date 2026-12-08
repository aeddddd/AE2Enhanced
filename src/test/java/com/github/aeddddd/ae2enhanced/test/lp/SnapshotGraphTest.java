package com.github.aeddddd.ae2enhanced.test.lp;

import com.github.aeddddd.ae2enhanced.im.RecipeMathematics;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.im.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 复杂度指标的独立小图定义测试。 */
public class SnapshotGraphTest {

    @Test
    public void cycleRankAndCondensedDepthUseGraphDefinitions() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = SimulationEnv.block(net.minecraft.init.Blocks.STONE);
        IAEItemStack b = SimulationEnv.block(net.minecraft.init.Blocks.COBBLESTONE);
        IAEItemStack tail = SimulationEnv.block(net.minecraft.init.Blocks.DIRT);
        env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(1, b).build());
        env.addPattern(new ProcessingPatternBuilder(b).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(tail).addPreciseInput(1, a).build());

        SnapshotGraph graph = SnapshotGraph.analyze(env);
        assertEquals(3, graph.nodes.size());
        assertEquals(3, graph.edges);
        assertEquals(2, graph.components.size());
        assertEquals(1, graph.cyclicComponents);
        assertEquals(1, graph.cycleRank, "双键环的环秩 E−V+1 必须为 1");
        assertEquals(2, graph.maxScc);
        assertEquals(2, graph.condensedDepth, "尾单元→环的深度为两个冷凝节点");
        assertEquals(0, graph.selfLoops);
        assertEquals(1, graph.maxComponentCycleRank);
        assertEquals(2, graph.cycleWeightedNodes);
        double expectedD2 = 100.0 * (3.0 / 10_000 + 4.0 * 2 / 160 + 16.0 / 160 + 64.0 / 9) / 85;
        assertEquals(expectedD2, graph.difficultyD2(), 1e-9);

        SnapshotGraph cycle = graph.reachable(a);
        assertEquals(2, cycle.nodes.size(), "环内请求不应包含尾单元");
        assertEquals(2, cycle.edges);
        assertEquals(1, cycle.cycleRank);
        SnapshotGraph raw = graph.reachable(com.github.aeddddd.ae2enhanced.test.support.ImTestSupport.key(50));
        assertEquals(1, raw.nodes.size(), "无生产者请求保留一个原料节点");
        assertEquals(0, raw.edges);
        assertEquals(0, raw.cycleRank);
        assertEquals(1, raw.condensedDepth);
    }

    @Test
    public void snapshotReturnsAreRestoredIntoGraph() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
        PlanSnapshot snap = new PlanSnapshot();
        PlanSnapshot.PatternEntry pattern = new PlanSnapshot.PatternEntry();
        PlanSnapshot.StackRef output = new PlanSnapshot.StackRef();
        output.id = "minecraft:stone";
        output.count = 1;
        PlanSnapshot.StackRef input = new PlanSnapshot.StackRef();
        input.id = "minecraft:dirt";
        input.count = 1;
        PlanSnapshot.StackRef returned = new PlanSnapshot.StackRef();
        returned.id = "minecraft:cobblestone";
        returned.count = 2;
        pattern.outputs.add(output);
        pattern.inputs.add(input);
        pattern.returns = new ArrayList<>();
        pattern.returns.add(returned);
        snap.patterns.add(pattern);

        Map<String, net.minecraft.item.Item> items = new HashMap<>();
        SimulationEnv env = SnapshotPlanSupport.envOf(snap, items);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        IAEItemStack outputKey = RecursiveCraftingHelper.canon(SnapshotPlanSupport.toAe(output, items));
        IAEItemStack returnKey = RecursiveCraftingHelper.canon(SnapshotPlanSupport.toAe(returned, items));
        ICraftingPatternDetails restored = index.patternsFor(outputKey).get(0);
        assertEquals(2L, com.github.aeddddd.ae2enhanced.im.RecipeMathematics
                .returnsPerCraft(restored).get(returnKey).longValue());
        assertTrue(NetworkPatternIndex.graphOutputs(restored).contains(returnKey));
    }

    @Test
    public void nullSnapshotSlotsAreNotResourceReferences() {
        PlanSnapshot snap = new PlanSnapshot();
        PlanSnapshot.PatternEntry pattern = new PlanSnapshot.PatternEntry();
        pattern.inputs.add(null);
        pattern.outputs.add(null);
        pattern.rawSlots = new java.util.ArrayList<>();
        pattern.rawSlots.add(null);
        snap.patterns.add(pattern);
        assertTrue(SnapshotGraph.references(snap, true).isEmpty(), "空槽不得计入 NBT 或节点统计");
    }
}

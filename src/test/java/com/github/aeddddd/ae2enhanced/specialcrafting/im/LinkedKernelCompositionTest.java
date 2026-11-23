package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecipeMathematics;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/** 单一"上游生产中间物 → 下游消费"的链接合并。 */
public class LinkedKernelCompositionTest {
    private static final BigInteger ZERO = BigInteger.ZERO;
    private static final BigInteger ONE = BigInteger.ONE;

    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static IAEItemStack intermediate() {
        return SimulationEnv.block(Blocks.DIRT);
    }

    private static IAEItemStack upstreamPartner() {
        return SimulationEnv.block(Blocks.COBBLESTONE);
    }

    private static IAEItemStack upstreamRaw() {
        return SimulationEnv.block(Blocks.STONE);
    }

    private static IAEItemStack downstreamRoot() {
        return SimulationEnv.block(Blocks.GRAVEL);
    }

    private static IAEItemStack downstreamPartner() {
        return SimulationEnv.block(Blocks.SAND);
    }

    private static IAEItemStack downstreamRaw() {
        return SimulationEnv.block(Blocks.GLASS);
    }

    private static IAEItemStack canon(IAEItemStack stack) {
        return RecursiveCraftingHelper.canon(stack);
    }

    private static SearchBudget budget() {
        return new SearchBudget(200000, 2000000, 50000000, System.nanoTime() + 60000000000L);
    }

    private static Map<IAEItemStack, BigInteger> stock(Object... pairs) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            IAEItemStack key = canon((IAEItemStack) pairs[index]);
            BigInteger amount = BigInteger.valueOf(((Number) pairs[index + 1]).longValue());
            if (amount.signum() > 0) {
                result.put(key, amount);
            }
        }
        return result;
    }

    private static NetworkPatternIndex linkedIndex(SimulationEnv env, boolean downstreamUsesUpstreamRaw) {
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(intermediate(), 2))
                .addPreciseInput(1, upstreamPartner()).addPreciseInput(1, upstreamRaw()).build());
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(upstreamPartner(), 2))
                .addPreciseInput(1, intermediate()).build());
        ProcessingPatternBuilder sink = new ProcessingPatternBuilder(SimulationEnv.mult(downstreamRoot(), 2))
                .addPreciseInput(1, downstreamPartner()).addPreciseInput(1, intermediate())
                .addPreciseInput(1, downstreamRaw());
        if (downstreamUsesUpstreamRaw) {
            sink.addPreciseInput(1, upstreamRaw());
        }
        env.addPattern(sink.build());
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(downstreamPartner(), 2))
                .addPreciseInput(1, downstreamRoot()).build());
        return NetworkPatternIndex.of(env.craftingGrid());
    }

    private static CycleKernel upstream(NetworkPatternIndex index, Map<IAEItemStack, BigInteger> stock) {
        return CycleKernel.create(index, intermediate(), stock, ONE);
    }

    private static CycleKernel downstream(NetworkPatternIndex index, Map<IAEItemStack, BigInteger> stock,
            long target) {
        return CycleKernel.create(index, downstreamRoot(), stock, BigInteger.valueOf(target));
    }

    private static List<IAEItemStack> union(List<IAEItemStack> first, List<IAEItemStack> second) {
        List<IAEItemStack> result = new ArrayList<>(first);
        result.addAll(second);
        return StableOrder.sortedKeys(new java.util.LinkedHashSet<>(result));
    }

    private static IntegerSolver.Result solveCombined(NetworkPatternIndex index, List<IAEItemStack> keys,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> demands) throws InterruptedException {
        IntegerModel combined = IntegerModelBuilder.build(index, StableOrder.sortedKeys(keys), stock, demands);
        List<Integer> demandRows = new ArrayList<>();
        for (int row = 0; row < combined.keys.size(); row++) {
            if (demands.getOrDefault(combined.keys.get(row), ZERO).signum() > 0) {
                demandRows.add(row);
            }
        }
        IntegerSolver.Result solved = IntegerSolver.solve(combined, demandRows, budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, solved.status, solved.reason);
        return solved;
    }

    private static Map<IAEItemStack, BigInteger> deficitsOf(IntegerSolver.Result solved, IntegerModel model) {
        Map<IAEItemStack, BigInteger> deficits = new LinkedHashMap<>();
        for (int row = 0; row < model.keys.size(); row++) {
            if (solved.deficits[row].signum() > 0) {
                deficits.put(model.keys.get(row), solved.deficits[row]);
            }
        }
        return deficits;
    }

    @Test
    public void linkedDeliveryMatchesCombinedModel() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = linkedIndex(env, false);
        CycleKernel source = upstream(index, stock(upstreamPartner(), 1, upstreamRaw(), 8));
        CycleKernel sink = downstream(index, stock(downstreamRoot(), 1, downstreamPartner(), 1, downstreamRaw(), 3),
                1);
        assertEquals(CycleKernel.Status.READY, source.status, source.reason);
        assertEquals(CycleKernel.Status.READY, sink.status, sink.reason);
        assertNull(source.initialStock.get(canon(intermediate())));

        KernelComposition linked = KernelComposition.composeLinked(source, sink, intermediate(),
                BigInteger.valueOf(2), budget(), null);
        assertEquals(KernelComposition.Status.EXACT, linked.status, linked.reason);
        assertEquals(ONE, linked.delivery);
        assertEquals(canon(intermediate()), linked.sharedKey);
        assertEquals(linked.upperBound, linked.lowerBound);
        assertEquals(ZERO, linked.gap);
        assertNull(linked.initialStock.get(canon(intermediate())), "上游没有中间物初始库存，不应被凭空加上");
        assertEquals(ONE, linked.finalStock.get(canon(intermediate())), "最终中间物 = 上游终态 + 下游终态 − 交付");
        assertTrue(linked.deficits.isEmpty(), "两侧均无缺料: " + linked.deficits);

        List<IAEItemStack> keys = union(source.keys, sink.keys);
        Map<IAEItemStack, BigInteger> stock = stock(upstreamPartner(), 1, upstreamRaw(), 8,
                downstreamRoot(), 1, downstreamPartner(), 1, downstreamRaw(), 3);
        Map<IAEItemStack, BigInteger> demands = new LinkedHashMap<>();
        demands.put(canon(downstreamRoot()), ONE.add(ONE));
        IntegerSolver.Result solved = solveCombined(index, keys, stock, demands);
        assertEquals(solved.objectives, linked.objectives, "链接合并五段目标必须等于同一原模型精确解");
        IntegerModel combined = IntegerModelBuilder.build(index, StableOrder.sortedKeys(keys), stock, demands);
        assertEquals(deficitsOf(solved, combined), linked.deficits);

        assertNotNull(linked.witness, String.valueOf(linked.witnessFailure));
        List<ScheduleWitness.Step> steps = linked.witness.steps;
        assertEquals(2, steps.size(), "上游一步 + 下游一步");
        assertEquals(canon(intermediate()), canon(steps.get(0).execution.pattern.getPrimaryOutput()),
                "见证必须上游先、下游后");
        assertEquals(canon(downstreamRoot()), canon(steps.get(1).execution.pattern.getPrimaryOutput()));
        Map<IAEItemStack, BigInteger> replay = replay(linked.witness);
        for (Map.Entry<IAEItemStack, BigInteger> entry : linked.finalStock.entrySet()) {
            assertEquals(entry.getValue(), replay.getOrDefault(entry.getKey(), ZERO),
                    "链接见证终态不符: " + StableOrder.keyOf(entry.getKey()));
        }
        assertEquals(ONE, replay.get(canon(intermediate())));
        assertEquals(BigInteger.valueOf(3), replay.get(canon(downstreamRoot())));

        CycleKernel retargeted = source.withTarget(BigInteger.valueOf(3));
        assertEquals(CycleKernel.Status.READY, retargeted.status, retargeted.reason);
        assertEquals(BigInteger.valueOf(3), retargeted.target);
        assertEquals(source.keys, retargeted.keys);
        assertEquals(source.patterns, retargeted.patterns);
    }

    @Test
    public void linkedRejectsUnsoundDeliveries() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = linkedIndex(env, false);
        CycleKernel source = upstream(index, stock(upstreamPartner(), 1, upstreamRaw(), 8));
        CycleKernel sink = downstream(index, stock(downstreamRoot(), 1, downstreamPartner(), 1, downstreamRaw(), 3),
                1);

        KernelComposition zero = KernelComposition.composeLinked(source, sink, intermediate(), ZERO, budget(),
                null);
        assertEquals(KernelComposition.Status.REJECTED, zero.status);
        assertTrue(zero.reason.contains("正整数"), zero.reason);
        assertNull(zero.gap);

        KernelComposition wrongProduct = KernelComposition.composeLinked(source, sink, upstreamPartner(), ONE,
                budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, wrongProduct.status);
        assertTrue(wrongProduct.reason.contains("根键"), wrongProduct.reason);

        CycleKernel starvedUpstream = upstream(index, stock(upstreamPartner(), 1, upstreamRaw(), 0));
        KernelComposition starved = KernelComposition.composeLinked(starvedUpstream, sink, intermediate(), ONE,
                budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, starved.status);
        assertTrue(starved.reason.contains("见证") || starved.reason.contains("缺料"), starved.reason);
        assertNull(starved.lowerBound);
        assertNull(starved.upperBound);

        CycleKernel limitedUpstream = upstream(index, stock(upstreamPartner(), 1, upstreamRaw(), 1));
        KernelComposition insufficient = KernelComposition.composeLinked(limitedUpstream, sink, intermediate(),
                BigInteger.valueOf(4), budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, insufficient.status);
        assertTrue(insufficient.reason.contains("见证") || insufficient.reason.contains("缺料"),
                insufficient.reason);

        CycleKernel greedySink = downstream(index,
                stock(downstreamRoot(), 1, downstreamPartner(), 1, downstreamRaw(), 3), 3);
        KernelComposition unmet = KernelComposition.composeLinked(source, greedySink, intermediate(), ONE, budget(),
                null);
        assertEquals(KernelComposition.Status.REJECTED, unmet.status);
        assertTrue(unmet.reason.contains("见证") || unmet.reason.contains("缺料") || unmet.reason.contains("终态"),
                unmet.reason);

        SimulationEnv shared = new SimulationEnv();
        NetworkPatternIndex sharedIndex = linkedIndex(shared, true);
        CycleKernel sharedSource = upstream(sharedIndex, stock(upstreamPartner(), 1, upstreamRaw(), 8));
        CycleKernel sharedSink = downstream(sharedIndex,
                stock(downstreamRoot(), 1, downstreamPartner(), 1, downstreamRaw(), 3), 1);
        assertEquals(CycleKernel.Status.READY, sharedSource.status, sharedSource.reason);
        assertEquals(CycleKernel.Status.READY, sharedSink.status, sharedSink.reason);
        KernelComposition multiShared = KernelComposition.composeLinked(sharedSource, sharedSink, intermediate(),
                ONE, budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, multiShared.status);
        assertTrue(multiShared.reason.contains("交集"), multiShared.reason);

        CycleKernel sameRoot = upstream(index, stock(upstreamPartner(), 1, upstreamRaw(), 8));
        KernelComposition sharedActivity = KernelComposition.composeLinked(source, sameRoot, intermediate(), ONE,
                budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, sharedActivity.status);
        assertTrue(sharedActivity.reason.contains("交集"), sharedActivity.reason);
    }

    private static Map<IAEItemStack, BigInteger> replay(ScheduleWitness witness) {
        Map<IAEItemStack, BigInteger> stock = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : witness.initialStock.entrySet()) {
            stock.put(canon(entry.getKey()), entry.getValue());
        }
        for (ScheduleWitness.Step step : witness.steps) {
            IntegerPlan.Execution execution = step.execution;
            for (Map.Entry<IAEItemStack, Long> input : RecipeMathematics
                    .condensedInputs(execution.pattern, execution.variantInputs).entrySet()) {
                IAEItemStack key = canon(input.getKey());
                BigInteger amount = BigInteger.valueOf(input.getValue()).multiply(step.count);
                BigInteger available = stock.getOrDefault(key, ZERO);
                if (available.compareTo(amount) < 0) {
                    throw new AssertionError("见证前缀库存为负: " + StableOrder.keyOf(key));
                }
                stock.put(key, available.subtract(amount));
            }
            for (IAEItemStack output : execution.pattern.getCondensedOutputs()) {
                if (output == null) {
                    continue;
                }
                stock.merge(canon(output), BigInteger.valueOf(output.getStackSize()).multiply(step.count),
                        BigInteger::add);
            }
            for (Map.Entry<IAEItemStack, Long> returned : RecipeMathematics.returnsPerCraft(execution.pattern)
                    .entrySet()) {
                stock.merge(canon(returned.getKey()), BigInteger.valueOf(returned.getValue()).multiply(step.count),
                        BigInteger::add);
            }
        }
        return stock;
    }
}

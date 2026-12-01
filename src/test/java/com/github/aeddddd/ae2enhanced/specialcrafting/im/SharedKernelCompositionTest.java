package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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

/** 单一共享资源的完整分配合并。 */
public class SharedKernelCompositionTest {
    private static final BigInteger ZERO = BigInteger.ZERO;
    private static final BigInteger ONE = BigInteger.ONE;

    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static IAEItemStack rootFirst() {
        return SimulationEnv.block(Blocks.DIRT);
    }

    private static IAEItemStack cycleFirst() {
        return SimulationEnv.block(Blocks.COBBLESTONE);
    }

    private static IAEItemStack rootSecond() {
        return SimulationEnv.block(Blocks.GRAVEL);
    }

    private static IAEItemStack cycleSecond() {
        return SimulationEnv.block(Blocks.SAND);
    }

    private static IAEItemStack sharedRaw() {
        return SimulationEnv.block(Blocks.STONE);
    }

    private static IAEItemStack secondRaw() {
        return SimulationEnv.block(Blocks.GLASS);
    }

    private static IAEItemStack unrelatedKey() {
        return SimulationEnv.block(Blocks.NETHERRACK);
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

    private static NetworkPatternIndex sharedIndex(SimulationEnv env, IAEItemStack extraFirst,
            IAEItemStack extraSecond) {
        env.addPattern(gainPattern(rootFirst(), cycleFirst(), sharedRaw(), extraFirst));
        env.addPattern(returnPattern(cycleFirst(), rootFirst()));
        env.addPattern(gainPattern(rootSecond(), cycleSecond(), sharedRaw(), extraSecond));
        env.addPattern(returnPattern(cycleSecond(), rootSecond()));
        return NetworkPatternIndex.of(env.craftingGrid());
    }

    private static ICraftingPatternDetails gainPattern(IAEItemStack root, IAEItemStack cycled, IAEItemStack raw,
            IAEItemStack extra) {
        ProcessingPatternBuilder builder = new ProcessingPatternBuilder(SimulationEnv.mult(root, 2))
                .addPreciseInput(1, cycled).addPreciseInput(1, raw);
        if (extra != null) {
            builder.addPreciseInput(1, extra);
        }
        return builder.build();
    }

    private static ICraftingPatternDetails returnPattern(IAEItemStack cycled, IAEItemStack root) {
        return new ProcessingPatternBuilder(SimulationEnv.mult(cycled, 2)).addPreciseInput(1, root).build();
    }

    private static List<IAEItemStack> concat(List<IAEItemStack> first, List<IAEItemStack> second) {
        List<IAEItemStack> result = new ArrayList<>(first);
        result.addAll(second);
        return result;
    }

    private static Map<IAEItemStack, BigInteger> combinedDeficits(IntegerSolver.Result solved, IntegerModel model) {
        Map<IAEItemStack, BigInteger> deficits = new LinkedHashMap<>();
        for (int row = 0; row < model.keys.size(); row++) {
            if (solved.deficits[row].signum() > 0) {
                deficits.put(model.keys.get(row), solved.deficits[row]);
            }
        }
        return deficits;
    }

    private static IntegerSolver.Result solveCombined(NetworkPatternIndex index,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> demands, List<IAEItemStack> keys)
            throws InterruptedException {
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

    @Test
    public void sharedAllocationMatchesCombinedModelWithOneUnit() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = sharedIndex(env, null, null);
        CycleKernel first = CycleKernel.create(index, rootFirst(), stock(rootFirst(), 1, cycleFirst(), 1), ONE);
        CycleKernel second = CycleKernel.create(index, rootSecond(),
                stock(rootSecond(), 1, cycleSecond(), 1, sharedRaw(), 1), ONE);
        assertEquals(CycleKernel.Status.READY, first.status, first.reason);
        assertEquals(CycleKernel.Status.READY, second.status, second.reason);

        KernelComposition merged = KernelComposition.composeSharedForTest(first, second, sharedRaw(), ONE, budget(), null);
        assertEquals(KernelComposition.Status.EXACT, merged.status, merged.reason);
        assertEquals(canon(sharedRaw()), merged.sharedKey);
        assertNotNull(merged.leftShare);
        assertNotNull(merged.rightShare);
        assertEquals(ONE, merged.leftShare.add(merged.rightShare));
        assertEquals(ZERO, merged.leftShare, "对称核同目标时必须取较小分配");
        assertEquals(ONE, merged.initialStock.get(canon(sharedRaw())), "合并后共享库存必须等于总量");
        assertEquals(merged.upperBound, merged.lowerBound);
        assertEquals(ZERO, merged.gap);

        List<IAEItemStack> keys = StableOrder.sortedKeys(
                new java.util.LinkedHashSet<>(concat(first.keys, second.keys)));
        Map<IAEItemStack, BigInteger> stock = stock(rootFirst(), 1, cycleFirst(), 1,
                rootSecond(), 1, cycleSecond(), 1, sharedRaw(), 1);
        Map<IAEItemStack, BigInteger> demands = new LinkedHashMap<>();
        demands.put(canon(rootFirst()), ONE.add(ONE));
        demands.put(canon(rootSecond()), ONE.add(ONE));
        IntegerSolver.Result solved = solveCombined(index, stock, demands, keys);
        assertEquals(solved.objectives, merged.objectives, "共享分配结果必须等于同一原模型共享库存精确解");
        IntegerModel combined = IntegerModelBuilder.build(index, StableOrder.sortedKeys(keys), stock, demands);
        assertEquals(combinedDeficits(solved, combined), merged.deficits);

        // 总量 1 只能供一侧，另一侧计划必然带缺料；缺料计划不可调度，必须明确标记见证缺失而不是伪造。
        assertNull(merged.witness, "缺料分配不能伪造调度见证");
        assertNotNull(merged.witnessFailure);
        assertNull(merged.finalStock);
        assertTrue(merged.deficits.getOrDefault(canon(sharedRaw()), ZERO).signum() > 0);

        KernelComposition repeated = KernelComposition.composeSharedForTest(first, second, sharedRaw(), ONE, budget(),
                null);
        assertEquals(merged.objectives, repeated.objectives);
        assertEquals(merged.leftShare, repeated.leftShare);
        assertEquals(merged.rightShare, repeated.rightShare);
    }

    @Test
    public void mergedWitnessIsExactWhenBothSidesSupplied() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = sharedIndex(env, null, null);
        CycleKernel first = CycleKernel.create(index, rootFirst(),
                stock(rootFirst(), 1, cycleFirst(), 1, sharedRaw(), 1), ONE);
        CycleKernel second = CycleKernel.create(index, rootSecond(),
                stock(rootSecond(), 1, cycleSecond(), 1, sharedRaw(), 1), ONE);
        BigInteger total = BigInteger.valueOf(2);
        KernelComposition merged = KernelComposition.composeSharedForTest(first, second, sharedRaw(), total, budget(),
                null);
        assertEquals(KernelComposition.Status.EXACT, merged.status, merged.reason);
        assertEquals(ONE, merged.leftShare);
        assertEquals(ONE, merged.rightShare);
        assertEquals(total, merged.initialStock.get(canon(sharedRaw())));
        assertEquals(ZERO, merged.objectives.get(0));
        assertNull(merged.deficits.get(canon(sharedRaw())));

        assertNotNull(merged.witness, String.valueOf(merged.witnessFailure));
        assertNotNull(merged.finalStock);
        Map<IAEItemStack, BigInteger> replay = replay(merged.witness);
        for (Map.Entry<IAEItemStack, BigInteger> entry : merged.finalStock.entrySet()) {
            assertEquals(entry.getValue(), replay.getOrDefault(entry.getKey(), ZERO),
                    "合并见证终态不符: " + StableOrder.keyOf(entry.getKey()));
        }
        assertEquals(merged.finalStock.getOrDefault(canon(sharedRaw()), ZERO),
                replay.getOrDefault(canon(sharedRaw()), ZERO));

        List<IAEItemStack> keys = StableOrder.sortedKeys(
                new java.util.LinkedHashSet<>(concat(first.keys, second.keys)));
        Map<IAEItemStack, BigInteger> stock = stock(rootFirst(), 1, cycleFirst(), 1,
                rootSecond(), 1, cycleSecond(), 1, sharedRaw(), 2);
        Map<IAEItemStack, BigInteger> demands = new LinkedHashMap<>();
        demands.put(canon(rootFirst()), ONE.add(ONE));
        demands.put(canon(rootSecond()), ONE.add(ONE));
        IntegerSolver.Result solved = solveCombined(index, stock, demands, keys);
        assertEquals(solved.objectives, merged.objectives);
        IntegerModel combined = IntegerModelBuilder.build(index, StableOrder.sortedKeys(keys), stock, demands);
        assertEquals(combinedDeficits(solved, combined), merged.deficits);
    }

    @Test
    public void sharedAllocationEnumeratesAndBreaksTieToSmallerShare() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = sharedIndex(env, null, null);
        CycleKernel first = CycleKernel.create(index, rootFirst(),
                stock(rootFirst(), 1, cycleFirst(), 1, sharedRaw(), 1), ONE);
        CycleKernel second = CycleKernel.create(index, rootSecond(),
                stock(rootSecond(), 1, cycleSecond(), 1, sharedRaw(), 2), ONE);
        BigInteger total = BigInteger.valueOf(3);
        KernelComposition merged = KernelComposition.composeSharedForTest(first, second, sharedRaw(), total, budget(),
                null);
        assertEquals(KernelComposition.Status.EXACT, merged.status, merged.reason);
        assertEquals(BigInteger.valueOf(3), merged.initialStock.get(canon(sharedRaw())));
        assertEquals(ONE, merged.leftShare, "分配 1/2 与 2/1 同目标时取较小者");
        assertEquals(BigInteger.valueOf(2), merged.rightShare);
        assertEquals(ZERO, merged.objectives.get(0));
        assertEquals(ZERO, merged.objectives.get(1));

        List<IAEItemStack> keys = StableOrder.sortedKeys(
                new java.util.LinkedHashSet<>(concat(first.keys, second.keys)));
        Map<IAEItemStack, BigInteger> stock = stock(rootFirst(), 1, cycleFirst(), 1,
                rootSecond(), 1, cycleSecond(), 1, sharedRaw(), 3);
        Map<IAEItemStack, BigInteger> demands = new LinkedHashMap<>();
        demands.put(canon(rootFirst()), ONE.add(ONE));
        demands.put(canon(rootSecond()), ONE.add(ONE));
        IntegerSolver.Result solved = solveCombined(index, stock, demands, keys);
        assertEquals(solved.objectives, merged.objectives);
    }

    @Test
    public void rejectsInvalidSharedAllocationRequests() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = sharedIndex(env, null, null);
        CycleKernel first = CycleKernel.create(index, rootFirst(),
                stock(rootFirst(), 1, cycleFirst(), 1, sharedRaw(), 1), ONE);
        CycleKernel second = CycleKernel.create(index, rootSecond(), stock(rootSecond(), 1, cycleSecond(), 1), ONE);
        assertEquals(CycleKernel.Status.READY, first.status, first.reason);
        assertEquals(CycleKernel.Status.READY, second.status, second.reason);

        KernelComposition zero = KernelComposition.composeSharedForTest(first, second, sharedRaw(), ZERO, budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, zero.status);
        assertTrue(zero.reason.contains("正整数"), zero.reason);
        assertNull(zero.gap);
        assertNull(zero.lowerBound);
        assertNull(zero.rightShare);

        KernelComposition mismatch = KernelComposition.composeSharedForTest(first, second, sharedRaw(),
                BigInteger.valueOf(5), budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, mismatch.status);
        assertTrue(mismatch.reason.contains("之和"), mismatch.reason);

        KernelComposition missing = KernelComposition.composeSharedForTest(first, second, unrelatedKey(), ONE, budget(),
                null);
        assertEquals(KernelComposition.Status.REJECTED, missing.status);
        assertTrue(missing.reason.contains("资源域内"), missing.reason);

        SimulationEnv sharedTwo = new SimulationEnv();
        NetworkPatternIndex twoShared = sharedIndex(sharedTwo, secondRaw(), secondRaw());
        CycleKernel twoFirst = CycleKernel.create(twoShared, rootFirst(),
                stock(rootFirst(), 1, cycleFirst(), 1), ONE);
        CycleKernel twoSecond = CycleKernel.create(twoShared, rootSecond(),
                stock(rootSecond(), 1, cycleSecond(), 1, sharedRaw(), 1), ONE);
        assertEquals(CycleKernel.Status.READY, twoFirst.status, twoFirst.reason);
        assertEquals(CycleKernel.Status.READY, twoSecond.status, twoSecond.reason);
        KernelComposition multi = KernelComposition.composeSharedForTest(twoFirst, twoSecond, sharedRaw(), ONE, budget(),
                null);
        assertEquals(KernelComposition.Status.REJECTED, multi.status);
        assertTrue(multi.reason.contains("交集"), multi.reason);

        CycleKernel sameRoot = CycleKernel.create(index, rootFirst(),
                stock(rootFirst(), 1, cycleFirst(), 1), ONE);
        KernelComposition sharedActivity = KernelComposition.composeSharedForTest(first, sameRoot, sharedRaw(), ONE,
                budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, sharedActivity.status);
        assertTrue(sharedActivity.reason.contains("交集"), sharedActivity.reason);

        SearchBudget starved = new SearchBudget(0, 0, 1, System.nanoTime() + 60000000000L);
        KernelComposition unclosed = KernelComposition.composeSharedForTest(first, second, sharedRaw(), ONE, starved, null);
        assertEquals(KernelComposition.Status.REJECTED, unclosed.status);
        assertTrue(unclosed.reason.contains("未闭合"), unclosed.reason);
        assertNull(unclosed.gap);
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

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

/** 受限三核链 A→B→C 的精确组合。 */
public class ChainKernelCompositionTest {
    private static final BigInteger ZERO = BigInteger.ZERO;
    private static final BigInteger ONE = BigInteger.ONE;

    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static IAEItemStack firstRoot() {
        return SimulationEnv.block(Blocks.DIRT);
    }

    private static IAEItemStack firstPartner() {
        return SimulationEnv.block(Blocks.COBBLESTONE);
    }

    private static IAEItemStack firstRaw() {
        return SimulationEnv.block(Blocks.STONE);
    }

    private static IAEItemStack middleRoot() {
        return SimulationEnv.block(Blocks.GRAVEL);
    }

    private static IAEItemStack middlePartner() {
        return SimulationEnv.block(Blocks.SAND);
    }

    private static IAEItemStack middleRaw() {
        return SimulationEnv.block(Blocks.GLASS);
    }

    private static IAEItemStack lastRoot() {
        return SimulationEnv.block(Blocks.NETHERRACK);
    }

    private static IAEItemStack lastPartner() {
        return SimulationEnv.block(Blocks.BRICK_BLOCK);
    }

    private static IAEItemStack lastRaw() {
        return SimulationEnv.block(Blocks.MOSSY_COBBLESTONE);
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

    private static ICraftingPatternDetails gain(IAEItemStack root, IAEItemStack partner, IAEItemStack raw,
            long output, long partnerInput) {
        ProcessingPatternBuilder builder = new ProcessingPatternBuilder(SimulationEnv.mult(root, output))
                .addPreciseInput(partnerInput, partner);
        if (raw != null) {
            builder.addPreciseInput(1, raw);
        }
        return builder.build();
    }

    private static ICraftingPatternDetails back(IAEItemStack partner, IAEItemStack root) {
        return new ProcessingPatternBuilder(SimulationEnv.mult(partner, 2)).addPreciseInput(1, root).build();
    }

    /** 标准链：middle B×2 ← A(1)、last C×2 ← B(1)。 */
    private static NetworkPatternIndex standardIndex(SimulationEnv env, IAEItemStack middleExtraRaw,
            IAEItemStack lastRawOverride) {
        env.addPattern(gain(firstRoot(), firstPartner(), firstRaw(), 2, 1));
        env.addPattern(back(firstPartner(), firstRoot()));
        ProcessingPatternBuilder middleGain = new ProcessingPatternBuilder(SimulationEnv.mult(middleRoot(), 2))
                .addPreciseInput(1, middlePartner()).addPreciseInput(1, firstRoot());
        if (middleExtraRaw != null) {
            middleGain.addPreciseInput(1, middleExtraRaw);
        }
        env.addPattern(middleGain.build());
        env.addPattern(back(middlePartner(), middleRoot()));
        IAEItemStack lastRawKey = lastRawOverride == null ? lastRaw() : lastRawOverride;
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(lastRoot(), 2))
                .addPreciseInput(1, lastPartner()).addPreciseInput(1, middleRoot())
                .addPreciseInput(1, lastRawKey).build());
        env.addPattern(back(lastPartner(), lastRoot()));
        return NetworkPatternIndex.of(env.craftingGrid());
    }

    /** 内部交付示例：middle B×4 ← A(1)、last C×2 ← B(2)。 */
    private static NetworkPatternIndex interiorIndex(SimulationEnv env) {
        env.addPattern(gain(firstRoot(), firstPartner(), firstRaw(), 2, 1));
        env.addPattern(back(firstPartner(), firstRoot()));
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(middleRoot(), 4))
                .addPreciseInput(1, middlePartner()).addPreciseInput(1, firstRoot()).build());
        env.addPattern(back(middlePartner(), middleRoot()));
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(lastRoot(), 2))
                .addPreciseInput(1, lastPartner()).addPreciseInput(2, middleRoot()).build());
        env.addPattern(back(lastPartner(), lastRoot()));
        return NetworkPatternIndex.of(env.craftingGrid());
    }

    private static CycleKernel kernel(NetworkPatternIndex index, IAEItemStack root,
            Map<IAEItemStack, BigInteger> stock, long target) {
        return CycleKernel.create(index, root, stock, BigInteger.valueOf(target));
    }

    private static IntegerSolver.Result solveCombined(NetworkPatternIndex index, List<CycleKernel> kernels,
            Map<IAEItemStack, BigInteger> stock, IAEItemStack demandKey, BigInteger demand)
            throws InterruptedException {
        java.util.Set<IAEItemStack> union = new java.util.LinkedHashSet<>();
        for (CycleKernel kernel : kernels) {
            union.addAll(kernel.keys);
        }
        Map<IAEItemStack, BigInteger> demands = new LinkedHashMap<>();
        demands.put(canon(demandKey), demand);
        IntegerModel combined = IntegerModelBuilder.build(index, StableOrder.sortedKeys(union), stock, demands);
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
    public void chainMatchesCombinedModel() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = standardIndex(env, null, null);
        CycleKernel first = kernel(index, firstRoot(), stock(firstPartner(), 1, firstRaw(), 8), 1);
        CycleKernel middle = kernel(index, middleRoot(), stock(middlePartner(), 1, middleRaw(), 8), 1);
        CycleKernel last = kernel(index, lastRoot(), stock(lastRoot(), 1, lastPartner(), 1, lastRaw(), 8), 1);
        assertEquals(CycleKernel.Status.READY, first.status, first.reason);
        assertEquals(CycleKernel.Status.READY, middle.status, middle.reason);
        assertEquals(CycleKernel.Status.READY, last.status, last.reason);

        KernelComposition chain = KernelComposition.composeChainForTest(first, middle, last, firstRoot(), middleRoot(),
                ONE, ONE, budget(), null);
        assertEquals(KernelComposition.Status.EXACT, chain.status, chain.reason);
        assertEquals(ONE, chain.upstreamDelivery);
        assertEquals(ONE, chain.delivery);
        assertEquals(KernelComposition.Failure.NONE, chain.failure);
        assertEquals(chain.upperBound, chain.lowerBound);
        assertEquals(ZERO, chain.gap);
        assertNull(chain.initialStock.get(canon(firstRoot())), "第一段派生库存不得计入初始库存");
        assertNull(chain.initialStock.get(canon(middleRoot())), "第二段派生库存不得计入初始库存");
        assertEquals(ONE, chain.finalStock.get(canon(firstRoot())));
        assertEquals(ONE, chain.finalStock.get(canon(middleRoot())));
        assertTrue(chain.deficits.isEmpty(), "三段均无缺料: " + chain.deficits);

        Map<IAEItemStack, BigInteger> stock = stock(firstPartner(), 1, firstRaw(), 8,
                middlePartner(), 1, middleRaw(), 8, lastRoot(), 1, lastPartner(), 1, lastRaw(), 8);
        List<CycleKernel> kernels = java.util.Arrays.asList(first, middle, last);
        IntegerSolver.Result solved = solveCombined(index, kernels, stock, lastRoot(), ONE.add(ONE));
        assertEquals(solved.objectives, chain.objectives, "三核链五段目标必须等于同一原模型精确解");
        java.util.Set<IAEItemStack> union = new java.util.LinkedHashSet<>();
        for (CycleKernel kernel : kernels) {
            union.addAll(kernel.keys);
        }
        Map<IAEItemStack, BigInteger> demands = new LinkedHashMap<>();
        demands.put(canon(lastRoot()), ONE.add(ONE));
        IntegerModel combined = IntegerModelBuilder.build(index, StableOrder.sortedKeys(union), stock, demands);
        assertEquals(deficitsOf(solved, combined), chain.deficits);

        assertNotNull(chain.witness, String.valueOf(chain.witnessFailure));
        List<ScheduleWitness.Step> steps = chain.witness.steps;
        assertEquals(3, steps.size(), "三段各一步");
        assertEquals(canon(firstRoot()), canon(steps.get(0).execution.pattern.getPrimaryOutput()));
        assertEquals(canon(middleRoot()), canon(steps.get(1).execution.pattern.getPrimaryOutput()));
        assertEquals(canon(lastRoot()), canon(steps.get(2).execution.pattern.getPrimaryOutput()));
        Map<IAEItemStack, BigInteger> replay = replay(chain.witness);
        for (Map.Entry<IAEItemStack, BigInteger> entry : chain.finalStock.entrySet()) {
            assertEquals(entry.getValue(), replay.getOrDefault(entry.getKey(), ZERO),
                    "链见证终态不符: " + StableOrder.keyOf(entry.getKey()));
        }
        assertEquals(ONE, replay.get(canon(firstRoot())));
        assertEquals(ONE, replay.get(canon(middleRoot())));
        assertEquals(BigInteger.valueOf(3), replay.get(canon(lastRoot())));
    }

    @Test
    public void chainEnumeratesInteriorDeliveries() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = interiorIndex(env);
        CycleKernel first = kernel(index, firstRoot(), stock(firstPartner(), 1, firstRaw(), 8), 1);
        CycleKernel middle = kernel(index, middleRoot(), stock(middlePartner(), 1, middleRaw(), 8), 1);
        CycleKernel last = kernel(index, lastRoot(), stock(lastRoot(), 1, lastPartner(), 1), 1);
        assertEquals(CycleKernel.Status.READY, first.status, first.reason);
        assertEquals(CycleKernel.Status.READY, middle.status, middle.reason);
        assertEquals(CycleKernel.Status.READY, last.status, last.reason);

        BigInteger max = BigInteger.valueOf(3);
        KernelComposition chain = KernelComposition.composeChainForTest(first, middle, last, firstRoot(), middleRoot(),
                max, max, budget(), null);
        assertEquals(KernelComposition.Status.EXACT, chain.status, chain.reason);
        // second=1 不可行（第三段需要 2），second=2 与 3 同目标 → 取较小者 2：证明不是只取端点。
        assertEquals(BigInteger.valueOf(2), chain.delivery);
        assertEquals(ONE, chain.upstreamDelivery);
        assertEquals(ZERO, chain.gap);
        assertEquals(BigInteger.valueOf(2), chain.finalStock.get(canon(middleRoot())));

        Map<IAEItemStack, BigInteger> stock = stock(firstPartner(), 1, firstRaw(), 8,
                middlePartner(), 1, middleRaw(), 8, lastRoot(), 1, lastPartner(), 1);
        IntegerSolver.Result solved = solveCombined(index,
                java.util.Arrays.asList(first, middle, last), stock, lastRoot(), ONE.add(ONE));
        assertEquals(solved.objectives, chain.objectives);

        assertNotNull(chain.witness, String.valueOf(chain.witnessFailure));
        Map<IAEItemStack, BigInteger> replay = replay(chain.witness);
        for (Map.Entry<IAEItemStack, BigInteger> entry : chain.finalStock.entrySet()) {
            assertEquals(entry.getValue(), replay.getOrDefault(entry.getKey(), ZERO),
                    "链见证终态不符: " + StableOrder.keyOf(entry.getKey()));
        }
    }

    @Test
    public void chainRejectsUnsoundShapes() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = standardIndex(env, null, null);
        CycleKernel first = kernel(index, firstRoot(), stock(firstPartner(), 1, firstRaw(), 8), 1);
        CycleKernel middle = kernel(index, middleRoot(), stock(middlePartner(), 1, middleRaw(), 8), 1);
        CycleKernel last = kernel(index, lastRoot(), stock(lastRoot(), 1, lastPartner(), 1, lastRaw(), 8), 1);

        KernelComposition zeroMax = KernelComposition.composeChainForTest(first, middle, last, firstRoot(), middleRoot(),
                ZERO, ONE, budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, zeroMax.status);
        assertTrue(zeroMax.reason.contains("正整数"), zeroMax.reason);

        KernelComposition wrongFirst = KernelComposition.composeChainForTest(first, middle, last, middleRoot(),
                middleRoot(), ONE, ONE, budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, wrongFirst.status);
        assertTrue(wrongFirst.reason.contains("根键"), wrongFirst.reason);

        SimulationEnv contiguous = new SimulationEnv();
        NetworkPatternIndex contiguousIndex = standardIndex(contiguous, null, firstRaw());
        CycleKernel shareFirst = kernel(contiguousIndex, firstRoot(), stock(firstPartner(), 1, firstRaw(), 8), 1);
        CycleKernel shareMiddle = kernel(contiguousIndex, middleRoot(), stock(middlePartner(), 1, middleRaw(), 8),
                1);
        CycleKernel shareLast = kernel(contiguousIndex, lastRoot(),
                stock(lastRoot(), 1, lastPartner(), 1, firstRaw(), 8), 1);
        assertEquals(CycleKernel.Status.READY, shareFirst.status, shareFirst.reason);
        assertEquals(CycleKernel.Status.READY, shareLast.status, shareLast.reason);
        KernelComposition nonContiguous = KernelComposition.composeChainForTest(shareFirst, shareMiddle, shareLast,
                firstRoot(), middleRoot(), ONE, ONE, budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, nonContiguous.status);
        assertTrue(nonContiguous.reason.contains("不得共享资源"), nonContiguous.reason);

        SimulationEnv multi = new SimulationEnv();
        NetworkPatternIndex multiIndex = standardIndex(multi, firstRaw(), null);
        CycleKernel multiFirst = kernel(multiIndex, firstRoot(), stock(firstPartner(), 1, firstRaw(), 8), 1);
        CycleKernel multiMiddle = kernel(multiIndex, middleRoot(), stock(middlePartner(), 1, middleRaw(), 8), 1);
        CycleKernel multiLast = kernel(multiIndex, lastRoot(),
                stock(lastRoot(), 1, lastPartner(), 1, lastRaw(), 8), 1);
        KernelComposition multiShared = KernelComposition.composeChainForTest(multiFirst, multiMiddle, multiLast,
                firstRoot(), middleRoot(), ONE, ONE, budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, multiShared.status);
        assertTrue(multiShared.reason.contains("交集"), multiShared.reason);

        KernelComposition sharedActivity = KernelComposition.composeChainForTest(first, first, last, firstRoot(),
                middleRoot(), ONE, ONE, budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, sharedActivity.status);

        SimulationEnv interior = new SimulationEnv();
        NetworkPatternIndex interiorIndex = interiorIndex(interior);
        CycleKernel interiorFirst = kernel(interiorIndex, firstRoot(), stock(firstPartner(), 1, firstRaw(), 8), 1);
        CycleKernel interiorMiddle = kernel(interiorIndex, middleRoot(),
                stock(middlePartner(), 1, middleRaw(), 8), 1);
        CycleKernel interiorLast = kernel(interiorIndex, lastRoot(),
                stock(lastRoot(), 1, lastPartner(), 1), 1);
        KernelComposition insufficient = KernelComposition.composeChainForTest(interiorFirst, interiorMiddle,
                interiorLast, firstRoot(), middleRoot(), ONE, ONE, budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, insufficient.status);
        assertEquals(KernelComposition.Failure.INFEASIBLE, insufficient.failure);
        assertTrue(insufficient.reason.contains("没有可行"), insufficient.reason);
        assertNull(insufficient.gap);

        CycleKernel starvedFirst = kernel(index, firstRoot(), stock(firstPartner(), 1, firstRaw(), 0), 1);
        KernelComposition noWitness = KernelComposition.composeChainForTest(starvedFirst, middle, last, firstRoot(),
                middleRoot(), ONE, ONE, budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, noWitness.status);
        assertEquals(KernelComposition.Failure.INFEASIBLE, noWitness.failure);
        assertTrue(noWitness.reason.contains("见证") || noWitness.reason.contains("缺料"), noWitness.reason);

        SearchBudget starved = new SearchBudget(0, 0, 1, System.nanoTime() + 60000000000L);
        KernelComposition unclosed = KernelComposition.composeChainForTest(first, middle, last, firstRoot(),
                middleRoot(), ONE, ONE, starved, null);
        assertEquals(KernelComposition.Status.REJECTED, unclosed.status);
        assertTrue(unclosed.reason.contains("未闭合"), unclosed.reason);
        assertNull(unclosed.lowerBound);
        assertNull(unclosed.upperBound);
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

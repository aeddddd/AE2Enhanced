package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecipeMathematics;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/** 双活动循环核的参数化节点与独立核精确合并。 */
public class CycleKernelTest {
    private static final BigInteger ZERO = BigInteger.ZERO;
    private static final BigInteger ONE = BigInteger.ONE;

    // 键必须等到 AE2 bootstrap 之后再构造，因此用方法而不是静态字段。
    private static IAEItemStack rootA() {
        return SimulationEnv.block(Blocks.DIRT);
    }

    private static IAEItemStack cycleB() {
        return SimulationEnv.block(Blocks.COBBLESTONE);
    }

    private static IAEItemStack rawX() {
        return SimulationEnv.block(Blocks.STONE);
    }

    private static IAEItemStack rootC() {
        return SimulationEnv.block(Blocks.GRAVEL);
    }

    private static IAEItemStack cycleD() {
        return SimulationEnv.block(Blocks.SAND);
    }

    private static IAEItemStack rawY() {
        return SimulationEnv.block(Blocks.GLASS);
    }

    private static IAEItemStack coproduct() {
        return SimulationEnv.block(Blocks.NETHERRACK);
    }

    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static SearchBudget budget() {
        return new SearchBudget(200000, 2000000, 50000000, System.nanoTime() + 60000000000L);
    }

    private static IAEItemStack canon(IAEItemStack stack) {
        return RecursiveCraftingHelper.canon(stack);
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

    /** 主活动每次产出 2 个主产物，保证循环有增益、局部最优会用上环。 */
    private static ICraftingPatternDetails cycleRoot(IAEItemStack root, IAEItemStack cycled, IAEItemStack raw) {
        return new ProcessingPatternBuilder(SimulationEnv.mult(root, 2)).addPreciseInput(1, cycled)
                .addPreciseInput(1, raw).build();
    }

    private static ICraftingPatternDetails cycleGain(IAEItemStack cycled, IAEItemStack root) {
        return new ProcessingPatternBuilder(SimulationEnv.mult(cycled, 2)).addPreciseInput(1, root).build();
    }

    private static NetworkPatternIndex index(SimulationEnv env, ICraftingPatternDetails... patterns) {
        for (ICraftingPatternDetails pattern : patterns) {
            env.addPattern(pattern);
        }
        return NetworkPatternIndex.of(env.craftingGrid());
    }

    @Test
    public void identifiesTwoActivityCycleWithExternalRaw() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = index(env, cycleRoot(rootA(), cycleB(), rawX()), cycleGain(cycleB(), rootA()));
        CycleKernel kernel = CycleKernel.create(index, rootA(), stock(rootA(), 1, cycleB(), 1, rawX(), 5),
                BigInteger.valueOf(4));
        assertEquals(CycleKernel.Status.READY, kernel.status, kernel.reason);
        assertEquals(canon(rootA()), kernel.root);
        assertEquals(2, kernel.patterns.size());
        assertTrue(kernel.keys.contains(canon(rootA())));
        assertTrue(kernel.keys.contains(canon(cycleB())));
        assertTrue(kernel.keys.contains(canon(rawX())));
        for (IAEItemStack key : kernel.keys) {
            assertTrue(kernel.domain.contains(key), "资源域必须覆盖资源行: " + StableOrder.keyOf(key));
        }

        KernelValue value = kernel.evaluate(budget(), null);
        assertEquals(KernelValue.Status.EXACT_LOCAL, value.status, value.reason);
        assertEquals(5, value.objectives.size());
        assertEquals(2, value.executions.size(), "目标 4 需要两个主活动同时执行: " + value.objectives);
        for (IntegerPlan.Execution execution : value.executions) {
            assertTrue(execution.count.signum() > 0);
        }
        assertTrue(value.deficits.isEmpty(), "库存足够时不应有缺料: " + value.deficits);
        assertNotNull(value.witness, "有前缀库存时应形成调度见证: " + value.witnessFailure);
        assertNotNull(value.finalStock);
        assertEquals(value.lowerBound, value.upperBound);
        assertEquals(ZERO, value.gap);
        assertEquals(value.objectives.get(0), value.totalForTest());

        CycleKernel noRaw = CycleKernel.create(index, rootA(), stock(rootA(), 1, cycleB(), 1), ONE);
        assertEquals(CycleKernel.Status.READY, noRaw.status, noRaw.reason);
        KernelValue starved = noRaw.evaluate(budget(), null);
        assertEquals(KernelValue.Status.EXACT_LOCAL, starved.status, starved.reason);
        assertEquals(ONE, starved.deficits.get(canon(rawX())), "环外原料不足应形成缺料");
        assertEquals(ONE, starved.objectives.get(0));
        assertEquals(ZERO, starved.objectives.get(1));
    }

    @Test
    public void rejectsSeededCoProducedVariantAndNonCycleShapes() {
        SimulationEnv seeded = new SimulationEnv();
        ICraftingPatternDetails seededCycle = new ProcessingPatternBuilder(SimulationEnv.mult(cycleB(), 2))
                .addPreciseInput(1, cycleB()).addPreciseInput(1, rootA()).build();
        NetworkPatternIndex seededIndex = index(seeded, cycleRoot(rootA(), cycleB(), rawX()), seededCycle);
        CycleKernel seedKernel = CycleKernel.create(seededIndex, rootA(), stock(), ONE);
        assertEquals(CycleKernel.Status.REJECTED, seedKernel.status);
        assertTrue(seedKernel.reason.contains("SeedActivation"), seedKernel.reason);

        SimulationEnv coProduced = new SimulationEnv();
        ICraftingPatternDetails withCop = new ProcessingPatternBuilder(SimulationEnv.mult(cycleB(), 2), coproduct())
                .addPreciseInput(1, rootA()).build();
        NetworkPatternIndex coIndex = index(coProduced, cycleRoot(rootA(), cycleB(), rawX()), withCop);
        CycleKernel coKernel = CycleKernel.create(coIndex, rootA(), stock(), ONE);
        assertEquals(CycleKernel.Status.REJECTED, coKernel.status);
        assertTrue(coKernel.reason.contains("共产"), coKernel.reason);

        SimulationEnv substitute = new SimulationEnv();
        ICraftingPatternDetails substituteCycle = substituteCapable(cycleGain(cycleB(), rootA()), rawY());
        NetworkPatternIndex substituteIndex = index(substitute, cycleRoot(rootA(), cycleB(), rawX()), substituteCycle);
        CycleKernel substituteKernel = CycleKernel.create(substituteIndex, rootA(), stock(), ONE);
        assertEquals(CycleKernel.Status.REJECTED, substituteKernel.status);
        assertTrue(substituteKernel.reason.contains("变体"), substituteKernel.reason);

        SimulationEnv competing = new SimulationEnv();
        NetworkPatternIndex competingIndex = index(competing,
                new ProcessingPatternBuilder(rootA()).addPreciseInput(1, rawX()).build(),
                new ProcessingPatternBuilder(rootA()).addPreciseInput(1, cycleB()).build());
        CycleKernel competingKernel = CycleKernel.create(competingIndex, rootA(), stock(), ONE);
        assertEquals(CycleKernel.Status.REJECTED, competingKernel.status);
        assertTrue(competingKernel.reason.contains("不是循环"), competingKernel.reason);

        SimulationEnv single = new SimulationEnv();
        NetworkPatternIndex singleIndex = index(single,
                new ProcessingPatternBuilder(rootA()).addPreciseInput(1, rawX()).build());
        CycleKernel singleKernel = CycleKernel.create(singleIndex, rootA(), stock(), ONE);
        assertEquals(CycleKernel.Status.REJECTED, singleKernel.status);
        assertTrue(singleKernel.reason.contains("恰好两个主活动"), singleKernel.reason);
        assertThrows(IllegalStateException.class, () -> singleKernel.evaluate(budget(), null));

        SimulationEnv zeroTarget = new SimulationEnv();
        NetworkPatternIndex zeroIndex = index(zeroTarget, cycleRoot(rootA(), cycleB(), rawX()),
                cycleGain(cycleB(), rootA()));
        CycleKernel zeroKernel = CycleKernel.create(zeroIndex, rootA(), stock(), ZERO);
        assertEquals(CycleKernel.Status.REJECTED, zeroKernel.status);
        assertTrue(zeroKernel.reason.contains("正整数"), zeroKernel.reason);
    }

    /** 可替代样板包装：保留原样板全部内容，只把 isCraftable/canSubstitute/替代槽改成 2 个变体。 */
    private static ICraftingPatternDetails substituteCapable(final ICraftingPatternDetails delegate,
            final IAEItemStack alternative) {
        return new ICraftingPatternDetails() {
            @Override
            public ItemStack getPattern() {
                return delegate.getPattern();
            }

            @Override
            public boolean isValidItemForSlot(int slot, ItemStack stack, World world) {
                return delegate.isValidItemForSlot(slot, stack, world);
            }

            @Override
            public boolean isCraftable() {
                return true;
            }

            @Override
            public IAEItemStack[] getInputs() {
                return delegate.getInputs();
            }

            @Override
            public IAEItemStack[] getCondensedInputs() {
                return delegate.getCondensedInputs();
            }

            @Override
            public IAEItemStack[] getCondensedOutputs() {
                return delegate.getCondensedOutputs();
            }

            @Override
            public IAEItemStack[] getOutputs() {
                return delegate.getOutputs();
            }

            @Override
            public boolean canSubstitute() {
                return true;
            }

            @Override
            public List<IAEItemStack> getSubstituteInputs(int slot) {
                return slot == 0 ? Collections.singletonList(canon(alternative)) : Collections.emptyList();
            }

            @Override
            public ItemStack getOutput(InventoryCrafting crafting, World world) {
                return delegate.getOutput(crafting, world);
            }

            @Override
            public int getPriority() {
                return delegate.getPriority();
            }

            @Override
            public void setPriority(int priority) {
                delegate.setPriority(priority);
            }
        };
    }

    private static List<BigInteger> enumerate(IntegerModel model, boolean[] demand, int limit) {
        List<BigInteger> best = null;
        for (int first = 0; first <= limit; first++) {
            for (int second = 0; second <= limit; second++) {
                BigInteger[] executions = { BigInteger.valueOf(first), BigInteger.valueOf(second) };
                BigInteger[] vector = model.complete(executions);
                List<BigInteger> objectives = IntegerSolver.evaluateObjectives(model, demand, vector);
                if (best == null || compare(objectives, best) < 0) {
                    best = objectives;
                }
            }
        }
        return best;
    }

    private static int compare(List<BigInteger> first, List<BigInteger> second) {
        for (int index = 0; index < first.size(); index++) {
            int comparison = first.get(index).compareTo(second.get(index));
            if (comparison != 0) {
                return comparison;
            }
        }
        return 0;
    }

    private static boolean[] demandFlags(IntegerModel model, IAEItemStack root) {
        boolean[] flags = new boolean[model.keys.size()];
        flags[model.keys.indexOf(canon(root))] = true;
        return flags;
    }

    @Test
    public void localObjectivesMatchExhaustiveEnumeration() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = index(env, cycleRoot(rootA(), cycleB(), rawX()), cycleGain(cycleB(), rootA()));
        Map<IAEItemStack, BigInteger>[] stocks = new Map[] {
                stock(),
                stock(rootA(), 1, cycleB(), 1),
                stock(rootA(), 2, cycleB(), 3, rawX(), 4) };
        for (Map<IAEItemStack, BigInteger> candidate : stocks) {
            for (long target = 1; target <= 3; target++) {
                CycleKernel kernel = CycleKernel.create(index, rootA(), candidate, BigInteger.valueOf(target));
                assertEquals(CycleKernel.Status.READY, kernel.status, kernel.reason);
                KernelValue value = kernel.evaluate(budget(), null);
                assertEquals(KernelValue.Status.EXACT_LOCAL, value.status, value.reason);
                List<BigInteger> oracle = enumerate(kernel.model(), demandFlags(kernel.model(), rootA()), 8);
                assertEquals(oracle, value.objectives, "stock=" + candidate + " target=" + target);
                assertEquals(ZERO, value.gap);
            }
        }
    }

    @Test
    public void independentKernelsMergeLikeOneCombinedModel() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = index(env,
                cycleRoot(rootA(), cycleB(), rawX()), cycleGain(cycleB(), rootA()),
                cycleRoot(rootC(), cycleD(), rawY()), cycleGain(cycleD(), rootC()));
        Map<IAEItemStack, BigInteger> stock = stock(rootA(), 1, cycleB(), 1, rawX(), 5,
                rootC(), 2, cycleD(), 1, rawY(), 6);
        CycleKernel first = CycleKernel.create(index, rootA(), stock, ONE);
        CycleKernel second = CycleKernel.create(index, rootC(), stock, BigInteger.valueOf(2));
        assertEquals(CycleKernel.Status.READY, first.status, first.reason);
        assertEquals(CycleKernel.Status.READY, second.status, second.reason);
        KernelValue firstValue = first.evaluate(budget(), null);
        KernelValue secondValue = second.evaluate(budget(), null);
        assertEquals(KernelValue.Status.EXACT_LOCAL, firstValue.status, firstValue.reason);
        assertEquals(KernelValue.Status.EXACT_LOCAL, secondValue.status, secondValue.reason);
        assertNotNull(firstValue.witness, String.valueOf(firstValue.witnessFailure));
        assertNotNull(secondValue.witness, String.valueOf(secondValue.witnessFailure));

        KernelComposition merged = KernelComposition.compose(firstValue, secondValue);
        assertEquals(KernelComposition.Status.EXACT, merged.status, merged.reason);
        assertEquals(merged.upperBound, merged.lowerBound);
        assertEquals(ZERO, merged.gap);
        assertEquals(2, merged.parts);

        KernelComposition reversed = KernelComposition.composeAllForTest(Arrays.asList(secondValue, firstValue));
        assertEquals(KernelComposition.Status.EXACT, reversed.status, reversed.reason);
        assertEquals(merged.objectives, reversed.objectives, "合并结果与入参顺序无关");
        assertEquals(merged.deficits, reversed.deficits);
        assertEquals(merged.gap, reversed.gap);

        List<IAEItemStack> keys = new ArrayList<>(first.keys);
        keys.addAll(second.keys);
        Map<IAEItemStack, BigInteger> demands = new LinkedHashMap<>();
        demands.put(canon(rootA()), ONE.add(ONE));
        demands.put(canon(rootC()), BigInteger.valueOf(2).add(BigInteger.valueOf(2)));
        IntegerModel combined = IntegerModelBuilder.build(index, StableOrder.sortedKeys(keys), stock, demands);
        List<Integer> demandRows = new ArrayList<>();
        for (int row = 0; row < combined.keys.size(); row++) {
            if (demands.getOrDefault(combined.keys.get(row), ZERO).signum() > 0) {
                demandRows.add(row);
            }
        }
        IntegerSolver.Result solved = IntegerSolver.solve(combined, demandRows, budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, solved.status, solved.reason);
        assertEquals(solved.objectives, merged.objectives, "合并五段目标必须等于同一原模型精确解");
        Map<IAEItemStack, BigInteger> combinedDeficits = new LinkedHashMap<>();
        for (int row = 0; row < combined.keys.size(); row++) {
            if (solved.deficits[row].signum() > 0) {
                combinedDeficits.put(combined.keys.get(row), solved.deficits[row]);
            }
        }
        assertEquals(combinedDeficits, merged.deficits);

        ScheduleWitness witness = merged.witness;
        assertNotNull(witness, String.valueOf(merged.witnessFailure));
        assertEquals(merged.initialStock.keySet(), witness.initialStock.keySet());
        Map<IAEItemStack, BigInteger> replayed = replay(witness);
        for (Map.Entry<IAEItemStack, BigInteger> entry : merged.finalStock.entrySet()) {
            assertEquals(entry.getValue(), replayed.getOrDefault(entry.getKey(), ZERO),
                    "合并见证终态库存不符: " + StableOrder.keyOf(entry.getKey()));
        }
        assertEquals(firstValue.witness.steps.size() + secondValue.witness.steps.size(), witness.steps.size());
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

    @Test
    public void compositionRejectsSharedResources() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = index(env,
                cycleRoot(rootA(), cycleB(), rawX()), cycleGain(cycleB(), rootA()),
                cycleRoot(rootC(), cycleD(), rawX()), cycleGain(cycleD(), rootC()));
        Map<IAEItemStack, BigInteger> stock = stock(rootA(), 1, cycleB(), 1, rawX(), 9, rootC(), 1, cycleD(), 1);
        KernelValue first = CycleKernel.create(index, rootA(), stock, ONE).evaluate(budget(), null);
        KernelValue second = CycleKernel.create(index, rootC(), stock, ONE).evaluate(budget(), null);
        assertEquals(KernelValue.Status.EXACT_LOCAL, first.status, first.reason);
        assertEquals(KernelValue.Status.EXACT_LOCAL, second.status, second.reason);
        KernelComposition merged = KernelComposition.compose(first, second);
        assertEquals(KernelComposition.Status.REJECTED, merged.status);
        assertTrue(merged.reason.contains("交集"), merged.reason);
        assertNull(merged.lowerBound);
        assertNull(merged.upperBound);
        assertNull(merged.gap);
        assertTrue(merged.objectives.isEmpty());
    }

    @Test
    public void compositionRejectsUnresolvedOrMissingWitness() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = index(env, cycleRoot(rootA(), cycleB(), rawX()), cycleGain(cycleB(), rootA()));
        KernelValue value = CycleKernel.create(index, rootA(), stock(rootA(), 1, cycleB(), 1, rawX(), 5), ONE)
                .evaluate(budget(), null);
        KernelValue unresolved = KernelValue.unresolved("未闭合", value.keys, value.domain);
        KernelComposition rejected = KernelComposition.compose(value, unresolved);
        assertEquals(KernelComposition.Status.REJECTED, rejected.status);
        assertNull(rejected.gap);

        SimulationEnv second = new SimulationEnv();
        NetworkPatternIndex secondIndex = index(second, cycleRoot(rootC(), cycleD(), rawY()),
                cycleGain(cycleD(), rootC()));
        KernelValue starved = CycleKernel.create(secondIndex, rootC(), stock(), ONE).evaluate(budget(), null);
        assertEquals(KernelValue.Status.EXACT_LOCAL, starved.status, starved.reason);
        KernelComposition noWitness = KernelComposition.compose(value, starved);
        assertEquals(KernelComposition.Status.EXACT, noWitness.status, noWitness.reason);
        assertNull(noWitness.witness);
        assertNotNull(noWitness.witnessFailure);
        assertNull(noWitness.finalStock);
        assertEquals(ZERO, noWitness.gap);
    }

    @Test
    public void arbitraryScaleObjectivesAndDeterminism() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = index(env, cycleRoot(rootA(), cycleB(), rawX()), cycleGain(cycleB(), rootA()));
        // 零库存时 2A/B 增益循环强制 a = 2t/3、b = t/3：总缺料 2t/3、执行 t，全部为 BigInteger 精确值。
        Map<IAEItemStack, BigInteger> stock = stock();
        BigInteger scale = BigInteger.TEN.pow(11);
        BigInteger target = scale.multiply(BigInteger.valueOf(3));
        CycleKernel kernel = CycleKernel.create(index, rootA(), stock, target);
        assertEquals(CycleKernel.Status.READY, kernel.status, kernel.reason);
        KernelValue value = kernel.evaluate(budget(), null);
        assertEquals(KernelValue.Status.EXACT_LOCAL, value.status, value.reason);
        assertEquals(scale.multiply(BigInteger.valueOf(2)), value.objectives.get(0));
        assertEquals(target, value.objectives.get(2));
        assertEquals(ZERO, value.objectives.get(1));
        assertEquals(scale.multiply(BigInteger.valueOf(2)), value.deficits.get(canon(rawX())));
        assertNull(value.witness, "零库存无法启动循环，必须明确标记见证缺失");
        assertNotNull(value.witnessFailure);
        assertNull(value.finalStock);

        KernelValue repeated = kernel.evaluate(budget(), null);
        assertEquals(value.objectives, repeated.objectives);
        assertEquals(value.executions.size(), repeated.executions.size());
        for (int at = 0; at < value.executions.size(); at++) {
            assertEquals(value.executions.get(at).count, repeated.executions.get(at).count);
        }
        assertEquals(value.deficits, repeated.deficits);
    }
}

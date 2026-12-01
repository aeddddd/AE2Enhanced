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
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/** 从既有整模型直接切出 2..4 活动循环小核。 */
public class ModelCycleKernelTest {
    private static final BigInteger ZERO = BigInteger.ZERO;
    private static final BigInteger ONE = BigInteger.ONE;

    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static IAEItemStack ringA() {
        return SimulationEnv.block(Blocks.DIRT);
    }

    private static IAEItemStack ringB() {
        return SimulationEnv.block(Blocks.COBBLESTONE);
    }

    private static IAEItemStack ringC() {
        return SimulationEnv.block(Blocks.GRAVEL);
    }

    private static IAEItemStack ringD() {
        return SimulationEnv.block(Blocks.SAND);
    }

    private static IAEItemStack ringE() {
        return SimulationEnv.block(Blocks.GLASS);
    }

    private static IAEItemStack rawR() {
        return SimulationEnv.block(Blocks.STONE);
    }

    private static IAEItemStack rawS() {
        return SimulationEnv.block(Blocks.NETHERRACK);
    }

    private static IAEItemStack outsiderX() {
        return SimulationEnv.block(Blocks.OBSIDIAN);
    }

    private static IAEItemStack outsiderY() {
        return SimulationEnv.block(Blocks.IRON_BLOCK);
    }

    private static SearchBudget budget() {
        return new SearchBudget(200000, 2000000, 50000000, System.nanoTime() + 60000000000L);
    }

    private static IAEItemStack canon(IAEItemStack stack) {
        return RecursiveCraftingHelper.canon(stack);
    }

    private static Map<IAEItemStack, BigInteger> amounts(Object... pairs) {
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

    /** 每次产出 2 个主产物，保证环有净增益；每个输入各 1 个。 */
    private static ICraftingPatternDetails ring(IAEItemStack output, IAEItemStack... inputs) {
        ProcessingPatternBuilder builder = new ProcessingPatternBuilder(SimulationEnv.mult(output, 2));
        for (IAEItemStack input : inputs) {
            builder.addPreciseInput(1, input);
        }
        return builder.build();
    }

    private static NetworkPatternIndex index(SimulationEnv env, ICraftingPatternDetails... patterns) {
        for (ICraftingPatternDetails pattern : patterns) {
            env.addPattern(pattern);
        }
        return NetworkPatternIndex.of(env.craftingGrid());
    }

    private static List<IAEItemStack> keys(IAEItemStack... keys) {
        return StableOrder.sortedKeys(Arrays.asList(keys));
    }

    private static IntegerModel build(NetworkPatternIndex index, List<IAEItemStack> keys,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> demands) {
        return IntegerModelBuilder.build(index, keys, stock, demands);
    }

    private static List<Integer> demandRowsForTest(IntegerModel model) {
        List<Integer> rows = new ArrayList<>();
        for (int row = 0; row < model.keys.size(); row++) {
            if (model.rhs(row).signum() > 0) {
                rows.add(row);
            }
        }
        return rows;
    }

    private static Map<IAEItemStack, BigInteger> deficitMap(IntegerModel model, BigInteger[] deficits) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (int row = 0; row < model.keys.size(); row++) {
            if (deficits[row].signum() > 0) {
                result.put(model.keys.get(row), deficits[row]);
            }
        }
        return result;
    }

    @Test
    public void slicesTwoActivityCycleFromLargerModel() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = index(env, ring(ringA(), ringB(), rawR()), ring(ringB(), ringA(), rawS()),
                new ProcessingPatternBuilder(outsiderX()).addPreciseInput(1, rawR()).build());
        Map<IAEItemStack, BigInteger> stock = amounts(ringA(), 1, ringB(), 1, rawR(), 4, rawS(), 4);
        Map<IAEItemStack, BigInteger> demands = amounts(ringA(), 2, outsiderX(), 3);
        IntegerModel source = build(index, keys(ringA(), ringB(), rawR(), rawS(), outsiderX()), stock, demands);
        assertEquals(3, source.variables.size(), "源模型应包含环外活动");
        assertEquals(5, source.keys.size());

        ModelCycleKernel kernel = ModelCycleKernel.create(source, 2);
        assertEquals(ModelCycleKernel.Status.READY, kernel.status, kernel.reason);
        assertEquals(2, kernel.activities.size());
        assertEquals(2, kernel.patterns.size());
        assertEquals(2, kernel.model().variables.size());
        assertFalse(kernel.keys.contains(canon(outsiderX())), "环外孤立活动不应进入切片");
        assertTrue(kernel.keys.contains(canon(rawR())));
        assertTrue(kernel.keys.contains(canon(rawS())));
        assertEquals(kernel.keys.size(), kernel.sourceRowsForTest().size());
        for (IAEItemStack key : kernel.keys) {
            assertTrue(kernel.domain.contains(key), "资源域必须覆盖切片行: " + StableOrder.keyOf(key));
        }
        assertEquals(BigInteger.valueOf(4), kernel.initialStock.get(canon(rawR())));
        assertEquals(1, kernel.demandRows.size(), "切片只有根需求行");

        KernelValue value = kernel.evaluate(budget(), null);
        assertEquals(KernelValue.Status.EXACT_LOCAL, value.status, value.reason);
        assertEquals(5, value.objectives.size());
        assertTrue(value.deficits.isEmpty(), "库存足够时不应有缺料: " + value.deficits);
        assertEquals(ZERO, value.gap);
        assertEquals(value.objectives.get(0), value.totalForTest());
        assertNull(value.witness, "切片没有样板索引，不得伪造见证");
        assertNotNull(value.witnessFailure);
        assertNull(value.finalStock);

        List<BigInteger> oracle = enumerate(kernel.model(), 3);
        assertEquals(oracle, value.objectives, "切片五段目标必须等于同一子模型穷举最优");
        assertEquals(value.lowerBound, value.upperBound);
    }

    @Test
    public void sliceMatchesDirectlyBuiltCycleModel() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = index(env, ring(ringA(), ringB(), rawR()), ring(ringB(), ringA(), rawS()),
                new ProcessingPatternBuilder(outsiderX()).addPreciseInput(1, rawR()).build());
        Map<IAEItemStack, BigInteger> stock = amounts(ringA(), 1, ringB(), 1, rawR(), 4, rawS(), 4);
        IntegerModel source = build(index, keys(ringA(), ringB(), rawR(), rawS(), outsiderX()), stock,
                amounts(ringA(), 2, outsiderX(), 3));

        ModelCycleKernel kernel = ModelCycleKernel.create(source, 2);
        assertEquals(ModelCycleKernel.Status.READY, kernel.status, kernel.reason);
        IntegerModel direct = build(index, keys(ringA(), ringB(), rawR(), rawS()), stock, amounts(ringA(), 2));
        IntegerSolver.Result solved = IntegerSolver.solve(direct, demandRowsForTest(direct), budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, solved.status, solved.reason);

        KernelValue value = kernel.evaluate(budget(), null);
        assertEquals(IntegerSolver.Status.OPTIMAL, IntegerSolver.solve(kernel.model(), kernel.demandRows, budget())
                .status);
        assertEquals(solved.objectives, value.objectives);
        assertEquals(deficitMap(direct, solved.deficits), value.deficits);
        assertEquals(demandRowsForTest(direct).size(), kernel.demandRows.size());
    }

    @Test
    public void slicesThreeAndFourActivityRings() throws Exception {
        SimulationEnv three = new SimulationEnv();
        NetworkPatternIndex threeIndex = index(three, ring(ringA(), ringB(), rawR()),
                ring(ringB(), ringC(), rawR()), ring(ringC(), ringA(), rawR()));
        IntegerModel threeModel = build(threeIndex, keys(ringA(), ringB(), ringC(), rawR()),
                amounts(ringA(), 1, ringB(), 1, ringC(), 1, rawR(), 9), amounts(ringA(), 2));
        ModelCycleKernel threeKernel = ModelCycleKernel.create(threeModel, 3);
        assertEquals(ModelCycleKernel.Status.READY, threeKernel.status, threeKernel.reason);
        assertEquals(3, threeKernel.activities.size());
        KernelValue threeValue = threeKernel.evaluate(budget(), null);
        assertEquals(KernelValue.Status.EXACT_LOCAL, threeValue.status, threeValue.reason);
        assertEquals(enumerate(threeKernel.model(), 2), threeValue.objectives, "三活动环穷举对拍");

        SimulationEnv four = new SimulationEnv();
        NetworkPatternIndex fourIndex = index(four, ring(ringA(), ringB(), rawR()),
                ring(ringB(), ringC(), rawR()), ring(ringC(), ringD(), rawR()), ring(ringD(), ringA(), rawR()));
        IntegerModel fourModel = build(fourIndex, keys(ringA(), ringB(), ringC(), ringD(), rawR()),
                amounts(ringA(), 1, ringB(), 1, ringC(), 1, ringD(), 1, rawR(), 9), amounts(ringA(), 2));
        ModelCycleKernel fourKernel = ModelCycleKernel.create(fourModel, 4);
        assertEquals(ModelCycleKernel.Status.READY, fourKernel.status, fourKernel.reason);
        assertEquals(4, fourKernel.activities.size());
        KernelValue fourValue = fourKernel.evaluate(budget(), null);
        assertEquals(KernelValue.Status.EXACT_LOCAL, fourValue.status, fourValue.reason);
        assertEquals(enumerate(fourKernel.model(), 2), fourValue.objectives, "四活动环穷举对拍");
    }

    @Test
    public void reportsNotApplicableForBrokenChainAndOversizedRing() {
        SimulationEnv chainEnv = new SimulationEnv();
        NetworkPatternIndex chainIndex = index(chainEnv,
                new ProcessingPatternBuilder(ringA()).addPreciseInput(1, ringB()).build(),
                new ProcessingPatternBuilder(ringB()).addPreciseInput(1, ringC()).build(),
                new ProcessingPatternBuilder(ringC()).addPreciseInput(1, rawR()).build());
        IntegerModel chain = build(chainIndex, keys(ringA(), ringB(), ringC(), rawR()), amounts(),
                amounts(ringA(), 1));
        ModelCycleKernel chainKernel = ModelCycleKernel.create(chain, 4);
        assertEquals(ModelCycleKernel.Status.NOT_APPLICABLE, chainKernel.status);
        assertTrue(chainKernel.reason.contains("没有 2.."), chainKernel.reason);
        assertThrows(IllegalStateException.class, () -> chainKernel.evaluate(budget(), null));

        SimulationEnv fiveEnv = new SimulationEnv();
        NetworkPatternIndex fiveIndex = index(fiveEnv, ring(ringA(), ringB(), rawR()), ring(ringB(), ringC(), rawR()),
                ring(ringC(), ringD(), rawR()), ring(ringD(), ringE(), rawR()), ring(ringE(), ringA(), rawR()));
        IntegerModel five = build(fiveIndex, keys(ringA(), ringB(), ringC(), ringD(), ringE(), rawR()),
                amounts(rawR(), 9), amounts(ringA(), 1));
        assertEquals(5, five.variables.size());
        ModelCycleKernel oversized = ModelCycleKernel.create(five, 4);
        assertEquals(ModelCycleKernel.Status.NOT_APPLICABLE, oversized.status);
        assertTrue(oversized.reason.contains("超过上限"), oversized.reason);

        ModelCycleKernel truncated = ModelCycleKernel.create(five, 4, Arrays.asList(0, 1, 2, 3));
        assertEquals(ModelCycleKernel.Status.REJECTED, truncated.status,
                "不允许从大环里截取子集冒充小环");
        assertTrue(truncated.reason.contains("诱导子图"), truncated.reason);
    }

    @Test
    public void rejectsSeededCoProducedVariantAndLinkedListSlices() {
        SimulationEnv seeded = new SimulationEnv();
        ICraftingPatternDetails seededRing = new ProcessingPatternBuilder(SimulationEnv.mult(ringB(), 2))
                .addPreciseInput(1, ringB()).addPreciseInput(1, ringA()).build();
        NetworkPatternIndex seededIndex = index(seeded, ring(ringA(), ringB(), rawR()), seededRing);
        IntegerModel seededModel = build(seededIndex, keys(ringA(), ringB(), rawR()), amounts(),
                amounts(ringA(), 1));
        ModelCycleKernel seededKernel = ModelCycleKernel.create(seededModel, 2);
        assertEquals(ModelCycleKernel.Status.REJECTED, seededKernel.status, seededKernel.reason);
        assertTrue(seededKernel.reason.contains("SeedActivation"), seededKernel.reason);

        SimulationEnv coProduced = new SimulationEnv();
        ICraftingPatternDetails coRing = new ProcessingPatternBuilder(SimulationEnv.mult(ringB(), 2),
                outsiderX()).addPreciseInput(1, ringA()).build();
        NetworkPatternIndex coIndex = index(coProduced, ring(ringA(), ringB(), rawR()), coRing);
        IntegerModel coModel = build(coIndex, keys(ringA(), ringB(), rawR(), outsiderX()), amounts(),
                amounts(ringA(), 1, outsiderX(), 1));
        ModelCycleKernel coKernel = ModelCycleKernel.create(coModel, 2);
        assertEquals(ModelCycleKernel.Status.REJECTED, coKernel.status, coKernel.reason);
        assertTrue(coKernel.reason.contains("共产"), coKernel.reason);

        SimulationEnv substitute = new SimulationEnv();
        ICraftingPatternDetails variantRing = substituteCapable(ring(ringB(), ringA(), rawS()), rawS());
        NetworkPatternIndex substituteIndex = index(substitute, ring(ringA(), ringB(), rawR()), variantRing);
        IntegerModel substituteModel = build(substituteIndex, keys(ringA(), ringB(), rawR(), rawS()), amounts(),
                amounts(ringA(), 1));
        ModelCycleKernel substituteKernel = ModelCycleKernel.create(substituteModel, 3);
        assertEquals(ModelCycleKernel.Status.REJECTED, substituteKernel.status, substituteKernel.reason);
        assertTrue(substituteKernel.reason.contains("变体"), substituteKernel.reason);

        SimulationEnv linked = new SimulationEnv();
        ICraftingPatternDetails linkedOutsider = new ProcessingPatternBuilder(SimulationEnv.mult(outsiderY(), 2),
                ringA()).addPreciseInput(1, rawR()).build();
        NetworkPatternIndex linkedIndex = index(linked, ring(ringA(), ringB(), rawR()), ring(ringB(), ringA(), rawS()),
                linkedOutsider);
        IntegerModel linkedModel = build(linkedIndex, keys(ringA(), ringB(), rawR(), rawS(), outsiderY()), amounts(),
                amounts(ringA(), 1, outsiderY(), 1));
        ModelCycleKernel linkedKernel = ModelCycleKernel.create(linkedModel, 2);
        assertEquals(ModelCycleKernel.Status.REJECTED, linkedKernel.status, linkedKernel.reason);
        assertTrue(linkedKernel.reason.contains("触及保留行"), linkedKernel.reason);
    }

    @Test
    public void rejectsDemandsOutsideSliceAndNonPositiveOverrides() {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = index(env, ring(ringA(), ringB(), rawR()), ring(ringB(), ringA(), rawS()),
                ring(ringC(), ringD(), rawR()), ring(ringD(), ringE(), rawR()), ring(ringE(), ringC(), rawR()));
        Map<IAEItemStack, BigInteger> stock = amounts(rawR(), 9, rawS(), 9);
        IntegerModel source = build(index, keys(ringA(), ringB(), ringC(), ringD(), ringE(), rawR(), rawS()),
                stock, amounts(ringA(), 1, ringC(), 1));
        assertEquals(5, source.variables.size());

        ModelCycleKernel first = ModelCycleKernel.create(source, 2);
        assertEquals(ModelCycleKernel.Status.READY, first.status, first.reason);
        ModelCycleKernel outside = ModelCycleKernel.create(source, 2, first.activities,
                amounts(ringC(), 1));
        assertEquals(ModelCycleKernel.Status.REJECTED, outside.status);
        assertTrue(outside.reason.contains("不在切片保留行"), outside.reason);

        Map<IAEItemStack, BigInteger> negative = new LinkedHashMap<>();
        negative.put(canon(ringA()), BigInteger.ONE.negate());
        ModelCycleKernel bad = ModelCycleKernel.create(source, 2, first.activities, negative);
        assertEquals(ModelCycleKernel.Status.REJECTED, bad.status);
    }

    @Test
    public void explicitActivitiesAndAutoSelectionAgreeAndStayDeterministic() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = index(env, ring(ringA(), ringB(), rawR()), ring(ringB(), ringA(), rawS()));
        IntegerModel source = build(index, keys(ringA(), ringB(), rawR(), rawS()),
                amounts(ringA(), 1, ringB(), 1, rawR(), 4, rawS(), 4), amounts(ringA(), 2));

        ModelCycleKernel automatic = ModelCycleKernel.create(source, 2);
        ModelCycleKernel explicit = ModelCycleKernel.create(source, 2, automatic.activities);
        assertEquals(ModelCycleKernel.Status.READY, automatic.status, automatic.reason);
        assertEquals(ModelCycleKernel.Status.READY, explicit.status, explicit.reason);
        assertEquals(Collections.singletonList(automatic.activities), ModelCycleKernel.activityComponents(source));
        assertEquals(automatic.keys, explicit.keys);
        assertEquals(automatic.initialStock, explicit.initialStock);
        assertEquals(automatic.evaluate(budget(), null).objectives, explicit.evaluate(budget(), null).objectives);

        ModelCycleKernel repeated = ModelCycleKernel.create(source, 2);
        assertEquals(automatic.status, repeated.status);
        assertEquals(automatic.activities, repeated.activities);
        assertEquals(automatic.keys, repeated.keys);
        for (int at = 0; at < automatic.patterns.size(); at++) {
            assertEquals(automatic.patterns.get(at), repeated.patterns.get(at));
        }

        IntegerModel slice = automatic.model();
        int produced = 0;
        for (int row = 0; row < slice.keys.size(); row++) {
            boolean hasProducer = false;
            for (int column = 0; column < slice.variables.size(); column++) {
                BigInteger coefficient = slice.columns.get(column).get(row);
                hasProducer |= coefficient != null && coefficient.signum() > 0;
            }
            if (hasProducer) {
                produced++;
            }
        }
        assertEquals(slice.keys.size() - slice.rawRows, produced, "raw 行必须排在切片尾部");
    }

    /** 可替代样板包装：保留原样板全部内容，只把第一个槽改成两个候选。 */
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

    /** 对切片模型的全部主活动 0..limit 全赋值穷举，返回字典序最优五段目标。 */
    private static List<BigInteger> enumerate(IntegerModel model, int limit) {
        boolean[] demand = new boolean[model.keys.size()];
        for (int row = 0; row < demand.length; row++) {
            demand[row] = model.rhs(row).signum() > 0;
        }
        int count = model.variables.size();
        BigInteger[] executions = new BigInteger[count];
        Arrays.fill(executions, ZERO);
        BigInteger upper = BigInteger.valueOf(limit);
        List<BigInteger> best = null;
        while (true) {
            List<BigInteger> objectives = IntegerSolver.evaluateObjectives(model, demand,
                    model.complete(executions.clone()));
            if (best == null || compare(objectives, best) < 0) {
                best = objectives;
            }
            int index = 0;
            while (index < count) {
                executions[index] = executions[index].add(ONE);
                if (executions[index].compareTo(upper) <= 0) {
                    break;
                }
                executions[index] = ZERO;
                index++;
            }
            if (index == count) {
                return best;
            }
        }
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
}

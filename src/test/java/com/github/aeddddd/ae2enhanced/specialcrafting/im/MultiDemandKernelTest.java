package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import net.minecraft.init.Blocks;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/** 同一小型循环单元的多需求根。 */
public class MultiDemandKernelTest {
    private static final BigInteger ZERO = BigInteger.ZERO;
    private static final BigInteger ONE = BigInteger.ONE;

    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static IAEItemStack rootA() {
        return SimulationEnv.block(Blocks.DIRT);
    }

    private static IAEItemStack rootB() {
        return SimulationEnv.block(Blocks.COBBLESTONE);
    }

    private static IAEItemStack rootC() {
        return SimulationEnv.block(Blocks.GRAVEL);
    }

    private static IAEItemStack rawR() {
        return SimulationEnv.block(Blocks.STONE);
    }

    private static IAEItemStack foreignKey() {
        return SimulationEnv.block(Blocks.PLANKS);
    }

    private static IAEItemStack canon(IAEItemStack stack) {
        return RecursiveCraftingHelper.canon(stack);
    }

    private static SearchBudget budget() {
        return new SearchBudget(200000, 2000000, 50000000, System.nanoTime() + 60000000000L);
    }

    private static Map<IAEItemStack, BigInteger> amounts(Object... pairs) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            result.put(canon((IAEItemStack) pairs[index]),
                    BigInteger.valueOf(((Number) pairs[index + 1]).longValue()));
        }
        return result;
    }

    private static Map<IAEItemStack, BigInteger> stock(Object... pairs) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : amounts(pairs).entrySet()) {
            if (entry.getValue().signum() > 0) {
                result.put(entry.getKey(), entry.getValue());
            }
        }
        return result;
    }

    private static ICraftingPatternDetails pattern(IAEItemStack root, IAEItemStack partner, IAEItemStack raw) {
        ProcessingPatternBuilder builder = new ProcessingPatternBuilder(SimulationEnv.mult(root, 2))
                .addPreciseInput(1, partner);
        if (raw != null) {
            builder.addPreciseInput(1, raw);
        }
        return builder.build();
    }

    private static NetworkPatternIndex twoCycleIndex(SimulationEnv env) {
        env.addPattern(pattern(rootA(), rootB(), rawR()));
        env.addPattern(pattern(rootB(), rootA(), null));
        return NetworkPatternIndex.of(env.craftingGrid());
    }

    private static NetworkPatternIndex threeCycleIndex(SimulationEnv env) {
        env.addPattern(pattern(rootA(), rootC(), rawR()));
        env.addPattern(pattern(rootB(), rootA(), null));
        env.addPattern(pattern(rootC(), rootB(), null));
        return NetworkPatternIndex.of(env.craftingGrid());
    }

    private static List<BigInteger> enumerate(IntegerModel model, Set<IAEItemStack> demandKeys, int limit) {
        boolean[] demand = new boolean[model.keys.size()];
        for (IAEItemStack key : demandKeys) {
            demand[model.keys.indexOf(canon(key))] = true;
        }
        int variables = model.variables.size();
        int[] digits = new int[variables];
        List<BigInteger> best = null;
        while (true) {
            BigInteger[] executions = new BigInteger[variables];
            for (int column = 0; column < variables; column++) {
                executions[column] = BigInteger.valueOf(digits[column]);
            }
            try {
                BigInteger[] vector = model.complete(executions);
                List<BigInteger> objectives = IntegerSolver.evaluateObjectives(model, demand, vector);
                if (best == null || compare(objectives, best) < 0) {
                    best = objectives;
                }
            } catch (ArithmeticException e) {
                throw new AssertionError("组合求解不应产生算术溢出", e);
            }
            int at = variables - 1;
            while (at >= 0) {
                digits[at]++;
                if (digits[at] <= limit) {
                    break;
                }
                digits[at] = 0;
                at--;
            }
            if (at < 0) {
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

    private static BigInteger demandDeficitSum(KernelValue value, Set<IAEItemStack> demandKeys) {
        BigInteger total = ZERO;
        for (IAEItemStack key : demandKeys) {
            total = total.add(value.deficits.getOrDefault(canon(key), ZERO));
        }
        return total;
    }

    @Test
    public void twoDemandRootsMatchExhaustiveOracleAndReshapePlan() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = twoCycleIndex(env);
        Map<IAEItemStack, BigInteger> demands = amounts(rootA(), 2, rootB(), 1);
        CycleKernel kernel = CycleKernel.createForDemandsForTest(index, rootA(),
                stock(rootA(), 1, rootB(), 1, rawR(), 4), demands, 2);
        assertEquals(CycleKernel.Status.READY, kernel.status, kernel.reason);
        assertEquals(2, kernel.demands.size());
        assertEquals(BigInteger.valueOf(2), kernel.demands.get(canon(rootA())));
        assertEquals(BigInteger.valueOf(1), kernel.demands.get(canon(rootB())));
        assertEquals(canon(rootA()), kernel.root);
        assertEquals(BigInteger.valueOf(2), kernel.target);

        KernelValue value = kernel.evaluate(budget(), null);
        assertEquals(KernelValue.Status.EXACT_LOCAL, value.status, value.reason);
        Set<IAEItemStack> keys = new LinkedHashSet<>(Arrays.asList(rootA(), rootB()));
        assertEquals(enumerate(kernel.model(), keys, 4), value.objectives, "多需求五段目标必须等于局部穷举");
        assertEquals(demandDeficitSum(value, keys), value.rootDeficit,
                "rootDeficit 必须是全部需求行缺料之和");
        assertNotNull(value.witness, String.valueOf(value.witnessFailure));

        CycleKernel reshaped = kernel.withDemandsForTest(amounts(rootA(), 2, rootB(), 4));
        assertEquals(CycleKernel.Status.READY, reshaped.status, reshaped.reason);
        assertEquals(BigInteger.valueOf(4), reshaped.demands.get(canon(rootB())));
        KernelValue reshapedValue = reshaped.evaluate(budget(), null);
        assertEquals(KernelValue.Status.EXACT_LOCAL, reshapedValue.status, reshapedValue.reason);
        assertEquals(enumerate(reshaped.model(), keys, 6), reshapedValue.objectives);
        assertNotEquals(value.objectives, reshapedValue.objectives, "改变一个需求必须改变最优分配");

        CycleKernel restocked = kernel.withInitialStock(stock(rootA(), 1, rootB(), 1, rawR(), 8));
        assertEquals(CycleKernel.Status.READY, restocked.status, restocked.reason);
        assertEquals(kernel.demands, restocked.demands, "换库存必须保留其它需求");
        CycleKernel bounded = kernel.withInitialBoundary(rawR(), stock(rawR(), 8));
        assertEquals(CycleKernel.Status.READY, bounded.status, bounded.reason);
        assertEquals(kernel.demands, bounded.demands, "加边界必须保留其它需求");

        CycleKernel single = kernel.withTarget(BigInteger.valueOf(3));
        assertEquals(CycleKernel.Status.READY, single.status, single.reason);
        assertEquals(1, single.demands.size(), "withTarget 仍是单需求语义");
        assertEquals(BigInteger.valueOf(3), single.demands.get(canon(rootA())));
    }

    @Test
    public void threeActivityTwoDemandRootsMatchExhaustiveOracle() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = threeCycleIndex(env);
        Map<IAEItemStack, BigInteger> demands = amounts(rootA(), 2, rootB(), 1);
        CycleKernel kernel = CycleKernel.createForDemandsForTest(index, rootA(),
                stock(rootA(), 1, rootB(), 1, rootC(), 1, rawR(), 3), demands, 3);
        assertEquals(CycleKernel.Status.READY, kernel.status, kernel.reason);
        assertEquals(3, kernel.patterns.size());
        KernelValue value = kernel.evaluate(budget(), null);
        assertEquals(KernelValue.Status.EXACT_LOCAL, value.status, value.reason);
        Set<IAEItemStack> keys = new LinkedHashSet<>(Arrays.asList(rootA(), rootB()));
        assertEquals(enumerate(kernel.model(), keys, 3), value.objectives);
        assertEquals(demandDeficitSum(value, keys), value.rootDeficit);
        assertEquals(2, kernel.demands.size());
        for (IAEItemStack used : value.stockUse.keySet()) {
            assertTrue(kernel.domain.contains(canon(used)), "stockUse 键必须在核资源域内");
        }
    }

    @Test
    public void rejectsInvalidDemandShapes() {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = twoCycleIndex(env);
        Map<IAEItemStack, BigInteger> stock = stock(rootA(), 1, rootB(), 1, rawR(), 4);

        CycleKernel empty = CycleKernel.createForDemandsForTest(index, rootA(), stock, new LinkedHashMap<>(), 2);
        assertEquals(CycleKernel.Status.REJECTED, empty.status);
        assertTrue(empty.reason.contains("非零需求"), empty.reason);

        CycleKernel zero = CycleKernel.createForDemandsForTest(index, rootA(), stock, amounts(rootA(), 0), 2);
        assertEquals(CycleKernel.Status.REJECTED, zero.status);
        assertTrue(zero.reason.contains("非零需求"), zero.reason);

        CycleKernel negative = CycleKernel.createForDemandsForTest(index, rootA(), stock,
                amounts(rootA(), 1, rootB(), -2), 2);
        assertEquals(CycleKernel.Status.REJECTED, negative.status);
        assertTrue(negative.reason.contains("不能为负"), negative.reason);

        CycleKernel foreign = CycleKernel.createForDemandsForTest(index, rootA(), stock,
                amounts(rootA(), 1, foreignKey(), 1), 2);
        assertEquals(CycleKernel.Status.REJECTED, foreign.status);
        assertTrue(foreign.reason.contains("资源行"), foreign.reason);

        CycleKernel badLimit = CycleKernel.createForDemandsForTest(index, rootA(), stock, amounts(rootA(), 1), 5);
        assertEquals(CycleKernel.Status.REJECTED, badLimit.status);
        assertTrue(badLimit.reason.contains("2..4"), badLimit.reason);

        CycleKernel ready = CycleKernel.createForDemandsForTest(index, rootA(), stock, amounts(rootA(), 1), 2);
        assertEquals(CycleKernel.Status.READY, ready.status, ready.reason);
        assertThrows(IllegalArgumentException.class, () -> ready.withDemandsForTest(new LinkedHashMap<>()));
        assertThrows(IllegalArgumentException.class, () -> ready.withDemandsForTest(amounts(rootA(), 0)));
        assertThrows(IllegalArgumentException.class, () -> ready.withDemandsForTest(amounts(rootA(), -1)));
    }

    @Test
    public void multiDemandKernelsMergeLikeOneModel() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack otherA = SimulationEnv.block(Blocks.SAND);
        IAEItemStack otherB = SimulationEnv.block(Blocks.GLASS);
        IAEItemStack otherRaw = SimulationEnv.block(Blocks.NETHERRACK);
        env.addPattern(pattern(rootA(), rootB(), rawR()));
        env.addPattern(pattern(rootB(), rootA(), null));
        env.addPattern(pattern(otherA, otherB, otherRaw));
        env.addPattern(pattern(otherB, otherA, null));
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());

        CycleKernel left = CycleKernel.createForDemandsForTest(index, rootA(),
                stock(rootA(), 1, rootB(), 1, rawR(), 4), amounts(rootA(), 2, rootB(), 1), 2);
        CycleKernel right = CycleKernel.createForDemandsForTest(index, otherA,
                stock(otherA, 1, otherB, 1, otherRaw, 4), amounts(otherA, 2, otherB, 1), 2);
        assertEquals(CycleKernel.Status.READY, left.status, left.reason);
        assertEquals(CycleKernel.Status.READY, right.status, right.reason);

        KernelValue leftValue = left.evaluate(budget(), null);
        KernelValue rightValue = right.evaluate(budget(), null);
        assertEquals(KernelValue.Status.EXACT_LOCAL, leftValue.status, leftValue.reason);
        assertEquals(KernelValue.Status.EXACT_LOCAL, rightValue.status, rightValue.reason);
        KernelComposition merged = KernelComposition.compose(leftValue, rightValue);
        assertEquals(KernelComposition.Status.EXACT, merged.status, merged.reason);
        assertEquals(ZERO, merged.gap);

        List<IAEItemStack> keys = StableOrder.sortedKeys(new LinkedHashSet<>(concat(left.keys, right.keys)));
        Map<IAEItemStack, BigInteger> stock = stock(rootA(), 1, rootB(), 1, rawR(), 4,
                otherA, 1, otherB, 1, otherRaw, 4);
        Map<IAEItemStack, BigInteger> demands = new LinkedHashMap<>();
        demands.put(canon(rootA()), BigInteger.valueOf(2).add(BigInteger.valueOf(1)));
        demands.put(canon(rootB()), BigInteger.valueOf(1).add(BigInteger.valueOf(1)));
        demands.put(canon(otherA), BigInteger.valueOf(2).add(BigInteger.valueOf(1)));
        demands.put(canon(otherB), BigInteger.valueOf(1).add(BigInteger.valueOf(1)));
        IntegerModel combined = IntegerModelBuilder.build(index, keys, stock, demands);
        List<Integer> demandRows = new ArrayList<>();
        for (int row = 0; row < combined.keys.size(); row++) {
            if (demands.getOrDefault(combined.keys.get(row), ZERO).signum() > 0) {
                demandRows.add(row);
            }
        }
        IntegerSolver.Result solved = IntegerSolver.solve(combined, demandRows, budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, solved.status, solved.reason);
        assertEquals(solved.objectives, merged.objectives, "多需求核合并必须等于四活动同模型精确解");
        Map<IAEItemStack, BigInteger> deficits = new LinkedHashMap<>();
        for (int row = 0; row < combined.keys.size(); row++) {
            if (solved.deficits[row].signum() > 0) {
                deficits.put(combined.keys.get(row), solved.deficits[row]);
            }
        }
        assertEquals(deficits, merged.deficits);
    }

    private static List<IAEItemStack> concat(List<IAEItemStack> first, List<IAEItemStack> second) {
        List<IAEItemStack> result = new ArrayList<>(first);
        result.addAll(second);
        return result;
    }
}

package com.github.aeddddd.ae2enhanced.im;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.im.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.im.StableOrder;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** 3–4 主活动的小型干净循环核。 */
public class SmallCycleKernelTest {
    private static final BigInteger ZERO = BigInteger.ZERO;
    private static final BigInteger ONE = BigInteger.ONE;

    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static IAEItemStack cycleA() {
        return SimulationEnv.block(Blocks.DIRT);
    }

    private static IAEItemStack cycleB() {
        return SimulationEnv.block(Blocks.COBBLESTONE);
    }

    private static IAEItemStack cycleC() {
        return SimulationEnv.block(Blocks.GRAVEL);
    }

    private static IAEItemStack cycleD() {
        return SimulationEnv.block(Blocks.SAND);
    }

    private static IAEItemStack rawA() {
        return SimulationEnv.block(Blocks.STONE);
    }

    private static IAEItemStack rawB() {
        return SimulationEnv.block(Blocks.GLASS);
    }

    private static IAEItemStack rawC() {
        return SimulationEnv.block(Blocks.NETHERRACK);
    }

    private static IAEItemStack rawD() {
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

    private static ICraftingPatternDetails pattern(IAEItemStack root, IAEItemStack partner, IAEItemStack raw) {
        ProcessingPatternBuilder builder = new ProcessingPatternBuilder(SimulationEnv.mult(root, 2))
                .addPreciseInput(1, partner);
        if (raw != null) {
            builder.addPreciseInput(1, raw);
        }
        return builder.build();
    }

    private static NetworkPatternIndex threeCycleIndex(SimulationEnv env) {
        env.addPattern(pattern(cycleA(), cycleC(), rawA()));
        env.addPattern(pattern(cycleB(), cycleA(), rawB()));
        env.addPattern(pattern(cycleC(), cycleB(), rawC()));
        return NetworkPatternIndex.of(env.craftingGrid());
    }

    private static NetworkPatternIndex fourCycleIndex(SimulationEnv env) {
        env.addPattern(pattern(cycleA(), cycleD(), rawA()));
        env.addPattern(pattern(cycleB(), cycleA(), rawB()));
        env.addPattern(pattern(cycleC(), cycleB(), rawC()));
        env.addPattern(pattern(cycleD(), cycleC(), rawD()));
        return NetworkPatternIndex.of(env.craftingGrid());
    }

    private static List<BigInteger> enumerate(IntegerModel model, boolean[] demand, int limit) {
        List<BigInteger> best = null;
        int variables = model.variables.size();
        int[] digits = new int[variables];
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

    private static boolean[] demandFlags(IntegerModel model, IAEItemStack root) {
        boolean[] flags = new boolean[model.keys.size()];
        flags[model.keys.indexOf(canon(root))] = true;
        return flags;
    }

    @Test
    public void threeActivityCycleMatchesExhaustiveLocalOracle() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = threeCycleIndex(env);
        CycleKernel kernel = CycleKernel.createSmallForTest(index, cycleA(),
                stock(cycleA(), 1, cycleB(), 1, cycleC(), 1, rawA(), 2, rawB(), 2, rawC(), 2), BigInteger.valueOf(2),
                3);
        assertEquals(CycleKernel.Status.READY, kernel.status, kernel.reason);
        assertEquals(3, kernel.maxActivities);
        assertEquals(3, kernel.patterns.size());
        for (IAEItemStack raw : Arrays.asList(rawA(), rawB(), rawC())) {
            assertTrue(kernel.domain.contains(canon(raw)), "环外原料必须在资源域内");
        }

        KernelValue value = kernel.evaluate(budget());
        assertEquals(KernelValue.Status.EXACT_LOCAL, value.status, value.reason);
        assertEquals(5, value.objectives.size());
        assertTrue(value.deficits.isEmpty(), "库存充足时不应有缺料: " + value.deficits);
        assertNotNull(value.witness, String.valueOf(value.witnessFailure));
        assertNotNull(value.finalStock);
        List<BigInteger> oracle = enumerate(kernel.model(), demandFlags(kernel.model(), cycleA()), 3);
        assertEquals(oracle, value.objectives, "三活动核五段目标必须等于局部穷举");

        SimulationEnv starvedEnv = new SimulationEnv();
        NetworkPatternIndex starvedIndex = threeCycleIndex(starvedEnv);
        CycleKernel starved = CycleKernel.createSmallForTest(starvedIndex, cycleA(),
                stock(rawA(), 3, rawB(), 3, rawC(), 3), ONE, 3);
        assertEquals(CycleKernel.Status.READY, starved.status, starved.reason);
        KernelValue starvedValue = starved.evaluate(budget());
        assertEquals(KernelValue.Status.EXACT_LOCAL, starvedValue.status, starvedValue.reason);
        assertNull(starvedValue.witness, "无自举库存时不能伪造见证");
        assertNotNull(starvedValue.witnessFailure);
        assertNull(starvedValue.finalStock);
        assertEquals(enumerate(starved.model(), demandFlags(starved.model(), cycleA()), 3),
                starvedValue.objectives);
    }

    @Test
    public void fourActivityCycleMatchesExhaustiveLocalOracle() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = fourCycleIndex(env);
        CycleKernel kernel = CycleKernel.createSmallForTest(index, cycleA(),
                stock(cycleA(), 1, cycleB(), 1, cycleC(), 1, cycleD(), 1, rawA(), 2, rawB(), 2, rawC(), 2, rawD(), 2),
                ONE, 4);
        assertEquals(CycleKernel.Status.READY, kernel.status, kernel.reason);
        assertEquals(4, kernel.patterns.size());
        KernelValue value = kernel.evaluate(budget());
        assertEquals(KernelValue.Status.EXACT_LOCAL, value.status, value.reason);
        assertTrue(value.deficits.isEmpty(), "库存充足时不应有缺料: " + value.deficits);
        assertNotNull(value.witness, String.valueOf(value.witnessFailure));
        assertEquals(enumerate(kernel.model(), demandFlags(kernel.model(), cycleA()), 2), value.objectives,
                "四活动核五段目标必须等于局部穷举");

        CycleKernel tooSmall = CycleKernel.createSmallForTest(index, cycleA(), stock(), ONE, 3);
        assertEquals(CycleKernel.Status.REJECTED, tooSmall.status);
        assertTrue(tooSmall.reason.contains("2..3"), tooSmall.reason);

        CycleKernel preserved = kernel.withTargetForTest(BigInteger.valueOf(2));
        assertEquals(CycleKernel.Status.READY, preserved.status, preserved.reason);
        assertEquals(4, preserved.patterns.size());
        assertEquals(4, preserved.maxActivities);
        CycleKernel restocked = kernel.withInitialStockForTest(stock());
        assertEquals(CycleKernel.Status.READY, restocked.status, restocked.reason);
        assertEquals(4, restocked.patterns.size());
        CycleKernel bounded = kernel.withInitialBoundaryForTest(rawA(), stock(rawA(), 4));
        assertEquals(CycleKernel.Status.READY, bounded.status, bounded.reason);
        assertEquals(4, bounded.patterns.size());
        assertEquals(4, bounded.maxActivities);
    }

    private static List<IAEItemStack> concat(List<IAEItemStack> first, List<IAEItemStack> second) {
        List<IAEItemStack> result = new ArrayList<>(first);
        result.addAll(second);
        return result;
    }

    @Test
    public void rejectsUnsoundSmallShapes() {
        SimulationEnv maxRange = new SimulationEnv();
        NetworkPatternIndex index = threeCycleIndex(maxRange);
        CycleKernel oneLimit = CycleKernel.createSmallForTest(index, cycleA(), stock(), ONE, 1);
        assertEquals(CycleKernel.Status.REJECTED, oneLimit.status);
        assertTrue(oneLimit.reason.contains("2..4"), oneLimit.reason);
        CycleKernel fiveLimit = CycleKernel.createSmallForTest(index, cycleA(), stock(), ONE, 5);
        assertEquals(CycleKernel.Status.REJECTED, fiveLimit.status);
        assertTrue(fiveLimit.reason.contains("2..4"), fiveLimit.reason);

        CycleKernel twoOnly = CycleKernel.createSmallForTest(index, cycleA(), stock(), ONE, 2);
        assertEquals(CycleKernel.Status.REJECTED, twoOnly.status);
        assertTrue(twoOnly.reason.contains("恰好两个主活动"), twoOnly.reason);

        SimulationEnv seeded = new SimulationEnv();
        seeded.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(cycleA(), 2))
                .addPreciseInput(1, cycleC()).addPreciseInput(1, cycleA()).build());
        seeded.addPattern(pattern(cycleB(), cycleA(), rawB()));
        seeded.addPattern(pattern(cycleC(), cycleB(), rawC()));
        NetworkPatternIndex seededIndex = NetworkPatternIndex.of(seeded.craftingGrid());
        CycleKernel seedKernel = CycleKernel.createSmallForTest(seededIndex, cycleA(), stock(), ONE, 3);
        assertEquals(CycleKernel.Status.REJECTED, seedKernel.status);
        assertTrue(seedKernel.reason.contains("SeedActivation"), seedKernel.reason);

        SimulationEnv coProduct = new SimulationEnv();
        coProduct.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(cycleA(), 2), rawD())
                .addPreciseInput(1, cycleC()).addPreciseInput(1, rawA()).build());
        coProduct.addPattern(pattern(cycleB(), cycleA(), rawB()));
        coProduct.addPattern(pattern(cycleC(), cycleB(), rawC()));
        NetworkPatternIndex coIndex = NetworkPatternIndex.of(coProduct.craftingGrid());
        CycleKernel coKernel = CycleKernel.createSmallForTest(coIndex, cycleA(), stock(), ONE, 3);
        assertEquals(CycleKernel.Status.REJECTED, coKernel.status);
        assertTrue(coKernel.reason.contains("共产"), coKernel.reason);

        SimulationEnv substitute = new SimulationEnv();
        substitute.addPattern(substituteCapable(pattern(cycleA(), cycleC(), rawA()), rawD()));
        substitute.addPattern(pattern(cycleB(), cycleA(), rawB()));
        substitute.addPattern(pattern(cycleC(), cycleB(), rawC()));
        NetworkPatternIndex substituteIndex = NetworkPatternIndex.of(substitute.craftingGrid());
        CycleKernel substituteKernel = CycleKernel.createSmallForTest(substituteIndex, cycleA(), stock(), ONE, 3);
        assertEquals(CycleKernel.Status.REJECTED, substituteKernel.status);
        assertTrue(substituteKernel.reason.contains("变体"), substituteKernel.reason);
    }

    @Test
    public void arbitraryScaleAndDeterminism() throws Exception {
        // 三活动：A×2 ← C(1), R(1)；B×2 ← A(1)；C×2 ← B(1)。目标 7k 对应缺料 4k，
        // 深度权重下 R 为 2×，阶段 0 目标为 8k；执行仍为 7k。
        SimulationEnv three = new SimulationEnv();
        three.addPattern(pattern(cycleA(), cycleC(), rawA()));
        three.addPattern(pattern(cycleB(), cycleA(), null));
        three.addPattern(pattern(cycleC(), cycleB(), null));
        NetworkPatternIndex threeIndex = NetworkPatternIndex.of(three.craftingGrid());
        BigInteger k = BigInteger.TEN.pow(9);
        CycleKernel threeKernel = CycleKernel.createSmallForTest(threeIndex, cycleA(), stock(), k.multiply(BigInteger.valueOf(7)),
                3);
        assertEquals(CycleKernel.Status.READY, threeKernel.status, threeKernel.reason);
        KernelValue threeValue = threeKernel.evaluate(budget());
        assertEquals(KernelValue.Status.EXACT_LOCAL, threeValue.status, threeValue.reason);
        assertEquals(k.multiply(BigInteger.valueOf(8)), threeValue.objectives.get(0));
        assertEquals(k.multiply(BigInteger.valueOf(7)), threeValue.objectives.get(2));
        assertEquals(k.multiply(BigInteger.valueOf(4)), threeValue.deficits.get(canon(rawA())));
        KernelValue repeated = threeKernel.evaluate(budget());
        assertEquals(threeValue.objectives, repeated.objectives);

        // 四活动：A×2 ← D(1), R(1)；B×2 ← A(1)；C×2 ← B(1)；D×2 ← C(1)。目标 15m，
        // 缺料 8m，深度权重下 R 为 3×，阶段 0 目标为 24m；执行仍为 15m。
        SimulationEnv four = new SimulationEnv();
        four.addPattern(pattern(cycleA(), cycleD(), rawA()));
        four.addPattern(pattern(cycleB(), cycleA(), null));
        four.addPattern(pattern(cycleC(), cycleB(), null));
        four.addPattern(pattern(cycleD(), cycleC(), null));
        NetworkPatternIndex fourIndex = NetworkPatternIndex.of(four.craftingGrid());
        BigInteger m = BigInteger.TEN.pow(8);
        CycleKernel fourKernel = CycleKernel.createSmallForTest(fourIndex, cycleA(),
                stock(), m.multiply(BigInteger.valueOf(15)), 4);
        assertEquals(CycleKernel.Status.READY, fourKernel.status, fourKernel.reason);
        KernelValue fourValue = fourKernel.evaluate(budget());
        assertEquals(KernelValue.Status.EXACT_LOCAL, fourValue.status, fourValue.reason);
        assertEquals(m.multiply(BigInteger.valueOf(24)), fourValue.objectives.get(0));
        assertEquals(m.multiply(BigInteger.valueOf(15)), fourValue.objectives.get(2));
        assertEquals(m.multiply(BigInteger.valueOf(8)), fourValue.deficits.get(canon(rawA())));
        KernelValue fourRepeated = fourKernel.evaluate(budget());
        assertEquals(fourValue.objectives, fourRepeated.objectives);
    }

    /** 可替代样板包装：保留原样板内容，只把 isCraftable/canSubstitute/替代槽改成 2 个变体。 */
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
}

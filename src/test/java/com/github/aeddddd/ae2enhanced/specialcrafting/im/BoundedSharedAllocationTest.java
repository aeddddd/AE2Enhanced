package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/** 单一共享资源的带绝对误差界近似分配。 */
public class BoundedSharedAllocationTest {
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

    private static NetworkPatternIndex sharedIndex(SimulationEnv env) {
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(rootFirst(), 2))
                .addPreciseInput(1, cycleFirst()).addPreciseInput(1, sharedRaw()).build());
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(cycleFirst(), 2))
                .addPreciseInput(1, rootFirst()).build());
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(rootSecond(), 2))
                .addPreciseInput(1, cycleSecond()).addPreciseInput(1, sharedRaw()).build());
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(cycleSecond(), 2))
                .addPreciseInput(1, rootSecond()).build());
        return NetworkPatternIndex.of(env.craftingGrid());
    }

    private static CycleKernel kernel(NetworkPatternIndex index, IAEItemStack root,
            Map<IAEItemStack, BigInteger> stock, long target) {
        return CycleKernel.create(index, root, stock, BigInteger.valueOf(target));
    }

    @Test
    public void insufficientStockYieldsBoundedGap() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = sharedIndex(env);
        CycleKernel left = kernel(index, rootFirst(), stock(rootFirst(), 1, cycleFirst(), 1), 1);
        CycleKernel right = kernel(index, rootSecond(), stock(rootSecond(), 1, cycleSecond(), 1, sharedRaw(), 1), 1);
        assertEquals(CycleKernel.Status.READY, left.status, left.reason);
        assertEquals(CycleKernel.Status.READY, right.status, right.reason);
        BigInteger total = ONE;

        KernelComposition bounded = KernelComposition.composeSharedBoundedForTest(left, right, sharedRaw(), total, budget(),
                null);
        assertEquals(KernelComposition.Status.BOUNDED_APPROXIMATE, bounded.status, bounded.reason);
        assertEquals(ZERO, bounded.lowerBound, "两侧满库存松弛下界均为 0");
        assertEquals(ONE, bounded.upperBound);
        assertEquals(ONE, bounded.gap);
        assertEquals(ONE, bounded.upperBound.subtract(bounded.lowerBound));
        assertEquals(ZERO, bounded.leftShare);
        assertEquals(ONE, bounded.rightShare);
        assertEquals(ONE, bounded.initialStock.get(canon(sharedRaw())));
        assertEquals(ONE, bounded.deficits.get(canon(sharedRaw())));

        KernelComposition exact = KernelComposition.composeSharedForTest(left, right, sharedRaw(), total, budget(), null);
        assertEquals(KernelComposition.Status.EXACT, exact.status, exact.reason);
        assertEquals(exact.objectives, bounded.objectives, "近似值必须取实际可行分配，与完整分配一致");
        assertEquals(exact.deficits, bounded.deficits);
        assertEquals(exact.leftShare, bounded.leftShare);
        assertEquals(exact.rightShare, bounded.rightShare);
        assertEquals(exact.finalStock, bounded.finalStock);
        assertEquals(exact.executions.size(), bounded.executions.size());
        assertNull(bounded.witness, "缺料分配不能伪造见证");
        assertNotNull(bounded.witnessFailure);
    }

    @Test
    public void sufficientStockYieldsExactCertificate() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = sharedIndex(env);
        CycleKernel left = kernel(index, rootFirst(), stock(rootFirst(), 1, cycleFirst(), 1, sharedRaw(), 1), 1);
        CycleKernel right = kernel(index, rootSecond(), stock(rootSecond(), 1, cycleSecond(), 1, sharedRaw(), 1), 1);
        BigInteger total = BigInteger.valueOf(2);

        KernelComposition bounded = KernelComposition.composeSharedBoundedForTest(left, right, sharedRaw(), total, budget(),
                null);
        assertEquals(KernelComposition.Status.EXACT, bounded.status, bounded.reason);
        assertEquals(ZERO, bounded.gap);
        assertEquals(bounded.lowerBound, bounded.upperBound);
        assertEquals(ONE, bounded.leftShare);
        assertEquals(ONE, bounded.rightShare);
        assertEquals(total, bounded.initialStock.get(canon(sharedRaw())));
        assertNotNull(bounded.witness, String.valueOf(bounded.witnessFailure));

        KernelComposition exact = KernelComposition.composeSharedForTest(left, right, sharedRaw(), total, budget(), null);
        assertEquals(exact.objectives, bounded.objectives);
        assertEquals(exact.deficits, bounded.deficits);
        assertEquals(exact.leftShare, bounded.leftShare);
    }

    @Test
    public void usageDerivedSplitFindsTheOnlyFeasibleAllocation() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = sharedIndex(env);
        // 左核目标 7、B 库存充足：最优只要 4 个共享原料；右核只需 1 个。总量 5 只有 4/1 唯一分配。
        CycleKernel left = kernel(index, rootFirst(), stock(rootFirst(), 1, cycleFirst(), 4, sharedRaw(), 2), 7);
        CycleKernel right = kernel(index, rootSecond(), stock(rootSecond(), 1, cycleSecond(), 1, sharedRaw(), 3), 1);
        assertEquals(CycleKernel.Status.READY, left.status, left.reason);
        assertEquals(CycleKernel.Status.READY, right.status, right.reason);
        BigInteger total = BigInteger.valueOf(5);

        CycleKernel leftFull = left.withInitialStock(stock(rootFirst(), 1, cycleFirst(), 4, sharedRaw(), 5));
        KernelValue leftFullValue = leftFull.evaluate(budget(), null);
        assertEquals(KernelValue.Status.EXACT_LOCAL, leftFullValue.status, leftFullValue.reason);
        assertEquals(BigInteger.valueOf(4), leftFullValue.stockUse(sharedRaw()), "满库存下实际取用 4 个共享原料");
        assertEquals(ONE, leftFullValue.finalStock.get(canon(sharedRaw())), "终态只剩 1：与 stockUse 不同源");

        KernelComposition bounded = KernelComposition.composeSharedBoundedForTest(left, right, sharedRaw(), total, budget(),
                null);
        assertEquals(KernelComposition.Status.EXACT, bounded.status, bounded.reason);
        assertEquals(BigInteger.valueOf(4), bounded.leftShare, "只有 stockUse 推出的 4/1 分配可行");
        assertEquals(ONE, bounded.rightShare);
        assertEquals(ZERO, bounded.gap);
        assertEquals(ZERO, bounded.objectives.get(0));
    }

    @Test
    public void largeStockDoesNotEnumerateEverything() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = sharedIndex(env);
        BigInteger total = BigInteger.TEN.pow(9);
        CycleKernel left = kernel(index, rootFirst(), stock(rootFirst(), 1, cycleFirst(), 1), 1);
        CycleKernel right = kernel(index, rootSecond(),
                stock(rootSecond(), 1, cycleSecond(), 1, sharedRaw(), total.longValue()), 1);
        ImProfile.Solve profile = new ImProfile.Solve();
        KernelComposition bounded = KernelComposition.composeSharedBoundedForTest(left, right, sharedRaw(), total, budget(),
                profile);
        assertEquals(KernelComposition.Status.EXACT, bounded.status, bounded.reason);
        assertEquals(ZERO, bounded.gap);
        assertEquals(total, bounded.leftShare.add(bounded.rightShare));
        assertEquals(total, bounded.initialStock.get(canon(sharedRaw())));
        assertTrue(profile.phases.size() <= 120, "候选分配数量必须与库存总量无关，实际阶段数="
                + profile.phases.size());
    }

    @Test
    public void boundedRejectsInvalidShapes() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = sharedIndex(env);
        CycleKernel left = kernel(index, rootFirst(), stock(rootFirst(), 1, cycleFirst(), 1), 1);
        CycleKernel right = kernel(index, rootSecond(), stock(rootSecond(), 1, cycleSecond(), 1, sharedRaw(), 1), 1);

        KernelComposition zero = KernelComposition.composeSharedBoundedForTest(left, right, sharedRaw(), ZERO, budget(),
                null);
        assertEquals(KernelComposition.Status.REJECTED, zero.status);
        assertTrue(zero.reason.contains("正整数"), zero.reason);
        assertNull(zero.gap);

        KernelComposition missingKey = KernelComposition.composeSharedBoundedForTest(left, right, unrelatedKey(), ONE,
                budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, missingKey.status);
        assertTrue(missingKey.reason.contains("资源域内"), missingKey.reason);

        KernelComposition mismatch = KernelComposition.composeSharedBoundedForTest(left, right, sharedRaw(),
                BigInteger.valueOf(5), budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, mismatch.status);
        assertTrue(mismatch.reason.contains("之和"), mismatch.reason);

        CycleKernel both = kernel(index, rootFirst(),
                stock(rootFirst(), 1, cycleFirst(), 1, sharedRaw(), 1), 1);
        KernelComposition sharedActivity = KernelComposition.composeSharedBoundedForTest(both, both, sharedRaw(),
                BigInteger.valueOf(2), budget(), null);
        assertEquals(KernelComposition.Status.REJECTED, sharedActivity.status);
        assertTrue(sharedActivity.reason.contains("交集"), sharedActivity.reason);

        SearchBudget starved = new SearchBudget(0, 0, 1, System.nanoTime() + 60000000000L);
        KernelComposition unclosed = KernelComposition.composeSharedBoundedForTest(left, right, sharedRaw(), ONE, starved,
                null);
        assertEquals(KernelComposition.Status.REJECTED, unclosed.status);
        assertTrue(unclosed.reason.contains("未闭合"), unclosed.reason);
        assertNull(unclosed.lowerBound);
        assertNull(unclosed.upperBound);
        assertNull(unclosed.gap);
    }
}

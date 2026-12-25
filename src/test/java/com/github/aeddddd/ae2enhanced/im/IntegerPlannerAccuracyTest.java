package com.github.aeddddd.ae2enhanced.im;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob;
import com.github.aeddddd.ae2enhanced.specialcrafting.ResolvedPlan;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialCraftingPortImpl;
import com.github.aeddddd.ae2enhanced.test.support.ExecutionHarness;
import com.github.aeddddd.ae2enhanced.test.support.PlanView;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.github.aeddddd.ae2enhanced.test.support.SimulationEnv.block;
import static com.github.aeddddd.ae2enhanced.test.support.SimulationEnv.mult;
import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;
import static java.math.BigInteger.valueOf;
import static org.junit.jupiter.api.Assertions.*;

/** 整单路线选择、共享库存与缺料成本的独立小图对照。 */
public class IntegerPlannerAccuracyTest {
    private final SimulationEnv env = new SimulationEnv();
    private final IAEItemStack a = block(Blocks.STONE);
    private final IAEItemStack b = block(Blocks.DIRT);
    private final IAEItemStack x = block(Blocks.SAND);
    private final IAEItemStack t = block(Blocks.GLASS);

    private static SearchBudget budget() {
        return new SearchBudget(20000, 100000, 1000000, Long.MAX_VALUE);
    }

    private static String describe(IntegerPlan plan) {
        return plan.status + " approximate=" + plan.approximate + " missing=" + plan.missing
                + " used=" + plan.simulatedExtractions + " witness=" + (plan.witness != null)
                + " U=" + plan.upperBound + " reason=" + plan.reason;
    }

    private ImCraftingJob order(int quantity) {
        ImCraftingJob job = (ImCraftingJob) env.runIm(mult(t, quantity));
        assertNotNull(job.integerPlanForTest(), job.unresolvedReasonForTest());
        return job;
    }

    private void assertDeliverable(int quantity) {
        ImCraftingJob job = order(quantity);
        IntegerPlan plan = job.integerPlanForTest();
        assertTrue(plan.materializable(), describe(plan));
        assertFalse(job.isSimulation(), describe(plan));
        assertTrue(new SpecialCraftingPortImpl().validateSubmission(job));
        assertTrue(plan.witness.finalStock.getOrDefault(t, ZERO).compareTo(valueOf(quantity)) >= 0);
    }

    private IntegerSolver.Result solveJoint(NetworkPatternIndex index, Map<IAEItemStack, BigInteger> stock, int q)
            throws InterruptedException {
        IntegerModel joint = IntegerModelBuilder.build(index, Arrays.asList(a, b, x, t), stock,
                Collections.singletonMap(t, valueOf(q)));
        return IntegerSolver.solveProduction(joint, Collections.singletonList(joint.keys.indexOf(t)), budget());
    }

    @Test
    public void splitStartupPaysForBothConsumersBeforeTheReturn() throws Exception {
        IAEItemStack s = block(Blocks.GRAVEL);
        for (boolean reverse : new boolean[]{false, true}) {
            SimulationEnv net = new SimulationEnv();
            ICraftingPatternDetails starter = new ProcessingPatternBuilder(a).addPreciseInput(1, s).build();
            ICraftingPatternDetails first = new ProcessingPatternBuilder(b).addPreciseInput(1, a).build();
            ICraftingPatternDetails second = new ProcessingPatternBuilder(x).addPreciseInput(1, a).build();
            ICraftingPatternDetails finish = new ProcessingPatternBuilder(t, mult(a, 2))
                    .addPreciseInput(1, b).addPreciseInput(1, x).build();
            List<ICraftingPatternDetails> patterns = Arrays.asList(starter, first, second, finish);
            if (reverse) Collections.reverse(patterns);
            patterns.forEach(net::addPattern);
            NetworkPatternIndex index = NetworkPatternIndex.of(net.craftingGrid());
            Map<IAEItemStack, BigInteger> stock = new HashMap<>();
            stock.put(s, ONE);
            assertFalse(IntegerCraftingPlanner.solve(index, t, ONE, stock, budget()).materializable());
            stock.put(s, valueOf(2));
            for (int have = 0; have <= 2; have++) {
                stock.put(a, valueOf(have));
                IntegerPlan plan = IntegerCraftingPlanner.solve(index, t, ONE, stock, budget());
                assertTrue(plan.materializable(), describe(plan));
                assertEquals(valueOf(2 - have), plan.initialExtractions.getOrDefault(s, ZERO));
                assertEquals(valueOf(2), plan.witness.finalStock.get(a));
                assertEquals(ONE, plan.witness.finalStock.get(t));
            }
        }
    }

    @Test
    public void singleCarrierCanCompleteLargeOrdersWithoutExpandingEveryRound() {
        env.addStoredItem(a);
        ICraftingPatternDetails fill = env.addPattern(new ProcessingPatternBuilder(b).addPreciseInput(1, a).build());
        ICraftingPatternDetails use = env.addPattern(new ProcessingPatternBuilder(t, a).addPreciseInput(1, b).build());
        for (int n : new int[]{50000, 50001, 100000, 1000000}) {
            ImCraftingJob job = order(n);
            IntegerPlan plan = job.integerPlanForTest();
            assertTrue(plan.materializable(), describe(plan));
            assertTrue(new SpecialCraftingPortImpl().validateSubmission(job));
            assertEquals(Collections.singletonMap(a, ONE), plan.initialExtractions);
            assertEquals(ONE, plan.witness.finalStock.get(a));
            assertEquals(valueOf(n), plan.witness.finalStock.get(t));
            assertTrue(plan.witness.steps.size() < 100);
            ScheduleWitness.Step loop = plan.witness.steps.get(plan.witness.steps.size() - 2);
            assertEquals(2, loop.roundSize);
            assertEquals(valueOf(n), loop.repetitions.add(valueOf((plan.witness.steps.size() - 2) / 2)));
            List<ResolvedPlan.ScheduleStep> schedule = job.resolvedPlan().schedule();
            assertEquals(plan.witness.steps.size(), schedule.size());
            // 独立按段展开。任一步顺序颠倒或把循环当成两个大批次都会拿不到唯一载体。
            int delivered = 0;
            boolean empty = true;
            for (int i = 0; i < plan.witness.steps.size();) {
                ScheduleWitness.Step head = plan.witness.steps.get(i);
                assertEquals(head.roundSize, schedule.get(i).roundSize);
                assertEquals(head.repetitions, schedule.get(i).repetitions.toBigInteger());
                int rounds = head.repetitions.intValueExact();
                for (int k = 0; k < head.roundSize; k++) {
                    assertEquals(plan.witness.steps.get(i + k).count, schedule.get(i + k).count().toBigInteger());
                }
                for (int j = 0; j < rounds; j++) {
                    for (int k = 0; k < head.roundSize; k++) {
                        ScheduleWitness.Step step = plan.witness.steps.get(i + k);
                        assertSame(empty ? fill : use, step.execution.pattern);
                        assertEquals(ONE, step.count);
                        empty = !empty;
                        if (empty) delivered++;
                    }
                }
                i += head.roundSize;
            }
            assertTrue(empty);
            assertEquals(n, delivered);
            if (n == 50001) {
                ExecutionHarness.Result result = ExecutionHarness.execute(PlanView.of(job), Collections.singletonMap(a, 1L),
                        new ExecutionHarness.Options(true, true, 1, 2 * n + 1), Arrays.asList(use, fill));
                assertTrue(result.completed);
                assertEquals(n, result.delivered);
                assertEquals(1L, result.network.get(a).longValue());
            }
        }
    }

    @Test
    public void repeatedRoundPreservesUnequalCountsAndOrder() {
        env.addStoredItem(mult(a, 6));
        ICraftingPatternDetails fill = env.addPattern(new ProcessingPatternBuilder(mult(b, 3)).addPreciseInput(3, a).build());
        ICraftingPatternDetails use = env.addPattern(new ProcessingPatternBuilder(t, mult(a, 2)).addPreciseInput(2, b).build());
        ImCraftingJob job = order(150003);
        assertTrue(job.integerPlanForTest().materializable(), describe(job.integerPlanForTest()));
        List<ResolvedPlan.ScheduleStep> schedule = job.resolvedPlan().schedule();
        int empty = 6, full = 0, delivered = 0;
        boolean compressed = false;
        for (int i = 0; i < schedule.size();) {
            ResolvedPlan.ScheduleStep head = schedule.get(i);
            int rounds = head.repetitions.toBigInteger().intValueExact();
            if (rounds > 1) {
                assertEquals(2, head.roundSize);
                assertEquals(valueOf(2), head.count().toBigInteger());
                assertEquals(valueOf(3), schedule.get(i + 1).count().toBigInteger());
                compressed = true;
            }
            for (int r = 0; r < rounds; r++) {
                for (int j = 0; j < head.roundSize; j++) {
                    ResolvedPlan.ScheduleStep step = schedule.get(i + j);
                    int count = step.count().toBigInteger().intValueExact();
                    ICraftingPatternDetails pattern = job.integerPlanForTest().witness.steps.get(i + j).execution.pattern;
                    if (pattern == fill) {
                        empty -= 3 * count;
                        full += 3 * count;
                    } else {
                        assertSame(use, pattern);
                        full -= 2 * count;
                        empty += 2 * count;
                        delivered += count;
                    }
                    assertTrue(empty >= 0 && full >= 0);
                }
            }
            i += head.roundSize;
        }
        assertTrue(compressed);
        assertEquals(150003, delivered);
        assertEquals(6, empty);
        assertEquals(0, full);
    }

    @Test
    public void initialGrowthSeedSurvivesStockOnlyAndLargeDownstreamOrders() {
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(mult(a, 3)).addPreciseInput(2, a).build());
        env.addStoredItem(mult(a, 2));
        for (int n : new int[]{1, 2, 11}) {
            ImCraftingJob job = order(n);
            IntegerPlan plan = job.integerPlanForTest();
            assertTrue(plan.materializable(), describe(plan));
            assertEquals(valueOf(2), plan.witness.finalStock.get(a));
            assertEquals(valueOf(n), plan.witness.finalStock.get(t));
            ExecutionHarness.Result result = ExecutionHarness.execute(PlanView.of(job), Collections.singletonMap(a, 2L),
                    ExecutionHarness.Options.gameDefaults(), Arrays.asList(plan.executions.get(0).pattern, plan.executions.get(1).pattern));
            assertTrue(result.completed);
            assertEquals(n, result.delivered);
            assertEquals(2L, result.network.get(a).longValue());
        }
    }

    @Test
    public void lossyConversionCannotTurnExistingIntermediateStockIntoAGrowthSeed() throws Exception {
        // A→B、3B→2A。借库存的两个 B 虽可暂时多出一个 A，但每次互转都在净消耗。
        env.addPattern(new ProcessingPatternBuilder(b).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(mult(a, 2)).addPreciseInput(3, b).build());
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, a).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        stock.put(a, ONE);
        stock.put(b, valueOf(2));
        assertTrue(GrowthSeeds.reserves(index, index.requestClosure(t, budget()), stock, budget()).isEmpty());
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, t, ONE, stock, budget());
        assertTrue(plan.materializable(), describe(plan));
        assertEquals(Collections.singletonMap(a, ONE), plan.initialExtractions);
    }

    @Test
    public void neutralSplitAndRejoinDoesNotReserveOrEnumerateTheWholeInventory() throws Exception {
        // A→B+C, B+C→A 的总件数不同，但不可能增殖。大库存不得触发误保种或搜索失败。
        env.addPattern(new ProcessingPatternBuilder(b, x).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(1, b).addPreciseInput(1, x).build());
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, a).build());
        IntegerPlan plan = IntegerCraftingPlanner.solve(NetworkPatternIndex.of(env.craftingGrid()), t,
                valueOf(40000), Collections.singletonMap(a, valueOf(40000)), budget());
        assertTrue(plan.materializable(), describe(plan));
        assertEquals(ZERO, plan.witness.finalStock.get(a));
        assertEquals(1, plan.executions.size());
    }

    @Test
    public void largeCoupledInventoryOnlyReservesActualGrowthWithoutSolvingADenseRelaxation() throws Exception {
        // 共享 A 的大量等量互转，另有 A→B→2A 与 X+燃料→2X。燃料可由 X 制作，和 X 同分量。
        IAEItemStack fuel = block(Blocks.GRAVEL);
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, a).addPreciseInput(1, x).build());
        env.addPattern(new ProcessingPatternBuilder(b).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(mult(a, 2)).addPreciseInput(1, b).build());
        env.addPattern(new ProcessingPatternBuilder(mult(x, 2)).addPreciseInput(1, x).addPreciseInput(1, fuel).build());
        env.addPattern(new ProcessingPatternBuilder(fuel).addPreciseInput(2, x).build());
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        stock.put(a, ONE);
        stock.put(x, ONE);
        for (int i = 0; i < 256; i++) {
            ItemStack stack = new ItemStack(Blocks.COBBLESTONE);
            NBTTagCompound tag = new NBTTagCompound();
            tag.setInteger("ring", i);
            stack.setTagCompound(tag);
            IAEItemStack container = AEItemStack.fromItemStack(stack);
            env.addPattern(new ProcessingPatternBuilder(mult(container, 9)).addPreciseInput(1, a).build());
            env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(9, container).build());
            stock.put(container, valueOf(100000));
        }
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        SearchBudget limited = new SearchBudget(0, 0, 1, Long.MAX_VALUE);
        Map<IAEItemStack, BigInteger> reserves = GrowthSeeds.reserves(index, index.requestClosure(t, limited), stock, limited);
        assertEquals(2, reserves.size());
        assertEquals(ONE, reserves.get(a));
        assertEquals(ONE, reserves.get(x));
        assertEquals(0, limited.pivots());
    }

    @Test
    public void splitGrowthNeedsEnoughOriginalMaterialForBothBranches() throws Exception {
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(x).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(b).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(mult(a, 3)).addPreciseInput(1, x).addPreciseInput(1, b).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        IntegerCraftingPlanner.Closure closure = index.requestClosure(t, budget());
        assertTrue(GrowthSeeds.reserves(index, closure, Collections.singletonMap(a, ONE), budget()).isEmpty());
        Map<IAEItemStack, BigInteger> stock = Collections.singletonMap(a, valueOf(2));
        assertEquals(stock, GrowthSeeds.reserves(index, closure, stock, budget()));
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, t, ONE, stock, budget());
        assertTrue(plan.materializable(), describe(plan));
        assertEquals(valueOf(2), plan.witness.finalStock.get(a));
    }

    @Test
    public void sameClosureRechecksNewStockQuantitiesAndEmitterChanges() throws Exception {
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(mult(a, 3)).addPreciseInput(2, a).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        IntegerCraftingPlanner.Closure closure = index.requestClosure(t, budget());
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        stock.put(x, ONE);
        assertTrue(GrowthSeeds.reserves(index, closure, stock, budget()).isEmpty());
        stock.put(a, valueOf(2));
        assertEquals(valueOf(2), GrowthSeeds.reserves(index, closure, stock, budget()).get(a));
        stock.put(a, ONE);
        assertTrue(GrowthSeeds.reserves(index, closure, stock, budget()).isEmpty());
        stock.put(a, valueOf(3));
        assertEquals(valueOf(2), GrowthSeeds.reserves(index, closure, stock, budget()).get(a));
        env.addEmitable(a);
        assertTrue(GrowthSeeds.reserves(index, closure, stock, budget()).isEmpty());
    }

    @Test
    public void alternativeWithHigherGrossDrawCannotRaiseAnExistingStarter() throws Exception {
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(b, a).addPreciseInput(2, a).build());
        env.addPattern(new ProcessingPatternBuilder(b).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(mult(a, 2)).addPreciseInput(1, b).addPreciseInput(1, x).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> stock = Collections.singletonMap(a, valueOf(2));
        assertEquals(Collections.singletonMap(a, ONE), GrowthSeeds.reserves(index, index.requestClosure(t, budget()), stock, budget()));
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, t, ONE, stock, budget());
        assertTrue(plan.materializable(), describe(plan));
        assertEquals(1, plan.executions.size());
        assertEquals(ONE, plan.witness.finalStock.get(a));
    }

    @Test
    public void alternateIntermediatesDoNotRequireTwoBatchesOfTheSameStarter() throws Exception {
        IAEItemStack fuel = block(Blocks.GRAVEL);
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(b).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(mult(a, 2)).addPreciseInput(1, b).addPreciseInput(1, fuel).build());
        env.addPattern(new ProcessingPatternBuilder(x).addPreciseInput(2, a).build());
        env.addPattern(new ProcessingPatternBuilder(mult(a, 3)).addPreciseInput(1, x).addPreciseInput(1, fuel).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> stock = Collections.singletonMap(a, valueOf(2));
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, t, ONE, stock, budget());
        assertTrue(plan.materializable(), describe(plan));
        assertEquals(ONE, plan.witness.finalStock.get(a));
        assertEquals(1, plan.executions.size());
        assertEquals(Collections.singletonMap(a, ONE), GrowthSeeds.reserves(index, index.requestClosure(t, budget()), stock, budget()));
    }

    @Test
    public void abundantEmptyBucketsCanStartTheRoundWithoutReservingScarceFilledBuckets() throws Exception {
        // 真实快照有两段显式空桶返还。3A→3B，4B→4X+4A，X→A+T。
        env.addPattern(new ProcessingPatternBuilder(mult(b, 3)).addPreciseInput(3, a).build());
        env.addPattern(new ProcessingPatternBuilder(mult(x, 4), mult(a, 4)).addPreciseInput(4, b).build());
        env.addPattern(new ProcessingPatternBuilder(t, a).addPreciseInput(1, x).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        stock.put(a, valueOf(1000000));
        stock.put(b, valueOf(5));
        stock.put(x, valueOf(343));
        Map<IAEItemStack, BigInteger> seed = GrowthSeeds.reserves(index, index.requestClosure(t, budget()), stock, budget());
        assertEquals(Collections.singletonMap(a, valueOf(6)), seed);
        // 中性空桶往返会联产物料；下游只消耗该物料，另一条亏损路线将它们连入大分量。
        // 一只空桶只能维持普通周转，不能代替需要六只空桶的增殖启动量。
        IAEItemStack filled = block(Blocks.GRAVEL);
        IAEItemStack extra = block(Blocks.COBBLESTONE);
        IAEItemStack processed = block(Blocks.OBSIDIAN);
        env.addPattern(new ProcessingPatternBuilder(filled).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(extra, a).addPreciseInput(1, filled).build());
        env.addPattern(new ProcessingPatternBuilder(processed).addPreciseInput(2, extra).build());
        env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(2, processed).addPreciseInput(10, b).build());
        index = NetworkPatternIndex.of(env.craftingGrid());
        assertEquals(seed, GrowthSeeds.reserves(index, index.requestClosure(t, budget()), stock, budget()));
    }

    @Test
    public void bothIndependentStartersSurviveAFilteredOrderAndCancellation() throws Exception {
        IAEItemStack other = block(Blocks.GRAVEL);
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, a).addPreciseInput(1, x).build());
        env.addPattern(new ProcessingPatternBuilder(b).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(mult(a, 2)).addPreciseInput(1, b).build());
        env.addPattern(new ProcessingPatternBuilder(other).addPreciseInput(1, x).build());
        env.addPattern(new ProcessingPatternBuilder(mult(x, 2)).addPreciseInput(1, other).build());
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        stock.put(a, ONE);
        stock.put(x, ONE);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        stock.keySet().retainAll(index.requestKeys(t, budget()));
        assertEquals(2, stock.size());
        IntegerCraftingPlanner.Closure closure = index.requestClosure(t, budget());
        assertEquals(stock, GrowthSeeds.reserves(index, closure, stock, budget()));
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> GrowthSeeds.reserves(index, closure, stock, budget()));
        } finally {
            Thread.interrupted();
        }
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, t, ONE, stock, budget());
        assertTrue(plan.materializable(), describe(plan));
        assertEquals(ONE, plan.witness.finalStock.get(a));
        assertEquals(ONE, plan.witness.finalStock.get(x));
        assertEquals(ONE, plan.witness.finalStock.get(t));
    }

    @Test
    public void coProductCanReturnThroughAnotherBalancedCombinationRegardlessOfPriority() throws Exception {
        // B→A+X, X→2A+B 先合并只剩 +3A。2A+X→B 可以把 A 送回原回路。
        // 从 1B 出发按前两步、第一步、第三步执行，最后有 2A+1B。
        for (int priority : new int[]{-10, 10}) {
            SimulationEnv net = new SimulationEnv();
            net.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, b).build());
            net.addPattern(new ProcessingPatternBuilder(b).withPriority(priority)
                    .addPreciseInput(2, a).addPreciseInput(1, x).build());
            net.addPattern(new ProcessingPatternBuilder(x, a).addPreciseInput(1, b).build());
            net.addPattern(new ProcessingPatternBuilder(mult(a, 2), b).addPreciseInput(1, x).build());
            NetworkPatternIndex index = NetworkPatternIndex.of(net.craftingGrid());
            Map<IAEItemStack, BigInteger> stock = Collections.singletonMap(b, ONE);
            assertEquals(stock, GrowthSeeds.reserves(index, index.requestClosure(t, budget()), stock, budget()),
                    "priority=" + priority);
        }
    }

    @Test
    public void largeFirstBatchDoesNotSpendOneSearchStatePerItem() throws Exception {
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(b).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(mult(a, 100001)).addPreciseInput(100000, b).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        IntegerCraftingPlanner.Closure closure = index.requestClosure(t, budget());
        assertTrue(GrowthSeeds.reserves(index, closure, Collections.singletonMap(a, valueOf(99999)), budget()).isEmpty());
        assertEquals(Collections.singletonMap(a, valueOf(100000)), GrowthSeeds.reserves(index, closure,
                Collections.singletonMap(a, valueOf(100001)), budget()));
    }

    @Test
    public void jointSeedDeliveryAllowsMissingFuelAndNeverBorrowsTheSelfOutput() throws Exception {
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(mult(a, 2)).addPreciseInput(1, a).addPreciseInput(1, b).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> required = new HashMap<>();
        required.put(t, ONE);
        required.put(a, ONE);
        IntegerModel model = IntegerModelBuilder.build(index, Arrays.asList(a, b, t),
                Collections.singletonMap(a, ONE), required);
        int goal = model.keys.indexOf(t), seed = model.keys.indexOf(a), fuel = model.keys.indexOf(b);
        assertFalse(model.seedActivations.isEmpty());
        IntegerSolver.Result result = IntegerSolver.solveProduction(model, Collections.singletonList(goal),
                Arrays.asList(goal, seed), budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertEquals(ONE, result.deficits[fuel]);
        assertEquals(ZERO, result.deficits[seed]);
        assertEquals(ZERO, result.deficits[goal]);
        assertEquals(ONE, result.vector[model.sourceCol()[seed]]);
        assertArrayEquals(new BigInteger[]{ONE, ONE}, result.executions);
    }

    @Test
    public void missingFuelMustNotConsumeTheLastExistingSeed() {
        env.addStoredItem(a);
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(mult(a, 2)).addPreciseInput(1, a).addPreciseInput(1, b).build());
        ImCraftingJob job = order(1);
        IntegerPlan shortfall = job.integerPlanForTest();
        assertEquals(Collections.singletonMap(b, ONE), shortfall.missing, describe(shortfall));
        assertTrue(job.isSimulation());
        assertFalse(new SpecialCraftingPortImpl().validateSubmission(job));
        env.addStoredItem(b);
        IntegerPlan supplied = order(1).integerPlanForTest();
        assertTrue(supplied.materializable(), describe(supplied));
        assertEquals(ONE, supplied.witness.finalStock.get(a));
        assertEquals(ONE, supplied.witness.finalStock.get(t));
    }

    @Test
    public void multiStepSeedComesOnlyFromInitialStock() throws Exception {
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(b).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(mult(a, 2)).addPreciseInput(1, b).build());
        env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(1, x).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        for (IAEItemStack initial : Arrays.asList(a, b, x)) {
            IntegerPlan plan = IntegerCraftingPlanner.solve(index, t, ONE, Collections.singletonMap(initial, ONE), budget());
            assertTrue(plan.materializable(), describe(plan));
            assertEquals(initial.equals(x) ? ZERO : ONE, plan.witness.finalStock.get(initial));
            assertEquals(ONE, plan.witness.finalStock.get(t));
            if (initial.equals(x)) assertEquals(2, plan.executions.size());
        }
    }

    @Test
    public void sharedRawMustRemainAvailableForFinalAssembly() {
        env.addStoredItem(a);
        env.addStoredItem(b);
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, a).addPreciseInput(1, x).build());
        env.addPattern(new ProcessingPatternBuilder(x).addPreciseInput(1, b).build());
        assertDeliverable(1);
        // 新增 A -> X 并不妨碍原先的 B -> X, A + X -> T。
        env.addPattern(new ProcessingPatternBuilder(x).withPriority(10).addPreciseInput(1, a).build());
        assertDeliverable(1);
    }

    @Test
    public void unrelatedConsumerCannotInvalidateAWorkingRoute() {
        env.addStoredItem(b);
        env.addPattern(new ProcessingPatternBuilder(t).withPriority(10).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, b).build());
        assertDeliverable(1);
        env.addPattern(new ProcessingPatternBuilder(x).addPreciseInput(1, a).build());
        assertDeliverable(1);
    }

    @Test
    public void optimalMustCountUpstreamCallsBeforePriority() {
        env.addStoredItem(a);
        env.addStoredItem(b);
        env.addPattern(new ProcessingPatternBuilder(x).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(t).withPriority(10).addPreciseInput(1, x).build());
        ICraftingPatternDetails direct = env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, b).build());
        ImCraftingJob job = order(1);
        IntegerPlan plan = job.integerPlanForTest();
        assertTrue(plan.materializable(), describe(plan));
        assertFalse(job.isSimulation(), describe(plan));
        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, describe(plan));
        assertEquals(1, plan.executions.size());
        assertSame(direct, plan.executions.get(0).pattern);
        assertEquals(ONE, plan.executions.get(0).count);
        assertEquals(Collections.singletonMap(b, ONE), plan.initialExtractions);
    }

    @Test
    public void returnedCatalystCanBeUsedByTheNextPattern() throws Exception {
        ICraftingPatternDetails first = env.addPattern(new ProcessingPatternBuilder(x, a).addPreciseInput(1, a).build());
        ICraftingPatternDetails second = env.addPattern(new ProcessingPatternBuilder(b, a).addPreciseInput(1, a).build());
        ICraftingPatternDetails finish = env.addPattern(new ProcessingPatternBuilder(t)
                .addPreciseInput(1, x).addPreciseInput(1, b).build());
        ImCraftingJob empty = order(1);
        assertTrue(empty.isSimulation(), "无 A 时两个样板都不能启动");
        assertEquals(Collections.singletonMap(a, ONE), empty.integerPlanForTest().missing);
        assertFalse(empty.integerPlanForTest().materializable());
        env.addStoredItem(a);
        ImCraftingJob job = order(1);
        IntegerPlan plan = job.integerPlanForTest();
        Map<IAEItemStack, BigInteger> stock = Collections.singletonMap(a, ONE);
        IntegerSolver.Result joint = solveJoint(NetworkPatternIndex.of(env.craftingGrid()), stock, 1);
        assertNotNull(plan.witness, describe(plan));
        assertEquals(stock, plan.initialExtractions);
        assertEquals(stock, plan.witness.initialStock);
        assertEquals(ONE, plan.witness.finalStock.get(a));
        assertEquals(ONE, plan.witness.finalStock.get(t));
        assertEquals(IntegerSolver.Status.OPTIMAL, joint.status, joint.reason);
        assertAll(() -> assertEquals(ZERO, joint.objectives.get(0), "联合模型缺料成本"),
                () -> assertTrue(plan.missing.isEmpty(), describe(plan)),
                () -> assertFalse(job.isSimulation(), describe(plan)));
        assertTrue(new SpecialCraftingPortImpl().validateSubmission(job));
        PlanView view = PlanView.of(job);
        for (List<ICraftingPatternDetails> order : ExecutionHarness.pushOrders(Arrays.asList(first, second, finish))) {
            ExecutionHarness.Result result = ExecutionHarness.execute(view, Collections.singletonMap(a, 1L),
                    ExecutionHarness.Options.gameDefaults(), order);
            assertTrue(result.completed);
            assertEquals(1L, result.delivered);
            assertEquals(1L, result.network.get(a).longValue());
        }
    }

    @Test
    public void returnedCatalystRequiresTheLargestSingleBatch() {
        env.addPattern(new ProcessingPatternBuilder(x, mult(a, 2)).addPreciseInput(2, a).build());
        env.addPattern(new ProcessingPatternBuilder(b, mult(a, 3)).addPreciseInput(3, a).build());
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, x).addPreciseInput(1, b).build());
        env.addStoredItem(mult(a, 2));
        IntegerPlan shortfall = order(4).integerPlanForTest();
        assertEquals(Collections.singletonMap(a, ONE), shortfall.missing, describe(shortfall));
        assertFalse(shortfall.materializable());
        env.addStoredItem(a);
        IntegerPlan supplied = order(4).integerPlanForTest();
        assertTrue(supplied.materializable(), describe(supplied));
        assertEquals(Collections.singletonMap(a, valueOf(3)), supplied.initialExtractions);
        assertEquals(valueOf(3), supplied.witness.finalStock.get(a));
        assertEquals(valueOf(4), supplied.witness.finalStock.get(t));
    }

    @Test
    public void catalystPeakAndGrowthSeedAgreeAcrossCandidatePaths() throws Exception {
        env.addPattern(new ProcessingPatternBuilder(x, mult(a, 2)).addPreciseInput(2, a).build());
        env.addPattern(new ProcessingPatternBuilder(b, a).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(mult(a, 3)).addPreciseInput(2, a).build());
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, x).addPreciseInput(1, b)
                .addPreciseInput(3, a).build());
        IntegerModel model = IntegerModelBuilder.build(NetworkPatternIndex.of(env.craftingGrid()),
                Arrays.asList(a, b, x, t), Collections.singletonMap(a, valueOf(2)), Collections.singletonMap(t, ONE));
        BigInteger[] counts = { ONE, ONE, ONE, ONE };
        BigInteger[] expected = model.complete(counts);
        assertEquals(ZERO, model.shortageCost(expected));
        TornDagEvaluator.Result fixed = TornDagEvaluator.evaluate(model, new boolean[] { true, true, true, true },
                counts, budget());
        assertTrue(fixed.accepted(), fixed.reason.name());
        assertArrayEquals(expected, fixed.vector);
        for (int i = 0; i < counts.length; i++) {
            if (model.variables.get(i).pattern.getPrimaryOutput().equals(x)) counts[i] = ZERO;
        }
        BigInteger[] initial = model.complete(counts);
        assertTrue(model.shortageCost(initial).signum() > 0);
        BigInteger[] repaired = IntegerCandidateRepair.improve(model, initial, model.cost(), new BigInteger[0][],
                new BigInteger[0], IntegerSolver.rootBoundsForTest(model, model.columns.size()), budget());
        assertArrayEquals(expected, repaired);
    }

    @Test
    public void unstartableCycleWithAStockedAlternative() {
        env.addStoredItem(mult(b, 3));
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, b).build());
        assertDeliverable(3);
        env.addPattern(new ProcessingPatternBuilder(mult(t, 4)).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(1, t).build());
        assertDeliverable(3);
    }

    @Test
    public void aSingleStarterCanUnlockTheCycleButCannotBeInvented() throws Exception {
        ICraftingPatternDetails starter = env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, b).build());
        env.addPattern(new ProcessingPatternBuilder(mult(t, 4)).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(1, t).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        IntegerPlan stalled = IntegerCraftingPlanner.solveUnits(index, t, valueOf(3), Collections.emptyMap(), budget());
        assertEquals(IntegerPlan.Status.UNRESOLVED, stalled.status, describe(stalled));
        assertTrue(stalled.reason.contains("缺少可启动调度"), stalled.reason);
        assertTrue(stalled.missing.isEmpty());
        ImCraftingJob preview = order(3);
        IntegerPlan empty = preview.integerPlanForTest();
        assertEquals(IntegerPlan.Status.INFEASIBLE, empty.status, describe(empty));
        assertEquals(Collections.singletonMap(b, ONE), empty.missing);
        assertEquals(SupplyGraph.Proof.NO_START, empty.exclusion);
        assertTrue(empty.approximate);
        assertTrue(empty.partialWitness.steps.isEmpty());
        assertTrue(empty.initialExtractions.isEmpty());
        assertTrue(empty.simulatedExtractions.isEmpty());
        assertEquals(empty.missing, empty.replenishedWitness.initialStock);
        assertTrue(empty.replenishedWitness.finalStock.get(t).compareTo(valueOf(3)) >= 0);
        assertNull(empty.witness);
        assertTrue(preview.resolvedPlan().schedule().isEmpty());
        assertTrue(preview.isSimulation());
        assertFalse(new SpecialCraftingPortImpl().validateSubmission(preview));
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, t, valueOf(3), Collections.singletonMap(b, ONE), budget());
        assertTrue(plan.materializable(), describe(plan));
        assertEquals(IntegerPlan.Status.FEASIBLE, plan.status);
        assertSame(starter, plan.witness.steps.get(0).execution.pattern);
        assertEquals(Collections.singletonMap(b, ONE), plan.initialExtractions);
        assertEquals(valueOf(4), plan.witness.finalStock.get(t));
        // 在最后一次换路完成前用尽预算，仍须给出原执行集合的阻塞诊断。
        int limit = plan.nodes - 1;
        IntegerPlan limited = IntegerCraftingPlanner.solve(index, t, valueOf(3), Collections.singletonMap(b, ONE),
                new SearchBudget(limit, 100000, 1000000, Long.MAX_VALUE));
        assertTrue(limited.nodes > limit, "应实际触发 enterNode 的超限分支");
        assertEquals(IntegerPlan.Status.UNRESOLVED, limited.status, describe(limited));
        assertTrue(limited.reason.contains("缺少可启动调度"), limited.reason);
        assertFalse(limited.executions.isEmpty());
        assertNull(limited.witness);
        assertFalse(limited.materializable());
        assertTrue(limited.missing.isEmpty());
    }

    @Test
    public void borrowingTheRootOnlyPaysForStartupAndNeverCountsTowardsHugeDelivery() throws Exception {
        env.addPattern(new ProcessingPatternBuilder(mult(t, 5)).addPreciseInput(2, t).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        BigInteger requested = ONE.shiftLeft(79);
        IntegerPlan empty = IntegerCraftingPlanner.solve(index, t, requested, Collections.emptyMap(), budget());
        assertEquals(Collections.singletonMap(t, valueOf(2)), empty.missing);
        assertFalse(empty.materializable());
        assertNull(empty.witness);
        assertEquals(SupplyGraph.Proof.NO_START, empty.exclusion);
        assertTrue(empty.replenishedWitness.finalStock.get(t).subtract(valueOf(2)).compareTo(requested) >= 0);
        IntegerPlan filled = IntegerCraftingPlanner.solve(index, t, requested, empty.missing, budget());
        assertTrue(filled.materializable(), describe(filled));
        assertEquals(empty.missing, filled.initialExtractions);
        assertTrue(filled.witness.finalStock.get(t).subtract(valueOf(2)).compareTo(requested) >= 0);
    }

    @Test
    public void jointShortageMustStillExpandProducibleInputs() {
        env.addPattern(new ProcessingPatternBuilder(x).addPreciseInput(5, a).build());
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, x).build());
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(3, b).build());
        // 缺一个 X 看起来只花 2，但 X 必须生产。5A 和 3B 的成本分别是 5 和 6。
        IntegerPlan plan = order(1).integerPlanForTest();
        assertEquals(IntegerPlan.Status.INFEASIBLE, plan.status, describe(plan));
        assertFalse(plan.approximate);
        assertEquals(Collections.singletonMap(a, valueOf(5)), plan.missing, describe(plan));
        assertEquals(2, plan.executions.size());
    }

    @Test
    public void startupMayNeedMoreThanOneUpstreamRecipe() throws Exception {
        env.addPattern(new ProcessingPatternBuilder(x).addPreciseInput(1, b).build());
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, x).build());
        env.addPattern(new ProcessingPatternBuilder(mult(t, 4)).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(1, t).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, t, valueOf(3), Collections.singletonMap(b, ONE), budget());
        assertTrue(plan.materializable(), describe(plan));
        assertEquals(Collections.singletonMap(b, ONE), plan.initialExtractions);
        assertEquals(valueOf(4), plan.witness.finalStock.get(t));
    }

    @Test
    public void unprovedCrossUnitChoiceRetainsOnlyTheFeasibleClaim() throws Exception {
        env.addPattern(new ProcessingPatternBuilder(x).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(t).withPriority(10).addPreciseInput(1, x).build());
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, b).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> stock = Collections.singletonMap(a, ONE);
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, t, ONE, stock,
                new SearchBudget(0, 100000, 1000000, Long.MAX_VALUE));
        assertEquals(IntegerPlan.Status.FEASIBLE, plan.status, describe(plan));
        assertTrue(plan.materializable());
        assertTrue(plan.approximate);
        assertEquals(ZERO, plan.upperBound);
        assertEquals(stock, plan.initialExtractions);
    }

    @Test
    public void rootWeightsRespectDeadlineAndCancellation() {
        ICraftingPatternDetails pattern = env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, a).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        SearchBudget expired = new SearchBudget(1, 1, 1, System.nanoTime() - 1L);
        assertThrows(SearchBudget.BudgetException.class, () -> IntegerModelBuilder.shortageWeights(index,
                Collections.singleton(pattern), Collections.singleton(t), expired));
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> IntegerModelBuilder.shortageWeights(index,
                    Collections.singleton(pattern), Collections.singleton(t), budget()));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void approximateBoundIncludesRawShortage() throws Exception {
        // A 被两个单元共用。A 与 X 距 T 均为一层，权重均为 1。
        checkApproximateBound(a, ONE);
    }

    @Test
    public void approximateBoundUsesDepthFromTheRoot() throws Exception {
        // A 只在 T 所在单元消费。B 距 T 两层，使 A 的整单权重从 1 变成 2。
        checkApproximateBound(b, valueOf(2));
    }

    private void checkApproximateBound(IAEItemStack raw, BigInteger expectedCost) throws Exception {
        env.addStoredItem(raw);
        env.addPattern(new ProcessingPatternBuilder(t).addPreciseInput(1, a).addPreciseInput(1, x).build());
        for (int cost = 1; cost <= 4; cost++) {
            env.addPattern(new ProcessingPatternBuilder(x).withPriority(10 - cost).addPreciseInput(cost, raw).build());
        }
        env.addPattern(new ProcessingPatternBuilder(mult(x, 2))
                .addPreciseInput(1, x).addPreciseInput(5, raw).build());
        IntegerPlan plan = order(1).integerPlanForTest();
        assertEquals(IntegerPlan.Status.INFEASIBLE, plan.status, describe(plan));
        assertFalse(plan.materializable());
        assertEquals(Collections.singletonMap(a, ONE), plan.missing, describe(plan));
        assertTrue(plan.approximate, describe(plan));
        assertTrue(plan.partialStepsForTest() > 0);
        assertNull(plan.verifyPartialWitnessForTest(NetworkPatternIndex.of(env.craftingGrid()),
                Collections.singletonMap(raw, ONE)));
        assertEquals(expectedCost, plan.upperBound, describe(plan));
    }

    @Test
    public void sharedRawGridAgainstExhaustiveMixes() throws Exception {
        int total = 0, feasible = 0;
        for (int priority : new int[] { 10, -10 }) {
            SimulationEnv network = new SimulationEnv();
            ICraftingPatternDetails ax = network.addPattern(new ProcessingPatternBuilder(x)
                    .withPriority(priority).addPreciseInput(1, a).build());
            ICraftingPatternDetails bx = network.addPattern(new ProcessingPatternBuilder(x).addPreciseInput(1, b).build());
            ICraftingPatternDetails finish = network.addPattern(new ProcessingPatternBuilder(t)
                    .addPreciseInput(1, a).addPreciseInput(1, x).build());
            NetworkPatternIndex index = NetworkPatternIndex.of(network.craftingGrid());
            for (int q = 1; q <= 3; q++) {
                for (int na = 0; na <= 2 * q; na++) {
                    for (int nb = 0; nb <= q; nb++) {
                        total++;
                        BigInteger minCost = minimumShortage(q, na, nb);
                        boolean possible = minCost.signum() == 0;
                        String input = "priority=" + priority + " q=" + q + " A=" + na + " B=" + nb;
                        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
                        if (na > 0) stock.put(a, valueOf(na));
                        if (nb > 0) stock.put(b, valueOf(nb));
                        IntegerSolver.Result result = solveJoint(index, stock, q);
                        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, input + " " + result.reason);
                        assertEquals(minCost, result.objectives.get(0), input);
                        IntegerPlan plan = IntegerCraftingPlanner.solve(index, t, valueOf(q), new HashMap<>(stock), budget());
                        assertFalse(plan.approximate, input + " " + describe(plan));
                        assertEquals(possible, plan.materializable(), input);
                        if (possible) {
                            feasible++;
                            assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, input);
                            replay(plan, stock, ax, bx, finish, input);
                        } else {
                            assertEquals(IntegerPlan.Status.INFEASIBLE, plan.status, input);
                            BigInteger cost = plan.missing.getOrDefault(a, ZERO).add(plan.missing.getOrDefault(x, ZERO))
                                    .multiply(valueOf(2)).add(plan.missing.getOrDefault(b, ZERO));
                            assertEquals(ZERO, plan.rootDeficit, input);
                            assertFalse(plan.missing.containsKey(x), input);
                            assertEquals(minCost, cost, input);
                        }
                    }
                }
            }
        }
        assertEquals(98, total);
        assertEquals(38, feasible);
    }

    // T 消耗 A 和 X，二者深度 1 权重 2。B 深度 2 权重 1。多做 X 没有收益。
    private static BigInteger minimumShortage(int q, int na, int nb) {
        int best = Integer.MAX_VALUE;
        for (int fromA = 0; fromA <= q; fromA++) {
            for (int fromB = 0; fromB <= q - fromA; fromB++) {
                int missingA = Math.max(0, q + fromA - na);
                int missingB = Math.max(0, fromB - nb);
                int missingX = q - fromA - fromB;
                best = Math.min(best, 2 * (missingA + missingX) + missingB);
            }
        }
        return valueOf(best);
    }

    // 按三张原始样板逐批扣减，独立于调度器的库存算法。
    private void replay(IntegerPlan plan, Map<IAEItemStack, BigInteger> stock, ICraftingPatternDetails ax,
            ICraftingPatternDetails bx, ICraftingPatternDetails finish, String input) {
        BigInteger leftA = stock.getOrDefault(a, ZERO), leftB = stock.getOrDefault(b, ZERO);
        assertEquals(stock, plan.witness.initialStock, input);
        BigInteger madeX = ZERO, madeT = ZERO;
        for (ScheduleWitness.Step step : plan.witness.steps) {
            BigInteger n = step.count;
            assertTrue(n.signum() > 0, input);
            if (step.execution.pattern == ax) {
                leftA = leftA.subtract(n);
                madeX = madeX.add(n);
            } else if (step.execution.pattern == bx) {
                leftB = leftB.subtract(n);
                madeX = madeX.add(n);
            } else {
                assertSame(finish, step.execution.pattern, input);
                leftA = leftA.subtract(n);
                madeX = madeX.subtract(n);
                madeT = madeT.add(n);
            }
            assertTrue(leftA.signum() >= 0 && leftB.signum() >= 0 && madeX.signum() >= 0, input);
        }
        assertTrue(madeT.compareTo(plan.target) >= 0, input);
        assertEquals(madeT, plan.witness.finalStock.get(t), input);
        assertEquals(stock.getOrDefault(a, ZERO).subtract(leftA), plan.initialExtractions.getOrDefault(a, ZERO), input);
        assertEquals(stock.getOrDefault(b, ZERO).subtract(leftB), plan.initialExtractions.getOrDefault(b, ZERO), input);
    }
}

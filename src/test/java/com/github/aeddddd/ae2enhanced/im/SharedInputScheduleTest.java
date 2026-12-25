package com.github.aeddddd.ae2enhanced.im;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialCraftingPortImpl;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.ReusePatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import net.minecraft.init.Blocks;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.github.aeddddd.ae2enhanced.test.support.SimulationEnv.block;
import static com.github.aeddddd.ae2enhanced.test.support.SimulationEnv.mult;
import static java.math.BigInteger.ONE;
import static org.junit.jupiter.api.Assertions.*;

public class SharedInputScheduleTest {
    private final SimulationEnv env = new SimulationEnv();
    private final IAEItemStack a = block(Blocks.STONE);
    private final IAEItemStack b = block(Blocks.DIRT);
    private final IAEItemStack c = block(Blocks.SAND);
    private final IAEItemStack t = block(Blocks.GLASS);

    private static SearchBudget budget() {
        return new SearchBudget(20000, 100000, 1000000, Long.MAX_VALUE);
    }

    private IntegerPlan.Execution once(ICraftingPatternDetails pattern) {
        return new IntegerPlan.Execution(env.addPattern(pattern), Collections.emptyMap(), ONE);
    }

    @Test
    public void sameCountsDeliverRegardlessOfPriorityOrRecordOrder() throws Exception {
        for (int priority : new int[] { 0, 10, -10 }) {
            SimulationEnv network = new SimulationEnv();
            network.addStoredItem(a);
            ICraftingPatternDetails borrow = network.addPattern(new ProcessingPatternBuilder(b, a)
                    .withPriority(priority).addPreciseInput(1, a).build());
            ICraftingPatternDetails spend = network.addPattern(new ProcessingPatternBuilder(c, b)
                    .addPreciseInput(1, a).build());
            ICraftingPatternDetails finish = network.addPattern(new ProcessingPatternBuilder(t)
                    .addPreciseInput(2, b).addPreciseInput(1, c).build());
            assertFalse(network.runNative(t).isSimulation());
            ImCraftingJob job = (ImCraftingJob) network.runIm(t);
            IntegerPlan plan = job.integerPlanForTest();
            assertTrue(plan.materializable(), plan.reason);
            assertTrue(new SpecialCraftingPortImpl().validateSubmission(job));
            assertEquals(Collections.singletonMap(a, ONE), plan.initialExtractions);
            assertEquals(ONE, plan.witness.finalStock.get(t));
            List<IntegerPlan.Execution> reversed = Arrays.asList(plan.executions.get(2), plan.executions.get(1),
                    plan.executions.get(0));
            IntegerScheduler.Result replay = IntegerScheduler.schedule(NetworkPatternIndex.of(network.craftingGrid()),
                    reversed, Collections.singletonMap(a, ONE), t, ONE, budget());
            assertNotNull(replay.witness, replay.failure);
            assertEquals(plan.witness.finalStock, replay.witness.finalStock);
            List<ICraftingPatternDetails> expected = Arrays.asList(borrow, spend, finish);
            assertEquals(expected.size(), plan.witness.steps.size());
            for (int i = 0; i < expected.size(); i++) {
                assertSame(expected.get(i), plan.witness.steps.get(i).execution.pattern);
                assertEquals(ONE, plan.witness.steps.get(i).count);
            }
        }
    }

    @Test
    public void fourteenInputsWithSharedStartupAndTwelveStoredIngredients() {
        IAEItemStack[] keys = { b, c, block(Blocks.GRAVEL), block(Blocks.BRICK_BLOCK), block(Blocks.IRON_BLOCK),
                block(Blocks.GOLD_BLOCK), block(Blocks.COAL_BLOCK), block(Blocks.DIAMOND_BLOCK), block(Blocks.LAPIS_BLOCK),
                block(Blocks.COBBLESTONE), block(Blocks.OBSIDIAN), block(Blocks.LOG), block(Blocks.PLANKS), block(Blocks.ICE) };
        int[] counts = { 8, 4, 18, 36, 24, 20, 20, 16, 16, 16, 12, 8, 8, 4 };
        ProcessingPatternBuilder root = new ProcessingPatternBuilder(t);
        for (int i = 0; i < keys.length; i++) {
            root.addPreciseInput(counts[i], keys[i]);
            if (i >= 2) env.addStoredItem(mult(keys[i], counts[i]));
        }
        env.addPattern(root.build());
        env.addStoredItem(a);
        env.addPattern(new ProcessingPatternBuilder(mult(b, 4), a).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(mult(c, 4), mult(b, 4)).addPreciseInput(1, a).build());
        ImCraftingJob job = (ImCraftingJob) env.runIm(t);
        assertFalse(job.isSimulation(), job.unresolvedReasonForTest());
        assertTrue(new SpecialCraftingPortImpl().validateSubmission(job));
        assertEquals(13, job.integerPlanForTest().initialExtractions.size());
        assertEquals(ONE, job.integerPlanForTest().witness.finalStock.get(t));
    }

    @Test
    public void unboundedReusableCatalystIsBorrowedBeforeItIsSpent() throws Exception {
        BigInteger quantity = ONE.shiftLeft(80);
        ICraftingPatternDetails tool = env.addPattern(new ReusePatternBuilder(b).addPreciseInput(1, a).reused(a).build());
        IntegerPlan.Execution borrow = new IntegerPlan.Execution(tool, Collections.emptyMap(), quantity);
        IntegerPlan.Execution spend = once(new ProcessingPatternBuilder(c).addPreciseInput(1, a).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> stock = Collections.singletonMap(a, ONE);
        IntegerScheduler.Result result = IntegerScheduler.schedulePartial(index, Arrays.asList(borrow, spend),
                stock, b, quantity, budget());
        assertNotNull(result.witness, result.failure);
        assertEquals(stock, result.used);
        assertEquals(quantity, result.witness.finalStock.get(b));
        assertEquals(ONE, result.witness.finalStock.get(c));
        assertNull(result.partial);
    }

    @Test
    public void finalNodeCannotDiscardValidPrefixWhenRootDeliveryFails() throws Exception {
        IntegerPlan.Execution borrow = once(new ProcessingPatternBuilder(b, a).addPreciseInput(1, a).build());
        IntegerPlan.Execution spend = once(new ProcessingPatternBuilder(c).addPreciseInput(1, a).build());
        List<IntegerPlan.Execution> jobs = Arrays.asList(borrow, spend);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> stock = Collections.singletonMap(a, ONE);
        for (int nodes : new int[] { 2, 3 }) {
            IntegerScheduler.Result result = IntegerScheduler.schedulePartial(index, jobs, stock, c,
                    BigInteger.valueOf(2), new SearchBudget(nodes, 1, 1, Long.MAX_VALUE));
            assertNull(result.witness);
            assertNotNull(result.partial);
            assertEquals(stock, result.partial.used);
            assertSame(spend, result.partial.steps.get(0).execution);
            assertNull(IntegerScheduler.verifyPartial(index, jobs, stock,
                    Collections.singletonMap(c, BigInteger.valueOf(2)), result.partial));
        }
    }

    @Test
    public void splitsCompetingBatchesAndReplaysBothTargets() throws Exception {
        IAEItemStack extra = block(Blocks.GRAVEL);
        BigInteger two = BigInteger.valueOf(2);
        ICraftingPatternDetails first = env.addPattern(new ProcessingPatternBuilder(b).addPreciseInput(1, a).build());
        ICraftingPatternDetails second = env.addPattern(new ProcessingPatternBuilder(c).addPreciseInput(1, a).build());
        ICraftingPatternDetails back = env.addPattern(new ProcessingPatternBuilder(t, mult(a, 2))
                .addPreciseInput(1, b).addPreciseInput(1, c).build());
        IntegerPlan.Execution drain = once(new ProcessingPatternBuilder(extra).addPreciseInput(2, a).build());
        List<IntegerPlan.Execution> jobs = Arrays.asList(new IntegerPlan.Execution(first, Collections.emptyMap(), two),
                new IntegerPlan.Execution(second, Collections.emptyMap(), two),
                new IntegerPlan.Execution(back, Collections.emptyMap(), two), drain);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> stock = Collections.singletonMap(a, two);
        Map<IAEItemStack, BigInteger> targets = new LinkedHashMap<>();
        targets.put(t, two);
        targets.put(extra, ONE);
        IntegerScheduler.Result result = IntegerScheduler.schedule(index, jobs, stock, targets, budget());
        assertNotNull(result.witness, result.failure);
        assertEquals(7, result.witness.steps.size());
        assertSame(drain, result.witness.steps.get(6).execution);
        for (ScheduleWitness.Step step : result.witness.steps) assertEquals(ONE, step.count);
        assertEquals(two, result.witness.finalStock.get(t));
        assertEquals(ONE, result.witness.finalStock.get(extra));
        assertEquals(stock, result.used);
        targets.put(extra, two);
        assertNull(IntegerScheduler.schedule(index, jobs, stock, targets, budget()).witness);
    }

    @Test
    public void turnoverRequiresBothGrossInputsAndChecksEveryTargetAcrossHugeRounds() throws Exception {
        IAEItemStack extra = block(Blocks.GRAVEL);
        BigInteger rounds = ONE.shiftLeft(75);
        ICraftingPatternDetails fill = env.addPattern(new ProcessingPatternBuilder(b).addPreciseInput(1, a).build());
        ICraftingPatternDetails drain = env.addPattern(new ProcessingPatternBuilder(c).addPreciseInput(1, a).build());
        ICraftingPatternDetails recycle = env.addPattern(new ProcessingPatternBuilder(t, mult(a, 2))
                .addPreciseInput(1, b).addPreciseInput(1, c).build());
        IntegerPlan.Execution spend = once(new ProcessingPatternBuilder(extra).addPreciseInput(2, a).build());
        List<IntegerPlan.Execution> jobs = Arrays.asList(new IntegerPlan.Execution(fill, Collections.emptyMap(), rounds),
                new IntegerPlan.Execution(drain, Collections.emptyMap(), rounds),
                new IntegerPlan.Execution(recycle, Collections.emptyMap(), rounds), spend);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> stock = Collections.singletonMap(a, BigInteger.valueOf(2));
        Map<IAEItemStack, BigInteger> targets = new LinkedHashMap<>();
        targets.put(t, rounds);
        targets.put(extra, ONE);
        IntegerScheduler.Result result = IntegerScheduler.schedule(index, jobs, stock, targets, budget());
        assertNotNull(result.witness, result.failure);
        assertEquals(stock, result.used);
        assertEquals(4, result.witness.steps.size());
        assertEquals(3, result.witness.steps.get(0).roundSize);
        assertEquals(rounds, result.witness.steps.get(0).repetitions);
        assertSame(spend, result.witness.steps.get(3).execution);
        assertEquals(rounds, result.witness.finalStock.get(t));
        assertEquals(ONE, result.witness.finalStock.get(extra));
        assertNull(IntegerScheduler.turns(index, jobs, Collections.singletonMap(a, ONE), t, rounds, budget()));
        assertNull(IntegerScheduler.turns(index, jobs, stock, t, rounds.add(ONE), budget()));
    }

    @Test
    public void repeatedGroupsDrawFromNetworkBeforeUsingThePreviousRoundsReturns() throws Exception {
        BigInteger rounds = BigInteger.valueOf(4);
        ICraftingPatternDetails fill = env.addPattern(new ProcessingPatternBuilder(b).addPreciseInput(1, a).build());
        ICraftingPatternDetails recycle = env.addPattern(new ProcessingPatternBuilder(t, a, mult(c, 2))
                .addPreciseInput(1, b).addPreciseInput(1, c).build());
        List<IntegerPlan.Execution> jobs = Arrays.asList(new IntegerPlan.Execution(fill, Collections.emptyMap(), rounds),
                new IntegerPlan.Execution(recycle, Collections.emptyMap(), rounds));
        Map<IAEItemStack, BigInteger> stock = new LinkedHashMap<>();
        stock.put(c, BigInteger.TEN);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        assertNull(IntegerScheduler.turns(index, jobs, stock, t, rounds, budget()));
        for (IAEItemStack starter : Arrays.asList(a, b)) {
            stock.put(starter, ONE);
            IntegerScheduler.Result result = IntegerScheduler.turns(index, jobs, stock, t, rounds, budget());
            assertNotNull(result);
            assertSame(starter == a ? fill : recycle, result.witness.steps.get(0).execution.pattern);
            assertEquals(rounds, result.witness.steps.get(0).repetitions);
            assertEquals(ONE, result.used.get(starter));
            assertEquals(rounds, result.used.get(c));
            assertEquals(BigInteger.TEN.add(rounds), result.witness.finalStock.get(c));
            stock.remove(starter);
        }
    }

    @Test
    public void backtracksPastTwoConsumersToRecoverIndirectSeed() throws Exception {
        // 三个消费者都能启动，只有中间的样板能解锁返还。正向、反向扫描都会先取走 A。
        IAEItemStack extra = block(Blocks.GRAVEL);
        IntegerPlan.Execution left = once(new ProcessingPatternBuilder(b).addPreciseInput(1, a).build());
        IntegerPlan.Execution start = once(new ProcessingPatternBuilder(c).addPreciseInput(1, a).build());
        IntegerPlan.Execution right = once(new ProcessingPatternBuilder(extra).addPreciseInput(1, a).build());
        IntegerPlan.Execution refill = once(new ProcessingPatternBuilder(mult(a, 2)).addPreciseInput(1, c).build());
        IntegerPlan.Execution end = once(new ProcessingPatternBuilder(t).addPreciseInput(1, b).addPreciseInput(1, extra).build());
        List<IntegerPlan.Execution> order = Arrays.asList(left, start, right, refill, end);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> stock = Collections.singletonMap(a, ONE);
        for (int i = 0; i < 2; i++) {
            IntegerScheduler.Result result = IntegerScheduler.schedule(index, order, stock, t, ONE, budget());
            assertNotNull(result.witness, result.failure);
            assertSame(start, result.witness.steps.get(0).execution);
            assertSame(refill, result.witness.steps.get(1).execution);
            assertEquals(ONE, result.witness.finalStock.get(t));
            assertEquals(stock, result.used);
            assertEquals(5, result.witness.steps.size());
        }
        for (int nodes : new int[] { 0, 2 }) {
            SearchBudget limited = new SearchBudget(nodes, 1, 1, Long.MAX_VALUE);
            IntegerScheduler.Result result = IntegerScheduler.schedulePartial(index, order, stock, t, ONE, limited);
            assertNull(result.witness);
            assertEquals(nodes, limited.nodes());
            assertTrue(result.used.isEmpty());
            assertEquals(stock, result.partial.used);
            assertSame(right, result.partial.steps.get(0).execution);
            assertNull(IntegerScheduler.verifyPartial(index, order, stock, Collections.singletonMap(t, ONE), result.partial));
        }
    }
}

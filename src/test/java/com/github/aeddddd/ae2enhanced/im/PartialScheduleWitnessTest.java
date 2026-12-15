package com.github.aeddddd.ae2enhanced.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.im.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.im.RecipeMathematics;
import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/** 部分调度见证：真实前缀、剩余归属、目标缺料、前缀用量与重放一致性。 */
public class PartialScheduleWitnessTest {
    private static final BigInteger ZERO = BigInteger.ZERO;
    private static final BigInteger ONE = BigInteger.ONE;

    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static SearchBudget budget() {
        return new SearchBudget(200000, 2000000, 50000000, System.nanoTime() + 60000000000L);
    }

    private static IAEItemStack block(int row) {
        Block[] available = { Blocks.STONE, Blocks.DIRT, Blocks.COBBLESTONE, Blocks.GRAVEL, Blocks.SAND, Blocks.GLASS };
        return SimulationEnv.block(available[row]);
    }

    private static IAEItemStack canon(int row) {
        return RecursiveCraftingHelper.canon(block(row));
    }

    private static NetworkPatternIndex index(SimulationEnv env, ICraftingPatternDetails... patterns) {
        for (ICraftingPatternDetails pattern : patterns) {
            env.addPattern(pattern);
        }
        return NetworkPatternIndex.of(env.craftingGrid());
    }

    private static IntegerPlan.Execution execution(ICraftingPatternDetails pattern, long count) {
        return new IntegerPlan.Execution(pattern, Collections.emptyMap(), BigInteger.valueOf(count));
    }

    private static Map<IAEItemStack, BigInteger> amounts(Object... pairs) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            IAEItemStack key = RecursiveCraftingHelper.canon((IAEItemStack) pairs[index]);
            BigInteger amount = BigInteger.valueOf(((Number) pairs[index + 1]).longValue());
            if (amount.signum() > 0) {
                result.put(key, amount);
            }
        }
        return result;
    }

    private static ICraftingPatternDetails production(int outputRow, int inputRow) {
        return new ProcessingPatternBuilder(block(outputRow)).addPreciseInput(1, block(inputRow)).build();
    }

    private static BigInteger remainingOf(IntegerScheduler.Partial partial, ICraftingPatternDetails pattern) {
        for (IntegerPlan.Execution execution : partial.remaining) {
            if (execution.pattern == pattern) {
                return execution.count;
            }
        }
        return ZERO;
    }

    @Test
    public void keepsReplayablePrefixWhenFinalStepCannotDeliverTarget() throws Exception {
        IAEItemStack first = canon(0);
        IAEItemStack finalItem = canon(1);
        IAEItemStack raw = canon(2);
        SimulationEnv env = new SimulationEnv();
        ICraftingPatternDetails stepA = production(0, 2);
        ICraftingPatternDetails stepB = production(1, 0);
        NetworkPatternIndex index = index(env, stepA, stepB);
        List<IntegerPlan.Execution> executions = new ArrayList<>();
        executions.add(execution(stepA, 2));
        executions.add(execution(stepB, 2));
        Map<IAEItemStack, BigInteger> stock = amounts(raw, 1);
        Map<IAEItemStack, BigInteger> targets = amounts(finalItem, 2);

        IntegerScheduler.Result result = IntegerScheduler.schedulePartial(index, executions, stock, targets, budget());
        assertNull(result.witness);
        assertNotNull(result.partial);
        IntegerScheduler.Partial partial = result.partial;
        assertEquals(2, partial.steps.size(), "应该保留两步真实前缀");
        assertEquals(BigInteger.valueOf(1), partial.used.get(raw), "前缀只从库存取出 1 个原料");
        assertEquals(ONE, partial.finalStock.get(finalItem), "前缀已产出 1 个目标");
        assertEquals(ZERO, partial.finalStock.get(raw));
        assertEquals(ONE, remainingOf(partial, stepA));
        assertEquals(ONE, remainingOf(partial, stepB));
        assertEquals(ONE, partial.missing.get(finalItem), "目标精确缺料 1");
        assertTrue(partial.failure.contains("调度"), partial.failure);
        assertNull(IntegerScheduler.verifyPartial(index, executions, stock, targets, partial));

        // 完整 schedule 结果不变：失败时没有 witness，也没有部分见证。
        IntegerScheduler.Result full = IntegerScheduler.schedule(index, executions, stock, targets, budget());
        assertNull(full.witness);
        assertNull(full.partial);
    }

    @Test
    public void keepsEmptyPrefixWhenNothingCanStart() throws Exception {
        IAEItemStack first = canon(0);
        IAEItemStack finalItem = canon(1);
        IAEItemStack raw = canon(2);
        SimulationEnv env = new SimulationEnv();
        ICraftingPatternDetails stepA = production(0, 2);
        ICraftingPatternDetails stepB = production(1, 0);
        NetworkPatternIndex index = index(env, stepA, stepB);

        List<IntegerPlan.Execution> executions = Collections.singletonList(execution(stepA, 1));
        Map<IAEItemStack, BigInteger> targets = amounts(finalItem, 1);
        Map<IAEItemStack, BigInteger> emptyStock = Collections.emptyMap();
        IntegerScheduler.Result result = IntegerScheduler.schedulePartial(index, executions, emptyStock, targets,
                budget());
        assertNotNull(result.partial);
        assertTrue(result.partial.steps.isEmpty(), "无进展不得伪造步骤");
        assertEquals(ONE, remainingOf(result.partial, stepA), "剩余应保留完整原执行");
        assertTrue(result.partial.used.isEmpty());
        assertEquals(ONE, result.partial.missing.get(finalItem));
        assertNull(IntegerScheduler.verifyPartial(index, executions, emptyStock, targets, result.partial));

        // 空执行列表同样只能得到空前缀 + 完整目标缺料。
        IntegerScheduler.Result none = IntegerScheduler.schedulePartial(index, Collections.emptyList(), emptyStock,
                targets, budget());
        assertNotNull(none.partial);
        assertTrue(none.partial.steps.isEmpty());
        assertTrue(none.partial.remaining.isEmpty());
        assertEquals(ONE, none.partial.missing.get(finalItem));
        assertNull(IntegerScheduler.verifyPartial(index, Collections.emptyList(), emptyStock, targets, none.partial));
    }

    @Test
    public void replaysMultiRoundFeedbackCoProductAndSeedLikePrefixes() throws Exception {
        // 多轮 A↔B 反馈：每步只搬 1 个，最终 B 义务仍缺 4。
        IAEItemStack a = canon(0);
        IAEItemStack b = canon(1);
        SimulationEnv feedbackEnv = new SimulationEnv();
        ICraftingPatternDetails toB = production(1, 0);
        ICraftingPatternDetails toA = production(0, 1);
        NetworkPatternIndex feedbackIndex = index(feedbackEnv, toB, toA);
        List<IntegerPlan.Execution> feedbackExecutions = new ArrayList<>();
        feedbackExecutions.add(execution(toB, 4));
        feedbackExecutions.add(execution(toA, 4));
        Map<IAEItemStack, BigInteger> feedbackStock = amounts(a, 1);
        Map<IAEItemStack, BigInteger> feedbackTargets = amounts(b, 4);
        IntegerScheduler.Result feedback = IntegerScheduler.schedulePartial(feedbackIndex, feedbackExecutions,
                feedbackStock, feedbackTargets, budget());
        assertNotNull(feedback.partial);
        assertEquals(8, feedback.partial.steps.size(), "四轮往返共 8 步真实前缀");
        assertTrue(feedback.partial.remaining.isEmpty());
        assertEquals(BigInteger.valueOf(4), feedback.partial.missing.get(b));
        assertEquals(ONE, feedback.partial.used.get(a));
        assertNull(IntegerScheduler.verifyPartial(feedbackIndex, feedbackExecutions, feedbackStock, feedbackTargets,
                feedback.partial));

        // 共产：一次合成同时产出两个键，前缀按既有 apply 口径记账。
        IAEItemStack co = canon(3);
        IAEItemStack raw = canon(4);
        SimulationEnv coEnv = new SimulationEnv();
        ICraftingPatternDetails coPattern = new ProcessingPatternBuilder(block(0), block(3)).addPreciseInput(1, block(4)).build();
        NetworkPatternIndex coIndex = index(coEnv, coPattern);
        List<IntegerPlan.Execution> coExecutions = Collections.singletonList(execution(coPattern, 3));
        Map<IAEItemStack, BigInteger> coStock = amounts(raw, 2);
        Map<IAEItemStack, BigInteger> coTargets = amounts(co, 3);
        IntegerScheduler.Result coResult = IntegerScheduler.schedulePartial(coIndex, coExecutions, coStock, coTargets,
                budget());
        assertNotNull(coResult.partial);
        assertEquals(1, coResult.partial.steps.size());
        assertEquals(ONE, remainingOf(coResult.partial, coPattern));
        assertEquals(BigInteger.valueOf(2), coResult.partial.used.get(raw));
        assertEquals(ONE, coResult.partial.missing.get(co));
        assertEquals(BigInteger.valueOf(2), coResult.partial.finalStock.get(a));
        assertNull(IntegerScheduler.verifyPartial(coIndex, coExecutions, coStock, coTargets, coResult.partial));

        // 类种子自增：2A←A 由既有 apply 的净变化口径记账，一次前缀即可重放。
        SimulationEnv seedEnv = new SimulationEnv();
        ICraftingPatternDetails seedPattern = new ProcessingPatternBuilder(SimulationEnv.mult(block(0), 2))
                .addPreciseInput(1, block(0)).build();
        NetworkPatternIndex seedIndex = index(seedEnv, seedPattern);
        List<IntegerPlan.Execution> seedExecutions = Collections.singletonList(execution(seedPattern, 2));
        Map<IAEItemStack, BigInteger> seedStock = amounts(a, 1);
        Map<IAEItemStack, BigInteger> seedTargets = amounts(a, 100);
        IntegerScheduler.Result seedResult = IntegerScheduler.schedulePartial(seedIndex, seedExecutions, seedStock,
                seedTargets, budget());
        assertNotNull(seedResult.partial);
        assertEquals(1, seedResult.partial.steps.size());
        assertEquals(BigInteger.valueOf(97), seedResult.partial.missing.get(a));
        assertEquals(ONE, seedResult.partial.used.get(a));
        assertNull(IntegerScheduler.verifyPartial(seedIndex, seedExecutions, seedStock, seedTargets,
                seedResult.partial));
    }

    @Test
    public void fullScheduleStaysCompleteAndPartialIsNull() throws Exception {
        IAEItemStack output = canon(0);
        IAEItemStack raw = canon(1);
        SimulationEnv env = new SimulationEnv();
        ICraftingPatternDetails pattern = production(0, 1);
        NetworkPatternIndex index = index(env, pattern);
        List<IntegerPlan.Execution> executions = Collections.singletonList(execution(pattern, 2));
        Map<IAEItemStack, BigInteger> stock = amounts(raw, 2);
        Map<IAEItemStack, BigInteger> targets = amounts(output, 2);

        IntegerScheduler.Result full = IntegerScheduler.schedule(index, executions, stock, targets, budget());
        assertNotNull(full.witness);
        assertNull(full.partial);
        assertEquals(1, full.witness.steps.size());
        assertEquals(BigInteger.valueOf(2), full.witness.steps.get(0).count);

        IntegerScheduler.Result partialCapable = IntegerScheduler.schedulePartial(index, executions, stock, targets,
                budget());
        assertNotNull(partialCapable.witness);
        assertNull(partialCapable.partial);
        assertEquals(full.witness.steps.size(), partialCapable.witness.steps.size());
        assertEquals(full.used, partialCapable.used);
        assertEquals(full.emissions, partialCapable.emissions);
    }

    @Test
    public void partialSelectionIsDeterministicAcrossRepeatedCalls() throws Exception {
        IAEItemStack a = canon(0);
        IAEItemStack b = canon(1);
        IAEItemStack raw = canon(2);
        SimulationEnv env = new SimulationEnv();
        ICraftingPatternDetails stepA = production(0, 2);
        ICraftingPatternDetails stepB = production(1, 0);
        NetworkPatternIndex index = index(env, stepA, stepB);
        List<IntegerPlan.Execution> executions = new ArrayList<>();
        executions.add(execution(stepA, 2));
        executions.add(execution(stepB, 2));
        Map<IAEItemStack, BigInteger> stock = amounts(raw, 1);
        Map<IAEItemStack, BigInteger> targets = amounts(b, 2);

        IntegerScheduler.Partial first = IntegerScheduler.schedulePartial(index, executions, stock, targets, budget())
                .partial;
        IntegerScheduler.Partial second = IntegerScheduler.schedulePartial(index, executions, stock, targets,
                budget()).partial;
        assertNotNull(first);
        assertNotNull(second);
        assertEquals(first.steps.size(), second.steps.size());
        assertEquals(first.used, second.used);
        assertEquals(first.emissions, second.emissions);
        assertEquals(first.finalStock, second.finalStock);
        assertEquals(first.missing, second.missing);
        for (int indexAt = 0; indexAt < first.steps.size(); indexAt++) {
            assertEquals(first.steps.get(indexAt).execution.pattern, second.steps.get(indexAt).execution.pattern);
            assertEquals(first.steps.get(indexAt).count, second.steps.get(indexAt).count);
        }
    }

    @Test
    public void propagatesInterruptionAndBudgetExhaustion() throws Exception {
        IAEItemStack output = canon(0);
        IAEItemStack raw = canon(1);
        SimulationEnv env = new SimulationEnv();
        ICraftingPatternDetails pattern = production(0, 1);
        NetworkPatternIndex index = index(env, pattern);
        List<IntegerPlan.Execution> executions = Collections.singletonList(execution(pattern, 1));
        Map<IAEItemStack, BigInteger> stock = amounts(raw, 1);
        Map<IAEItemStack, BigInteger> targets = amounts(output, 1);

        SearchBudget expired = new SearchBudget(1, 1, 1, System.nanoTime() - 1000L);
        assertThrows(SearchBudget.BudgetException.class,
                () -> IntegerScheduler.schedulePartial(index, executions, stock, targets, expired));

        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class,
                    () -> IntegerScheduler.schedulePartial(index, executions, stock, targets, budget()));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void blockedConsumerWaitsForBothInputsAndRetainsDescendingOrder() throws Exception {
        SimulationEnv env = new SimulationEnv();
        ICraftingPatternDetails first = production(1, 0);
        ICraftingPatternDetails second = production(2, 1);
        ICraftingPatternDetails last = production(3, 2);
        ICraftingPatternDetails consumer = new ProcessingPatternBuilder(block(4))
                .addPreciseInput(1, block(1)).addPreciseInput(1, block(3)).build();
        NetworkPatternIndex index = index(env, first, second, last, consumer);
        List<IntegerPlan.Execution> executions = new ArrayList<>();
        executions.add(execution(first, 2));
        executions.add(execution(second, 1));
        executions.add(execution(last, 1));
        executions.add(execution(consumer, 2));
        Map<IAEItemStack, BigInteger> stock = amounts(block(0), 2);
        Map<IAEItemStack, BigInteger> targets = amounts(block(4), 2);
        IntegerScheduler.Result result = IntegerScheduler.schedulePrefix(index, executions, stock, canon(4),
                BigInteger.valueOf(2), budget());
        assertNull(result.witness);
        assertEquals(4, result.partial.steps.size());
        for (int i = 0; i < 4; i++) assertSame(executions.get(i), result.partial.steps.get(i).execution);
        assertEquals(ONE, remainingOf(result.partial, consumer));
        assertEquals(ONE, result.partial.missing.get(canon(4)));
        assertNull(IntegerScheduler.verifyPartial(index, executions, stock, targets, result.partial));
    }

    @Test
    public void stepBudgetFailureKeepsPrefixAndReplays() throws Exception {
        IAEItemStack a = canon(0);
        IAEItemStack b = canon(1);
        SimulationEnv env = new SimulationEnv();
        ICraftingPatternDetails toB = production(1, 0);
        ICraftingPatternDetails toA = production(0, 1);
        NetworkPatternIndex index = index(env, toB, toA);
        List<IntegerPlan.Execution> executions = new ArrayList<>();
        executions.add(execution(toB, 100000));
        executions.add(execution(toA, 100000));
        Map<IAEItemStack, BigInteger> stock = amounts(a, 1);
        Map<IAEItemStack, BigInteger> targets = amounts(b, 1);

        IntegerScheduler.Result result = IntegerScheduler.schedulePartial(index, executions, stock, targets, budget());
        assertNotNull(result.partial, "步数预算失败必须保留前缀");
        assertEquals(100001, result.partial.steps.size());
        assertTrue(result.partial.failure.contains("步数预算"), result.partial.failure);
        long appliedToB = 0L;
        long appliedToA = 0L;
        for (ScheduleWitness.Step step : result.partial.steps) {
            if (step.execution.pattern == toB) {
                appliedToB += step.count.longValueExact();
            } else if (step.execution.pattern == toA) {
                appliedToA += step.count.longValueExact();
            }
        }
        assertEquals(BigInteger.valueOf(100000L - appliedToB), remainingOf(result.partial, toB));
        assertEquals(BigInteger.valueOf(100000L - appliedToA), remainingOf(result.partial, toA));
        assertEquals(BigInteger.valueOf(99999L),
                remainingOf(result.partial, toB).add(remainingOf(result.partial, toA)));
        assertNull(IntegerScheduler.verifyPartial(index, executions, stock, targets, result.partial));
    }

    @Test
    public void replayDetectsTamperedStateAndMissingPartial() throws Exception {
        IAEItemStack output = canon(0);
        IAEItemStack raw = canon(1);
        SimulationEnv env = new SimulationEnv();
        ICraftingPatternDetails pattern = production(0, 1);
        NetworkPatternIndex index = index(env, pattern);
        List<IntegerPlan.Execution> executions = Collections.singletonList(execution(pattern, 2));
        Map<IAEItemStack, BigInteger> stock = amounts(raw, 1);
        Map<IAEItemStack, BigInteger> targets = amounts(output, 2);
        IntegerScheduler.Partial partial = IntegerScheduler.schedulePartial(index, executions, stock, targets,
                budget()).partial;
        assertNotNull(partial);
        assertNull(IntegerScheduler.verifyPartial(index, executions, stock, targets, partial));
        assertNotNull(IntegerScheduler.verifyPartial(index, executions, amounts(raw, 2), targets, partial),
                "不同的初始库存必须被重放识别");
        assertNotNull(IntegerScheduler.verifyPartial(index, executions, stock, targets, null));
    }

    /** 自增种子 + 独占消费者的共享输入：fair 模式的 reserve 先让种子启动，随后消费者分期取用。 */
    @Test
    public void reserveKeepsSeedForNetProducerWhenGreedyWouldStrand() throws Exception {
        IAEItemStack a = canon(0);
        IAEItemStack t = canon(1);
        SimulationEnv env = new SimulationEnv();
        ICraftingPatternDetails seed = new ProcessingPatternBuilder(SimulationEnv.mult(block(0), 2))
                .addPreciseInput(1, block(0)).build();
        ICraftingPatternDetails consumer = production(1, 0);
        NetworkPatternIndex index = index(env, seed, consumer);
        List<IntegerPlan.Execution> executions = new ArrayList<>();
        executions.add(execution(seed, 1));
        executions.add(execution(consumer, 2));
        Map<IAEItemStack, BigInteger> stock = amounts(a, 1);
        Map<IAEItemStack, BigInteger> targets = amounts(t, 1);

        // 参考实现：贪心 bulk 让高下标消费者先拿走唯一启动种子，生产者永远无法启动；fair 才完整。
        assertFalse(referenceAttempt(index, executions, stock, targets, false).complete,
                "贪心尝试应当搁死种子生产者");
        assertTrue(referenceAttempt(index, executions, stock, targets, true).complete,
                "fair 尝试应当保留启动投入并完整交付");

        IntegerScheduler.Result result = IntegerScheduler.schedulePartial(index, executions, stock, targets,
                budget());
        assertNotNull(result.witness, result.failure);
        assertNull(result.partial);
        assertEquals(3, result.witness.steps.size());
        assertSame(seed, result.witness.steps.get(0).execution.pattern, "第一步必须留给净生产者");
        assertEquals(ONE, result.witness.steps.get(0).count);
        assertSame(consumer, result.witness.steps.get(1).execution.pattern);
        assertEquals(ONE, result.witness.steps.get(1).count);
        assertSame(consumer, result.witness.steps.get(2).execution.pattern);
        assertEquals(ONE, result.witness.steps.get(2).count);
        assertEquals(ONE, result.used.get(a), "只从库存取出唯一一份种子");
        assertEquals(0, result.emissions.size());
        assertEquals(BigInteger.valueOf(2), result.witness.finalStock.get(t));
    }

    /** 多个净生产者共享同一输入键：reserve 必须是全部生产者的份额之和，而不是最后扫到的一份。 */
    @Test
    public void reserveAggregatesEveryNetProducerOfSharedSeed() throws Exception {
        IAEItemStack a = canon(0);
        IAEItemStack t = canon(1);
        SimulationEnv env = new SimulationEnv();
        ICraftingPatternDetails seedFirst = new ProcessingPatternBuilder(SimulationEnv.mult(block(0), 2))
                .addPreciseInput(1, block(0)).build();
        ICraftingPatternDetails seedSecond = new ProcessingPatternBuilder(SimulationEnv.mult(block(0), 2))
                .addPreciseInput(1, block(0)).build();
        ICraftingPatternDetails consumer = production(1, 0);
        NetworkPatternIndex index = index(env, seedFirst, seedSecond, consumer);
        List<IntegerPlan.Execution> executions = new ArrayList<>();
        executions.add(execution(seedFirst, 1));
        executions.add(execution(seedSecond, 1));
        executions.add(execution(consumer, 2));
        // 库存恰好等于两份 reserve：聚合正确时消费者在首轮拿不到任何输入，贪心则会一次取空。
        Map<IAEItemStack, BigInteger> stock = amounts(a, 2);
        Map<IAEItemStack, BigInteger> targets = amounts(t, 2);

        assertFalse(referenceAttempt(index, executions, stock, targets, false).complete,
                "贪心尝试应当一次取空共享输入");

        IntegerScheduler.Result result = IntegerScheduler.schedulePartial(index, executions, stock, targets,
                budget());
        assertNotNull(result.witness, result.failure);
        assertEquals(4, result.witness.steps.size());
        assertSame(seedSecond, result.witness.steps.get(0).execution.pattern, "首轮只能由净生产者推进");
        assertSame(seedFirst, result.witness.steps.get(1).execution.pattern);
        assertSame(consumer, result.witness.steps.get(2).execution.pattern);
        assertSame(consumer, result.witness.steps.get(3).execution.pattern);
        for (ScheduleWitness.Step step : result.witness.steps) {
            assertEquals(ONE, step.count);
        }
        assertEquals(BigInteger.valueOf(2), result.used.get(a));
        assertEquals(BigInteger.valueOf(2), result.witness.finalStock.get(t));
        assertEquals(referenceDigest(index, executions, stock, targets),
                productionDigest(executions, result));
    }

    /**
     * 旧 attempt 的测试内参考实现对拍：共享种子、多生产者、共产/返还、自增反馈等小模型上，
     * 完整/部分见证、步骤、剩余、used/emissions/finalStock、目标缺料与失败原因必须逐项一致。
     */
    @Test
    public void matchesReferenceSchedulerOnSmallModels() throws Exception {
        SimulationEnv env = new SimulationEnv();
        List<ICraftingPatternDetails> catalog = new ArrayList<>();
        for (int out = 0; out < 3; out++) {
            for (int in = 0; in < 3; in++) {
                if (out != in) {
                    catalog.add(production(out, in));
                    catalog.add(new ProcessingPatternBuilder(SimulationEnv.mult(block(out), 2))
                            .addPreciseInput(1, block(in)).build());
                    catalog.add(new ProcessingPatternBuilder(block(out)).addPreciseInput(2, block(in)).build());
                }
                catalog.add(new ProcessingPatternBuilder(SimulationEnv.mult(block(out), 2))
                        .addPreciseInput(1, block(out)).build());
                catalog.add(new ProcessingPatternBuilder(block(out), block((out + 1) % 3))
                        .addPreciseInput(1, block((out + 2) % 3)).build());
            }
        }
        NetworkPatternIndex index = index(env, catalog.toArray(new ICraftingPatternDetails[0]));
        java.util.Random random = new java.util.Random(20261129L);
        for (int trial = 0; trial < 150; trial++) {
            int size = 2 + random.nextInt(2);
            List<Integer> picks = new ArrayList<>();
            for (int candidate = 0; candidate < catalog.size(); candidate++) {
                picks.add(candidate);
            }
            java.util.Collections.shuffle(picks, random);
            List<IntegerPlan.Execution> executions = new ArrayList<>();
            for (int slot = 0; slot < size; slot++) {
                executions.add(execution(catalog.get(picks.get(slot)), 1 + random.nextInt(3)));
            }
            Map<IAEItemStack, BigInteger> stock = new LinkedHashMap<>();
            for (int key = 0; key < 3; key++) {
                int amount = random.nextInt(3);
                if (amount > 0) {
                    stock.put(canon(key), BigInteger.valueOf(amount));
                }
            }
            Map<IAEItemStack, BigInteger> targets = amounts(block(random.nextInt(3)), 1 + random.nextInt(3));
            IntegerScheduler.Result result;
            try {
                result = IntegerScheduler.schedulePartial(index, executions, stock, targets, budget());
            } catch (ArithmeticException e) {
                continue;
            }
            String expected = referenceDigest(index, executions, stock, targets);
            String actual = productionDigest(executions, result);
            assertEquals(expected, actual, "trial=" + trial);
        }
    }

    /** 多执行环状流水：步骤数、剩余与目标缺料按前缀算术递增，并可整体重放。 */
    @Test
    public void oversizedRingPrefixCountsStepsAndReplays() throws Exception {
        int size = 24;
        int rounds = 40;
        SimulationEnv env = new SimulationEnv();
        List<IAEItemStack> keys = new ArrayList<>();
        for (int slot = 0; slot < size; slot++) {
            keys.add(taggedKey(slot));
        }
        List<ICraftingPatternDetails> patterns = new ArrayList<>();
        for (int slot = 0; slot < size; slot++) {
            patterns.add(new ProcessingPatternBuilder(keys.get((slot + size - 1) % size))
                    .addPreciseInput(1, keys.get(slot)).build());
        }
        NetworkPatternIndex index = index(env, patterns.toArray(new ICraftingPatternDetails[0]));
        List<IntegerPlan.Execution> executions = new ArrayList<>();
        for (int slot = 0; slot < size; slot++) {
            executions.add(execution(patterns.get(slot), rounds));
        }
        Map<IAEItemStack, BigInteger> stock = new LinkedHashMap<>();
        stock.put(RecursiveCraftingHelper.canon(keys.get(0)), ONE);
        Map<IAEItemStack, BigInteger> targets = amounts(keys.get(size - 1), 1);

        IntegerScheduler.Result result = IntegerScheduler.schedulePartial(index, executions, stock, targets,
                budget());
        assertNotNull(result.partial, result.failure);
        assertEquals(size * rounds, result.partial.steps.size(), "每件前缀都按单件步计入");
        assertTrue(result.partial.remaining.isEmpty(), "所有执行都被真实应用");
        assertEquals(ONE, result.partial.used.get(RecursiveCraftingHelper.canon(keys.get(0))),
                "只取出过一份环内令牌");
        assertEquals(ONE, result.partial.missing.get(RecursiveCraftingHelper.canon(keys.get(size - 1))));
        assertNull(IntegerScheduler.verifyPartial(index, executions, stock, targets, result.partial));
    }

    private static IAEItemStack taggedKey(int index) {
        net.minecraft.item.ItemStack stack = new net.minecraft.item.ItemStack(Blocks.STONE);
        net.minecraft.nbt.NBTTagCompound tag = new net.minecraft.nbt.NBTTagCompound();
        tag.setInteger("ring", index);
        stack.setTagCompound(tag);
        return appeng.util.item.AEItemStack.fromItemStack(stack);
    }

    // ===== 旧 attempt 的测试内参考实现：只用于对拍，生产代码没有备用路径 =====

    private static final class ReferenceOutcome {
        final boolean complete;
        final List<String> steps = new ArrayList<>();
        final List<String> remaining = new ArrayList<>();
        final Map<IAEItemStack, BigInteger> used = new LinkedHashMap<>();
        final Map<IAEItemStack, BigInteger> emissions = new LinkedHashMap<>();
        final Map<IAEItemStack, BigInteger> finalStock = new LinkedHashMap<>();
        final Map<IAEItemStack, BigInteger> missing = new LinkedHashMap<>();
        String failure;

        ReferenceOutcome(boolean complete) {
            this.complete = complete;
        }

        BigInteger remainingTotal() {
            BigInteger total = ZERO;
            for (String entry : this.remaining) {
                total = total.add(new BigInteger(entry.substring(entry.indexOf(':') + 1)));
            }
            return total;
        }
    }

    private static String referenceDigest(NetworkPatternIndex index, List<IntegerPlan.Execution> executions,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> targets) {
        ReferenceOutcome bulk = referenceAttempt(index, executions, stock, targets, false);
        ReferenceOutcome chosen = bulk;
        if (!bulk.complete) {
            ReferenceOutcome fair = referenceAttempt(index, executions, stock, targets, true);
            if (fair.complete) {
                chosen = fair;
            } else if (fair.steps.size() != bulk.steps.size()) {
                chosen = fair.steps.size() > bulk.steps.size() ? fair : bulk;
            } else if (fair.remainingTotal().compareTo(bulk.remainingTotal()) < 0) {
                chosen = fair;
            }
        }
        return render(chosen.complete, chosen.steps, chosen.remaining, chosen.used, chosen.emissions,
                chosen.finalStock, chosen.missing, chosen.failure);
    }

    private static String productionDigest(List<IntegerPlan.Execution> executions, IntegerScheduler.Result result) {
        java.util.IdentityHashMap<IntegerPlan.Execution, Integer> indexByExecution = new java.util.IdentityHashMap<>();
        for (int position = 0; position < executions.size(); position++) {
            indexByExecution.putIfAbsent(executions.get(position), position);
        }
        List<String> steps = new ArrayList<>();
        List<String> remaining = new ArrayList<>();
        Map<IAEItemStack, BigInteger> used = new LinkedHashMap<>();
        Map<IAEItemStack, BigInteger> emissions = new LinkedHashMap<>();
        Map<IAEItemStack, BigInteger> finalStock = new LinkedHashMap<>();
        Map<IAEItemStack, BigInteger> missing = new LinkedHashMap<>();
        String failure = result.failure;
        if (result.witness != null) {
            for (ScheduleWitness.Step step : result.witness.steps) {
                steps.add(indexByExecution.get(step.execution) + ":" + step.count);
            }
            used.putAll(result.used);
            emissions.putAll(result.emissions);
            finalStock.putAll(result.witness.finalStock);
        } else if (result.partial != null) {
            for (ScheduleWitness.Step step : result.partial.steps) {
                steps.add(indexByExecution.get(step.execution) + ":" + step.count);
            }
            for (IntegerPlan.Execution execution : result.partial.remaining) {
                int position = -1;
                for (int candidate = 0; candidate < executions.size(); candidate++) {
                    if (executions.get(candidate).pattern == execution.pattern
                            && executions.get(candidate).variantInputs.equals(execution.variantInputs)) {
                        position = candidate;
                        break;
                    }
                }
                remaining.add(position + ":" + execution.count);
            }
            used.putAll(result.partial.used);
            emissions.putAll(result.partial.emissions);
            finalStock.putAll(result.partial.finalStock);
            missing.putAll(result.partial.missing);
            failure = result.partial.failure;
        }
        return render(result.witness != null, steps, remaining, used, emissions, finalStock, missing, failure);
    }

    private static String render(boolean complete, List<String> steps, List<String> remaining,
            Map<IAEItemStack, BigInteger> used, Map<IAEItemStack, BigInteger> emissions,
            Map<IAEItemStack, BigInteger> finalStock, Map<IAEItemStack, BigInteger> missing, String failure) {
        return (complete ? "W" : "P") + "|s=" + steps + "|r=" + remaining + "|u=" + canonicalForTest(used)
                + "|e=" + canonicalForTest(emissions) + "|f=" + canonicalForTest(finalStock) + "|m=" + canonicalForTest(missing)
                + "|x=" + failure;
    }

    private static String canonicalForTest(Map<IAEItemStack, BigInteger> amounts) {
        Map<String, BigInteger> sorted = new java.util.TreeMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : amounts.entrySet()) {
            IAEItemStack key = RecursiveCraftingHelper.canon(entry.getKey());
            sorted.put(key.getItem().getRegistryName() + "@" + key.getItemDamage(), entry.getValue());
        }
        return sorted.toString();
    }

    private static ReferenceOutcome referenceAttempt(NetworkPatternIndex patternIndex,
            List<IntegerPlan.Execution> executions, Map<IAEItemStack, BigInteger> stock,
            Map<IAEItemStack, BigInteger> targets, boolean fair) {
        Map<IAEItemStack, BigInteger> network = positiveCopy(stock);
        Map<IAEItemStack, BigInteger> crafted = new LinkedHashMap<>();
        Map<IAEItemStack, BigInteger> used = new LinkedHashMap<>();
        Map<IAEItemStack, BigInteger> emissions = new LinkedHashMap<>();
        BigInteger[] remaining = new BigInteger[executions.size()];
        List<Map<IAEItemStack, Long>> inputs = new ArrayList<>();
        List<Map<IAEItemStack, Long>> returns = new ArrayList<>();
        List<Map<IAEItemStack, BigInteger>> netChanges = new ArrayList<>();
        Map<IAEItemStack, Integer> inputConsumers = new LinkedHashMap<>();
        for (int executionIndex = 0; executionIndex < executions.size(); executionIndex++) {
            IntegerPlan.Execution execution = executions.get(executionIndex);
            remaining[executionIndex] = execution.count;
            Map<IAEItemStack, Long> executionInputs = RecipeMathematics.condensedInputs(execution.pattern,
                    execution.variantInputs);
            Map<IAEItemStack, Long> executionReturns = RecipeMathematics.returnsPerCraft(execution.pattern);
            inputs.add(executionInputs);
            returns.add(executionReturns);
            for (IAEItemStack key : executionInputs.keySet()) {
                inputConsumers.merge(key, 1, Integer::sum);
            }
            netChanges.add(referenceNetChange(execution));
        }
        ReferenceOutcome outcome = new ReferenceOutcome(false);
        BigInteger fairBatch = BigInteger.ONE;
        boolean progress = true;
        while (progress) {
            progress = false;
            int active = 0;
            int progressed = 0;
            for (int executionIndex = executions.size() - 1; executionIndex >= 0; executionIndex--) {
                if (remaining[executionIndex].signum() == 0) {
                    continue;
                }
                active++;
                IntegerPlan.Execution execution = executions.get(executionIndex);
                BigInteger cap = remaining[executionIndex];
                for (Map.Entry<IAEItemStack, Long> input : inputs.get(executionIndex).entrySet()) {
                    IAEItemStack key = input.getKey();
                    if (patternIndex.canEmit(key)) {
                        continue;
                    }
                    if (fair && inputConsumers.getOrDefault(key, 0) > 1) {
                        cap = cap.min(fairBatch);
                    }
                    BigInteger available = network.getOrDefault(key, BigInteger.ZERO)
                            .add(crafted.getOrDefault(key, BigInteger.ZERO));
                    if (fair && netChanges.get(executionIndex).getOrDefault(key, BigInteger.ZERO).signum() <= 0) {
                        BigInteger reserve = BigInteger.ZERO;
                        for (int other = 0; other < executions.size(); other++) {
                            if (other != executionIndex && remaining[other].signum() > 0
                                    && netChanges.get(other).getOrDefault(key, BigInteger.ZERO).signum() > 0
                                    && inputs.get(other).containsKey(key)) {
                                reserve = reserve.add(BigInteger.valueOf(inputs.get(other).get(key)));
                            }
                        }
                        available = available.subtract(reserve).max(BigInteger.ZERO);
                    }
                    BigInteger gross = BigInteger.valueOf(input.getValue());
                    BigInteger selfProduced = gross.add(netChanges.get(executionIndex)
                            .getOrDefault(key, BigInteger.ZERO));
                    BigInteger possible;
                    if (selfProduced.signum() > 0) {
                        if (available.compareTo(gross) < 0) {
                            possible = BigInteger.ZERO;
                        } else if (selfProduced.compareTo(gross) >= 0) {
                            possible = cap;
                        } else {
                            possible = available.subtract(selfProduced).divide(gross.subtract(selfProduced));
                        }
                    } else {
                        possible = available.divide(gross);
                    }
                    cap = cap.min(possible);
                }
                if (cap.signum() == 0) {
                    continue;
                }
                try {
                    referenceApply(patternIndex, execution, cap, inputs.get(executionIndex),
                            returns.get(executionIndex), netChanges.get(executionIndex), network, crafted, used,
                            emissions);
                } catch (ArithmeticException e) {
                    ReferenceOutcome broken = new ReferenceOutcome(false);
                    broken.failure = "IM 调度前缀状态不可恢复: " + e.getMessage();
                    return broken;
                }
                remaining[executionIndex] = remaining[executionIndex].subtract(cap);
                outcome.steps.add(executionIndex + ":" + cap);
                progress = true;
                progressed++;
                if (outcome.steps.size() > 100000) {
                    return referencePartial(outcome, "IM 调度步数预算耗尽", remaining, targets, network, crafted, used,
                            emissions);
                }
            }
            if (fair && !progress && fairBatch.compareTo(BigInteger.ONE) > 0) {
                fairBatch = BigInteger.ONE;
                progress = true;
            } else if (fair && active > 0 && progressed == active) {
                fairBatch = fairBatch.shiftLeft(1);
            } else if (fair && progressed < active) {
                fairBatch = BigInteger.ONE;
            }
        }
        for (BigInteger count : remaining) {
            if (count.signum() != 0) {
                return referencePartial(outcome, "IM 净流量计划缺少可启动调度", remaining, targets, network, crafted,
                        used, emissions);
            }
        }
        for (Map.Entry<IAEItemStack, BigInteger> entry : targets.entrySet()) {
            IAEItemStack rootKey = RecursiveCraftingHelper.canon(entry.getKey());
            if (crafted.getOrDefault(rootKey, BigInteger.ZERO).compareTo(entry.getValue()) >= 0) {
                continue;
            }
            if (patternIndex.canEmit(rootKey)) {
                emissions.merge(rootKey, entry.getValue(), BigInteger::add);
            } else {
                return referencePartial(outcome, "IM 调度终态未交付完整根义务: " + rootKey, remaining, targets,
                        network, crafted, used, emissions);
            }
        }
        ReferenceOutcome complete = new ReferenceOutcome(true);
        complete.steps.addAll(outcome.steps);
        complete.used.putAll(used);
        complete.emissions.putAll(emissions);
        complete.finalStock.putAll(referenceFinalStock(network, crafted));
        referenceMissing(complete, targets, crafted);
        return complete;
    }

    private static ReferenceOutcome referencePartial(ReferenceOutcome outcome, String failure,
            BigInteger[] remaining, Map<IAEItemStack, BigInteger> targets, Map<IAEItemStack, BigInteger> network,
            Map<IAEItemStack, BigInteger> crafted, Map<IAEItemStack, BigInteger> used,
            Map<IAEItemStack, BigInteger> emissions) {
        ReferenceOutcome partial = new ReferenceOutcome(false);
        partial.steps.addAll(outcome.steps);
        partial.failure = failure;
        for (int index = 0; index < remaining.length; index++) {
            if (remaining[index].signum() > 0) {
                partial.remaining.add(index + ":" + remaining[index]);
            }
        }
        partial.used.putAll(used);
        partial.emissions.putAll(emissions);
        partial.finalStock.putAll(referenceFinalStock(network, crafted));
        referenceMissing(partial, targets, crafted);
        return partial;
    }

    private static void referenceMissing(ReferenceOutcome outcome, Map<IAEItemStack, BigInteger> targets,
            Map<IAEItemStack, BigInteger> crafted) {
        for (Map.Entry<IAEItemStack, BigInteger> entry : targets.entrySet()) {
            IAEItemStack key = RecursiveCraftingHelper.canon(entry.getKey());
            BigInteger deficit = entry.getValue().subtract(crafted.getOrDefault(key, BigInteger.ZERO));
            if (deficit.signum() > 0) {
                outcome.missing.put(key, deficit);
            }
        }
    }

    private static void referenceApply(NetworkPatternIndex patternIndex, IntegerPlan.Execution execution,
            BigInteger cap, Map<IAEItemStack, Long> inputs, Map<IAEItemStack, Long> returns,
            Map<IAEItemStack, BigInteger> netChanges, Map<IAEItemStack, BigInteger> network,
            Map<IAEItemStack, BigInteger> crafted, Map<IAEItemStack, BigInteger> used,
            Map<IAEItemStack, BigInteger> emissions) {
        for (Map.Entry<IAEItemStack, Long> input : inputs.entrySet()) {
            IAEItemStack key = input.getKey();
            BigInteger gross = BigInteger.valueOf(input.getValue()).multiply(cap);
            if (patternIndex.canEmit(key)) {
                BigInteger fromStock = network.getOrDefault(key, BigInteger.ZERO).min(gross);
                if (fromStock.signum() > 0) {
                    network.merge(key, fromStock.negate(), BigInteger::add);
                    used.merge(key, fromStock, BigInteger::add);
                }
                emissions.merge(key, gross.subtract(fromStock), BigInteger::add);
                continue;
            }
            BigInteger perCraft = BigInteger.valueOf(input.getValue());
            BigInteger selfProduced = perCraft.add(netChanges.getOrDefault(key, BigInteger.ZERO));
            if (selfProduced.signum() > 0) {
                BigInteger consume;
                BigInteger credit;
                if (selfProduced.compareTo(perCraft) >= 0) {
                    consume = perCraft;
                    credit = perCraft.add(selfProduced.subtract(perCraft).multiply(cap));
                } else {
                    BigInteger rate = perCraft.subtract(selfProduced);
                    consume = perCraft.add(rate.multiply(cap.subtract(BigInteger.ONE)));
                    credit = selfProduced;
                }
                referenceConsume(key, consume, network, crafted, used);
                crafted.merge(key, credit, BigInteger::add);
            } else {
                referenceConsume(key, gross, network, crafted, used);
            }
        }
        for (IAEItemStack output : execution.pattern.getCondensedOutputs()) {
            if (output != null) {
                IAEItemStack key = RecursiveCraftingHelper.canon(output);
                if (!inputs.containsKey(key)) {
                    crafted.merge(key, BigInteger.valueOf(output.getStackSize()).multiply(cap), BigInteger::add);
                }
            }
        }
        for (Map.Entry<IAEItemStack, Long> returned : returns.entrySet()) {
            if (!inputs.containsKey(returned.getKey()) && !patternIndex.canEmit(returned.getKey())) {
                crafted.merge(returned.getKey(), BigInteger.valueOf(returned.getValue()).multiply(cap),
                        BigInteger::add);
            }
        }
    }

    private static void referenceConsume(IAEItemStack key, BigInteger amount,
            Map<IAEItemStack, BigInteger> network, Map<IAEItemStack, BigInteger> crafted,
            Map<IAEItemStack, BigInteger> used) {
        BigInteger fromStock = network.getOrDefault(key, BigInteger.ZERO).min(amount);
        if (fromStock.signum() > 0) {
            network.merge(key, fromStock.negate(), BigInteger::add);
            used.merge(key, fromStock, BigInteger::add);
        }
        BigInteger fromCrafted = amount.subtract(fromStock);
        if (crafted.getOrDefault(key, BigInteger.ZERO).compareTo(fromCrafted) < 0) {
            throw new ArithmeticException("IM 调度前缀库存为负: " + key);
        }
        if (fromCrafted.signum() > 0) {
            crafted.merge(key, fromCrafted.negate(), BigInteger::add);
        }
    }

    private static Map<IAEItemStack, BigInteger> positiveCopy(Map<IAEItemStack, BigInteger> source) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : source.entrySet()) {
            if (entry.getValue().signum() > 0) {
                result.put(RecursiveCraftingHelper.canon(entry.getKey()), entry.getValue());
            }
        }
        return result;
    }

    private static Map<IAEItemStack, BigInteger> referenceFinalStock(Map<IAEItemStack, BigInteger> network,
            Map<IAEItemStack, BigInteger> crafted) {
        Map<IAEItemStack, BigInteger> finalStock = new LinkedHashMap<>();
        for (IAEItemStack key : network.keySet()) {
            finalStock.put(key, network.getOrDefault(key, ZERO).add(crafted.getOrDefault(key, ZERO)));
        }
        for (IAEItemStack key : crafted.keySet()) {
            finalStock.put(key, network.getOrDefault(key, ZERO).add(crafted.getOrDefault(key, ZERO)));
        }
        return finalStock;
    }

    private static Map<IAEItemStack, BigInteger> referenceNetChange(IntegerPlan.Execution execution) {
        Map<IAEItemStack, BigInteger> net = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, Long> input : RecipeMathematics
                .condensedInputs(execution.pattern, execution.variantInputs).entrySet()) {
            net.merge(input.getKey(), BigInteger.valueOf(input.getValue()).negate(), BigInteger::add);
        }
        for (Map.Entry<IAEItemStack, Long> returned : RecipeMathematics.returnsPerCraft(execution.pattern)
                .entrySet()) {
            net.merge(returned.getKey(), BigInteger.valueOf(returned.getValue()), BigInteger::add);
        }
        for (IAEItemStack output : execution.pattern.getCondensedOutputs()) {
            if (output != null) {
                net.merge(RecursiveCraftingHelper.canon(output), BigInteger.valueOf(output.getStackSize()),
                        BigInteger::add);
            }
        }
        return net;
    }
}

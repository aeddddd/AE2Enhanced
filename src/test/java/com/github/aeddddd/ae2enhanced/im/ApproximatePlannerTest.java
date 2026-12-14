package com.github.aeddddd.ae2enhanced.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.im.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/** 近似规划接入：精确回归、FEASIBLE 门控、部分见证、U/L/gap 与外部转发。 */
public class ApproximatePlannerTest {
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
        Block[] available = { Blocks.STONE, Blocks.DIRT, Blocks.COBBLESTONE, Blocks.GRAVEL, Blocks.SAND };
        return SimulationEnv.block(available[row]);
    }

    private static IAEItemStack canon(int row) {
        return RecursiveCraftingHelper.canon(block(row));
    }

    private static ICraftingPatternDetails production(int outputRow, int inputRow) {
        return new ProcessingPatternBuilder(block(outputRow)).addPreciseInput(1, block(inputRow)).build();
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

    @Test
    public void exactOptimalPlannerStaysOptimal() throws Exception {
        IAEItemStack output = canon(0);
        IAEItemStack raw = canon(1);
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = index(env, production(0, 1));
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, output, value(2), amounts(raw, 2), budget());
        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason);
        assertFalse(plan.approximate);
        assertNotNull(plan.witness);
        assertNull(plan.partialWitness);
        assertTrue(plan.missing.isEmpty());
        assertTrue(plan.materializable());
        if (plan.upperBound != null || plan.lowerBound != null) {
            assertNotNull(plan.upperBound, "有下界时上界也必须存在");
            assertNotNull(plan.lowerBound, "有上界时下界也必须存在");
            assertEquals(0, plan.gapForTest().signum(), "上下界已知时必须形成 gap=0 的精确结果");
        } else {
            assertNull(plan.gapForTest(), "上下界未知时 gap 必须 UNKNOWN");
        }
    }

    @Test
    public void feasibleWithFullWitnessIsMaterializable() throws Exception {
        IAEItemStack output = canon(0);
        IAEItemStack raw = canon(1);
        SimulationEnv env = new SimulationEnv();
        ICraftingPatternDetails pattern = production(0, 1);
        NetworkPatternIndex index = index(env, pattern);
        List<IntegerPlan.Execution> executions = Collections.singletonList(execution(pattern, 1));
        Map<IAEItemStack, BigInteger> stock = amounts(raw, 1);
        Map<IAEItemStack, BigInteger> targets = amounts(output, 1);
        IntegerScheduler.Result scheduled = IntegerScheduler.schedule(index, executions, stock, targets, budget());
        assertNotNull(scheduled.witness);

        IntegerPlan feasible = new IntegerPlan(IntegerPlan.Status.FEASIBLE, "近似单元候选；完整调度见证", output, ONE,
                executions, Collections.emptyMap(), scheduled.used, scheduled.emissions, scheduled.witness, ZERO, 1, 1,
                1, 1L, true, null, ONE, null);
        assertTrue(feasible.materializable());
        assertNull(feasible.gapForTest());
        assertEquals(ONE, feasible.upperBound);

        IntegerPlan noWitness = new IntegerPlan(IntegerPlan.Status.FEASIBLE, "无见证", output, ONE, executions,
                Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), null, ZERO, 1, 1, 1, 1L, true,
                null, ONE, null);
        assertFalse(noWitness.materializable(), "FEASIBLE 无完整见证不得物化");

        IntegerPlan optimalWithoutWitness = new IntegerPlan(IntegerPlan.Status.OPTIMAL, "无见证", output, ONE,
                executions, Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), null, ZERO, 1, 1,
                1, 1L, false, null, null, null);
        assertFalse(optimalWithoutWitness.materializable(), "OPTIMAL 同样必须有完整见证");

        IntegerPlan missing = new IntegerPlan(IntegerPlan.Status.FEASIBLE, "缺料", output, ONE, executions,
                amounts(output, 1), scheduled.used, scheduled.emissions, scheduled.witness, ONE, 1, 1, 1, 1L, true,
                null, ONE, null);
        assertFalse(missing.materializable(), "FEASIBLE 有缺料不得物化");
    }

    @Test
    public void approximateShortfallCarriesReplayablePartialWitness() throws Exception {
        IAEItemStack output = canon(0);
        IAEItemStack raw = canon(1);
        SimulationEnv env = new SimulationEnv();
        ICraftingPatternDetails pattern = production(0, 1);
        NetworkPatternIndex index = index(env, pattern);
        List<IntegerPlan.Execution> executions = Collections.singletonList(execution(pattern, 2));
        Map<IAEItemStack, BigInteger> stock = amounts(raw, 1);
        Map<IAEItemStack, BigInteger> targets = amounts(output, 2);
        IntegerScheduler.Result scheduled = IntegerScheduler.schedulePartial(index, executions, stock, targets,
                budget());
        assertNull(scheduled.witness);
        assertNotNull(scheduled.partial);
        assertNull(IntegerScheduler.verifyPartial(index, executions, stock, targets, scheduled.partial, budget()));

        IntegerPlan plan = new IntegerPlan(IntegerPlan.Status.INFEASIBLE,
                "近似候选缺料，未证明全局不可行", output, value(2), executions, amounts(output, 1),
                Collections.emptyMap(), scheduled.partial.emissions, null, ONE, 1, 1, 1, 1L, true,
                scheduled.partial, ONE, null);
        assertTrue(plan.approximate);
        assertNotNull(plan.partialWitness);
        assertNull(plan.witness);
        assertFalse(plan.materializable(), "部分见证不得提交");
        assertTrue(plan.missing.containsKey(output));
        assertTrue(plan.reason.contains("近似"), plan.reason);
        assertNull(plan.lowerBound);
        assertNull(plan.gapForTest());
        assertEquals(ONE, plan.partialWitness.used.get(raw), "部分 used 只覆盖前缀");
        assertTrue(plan.initialExtractions.isEmpty(), "不得把前缀 used 当作整单提取");
    }

    @Test
    public void upperLowerAndGapStayUnknownWithoutBothBounds() {
        IAEItemStack output = canon(0);
        List<IntegerPlan.Execution> executions = Collections.emptyList();
        IntegerPlan both = new IntegerPlan(IntegerPlan.Status.FEASIBLE, "候选", output, ONE, executions,
                Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), null, ZERO, 1, 1, 1, 1L, true,
                null, value(10), value(4));
        assertEquals(value(6), both.gapForTest());
        assertEquals(value(10), both.upperBound);
        assertEquals(value(4), both.lowerBound);

        IntegerPlan noLower = new IntegerPlan(IntegerPlan.Status.FEASIBLE, "候选", output, ONE, executions,
                Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), null, ZERO, 1, 1, 1, 1L, true,
                null, value(10), null);
        assertNull(noLower.gapForTest(), "缺合法下界时 gap 必须 UNKNOWN");

        IntegerPlan noUpper = new IntegerPlan(IntegerPlan.Status.FEASIBLE, "候选", output, ONE, executions,
                Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), null, ZERO, 1, 1, 1, 1L, true,
                null, null, value(4));
        assertNull(noUpper.gapForTest(), "缺上界时 gap 必须 UNKNOWN");
    }

    @Test
    public void forwardsExternalBoundaryButNeverDropsCurrentUnitOwnership() {
        IAEItemStack current = canon(0);
        IAEItemStack upstream = canon(1);
        IAEItemStack shared = canon(2);
        Map<IAEItemStack, BigInteger> external = amounts(shared, 5, upstream, 2);
        Map<IAEItemStack, Map<IAEItemStack, BigInteger>> demands = new LinkedHashMap<>();
        Function<IAEItemStack, IAEItemStack> unitOf = key -> key.equals(shared) ? current : upstream;
        String problem = IntegerCraftingPlanner.forwardCandidateBoundary(external, current, unitOf, demands);
        assertNotNull(problem, "归属当前单元的外部键不得静默丢失");
        assertTrue(problem.contains("当前单元"), problem);
        assertTrue(demands.isEmpty(), "发现自归属后不得部分转发");

        external.remove(shared);
        assertNull(IntegerCraftingPlanner.forwardCandidateBoundary(external, current, unitOf, demands));
        assertEquals(value(2), demands.get(upstream).get(upstream));
    }

    @Test
    public void rejectsCrossUnitComposition() {
        IntegerModel first = unitModel(value(1));
        IntegerModel second = unitModel(value(1));
        ExecutionAssignment foreign = ExecutionAssignment.of(second, new int[] { 0 }, new BigInteger[] { ONE });
        assertThrows(IllegalArgumentException.class,
                () -> CircuitComposition.merge(first, Collections.singletonList(foreign)));
    }

    @Test
    public void generatorAndReplayRespectBudgetAndInterruption() throws Exception {
        IntegerModel model = unitModel(value(2));
        PredicateWithoutEmitter noEmitter = new PredicateWithoutEmitter();
        UnitDemandPathGenerator.Result first = UnitDemandPathGenerator.generate(model, noEmitter, budget());
        UnitDemandPathGenerator.Result second = UnitDemandPathGenerator.generate(model, noEmitter, budget());
        assertTrue(first.ready());
        assertEquals(first.assignment.columns(), second.assignment.columns());
        assertEquals(first.assignment.counts(), second.assignment.counts());

        SearchBudget expired = new SearchBudget(1, 1, 1, System.nanoTime() - 1000L);
        assertThrows(SearchBudget.BudgetException.class,
                () -> UnitDemandPathGenerator.generate(model, noEmitter, expired));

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
        assertThrows(SearchBudget.BudgetException.class,
                () -> IntegerScheduler.verifyPartial(index, executions, stock, targets, partial, expired));

        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class,
                    () -> UnitDemandPathGenerator.generate(model, noEmitter, budget()));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void realPlannerUsesCandidateWhenSolverBudgetCannotClose() throws Exception {
        IAEItemStack target = canon(0);
        IAEItemStack raw = canon(1);
        SimulationEnv env = new SimulationEnv();
        // 目标 STONE 有简单生产者与自增种子生产者；排序后简单生产者列更小。
        ICraftingPatternDetails simple = production(0, 1);
        ICraftingPatternDetails seeded = new ProcessingPatternBuilder(SimulationEnv.mult(block(0), 2))
                .addPreciseInput(1, block(0)).build();
        NetworkPatternIndex index = index(env, simple, seeded);
        BigInteger huge = BigInteger.TEN.pow(1000);
        Map<IAEItemStack, BigInteger> targets = new LinkedHashMap<>();
        targets.put(target, huge);

        // (a) 库存覆盖：求解器节点预算耗尽，候选给出巨大执行次数与完整见证。
        Map<IAEItemStack, BigInteger> stocked = new LinkedHashMap<>();
        stocked.put(raw, huge);
        IntegerPlan full = IntegerCraftingPlanner.solve(index, target, huge, stocked,
                new SearchBudget(0, 2000000, 50000000, System.nanoTime() + 60000000000L));
        assertEquals(IntegerPlan.Status.FEASIBLE, full.status, full.reason);
        assertTrue(full.approximate);
        assertNotNull(full.witness);
        assertNull(full.partialWitness);
        assertTrue(full.missing.isEmpty(), String.valueOf(full.missing));
        assertTrue(full.materializable());
        assertEquals(0, full.nodes, "候选应先于精确搜索，节点预算不应被消耗");
        assertEquals(0, full.pivots, "候选应先于精确搜索，主元预算不应被消耗");
        assertEquals(1, full.executions.size(), "种子列不应被执行");
        assertEquals(huge, full.executions.get(0).count, "必须使用候选执行次数，而不是求解器起点");
        assertNotNull(full.upperBound);
        assertNull(full.lowerBound);
        assertNull(full.gapForTest());

        // (b) 库存不足：模型精确缺料 + 可重放前缀，近似 INFEASIBLE。
        Map<IAEItemStack, BigInteger> starved = new LinkedHashMap<>();
        starved.put(raw, ONE);
        IntegerPlan shortfall = IntegerCraftingPlanner.solve(index, target, huge, starved,
                new SearchBudget(0, 2000000, 50000000, System.nanoTime() + 60000000000L));
        assertEquals(IntegerPlan.Status.INFEASIBLE, shortfall.status, shortfall.reason);
        assertTrue(shortfall.approximate);
        assertNotNull(shortfall.partialWitness);
        assertFalse(shortfall.partialWitness.steps.isEmpty(), "缺料结果必须带真实前缀");
        assertNull(shortfall.witness);
        assertTrue(shortfall.initialExtractions.isEmpty(), "部分结果不得冒充整单提取");
        assertTrue(shortfall.emissions.isEmpty(), "部分结果不得冒充整单发射");
        assertEquals(ONE, shortfall.partialWitness.used.get(raw), "前缀用量只在 partial 中");
        assertEquals(ONE, shortfall.simulatedExtractions.get(raw), "缺料模拟仍保留整单模型用量");
        assertFalse(shortfall.materializable());
        assertEquals(0, shortfall.nodes, "缺料候选同样必须先于精确搜索");
        assertEquals(huge.subtract(ONE), shortfall.missing.get(raw));
        assertTrue(shortfall.reason.contains("近似"), shortfall.reason);
        assertNull(IntegerScheduler.verifyPartial(index, shortfall.executions, starved, targets,
                shortfall.partialWitness, budget()), "近似缺料前缀必须可重放");

        // (c) 无库存：没有实际前缀，不得返回近似 INFEASIBLE，回到 UNRESOLVED。
        IntegerPlan noWitness = IntegerCraftingPlanner.solve(index, target, huge, Collections.emptyMap(),
                new SearchBudget(0, 2000000, 50000000, System.nanoTime() + 60000000000L));
        assertEquals(IntegerPlan.Status.UNRESOLVED, noWitness.status, noWitness.reason);
        assertNotNull(noWitness.reason);
        assertEquals(huge, noWitness.missing.get(raw));
        assertEquals(huge, noWitness.executions.get(0).count);
        assertFalse(noWitness.materializable());
        assertTrue(noWitness.initialExtractions.isEmpty());
        assertNull(noWitness.witness);
        assertNull(noWitness.partialWitness);
    }

    @Test
    public void exactShortageKeepsPartialButNeverClaimsFeasible() throws Exception {
        IAEItemStack output = canon(0);
        IAEItemStack raw = canon(1);
        SimulationEnv env = new SimulationEnv();
        ICraftingPatternDetails pattern = production(0, 1);
        NetworkPatternIndex index = index(env, pattern);

        IntegerPlan withPrefix = IntegerCraftingPlanner.solve(index, output, value(2), amounts(raw, 1), budget());
        assertEquals(IntegerPlan.Status.INFEASIBLE, withPrefix.status, withPrefix.reason);
        assertFalse(withPrefix.approximate, "精确缺料不得标为近似");
        assertNotNull(withPrefix.partialWitness);
        assertFalse(withPrefix.partialWitness.steps.isEmpty());
        assertNull(withPrefix.witness);
        assertFalse(withPrefix.materializable());
        assertTrue(withPrefix.initialExtractions.isEmpty());
        assertEquals(ONE, withPrefix.simulatedExtractions.get(raw), "显示用量与可提交提取分离");
        assertTrue(withPrefix.missing.containsKey(output) || withPrefix.missing.containsKey(raw));

        IntegerPlan withoutPrefix = IntegerCraftingPlanner.solve(index, output, value(2), Collections.emptyMap(),
                budget());
        assertEquals(IntegerPlan.Status.INFEASIBLE, withoutPrefix.status, withoutPrefix.reason);
        assertNull(withoutPrefix.witness);
        assertFalse(withoutPrefix.materializable());
    }

    @Test
    public void unresolvedPartialWithoutShortageIsNotMaterializable() throws Exception {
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

        IntegerPlan plan = new IntegerPlan(IntegerPlan.Status.UNRESOLVED, "仅有部分调度见证", output, value(2),
                executions, Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(), null, ZERO, 1, 1,
                1, 1L, true, partial, ONE, null);
        assertNotNull(plan.partialWitness, "UNRESOLVED 保留部分诊断");
        assertNull(plan.witness);
        assertFalse(plan.materializable(), "无缺料但仅部分见证也不得物化");
        assertNull(plan.gapForTest());
    }

    @Test
    public void acyclicAlternativesStayOnExactPath() throws Exception {
        IAEItemStack output = canon(0);
        IAEItemStack rawA = canon(1);
        IAEItemStack rawB = canon(2);
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = index(env, production(0, 1), production(0, 2),
                production(1, 3), production(2, 4));
        Map<IAEItemStack, BigInteger> stock = amounts(rawA, 1, rawB, 1);
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, output, ONE, stock, budget());
        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason);
        assertFalse(plan.approximate, "无反馈环的多样板 DAG 不得被近似候选接管");
    }

    @Test
    public void acyclicMultiOutputStaysExactWithZeroNodeBudget() throws Exception {
        IAEItemStack output = canon(0);
        IAEItemStack byproduct = canon(1);
        IAEItemStack raw = canon(2);
        SimulationEnv env = new SimulationEnv();
        ICraftingPatternDetails pattern = new ProcessingPatternBuilder(block(0), block(1))
                .addPreciseInput(1, block(2)).build();
        NetworkPatternIndex index = index(env, pattern);
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, output, ONE, amounts(raw, 1),
                new SearchBudget(0, 2000000, 50000000, System.nanoTime() + 60000000000L));
        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason);
        assertFalse(plan.approximate, "无环多产出应走原精确闭式路径");
        assertEquals(0, plan.nodes);
    }

    @Test
    public void feedbackWithAlternativeUsesCandidateFirst() throws Exception {
        IAEItemStack a = canon(0);
        IAEItemStack b = canon(1);
        IAEItemStack raw = canon(2);
        SimulationEnv env = new SimulationEnv();
        // A<->B 反馈环，另有多样板 A<-RAW 提供替代；门控应判复杂并先走候选。
        NetworkPatternIndex index = index(env, production(1, 0), production(0, 1), production(0, 2));
        Map<IAEItemStack, BigInteger> stock = amounts(raw, 3);
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, a, value(3), stock,
                new SearchBudget(0, 2000000, 50000000, System.nanoTime() + 60000000000L));
        assertEquals(IntegerPlan.Status.FEASIBLE, plan.status, plan.reason);
        assertTrue(plan.approximate);
        assertEquals(0, plan.nodes, "反馈环+替代必须先于精确搜索");
        assertEquals(0, plan.pivots);
        assertNotNull(plan.witness);
        assertTrue(plan.missing.isEmpty(), String.valueOf(plan.missing));
        assertEquals(value(3), plan.executions.get(0).count, "候选应选择替代链路而非一单位起点");
    }

    private static IntegerModel unitModel(BigInteger demand) {
        IAEItemStack output = canon(0);
        IAEItemStack raw = canon(1);
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = index(env, production(0, 1));
        return IntegerModelBuilder.build(index, java.util.Arrays.asList(output, raw),
                Collections.emptyMap(), Collections.singletonMap(output, demand));
    }

    private static BigInteger value(long number) {
        return BigInteger.valueOf(number);
    }

    /** 显式空发射 predicate，避免测试依赖样板索引。 */
    private static final class PredicateWithoutEmitter implements java.util.function.Predicate<IAEItemStack> {
        @Override
        public boolean test(IAEItemStack key) {
            return false;
        }
    }
}

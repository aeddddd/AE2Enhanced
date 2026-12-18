package com.github.aeddddd.ae2enhanced.im;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialCraftingPortImpl;
import com.github.aeddddd.ae2enhanced.test.support.ExecutionHarness;
import com.github.aeddddd.ae2enhanced.test.support.PlanView;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import net.minecraft.init.Blocks;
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
        IntegerPlan empty = IntegerCraftingPlanner.solve(index, t, valueOf(3), Collections.emptyMap(), budget());
        assertEquals(IntegerPlan.Status.UNRESOLVED, empty.status, describe(empty));
        assertTrue(empty.reason.contains("缺少可启动调度"), empty.reason);
        assertTrue(empty.missing.isEmpty());
        assertNull(empty.witness);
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

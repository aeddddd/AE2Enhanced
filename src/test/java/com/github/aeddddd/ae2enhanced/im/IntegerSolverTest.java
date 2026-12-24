package com.github.aeddddd.ae2enhanced.im;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import net.minecraft.init.Blocks;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.im.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

public class IntegerSolverTest {
    private static final BigInteger ZERO = BigInteger.ZERO;
    private static final BigInteger ONE = BigInteger.ONE;

    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static List<BigInteger> exhaustive(BigInteger[][] a, BigInteger[] b, boolean[] demand,
            BigInteger[] upper) {
        int[] digits = new int[upper.length];
        List<BigInteger> best = null;
        while (true) {
            BigInteger[] counts = new BigInteger[digits.length];
            for (int col = 0; col < digits.length; col++) {
                counts[col] = BigInteger.valueOf(digits[col]);
            }
            List<BigInteger> candidate = evaluate(a, b, demand, counts);
            if (best == null || compare(candidate, best) < 0) {
                best = candidate;
            }
            int at = digits.length - 1;
            while (at >= 0) {
                digits[at]++;
                if (BigInteger.valueOf(digits[at]).compareTo(upper[at]) <= 0) {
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

    private static List<BigInteger> evaluate(BigInteger[][] a, BigInteger[] b, boolean[] demand,
            BigInteger[] counts) {
        BigInteger total = ZERO;
        BigInteger root = ZERO;
        BigInteger executions = ZERO;
        BigInteger rank = ZERO;
        for (int row = 0; row < a.length; row++) {
            BigInteger activity = ZERO;
            for (int col = 0; col < counts.length; col++) {
                activity = activity.add(a[row][col].multiply(counts[col]));
            }
            BigInteger deficit = b[row].subtract(activity).max(ZERO);
            total = total.add(deficit);
            if (demand[row]) {
                root = root.add(deficit);
            }
        }
        for (int col = 0; col < counts.length; col++) {
            executions = executions.add(counts[col]);
            rank = rank.add(counts[col].multiply(BigInteger.valueOf(col)));
        }
        return Arrays.asList(total, root, executions, rank, ZERO);
    }

    private static int compare(List<BigInteger> a, List<BigInteger> b) {
        for (int index = 0; index < a.size(); index++) {
            int comparison = a.get(index).compareTo(b.get(index));
            if (comparison != 0) {
                return comparison;
            }
        }
        return 0;
    }

    static IntegerModel model(BigInteger[][] a, BigInteger[] b, boolean[] demand, BigInteger[] upper) {
        return model(a, b, demand, upper, false);
    }

    private static IntegerModel model(BigInteger[][] a, BigInteger[] b, boolean[] demand, BigInteger[] upper,
            boolean firstVariant) {
        IAEItemStack[] available = { SimulationEnv.block(Blocks.STONE), SimulationEnv.block(Blocks.DIRT),
                SimulationEnv.block(Blocks.COBBLESTONE) };
        List<IAEItemStack> keys = new ArrayList<>();
        for (int row = 0; row < a.length; row++) {
            keys.add(RecursiveCraftingHelper.canon(available[row]));
        }
        List<IntegerModel.Variable> variables = new ArrayList<>();
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        List<BigInteger> lower = new ArrayList<>();
        List<BigInteger> uppers = new ArrayList<>();
        for (int col = 0; col < a[0].length; col++) {
            Map<Integer, BigInteger> column = new TreeMap<>();
            for (int row = 0; row < a.length; row++) {
                if (a[row][col].signum() != 0) {
                    column.put(row, a[row][col]);
                }
            }
            columns.add(column);
            variables.add(new IntegerModel.Variable(Mockito.mock(ICraftingPatternDetails.class),
                    firstVariant && col == 0 ? Collections.singletonMap(keys.get(1), 1L) : Collections.emptyMap(),
                    upper == null ? null : upper[col], Collections.emptyMap(), col));
            lower.add(ZERO);
            uppers.add(upper == null ? null : upper[col]);
        }
        int[] deficitCol = new int[a.length];
        BigInteger[] cost = new BigInteger[a[0].length + a.length];
        Arrays.fill(cost, ZERO);
        for (int row = 0; row < a.length; row++) {
            deficitCol[row] = columns.size();
            Map<Integer, BigInteger> column = new TreeMap<>();
            column.put(row, ONE);
            columns.add(column);
            lower.add(ZERO);
            uppers.add(null);
            cost[deficitCol[row]] = ONE;
        }
        boolean[] infinite = new boolean[a.length];
        int structural = variables.size();
        IntegerModel.ActivityKind[] kinds = new IntegerModel.ActivityKind[structural];
        Arrays.fill(kinds, IntegerModel.ActivityKind.EXECUTION);
        int[] sources = new int[a.length];
        Arrays.fill(sources, -1);
        return new IntegerModel(IntegerModel.resourceSnapshots(keys), keys, variables, structural, kinds, columns,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), b, cost,
                lower.toArray(new BigInteger[0]), uppers.toArray(new BigInteger[0]), deficitCol, sources, infinite, 0);
    }

    private static SearchBudget budget() {
        return new SearchBudget(20000, 200000, 1000000, System.nanoTime() + 10000000000L);
    }

    @Test
    public void jointBatchFloorsOnlyPropagateAcrossRequiredDeliveries() throws Exception {
        // 5T 需要 3 次 2T←3A。A 可以报缺时不应强迫消耗更贵的 20B；必须交付时需 3 批 4A。
        IntegerModel model = model(new BigInteger[][] {
                { BigInteger.valueOf(2), ZERO }, { BigInteger.valueOf(-3), BigInteger.valueOf(4) },
                { ZERO, BigInteger.valueOf(-20) } }, new BigInteger[]{BigInteger.valueOf(5), ZERO, ZERO},
                new boolean[]{true, false, false}, null);
        List<Integer> root = Collections.singletonList(0);
        IntegerSolver.Result local = IntegerSolver.solveProduction(model, root, budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, local.status);
        assertArrayEquals(new BigInteger[]{BigInteger.valueOf(3), ZERO}, local.executions);
        assertEquals(BigInteger.valueOf(9), local.deficits[1]);
        IntegerSolver.Result joint = IntegerSolver.solveProduction(model, root, Arrays.asList(0, 1), budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, joint.status);
        assertArrayEquals(new BigInteger[]{BigInteger.valueOf(3), BigInteger.valueOf(3)}, joint.executions);
        assertEquals(BigInteger.valueOf(60), joint.deficits[2]);
    }

    @Test
    public void jointBatchFloorsAllowMixingProducersWithDifferentYields() throws Exception {
        // 2T 每套消耗 5A，订 3T 强制交付 10A。6A 和 4A 两条路线的最优组合各执行一次。
        IntegerModel model = model(new BigInteger[][] {
                { BigInteger.valueOf(2), ZERO, ZERO },
                { BigInteger.valueOf(-5), BigInteger.valueOf(6), BigInteger.valueOf(4) },
                { ZERO, BigInteger.valueOf(-5), BigInteger.valueOf(-4) } },
                new BigInteger[]{BigInteger.valueOf(3), ZERO, ZERO}, new boolean[]{true, false, false}, null);
        IntegerSolver.Result result = IntegerSolver.solveProduction(model, Collections.singletonList(0),
                Arrays.asList(0, 1), budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertArrayEquals(new BigInteger[]{BigInteger.valueOf(2), ONE, ONE}, result.executions);
        assertArrayEquals(new BigInteger[]{ZERO, ZERO, BigInteger.valueOf(9)}, result.deficits);
    }

    @Test
    public void sharedProducerLowerBoundsUseTheLargestRequiredCountAndRespectTheLimit() throws Exception {
        BigInteger[][] changes = {{BigInteger.valueOf(2), ZERO}, {BigInteger.valueOf(3), ZERO},
                {ONE.negate(), ONE}};
        BigInteger[] demand = {BigInteger.valueOf(5), BigInteger.valueOf(7), ZERO};
        boolean[] delivery = {true, true, false};
        BigInteger[] limits = {BigInteger.valueOf(3), BigInteger.valueOf(4)};
        IntegerModel model = model(changes, demand, delivery, limits);
        IntegerSolver.Result solved = IntegerSolver.solveProduction(model, Arrays.asList(0, 1),
                new SearchBudget(0, 0, 1, Long.MAX_VALUE));
        assertEquals(IntegerSolver.Status.OPTIMAL, solved.status);
        assertTrue(solved.closedForm);
        assertArrayEquals(new BigInteger[]{BigInteger.valueOf(3), BigInteger.valueOf(3)}, solved.executions);
        assertEquals(exhaustive(changes, demand, delivery, limits), solved.objectives);
        assertEquals(solved.objectives, solved.lowerBounds);
    }

    @Test
    public void boundedUpstreamProducerCanStillReportShortage() throws Exception {
        // 一次 T 要两个 A，A 的唯一生产者只能执行一次。零缺料预解失败，仍可交付 T 并报缺一个 A。
        IntegerModel model = model(new BigInteger[][]{{ONE, ZERO}, {BigInteger.valueOf(-2), ONE}},
                new BigInteger[]{ONE, ZERO}, new boolean[]{true, false}, new BigInteger[]{ONE, ONE});
        IntegerSolver.Result result = IntegerSolver.solveProduction(model, Collections.singletonList(0), budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertArrayEquals(new BigInteger[]{ONE, ONE}, result.executions);
        assertArrayEquals(new BigInteger[]{ZERO, ONE}, result.deficits);
    }

    @Test
    public void jointTieBreakMayStopOnlyAfterPrimaryObjectivesClose() throws Exception {
        checkJointTieBreak(false);
        checkJointTieBreak(true);
    }

    private static void checkJointTieBreak(boolean variant) throws Exception {
        IntegerModel model = model(new BigInteger[][]{{BigInteger.valueOf(3), BigInteger.valueOf(4)},
                {ONE.negate(), BigInteger.valueOf(-2)}}, new BigInteger[]{BigInteger.valueOf(11), ZERO},
                new boolean[]{true, false}, null, variant);
        List<Integer> root = Collections.singletonList(0);
        IntegerSolver.Result exact = IntegerSolver.solveProduction(model, root, budget());
        IntegerSolver.Result complete = IntegerSolver.solveProduction(model, root, root, budget(), true);
        assertEquals(IntegerSolver.Status.OPTIMAL, complete.status);
        assertEquals(exact.objectives, complete.objectives);
        SearchBudget limited = new SearchBudget(complete.nodes - 1, 200000, 1000000, Long.MAX_VALUE);
        IntegerSolver.Result candidate = IntegerSolver.solveProduction(model, root, root, limited, true);
        assertEquals(IntegerSolver.Status.FEASIBLE, candidate.status);
        int closed = variant ? 4 : 3;
        assertEquals(exact.objectives.subList(0, closed), candidate.objectives.subList(0, closed));
        if (variant) assertTrue(exact.objectives.get(4).signum() > 0);
        assertTrue(candidate.lowerBounds.isEmpty());
        model.verify(candidate.vector);
        assertThrows(SearchBudget.BudgetException.class, () -> IntegerSolver.solveProduction(model, root, root,
                new SearchBudget(0, 200000, 1000000, Long.MAX_VALUE), true));
    }

    @Test
    public void pendingBranchExhaustionDoesNotReturnAnUnprovenOptimum() throws Exception {
        IntegerModel model = model(new BigInteger[][]{{BigInteger.valueOf(3), BigInteger.valueOf(4)},
                {ONE.negate(), BigInteger.valueOf(-2)}}, new BigInteger[]{BigInteger.valueOf(11), ZERO},
                new boolean[]{true, false}, null);
        List<Integer> root = Collections.singletonList(0);
        SearchBudget limited = new SearchBudget(1000, 5000, 64, Long.MAX_VALUE);
        SearchBudget.BudgetException exhausted = assertThrows(SearchBudget.BudgetException.class,
                () -> IntegerSolver.solveProduction(model, root, limited));
        assertTrue(exhausted.getMessage().contains("待回溯"), exhausted.getMessage());
        assertTrue(limited.nodes() > 1 && limited.pivots() > 0);
        IntegerSolver.Result retry = IntegerSolver.solveProduction(model, root, budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, retry.status);
        assertEquals(BigInteger.valueOf(4), retry.deficits[1]);
    }

    @Test
    public void pendingBranchLimitCountsArraySlotsWithoutSpendingPivotBudget() throws Exception {
        SearchBudget budget = new SearchBudget(2, 3, 128, Long.MAX_VALUE);
        budget.checkPendingCells(128);
        assertThrows(SearchBudget.BudgetException.class, () -> budget.checkPendingCells(129));
        assertEquals(0, budget.pivots());
        assertEquals(0, budget.nodes());
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> budget.checkPendingCells(129));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void productionCutsMatchExhaustiveBatchMixes() throws Exception {
        Random random = new Random(20261214L);
        boolean[] demand = { true, false, false };
        for (int trial = 0; trial < 64; trial++) {
            int amount = 1 + random.nextInt(12);
            BigInteger[][] a = {
                    { BigInteger.valueOf(1 + random.nextInt(7)), BigInteger.valueOf(1 + random.nextInt(7)) },
                    { BigInteger.valueOf(-1 - random.nextInt(8)), ZERO },
                    { ZERO, BigInteger.valueOf(-1 - random.nextInt(8)) } };
            BigInteger[] b = { BigInteger.valueOf(amount), ZERO, ZERO };
            List<BigInteger> best = null;
            for (int x = 0; x <= amount; x++) {
                for (int y = 0; y <= amount; y++) {
                    BigInteger[] counts = { BigInteger.valueOf(x), BigInteger.valueOf(y) };
                    List<BigInteger> candidate = evaluate(a, b, demand, counts);
                    if (candidate.get(1).signum() == 0 && (best == null || compare(candidate, best) < 0)) {
                        best = candidate;
                    }
                }
            }
            IntegerSolver.Result actual = IntegerSolver.solveProduction(model(a, b, demand, null),
                    Collections.singletonList(0), budget());
            assertEquals(IntegerSolver.Status.OPTIMAL, actual.status, actual.reason);
            assertEquals(best, actual.objectives, "trial=" + trial);
        }
    }

    @Test
    public void boundedProductionWithSixColumnsMatchesAllFeasibleVectors() throws Exception {
        Random random = new Random(24122026L);
        boolean[] demand = { true, true, false };
        BigInteger[] upper = { ONE, ONE, ONE, ONE, ONE, ONE };
        int feasible = 0;
        for (int trial = 0; trial < 48; trial++) {
            BigInteger[][] a = new BigInteger[3][upper.length];
            for (int j = 0; j < upper.length; j++) {
                a[0][j] = BigInteger.valueOf(j % 2 == 0 ? 1 + random.nextInt(7) : -random.nextInt(4));
                a[1][j] = BigInteger.valueOf(j % 2 == 1 ? 1 + random.nextInt(7) : -random.nextInt(4));
                a[2][j] = BigInteger.valueOf(-random.nextInt(6));
            }
            BigInteger[] b = { BigInteger.valueOf(1 + random.nextInt(10)),
                    BigInteger.valueOf(1 + random.nextInt(10)), ZERO };
            List<BigInteger> best = null;
            for (int mask = 0; mask < 1 << upper.length; mask++) {
                BigInteger[] counts = new BigInteger[upper.length];
                for (int j = 0; j < counts.length; j++) counts[j] = (mask & (1 << j)) == 0 ? ZERO : ONE;
                List<BigInteger> candidate = evaluate(a, b, demand, counts);
                if (candidate.get(1).signum() == 0 && (best == null || compare(candidate, best) < 0)) best = candidate;
            }
            IntegerModel m = model(a, b, demand, upper);
            IntegerSolver.Result actual = IntegerSolver.solveProduction(m, Arrays.asList(0, 1), budget());
            if (best == null) {
                assertEquals(IntegerSolver.Status.INFEASIBLE, actual.status, "trial=" + trial);
            } else {
                feasible++;
                assertEquals(IntegerSolver.Status.OPTIMAL, actual.status, actual.reason);
                assertEquals(best, actual.objectives, "trial=" + trial);
                m.verify(actual.vector);
            }
        }
        assertTrue(feasible > 0 && feasible < 48);
    }

    @Test
    public void singleActivityRespectsItsBoundAndOtherPositiveRows() throws Exception {
        for (int cap = 0; cap <= 2; cap++) {
            IntegerModel m = model(new BigInteger[][] {{ONE}, {ONE}}, new BigInteger[] {ONE, BigInteger.valueOf(2)},
                    new boolean[] {true, false}, new BigInteger[] {BigInteger.valueOf(cap)});
            IntegerSolver.Result result = IntegerSolver.solveProduction(m, Collections.singletonList(0), budget());
            if (cap == 0) {
                assertEquals(IntegerSolver.Status.INFEASIBLE, result.status);
            } else {
                assertEquals(IntegerSolver.Status.OPTIMAL, result.status);
                assertEquals(BigInteger.valueOf(cap), result.executions[0]);
                assertEquals(BigInteger.valueOf(2 - cap), result.objectives.get(0));
            }
        }
    }

    @Test
    public void arbitraryScaleUsesExactCeilingWithoutDoubleProjection() throws Exception {
        BigInteger demand = ONE.shiftLeft(53).add(ONE);
        IntegerModel model = model(new BigInteger[][] { { BigInteger.valueOf(4) } },
                new BigInteger[] { demand }, new boolean[] { true }, null);
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(0), budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status);
        assertEquals(demand.add(BigInteger.valueOf(3)).divide(BigInteger.valueOf(4)), result.executions[0]);
        assertArrayEquals(new BigInteger[] { ZERO }, result.deficits);
        assertEquals(result.objectives, result.lowerBounds);
    }

    @Test
    public void integerShortageIsSolvedRatherThanRoundedFromFractionalPlan() throws Exception {
        IntegerModel model = model(new BigInteger[][] { { BigInteger.valueOf(2) }, { BigInteger.valueOf(-3) } },
                new BigInteger[] { ONE, BigInteger.valueOf(-2) }, new boolean[] { true, false }, null);
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(0), budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status);
        assertArrayEquals(new BigInteger[] { ONE }, result.executions);
        assertArrayEquals(new BigInteger[] { ZERO, ONE }, result.deficits);
        assertEquals(Arrays.asList(ONE, ZERO, ONE, ZERO, ZERO), result.objectives);
    }

    @Test
    public void branchAndBoundSelectsExactLowerDeficitProducer() throws Exception {
        IntegerModel model = model(new BigInteger[][] {
                { BigInteger.valueOf(2), ONE }, { BigInteger.valueOf(-3), BigInteger.ONE.negate() } },
                new BigInteger[] { ONE, BigInteger.valueOf(-2) }, new boolean[] { true, false }, null);
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(0), budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertArrayEquals(new BigInteger[] { ZERO, ONE }, result.executions);
        assertArrayEquals(new BigInteger[] { ZERO, ZERO }, result.deficits);
    }

    @Test
    public void emitterConsumptionNeverBecomesDeficit() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack emitted = SimulationEnv.block(Blocks.STONE);
        IAEItemStack output = SimulationEnv.block(Blocks.DIRT);
        env.addPattern(new ProcessingPatternBuilder(output).addPreciseInput(2, emitted).build());
        env.addEmitable(emitted);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> demand = new LinkedHashMap<>();
        demand.put(RecursiveCraftingHelper.canon(output), BigInteger.valueOf(5));
        IntegerModel model = IntegerModelBuilder.build(index, Collections.singletonList(output),
                Collections.emptyMap(), demand);
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(0), budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status);
        assertArrayEquals(new BigInteger[] { BigInteger.valueOf(5) }, result.executions);
        for (BigInteger deficit : result.deficits) {
            assertEquals(ZERO, deficit);
        }
    }

    @Test
    public void exhaustedBudgetIsUnresolvedNotAnIntegerOptimum() throws Exception {
        IntegerModel model = model(new BigInteger[][] {
                { BigInteger.valueOf(2), ONE }, { BigInteger.valueOf(-3), BigInteger.ONE.negate() } },
                new BigInteger[] { ONE, BigInteger.valueOf(-2) }, new boolean[] { true, false }, null);
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(0),
                new SearchBudget(0, 100, 1000, System.nanoTime() + 1000000000L));
        assertEquals(IntegerSolver.Status.UNRESOLVED, result.status);
        assertTrue(result.executions == null);
    }





    @Test
    public void randomSmallModelsMatchExhaustiveLexicographicOracle() throws Exception {
        Random random = new Random(20261123L);
        for (int test = 0; test < 128; test++) {
            int patterns = 1 + random.nextInt(3);
            int keys = 1 + random.nextInt(3);
            BigInteger[][] a = new BigInteger[keys][patterns];
            BigInteger[] b = new BigInteger[keys];
            boolean[] demand = new boolean[keys];
            BigInteger[] upper = new BigInteger[patterns];
            for (int row = 0; row < keys; row++) {
                for (int col = 0; col < patterns; col++) {
                    a[row][col] = BigInteger.valueOf(random.nextInt(6) - 2);
                }
                b[row] = BigInteger.valueOf(random.nextInt(7) - 2);
                demand[row] = random.nextBoolean();
            }
            for (int col = 0; col < patterns; col++) {
                upper[col] = BigInteger.valueOf(2 + random.nextInt(2));
            }
            IntegerModel model = model(a, b, demand, upper);
            List<Integer> demandRows = new ArrayList<>();
            for (int row = 0; row < keys; row++) {
                if (demand[row]) {
                    demandRows.add(row);
                }
            }
            IntegerSolver.Result actual = IntegerSolver.solve(model, demandRows, budget());
            assertEquals(IntegerSolver.Status.OPTIMAL, actual.status, "case=" + test + " " + actual.reason);
            assertEquals(exhaustive(a, b, demand, upper), actual.objectives, "case=" + test + " a="
                    + Arrays.deepToString(a) + " b=" + Arrays.toString(b) + " demand=" + Arrays.toString(demand)
                    + " upper=" + Arrays.toString(upper) + " executions=" + Arrays.toString(actual.executions));
        }
    }
}

package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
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

import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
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
                    Collections.emptyMap(), upper == null ? null : upper[col], Collections.emptyMap(), col));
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
    public void interruptedStageIsPresentInOptionalProfile() throws Exception {
        IntegerModel model = model(new BigInteger[][] {
                { BigInteger.valueOf(2), ONE }, { BigInteger.valueOf(-3), BigInteger.ONE.negate() } },
                new BigInteger[] { ONE, BigInteger.valueOf(-2) }, new boolean[] { true, false }, null);
        ImProfile.Solve profile = new ImProfile.Solve();
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(0),
                new SearchBudget(0, 100, 1000, System.nanoTime() + 1000000000L), profile);
        assertEquals(IntegerSolver.Status.UNRESOLVED, result.status);
        assertEquals("BRANCH", profile.kind);
        assertEquals(1, profile.phases.size());
        assertEquals(0, profile.phases.get(0).stage);
        assertTrue(profile.totalNanos >= profile.baseProblemNanos);
        assertTrue(profile.phases.get(0).totalNanos >= 0L);
    }

    @Test
    public void disconnectedComponentsPreserveGlobalLexicographicObjectives() throws Exception {
        IntegerModel model = model(new BigInteger[][] {
                { BigInteger.valueOf(2), ZERO }, { ZERO, BigInteger.valueOf(3) } },
                new BigInteger[] { BigInteger.valueOf(5), BigInteger.valueOf(4) },
                new boolean[] { true, true }, null);
        ImProfile.Solve profile = new ImProfile.Solve();
        IntegerSolver.Result result = IntegerSolver.solve(model, Arrays.asList(0, 1), budget(), profile);
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertEquals("PARTS(2)", profile.kind);
        assertArrayEquals(new BigInteger[] { BigInteger.valueOf(3), BigInteger.valueOf(2) }, result.executions);
        assertArrayEquals(new BigInteger[] { ZERO, ZERO }, result.deficits);
        assertEquals(Arrays.asList(ZERO, ZERO, BigInteger.valueOf(5), BigInteger.valueOf(2), ZERO),
                result.objectives);
    }

    @Test
    public void zeroStructuralColumnIsOptimallyFixedToZero() throws Exception {
        IntegerModel model = model(new BigInteger[][] { { BigInteger.valueOf(2), ZERO } },
                new BigInteger[] { BigInteger.valueOf(5) }, new boolean[] { true }, null);
        ImProfile.Solve profile = new ImProfile.Solve();
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(0), budget(), profile);
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertEquals("PARTS(1)", profile.kind);
        assertArrayEquals(new BigInteger[] { BigInteger.valueOf(3), ZERO }, result.executions);
        assertArrayEquals(new BigInteger[] { ZERO }, result.deficits);
    }

    @Test
    public void foldedConsumptionRowPreservesOriginalObjective() throws Exception {
        BigInteger[][] a = { { ONE, ONE }, { BigInteger.valueOf(-2), ONE.negate() } };
        BigInteger[] rhs = { ONE, ZERO };
        boolean[] demand = { true, false };
        IntegerModel model = model(a, rhs, demand, null);
        ImProfile.Solve profile = new ImProfile.Solve();
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(0), budget(), profile);
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertEquals("BRANCH", profile.kind);
        assertArrayEquals(new BigInteger[] { ZERO, ONE }, result.executions);
        assertArrayEquals(new BigInteger[] { ZERO, ONE }, result.deficits);
        assertEquals(exhaustive(a, rhs, demand, new BigInteger[] { ONE, ONE }), result.objectives);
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

package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/** 阶段 0 行内缺料（implicit deficit）LP 与显式缺料列的等价性。 */
public class ImplicitDeficitLpTest {
    private static final BigInteger ZERO = BigInteger.ZERO;
    private static final BigInteger ONE = BigInteger.ONE;

    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static IAEItemStack key(int row) {
        Block[] available = { Blocks.STONE, Blocks.DIRT, Blocks.COBBLESTONE, Blocks.GRAVEL };
        if (row >= available.length) {
            throw new IllegalArgumentException("测试资源键不足: " + row);
        }
        return SimulationEnv.block(available[row]);
    }

    private static IntegerModel build(BigInteger[][] a, BigInteger[] b, BigInteger[] cost, BigInteger[] upper,
            boolean[] infinite, List<IntegerModel.CoverRow> auxiliary) {
        int rows = a.length;
        int structural = a[0].length;
        List<IAEItemStack> keys = new ArrayList<>();
        for (int row = 0; row < rows; row++) {
            keys.add(RecursiveCraftingHelper.canon(key(row)));
        }
        List<IntegerModel.Variable> variables = new ArrayList<>();
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        List<BigInteger> lower = new ArrayList<>();
        List<BigInteger> uppers = new ArrayList<>();
        for (int col = 0; col < structural; col++) {
            Map<Integer, BigInteger> column = new TreeMap<>();
            for (int row = 0; row < rows; row++) {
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
        int[] deficitCol = new int[rows];
        for (int row = 0; row < rows; row++) {
            deficitCol[row] = columns.size();
            Map<Integer, BigInteger> deficit = new TreeMap<>();
            if (!infinite[row]) {
                deficit.put(row, ONE);
            }
            columns.add(deficit);
            lower.add(ZERO);
            uppers.add(infinite[row] ? ZERO : null);
        }
        IntegerModel.ActivityKind[] kinds = new IntegerModel.ActivityKind[structural];
        Arrays.fill(kinds, IntegerModel.ActivityKind.EXECUTION);
        int[] sources = new int[rows];
        Arrays.fill(sources, -1);
        return new IntegerModel(IntegerModel.resourceSnapshots(keys), keys, variables, structural, kinds, columns,
                Collections.emptyList(), Collections.emptyList(), auxiliary, b, cost, lower.toArray(new BigInteger[0]),
                uppers.toArray(new BigInteger[0]), deficitCol, sources, infinite, 0);
    }

    private static BigInteger[] longs(long... values) {
        BigInteger[] result = new BigInteger[values.length];
        for (int index = 0; index < values.length; index++) {
            result[index] = BigInteger.valueOf(values[index]);
        }
        return result;
    }

    private static BigInteger[] cost(int structural, long[] structuralCost, long[] deficitCost) {
        BigInteger[] result = new BigInteger[structural + deficitCost.length];
        Arrays.fill(result, ZERO);
        for (int col = 0; col < structural; col++) {
            result[col] = BigInteger.valueOf(structuralCost[col]);
        }
        for (int row = 0; row < deficitCost.length; row++) {
            result[structural + row] = BigInteger.valueOf(deficitCost[row]);
        }
        return result;
    }

    private static SearchBudget budget() {
        return new SearchBudget(200000, 2000000, 50000000, System.nanoTime() + 60000000000L);
    }

    private static Rational[] rationals(BigInteger[] values, int width) {
        Rational[] result = new Rational[width];
        for (int col = 0; col < width; col++) {
            result[col] = Rational.of(values[col]);
        }
        return result;
    }

    private static Rational[] rationals(long... values) {
        Rational[] result = new Rational[values.length];
        for (int index = 0; index < values.length; index++) {
            result[index] = Rational.of(BigInteger.valueOf(values[index]));
        }
        return result;
    }

    private static ExactRelaxation.Result implicitSolve(IntegerModel model) throws InterruptedException {
        IntegerSolver.Problem base = IntegerSolver.implicitProblem(model);
        ExactRelaxation.Result result = ExactRelaxation.minimize(base.rows.toArray(new Rational[0][]),
                base.rhs.toArray(new Rational[0]), rationals(model.cost(), base.variables), base.structural,
                base.elasticCosts, budget(), null);
        IntegerSolver.expandImplicit(base, result);
        return result;
    }

    private static ExactRelaxation.Result explicitSolve(IntegerModel model) throws InterruptedException {
        IntegerSolver.Problem base = IntegerSolver.baseProblem(model);
        return ExactRelaxation.minimize(base.rows.toArray(new Rational[0][]), base.rhs.toArray(new Rational[0]),
                rationals(model.cost(), base.variables), base.structural, budget(), null);
    }

    private static ExactRelaxation.Result implicitReoptimize(IntegerModel model, ExactRelaxation.Result parent,
            long[] row, long rhs) throws InterruptedException {
        IntegerSolver.Problem base = IntegerSolver.implicitProblem(model);
        ExactRelaxation.Result child = ExactRelaxation.reoptimize(parent.reoptimization,
                new Rational[][] { rationals(longs(row), base.variables) },
                new Rational[] { Rational.of(BigInteger.valueOf(rhs)) }, budget(), null);
        IntegerSolver.expandImplicit(base, child);
        return child;
    }

    private static ExactRelaxation.Result explicitReoptimize(IntegerModel model, ExactRelaxation.Result parent,
            long[] row, long rhs) throws InterruptedException {
        IntegerSolver.Problem base = IntegerSolver.baseProblem(model);
        return ExactRelaxation.reoptimize(parent.reoptimization,
                new Rational[][] { rationals(longs(row), base.variables) },
                new Rational[] { Rational.of(BigInteger.valueOf(rhs)) }, budget(), null);
    }

    @Test
    public void implicitProblemKeepsStructuralRowsWithoutDeficitColumns() {
        IntegerModel model = build(new BigInteger[][] { { BigInteger.valueOf(2) }, { BigInteger.valueOf(-3) } },
                longs(5, -2), cost(1, new long[] { 1 }, new long[] { 4, 6 }), null,
                new boolean[] { false, false },
                Collections.singletonList(new IntegerModel.CoverRow(Collections.singletonMap(0, ONE), ZERO)));
        IntegerSolver.Problem implicit = IntegerSolver.implicitProblem(model);
        IntegerSolver.Problem explicit = IntegerSolver.baseProblem(model);
        assertEquals(1, implicit.variables);
        assertEquals(3, explicit.variables);
        assertEquals(3, implicit.rows.size());
        assertEquals(3, implicit.elasticCosts.length);
        assertEquals("4", implicit.elasticCosts[0].toString());
        assertEquals("6", implicit.elasticCosts[1].toString());
        assertNull(implicit.elasticCosts[2]);
        assertEquals("2", implicit.rows.get(0)[0].toString());
        assertEquals("2", explicit.rows.get(0)[0].toString());
        assertEquals("1", explicit.rows.get(0)[1].toString());
        assertEquals("1", implicit.rows.get(2)[0].toString());
        assertEquals("1", explicit.rows.get(2)[0].toString());
    }

    @Test
    public void pureDeficitRowPricesAtElasticCostWithStrongDuality() throws Exception {
        IntegerModel model = build(new BigInteger[][] { { ZERO } }, longs(5),
                cost(1, new long[] { 0 }, new long[] { 3 }), null, new boolean[] { false }, Collections.emptyList());
        ExactRelaxation.Result implicit = implicitSolve(model);
        assertEquals(ExactRelaxation.Status.OPTIMAL, implicit.status, implicit.reason);
        assertEquals("15", implicit.objective.toString());
        assertEquals("3", implicit.dual[0].toString());
        assertEquals("0", implicit.vector[0].toString());
        assertEquals(2, implicit.vector.length);
        assertEquals("5", implicit.vector[1].toString());
        assertEquals("0", implicit.reducedCosts[1].toString());
        ExactRelaxation.Result explicit = explicitSolve(model);
        assertEquals(ExactRelaxation.Status.OPTIMAL, explicit.status, explicit.reason);
        assertEquals(explicit.objective.toString(), implicit.objective.toString());
        assertEquals("3", explicit.dual[0].toString());
        assertEquals("5", explicit.vector[1].toString());
    }

    @Test
    public void infiniteSupplyRowNeverEntersTheReducedLp() throws Exception {
        IntegerModel model = build(new BigInteger[][] { { BigInteger.valueOf(2) }, { ZERO } }, longs(7, 0),
                cost(1, new long[] { 1 }, new long[] { 2, 0 }), null, new boolean[] { false, true },
                Collections.emptyList());
        IntegerSolver.Problem implicit = IntegerSolver.implicitProblem(model);
        assertEquals(1, implicit.rows.size());
        assertEquals(1, implicit.sourceRows.length);
        ExactRelaxation.Result implicitResult = implicitSolve(model);
        ExactRelaxation.Result explicitResult = explicitSolve(model);
        assertEquals(ExactRelaxation.Status.OPTIMAL, implicitResult.status, implicitResult.reason);
        assertEquals(explicitResult.objective.toString(), implicitResult.objective.toString());
        assertEquals("0", implicitResult.vector[2].toString());
        IntegerSolver.Bounds bounds = IntegerSolver.rootBounds(model, model.columns.size());
        List<Rational[]> boundRows = new ArrayList<>();
        List<Rational> boundRhs = new ArrayList<>();
        IntegerSolver.appendBounds(boundRows, boundRhs, bounds, implicit.variables);
        for (Rational[] row : boundRows) {
            assertEquals(implicit.variables, row.length);
        }
        assertEquals(boundRows.size(), boundRhs.size());
    }

    @Test
    public void zeroRhsAndDegenerateRowsStayCertified() throws Exception {
        IntegerModel model = build(new BigInteger[][] {
                { BigInteger.valueOf(2), ZERO }, { ZERO, BigInteger.valueOf(3) }, { ZERO, ZERO } },
                longs(5, 0, 0), cost(2, new long[] { 1, 1 }, new long[] { 2, 2, 2 }), null,
                new boolean[] { false, false, false },
                Collections.singletonList(new IntegerModel.CoverRow(Collections.singletonMap(1, ONE), ZERO)));
        ExactRelaxation.Result implicit = implicitSolve(model);
        ExactRelaxation.Result explicit = explicitSolve(model);
        assertEquals(ExactRelaxation.Status.OPTIMAL, implicit.status, implicit.reason);
        assertEquals(explicit.objective.toString(), implicit.objective.toString());
        assertEquals("5/2", implicit.objective.toString());
    }

    @Test
    public void reoptimizedChildUsesReducedRowWidth() throws Exception {
        IntegerModel model = build(new BigInteger[][] { { BigInteger.valueOf(2), ONE } },
                longs(5), cost(2, new long[] { 1, 2 }, new long[] { 4 }), null, new boolean[] { false },
                Collections.emptyList());
        ExactRelaxation.Result implicitRoot = implicitSolve(model);
        ExactRelaxation.Result explicitRoot = explicitSolve(model);
        assertEquals(explicitRoot.objective.toString(), implicitRoot.objective.toString());
        IntegerSolver.Problem base = IntegerSolver.implicitProblem(model);
        ExactRelaxation.Result implicitChild = implicitReoptimize(model, implicitRoot, new long[] { 1, 0 }, 1);
        ExactRelaxation.Result explicitChild = explicitReoptimize(model, explicitRoot, new long[] { 1, 0, 0 }, 1);
        assertEquals(ExactRelaxation.Status.OPTIMAL, implicitChild.status, implicitChild.reason);
        assertEquals(explicitChild.objective.toString(), implicitChild.objective.toString());
        assertEquals(model.columns.size(), implicitChild.vector.length);
        assertEquals(base.variables, implicitChild.reoptimization.n);
    }

    @Test
    public void contradictoryAppendedRowStaysInfeasibleWithImplicitDeficits() throws Exception {
        IntegerModel model = build(new BigInteger[][] { { ZERO } }, longs(0),
                cost(1, new long[] { 0 }, new long[] { 5 }), null, new boolean[] { false }, Collections.emptyList());
        ExactRelaxation.Result root = implicitSolve(model);
        assertEquals(ExactRelaxation.Status.OPTIMAL, root.status, root.reason);
        ExactRelaxation.Result down = implicitReoptimize(model, root, new long[] { 1 }, 3);
        assertEquals(ExactRelaxation.Status.OPTIMAL, down.status, down.reason);
        ExactRelaxation.Result conflict = implicitReoptimize(model, down, new long[] { -1 }, -2);
        assertEquals(ExactRelaxation.Status.INFEASIBLE, conflict.status, conflict.reason);
    }

    @Test
    public void periodicLuRefactorKeepsElasticCertificate() throws Exception {
        int size = 12;
        Rational[][] cover = new Rational[size][size];
        Rational[][] explicitCover = new Rational[size][size * 2];
        Rational[] rhs = new Rational[size];
        Rational[] cost = new Rational[size];
        Rational[] elastic = new Rational[size];
        Rational[] explicitCost = new Rational[size * 2];
        for (int row = 0; row < size; row++) {
            for (int col = 0; col < size; col++) {
                cover[row][col] = col == row || col == (row + 1) % size ? Rational.ONE : Rational.ZERO;
            }
            System.arraycopy(cover[row], 0, explicitCover[row], 0, size);
            for (int col = 0; col < size; col++) {
                explicitCover[row][size + col] = col == row ? Rational.ONE : Rational.ZERO;
            }
            rhs[row] = Rational.ONE;
            cost[row] = Rational.ONE;
            elastic[row] = Rational.of(BigInteger.valueOf(3));
        }
        for (int col = 0; col < size; col++) {
            explicitCost[col] = Rational.ONE;
            explicitCost[size + col] = Rational.of(BigInteger.valueOf(3));
        }
        ExactRelaxation.Result explicit = ExactRelaxation.minimize(explicitCover, rhs, explicitCost, size, budget(),
                null);
        SearchBudget implicitBudget = budget();
        ExactRelaxation.Result implicit = ExactRelaxation.minimize(cover, rhs, cost, size, elastic, implicitBudget,
                null);
        assertEquals(ExactRelaxation.Status.OPTIMAL, explicit.status, explicit.reason);
        assertEquals(ExactRelaxation.Status.OPTIMAL, implicit.status, implicit.reason);
        assertEquals(explicit.objective.toString(), implicit.objective.toString());
        assertEquals("6", implicit.objective.toString());
        assertTrue(implicitBudget.pivots() > 8);
    }

    @Test
    public void randomModelsMatchExplicitDeficitColumns() throws Exception {
        Random random = new Random(20261128L);
        for (int test = 0; test < 96; test++) {
            int rows = 1 + random.nextInt(4);
            int structural = 1 + random.nextInt(4);
            BigInteger[][] a = new BigInteger[rows][structural];
            BigInteger[] b = new BigInteger[rows];
            BigInteger[] upper = new BigInteger[structural];
            long[] structuralCost = new long[structural];
            long[] deficitCost = new long[rows];
            boolean[] infinite = new boolean[rows];
            for (int row = 0; row < rows; row++) {
                for (int col = 0; col < structural; col++) {
                    a[row][col] = BigInteger.valueOf(random.nextInt(6) - 2);
                }
                b[row] = BigInteger.valueOf(random.nextInt(5) - 1);
                deficitCost[row] = 1 + random.nextInt(3);
                infinite[row] = random.nextInt(7) == 0;
                if (infinite[row]) {
                    b[row] = ZERO;
                    deficitCost[row] = 0;
                }
            }
            for (int col = 0; col < structural; col++) {
                upper[col] = BigInteger.valueOf(2 + random.nextInt(3));
                structuralCost[col] = random.nextInt(3);
            }
            List<IntegerModel.CoverRow> auxiliary = new ArrayList<>();
            for (int extra = 0; extra < random.nextInt(2); extra++) {
                Map<Integer, BigInteger> coefficients = new TreeMap<>();
                for (int col = 0; col < structural; col++) {
                    BigInteger value = BigInteger.valueOf(random.nextInt(5) - 2);
                    if (value.signum() != 0) {
                        coefficients.put(col, value);
                    }
                }
                auxiliary.add(new IntegerModel.CoverRow(coefficients, ZERO));
            }
            IntegerModel model = build(a, b, cost(structural, structuralCost, deficitCost), upper, infinite,
                    auxiliary);
            ExactRelaxation.Result implicit = implicitSolve(model);
            ExactRelaxation.Result explicit = explicitSolve(model);
            assertEquals(ExactRelaxation.Status.OPTIMAL, explicit.status, "explicit case=" + test);
            assertEquals(ExactRelaxation.Status.OPTIMAL, implicit.status,
                    "implicit case=" + test + " " + implicit.reason);
            assertEquals(explicit.objective.toString(), implicit.objective.toString(), "case=" + test + " a="
                    + Arrays.deepToString(a) + " b=" + Arrays.toString(b) + " deficit="
                    + Arrays.toString(deficitCost));
        }
    }

    private static List<BigInteger> exhaustive(BigInteger[][] a, BigInteger[] b, boolean[] demand,
            BigInteger[] upper, BigInteger[] cost) {
        int structural = upper.length;
        int[] digits = new int[structural];
        List<BigInteger> best = null;
        while (true) {
            BigInteger[] counts = new BigInteger[digits.length];
            for (int col = 0; col < digits.length; col++) {
                counts[col] = BigInteger.valueOf(digits[col]);
            }
            List<BigInteger> candidate = evaluate(a, b, demand, counts, cost, structural);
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
            BigInteger[] counts, BigInteger[] cost, int structural) {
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
            total = total.add(deficit.multiply(cost[structural + row]));
            if (demand[row]) {
                root = root.add(deficit);
            }
        }
        for (int col = 0; col < counts.length; col++) {
            total = total.add(cost[col].multiply(counts[col]));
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

    @Test
    public void branchSearchWithImplicitStageZeroMatchesExhaustiveOracle() throws Exception {
        Random random = new Random(20261129L);
        for (int test = 0; test < 48; test++) {
            BigInteger[][] a = {
                    { BigInteger.valueOf(2 + random.nextInt(2)), BigInteger.valueOf(-1 - random.nextInt(2)) },
                    { BigInteger.valueOf(-1 - random.nextInt(2)), BigInteger.valueOf(2 + random.nextInt(2)) } };
            BigInteger[] b = { BigInteger.valueOf(random.nextInt(5)), BigInteger.valueOf(random.nextInt(5)) };
            boolean[] demand = { random.nextBoolean(), random.nextBoolean() };
            BigInteger[] upper = { BigInteger.valueOf(2 + random.nextInt(2)),
                    BigInteger.valueOf(2 + random.nextInt(2)) };
            long[] structuralCost = { 1 + random.nextInt(2), random.nextInt(2) };
            long[] deficitCost = { 1 + random.nextInt(3), 1 + random.nextInt(3) };
            BigInteger[] fullCost = cost(2, structuralCost, deficitCost);
            IntegerModel model = build(a, b, fullCost, upper, new boolean[] { false, false }, Collections.emptyList());
            List<Integer> demandRows = new ArrayList<>();
            for (int row = 0; row < demand.length; row++) {
                if (demand[row]) {
                    demandRows.add(row);
                }
            }
            List<BigInteger> oracle = exhaustive(a, b, demand, upper, fullCost);
            IntegerSolver.Result actual = IntegerSolver.solve(model, demandRows, budget());
            assertEquals(IntegerSolver.Status.OPTIMAL, actual.status, "case=" + test + " " + actual.reason);
            assertEquals(oracle, actual.objectives, "case=" + test + " a=" + Arrays.deepToString(a) + " b="
                    + Arrays.toString(b) + " demand=" + Arrays.toString(demand) + " upper="
                    + Arrays.toString(upper));
            model.verify(actual.vector);
            ImProfile.Solve profile = new ImProfile.Solve();
            IntegerSolver.Result reduced = IntegerSolver.solveTransformed(model, demandRows, budget(), profile, false,
                    false);
            assertEquals(IntegerSolver.Status.OPTIMAL, reduced.status, "reduced case=" + test + " " + reduced.reason);
            assertEquals(oracle, reduced.objectives, "reduced case=" + test + " a=" + Arrays.deepToString(a) + " b="
                    + Arrays.toString(b) + " demand=" + Arrays.toString(demand) + " upper="
                    + Arrays.toString(upper));
            model.verify(reduced.vector);
            assertEquals("BRANCH", profile.kind, "case=" + test);
            assertTrue(profile.phases.get(0).implicitDeficits, "case=" + test);
        }
    }

    /**
     * 随机用例 20261129#15 的固定回归：阶段 0 有 8 成本的两个最优解 (0,0) 与 (1,1)，
     * 阶段 1 必须取根缺料 0 的 (1,1)。曾因阶段 0 成本下界被拿去和阶段 1 incumbent 比较而错判为 [8,1,0,0,0]。
     */
    @Test
    public void stageOneKeepsBetterRootDeficitOfEqualStageZeroCost() throws Exception {
        BigInteger[][] a = { { BigInteger.valueOf(3), BigInteger.valueOf(-2) },
                { BigInteger.valueOf(-2), BigInteger.valueOf(2) } };
        BigInteger[] b = { ONE, BigInteger.valueOf(3) };
        boolean[] demand = { true, false };
        BigInteger[] upper = { BigInteger.valueOf(3), BigInteger.valueOf(3) };
        BigInteger[] fullCost = cost(2, new long[] { 2, 0 }, new long[] { 2, 2 });
        IntegerModel model = build(a, b, fullCost, upper, new boolean[] { false, false }, Collections.emptyList());
        List<Integer> demandRows = Collections.singletonList(0);
        List<BigInteger> oracle = Arrays.asList(BigInteger.valueOf(8), ZERO, BigInteger.valueOf(2), ONE, ZERO);
        assertEquals(oracle, exhaustive(a, b, demand, upper, fullCost));

        ImProfile.Solve profile = new ImProfile.Solve();
        IntegerSolver.Result reduced = IntegerSolver.solveTransformed(model, demandRows, budget(), profile, false,
                false);
        assertEquals(IntegerSolver.Status.OPTIMAL, reduced.status, reduced.reason);
        assertEquals(oracle, reduced.objectives, "阶段 1 不得沿用阶段 0 成本下界剪枝");
        model.verify(reduced.vector);

        IntegerSolver.Result direct = IntegerSolver.solve(model, demandRows, budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, direct.status, direct.reason);
        assertEquals(oracle, direct.objectives);
    }

    @Test
    public void uniformDemandReducedPathMatchesExhaustiveOracle() throws Exception {
        Random random = new Random(20261130L);
        for (int test = 0; test < 32; test++) {
            BigInteger[][] a = {
                    { BigInteger.valueOf(2 + random.nextInt(2)), BigInteger.valueOf(-1 - random.nextInt(2)) },
                    { BigInteger.valueOf(-1 - random.nextInt(2)), BigInteger.valueOf(2 + random.nextInt(2)) } };
            BigInteger[] b = { BigInteger.valueOf(random.nextInt(5)), BigInteger.valueOf(random.nextInt(5)) };
            boolean[] demand = { true, true };
            BigInteger[] upper = { BigInteger.valueOf(2 + random.nextInt(2)),
                    BigInteger.valueOf(2 + random.nextInt(2)) };
            long[] deficitCost = { 1 + random.nextInt(3), 1 + random.nextInt(3) };
            BigInteger[] fullCost = cost(2, new long[] { 0, 0 }, deficitCost);
            IntegerModel model = build(a, b, fullCost, upper, new boolean[] { false, false }, Collections.emptyList());
            List<Integer> demandRows = Arrays.asList(0, 1);
            List<BigInteger> oracle = exhaustive(a, b, demand, upper, fullCost);
            ImProfile.Solve profile = new ImProfile.Solve();
            IntegerSolver.Result reduced = IntegerSolver.solveTransformed(model, demandRows, budget(), profile, false,
                    false);
            assertEquals(IntegerSolver.Status.OPTIMAL, reduced.status, "case=" + test + " " + reduced.reason);
            assertEquals(oracle, reduced.objectives, "case=" + test + " a=" + Arrays.deepToString(a) + " b="
                    + Arrays.toString(b) + " upper=" + Arrays.toString(upper));
            model.verify(reduced.vector);
            assertEquals("BRANCH", profile.kind, "case=" + test);
            assertTrue(profile.phases.get(0).implicitDeficits, "case=" + test);
        }
    }
}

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
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.ImTestSupport;

public class ZeroDeficitSubstitutionTest {
    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    @Test
    public void multiRoundChainsMatchEverySmallIntegerAssignment() throws Exception {
        for (int links = 1; links <= 4; links++) {
            for (long demand = 1; demand <= 2; demand++) {
                for (boolean zero : new boolean[] { false, true }) {
                    IntegerModel model = chain(links, BigInteger.valueOf(demand), zero);
                    ZeroDeficitSubstitution.Transformation transformation = ZeroDeficitSubstitution.apply(model,
                            budget());
                    assertEquals(links, transformation.eliminated);
                    BigInteger[] reduced = new BigInteger[transformation.model.variables.size()];
                    Arrays.fill(reduced, BigInteger.valueOf(demand));
                    transformation.model.verify(transformation.model.complete(reduced));
                    model.verify(model.complete(transformation.restore(reduced)));
                    ImProfile.Solve profile = new ImProfile.Solve();
                    IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(links), budget(),
                            profile);
                    assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
                    assertEquals(exhaustive(model, links), result.objectives,
                            "links=" + links + " demand=" + demand + " zero=" + zero + " executions="
                                    + Arrays.toString(result.executions) + " deficits=" + Arrays.toString(result.deficits)
                                    + " outcome=" + profile.zeroSubstitutionOutcome);
                    assertEquals(zero, profile.zeroSubstitutionAccepted);
                    assertEquals(links, profile.zeroSubstitutionColumns);
                    model.verify(result.vector);
                }
            }
        }
    }

    @Test
    public void externalDeficitCostFoldRestoresOriginalMissingVector() throws Exception {
        IntegerModel model = IntegerSolverTest.model(new BigInteger[][] { { BigInteger.ONE }, { BigInteger.ONE.negate() } },
                new BigInteger[] { BigInteger.ONE, BigInteger.ZERO }, new boolean[] { true, false }, null);
        ExternalDeficitElimination.Transformation transformation = ExternalDeficitElimination.apply(model,
                Collections.singletonList(0), budget());
        assertEquals(1, transformation.eliminated);
        assertEquals(Collections.singletonList(0), transformation.demands(Collections.singletonList(0)));
        assertEquals(BigInteger.ONE, LocalIntegerBounds.create(transformation.model)
                .evaluate(IntegerSolver.rootBounds(transformation.model, transformation.model.columns.size()), budget()));
        List<BigInteger> optimum = null;
        for (int count = 0; count <= 2; count++) {
            List<BigInteger> objectives = IntegerSolver.evaluateObjectives(model, new boolean[] { true, false },
                    model.complete(new BigInteger[] { BigInteger.valueOf(count) }));
            assertEquals(objectives, IntegerSolver.evaluateObjectives(transformation.model, new boolean[] { true },
                    transformation.model.complete(new BigInteger[] { BigInteger.valueOf(count) })));
            if (optimum == null || compare(objectives, optimum) < 0) {
                optimum = objectives;
            }
        }
        ImProfile.Solve profile = new ImProfile.Solve();
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(0), budget(), profile);
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertEquals(optimum, result.objectives);
        assertEquals(BigInteger.ONE, result.deficits[1]);
        assertEquals(1, profile.externalEliminatedRows);
        model.verify(result.vector);
    }

    @Test
    public void externalFoldedChainStillOptimizesRootDeficit() throws Exception {
        IntegerModel original = chain(1, BigInteger.ONE, false);
        ExternalDeficitElimination.Transformation transformation = ExternalDeficitElimination.apply(original,
                Collections.singletonList(1), budget());
        IntegerSolver.Result direct = IntegerSolver.solveTransformed(transformation.model,
                transformation.demands(Collections.singletonList(1)), budget(), null, false, false);
        assertEquals(IntegerSolver.Status.OPTIMAL, direct.status, direct.reason);
        assertEquals(BigInteger.ZERO, direct.objectives.get(1));
        assertEquals(BigInteger.ONE, direct.objectives.get(2));
        original.verify(original.complete(direct.executions));
    }

    @Test
    public void localIntegerBoundPrunesMultiActivitySearch() throws Exception {
        IntegerModel source = chain(1, BigInteger.ONE, false);
        List<Map<Integer, BigInteger>> columns = new ArrayList<>(source.columns);
        Map<Integer, BigInteger> consumer = new TreeMap<>(columns.get(1));
        consumer.put(2, BigInteger.ONE.negate());
        columns.set(1, consumer);
        List<IntegerModel.Variable> variables = new ArrayList<>();
        for (IntegerModel.Variable variable : source.variables) {
            variables.add(new IntegerModel.Variable(variable.pattern, variable.variantInputs, null,
                    variable.externalInputs, variable.rank, variable.activationInputs));
        }
        BigInteger[] upper = source.upper();
        upper[0] = upper[1] = null;
        IntegerModel.ActivityKind[] kinds = { IntegerModel.ActivityKind.EXECUTION, IntegerModel.ActivityKind.EXECUTION };
        IntegerModel original = new IntegerModel(source.resources, source.keys, variables, source.structuralColumns,
                kinds, columns, source.activityLinks, source.seedActivations, source.auxiliaryRows, source.b(),
                source.cost(), source.lower(), upper, source.deficitCol(), source.sourceCol(), source.infiniteSupply(),
                source.rawRows);
        ExternalDeficitElimination.Transformation transformation = ExternalDeficitElimination.apply(original,
                Collections.singletonList(1), budget());
        ImProfile.Solve profile = new ImProfile.Solve();
        IntegerSolver.Result direct = IntegerSolver.solveTransformed(transformation.model,
                transformation.demands(Collections.singletonList(1)), budget(), profile, false, false);
        assertEquals(IntegerSolver.Status.OPTIMAL, direct.status, direct.reason);
        assertEquals(BigInteger.ONE, direct.objectives.get(0));
        assertTrue(profile.phases.stream().anyMatch(phase -> phase.localIntegerPrunes > 0));
        original.verify(original.complete(direct.executions));
    }

    @Test
    public void integralRatioScalesProducerRestorationAndResources() throws Exception {
        IntegerModel source = chain(1, BigInteger.ONE, true);
        List<Map<Integer, BigInteger>> columns = new ArrayList<>(source.columns);
        columns.set(1, map(1, BigInteger.ONE, 0, BigInteger.valueOf(-2)));
        BigInteger[] rhs = source.b();
        rhs[2] = BigInteger.valueOf(-2);
        IntegerModel.ActivityKind[] kinds = { IntegerModel.ActivityKind.EXECUTION, IntegerModel.ActivityKind.EXECUTION };
        IntegerModel model = new IntegerModel(source.resources, source.keys, source.variables, source.structuralColumns,
                kinds, columns, source.activityLinks, source.seedActivations, source.auxiliaryRows, rhs, source.cost(),
                source.lower(), source.upper(), source.deficitCol(), source.sourceCol(), source.infiniteSupply(),
                source.rawRows);
        ZeroDeficitSubstitution.Transformation transformation = ZeroDeficitSubstitution.apply(model, budget());
        assertEquals(1, transformation.eliminated);
        BigInteger[] restored = transformation.restore(new BigInteger[] { BigInteger.ONE });
        assertEquals(BigInteger.valueOf(2), restored[0]);
        assertEquals(BigInteger.ONE, restored[1]);
        model.verify(model.complete(restored));
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(1), budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertEquals(BigInteger.ZERO, result.objectives.get(0));
        model.verify(result.vector);
    }

    @Test
    public void fixedIntermediateDemandRestoresProducerOffset() throws Exception {
        IntegerModel source = chain(1, BigInteger.ONE, true);
        BigInteger[] rhs = source.b();
        rhs[0] = BigInteger.ONE;
        rhs[2] = BigInteger.valueOf(-2);
        IntegerModel.ActivityKind[] kinds = { IntegerModel.ActivityKind.EXECUTION, IntegerModel.ActivityKind.EXECUTION };
        List<IntegerModel.Variable> variables = new ArrayList<>();
        for (IntegerModel.Variable variable : source.variables) {
            variables.add(new IntegerModel.Variable(variable.pattern, variable.variantInputs, null,
                    variable.externalInputs, variable.rank, variable.activationInputs));
        }
        BigInteger[] upper = source.upper();
        upper[0] = upper[1] = null;
        IntegerModel model = new IntegerModel(source.resources, source.keys, variables, source.structuralColumns,
                kinds, source.columns, source.activityLinks, source.seedActivations, source.auxiliaryRows, rhs,
                source.cost(), source.lower(), upper, source.deficitCol(), source.sourceCol(),
                source.infiniteSupply(), source.rawRows);
        ZeroDeficitSubstitution.Transformation transformation = ZeroDeficitSubstitution.apply(model, budget());
        assertEquals(1, transformation.eliminated);
        BigInteger[] restored = transformation.restore(new BigInteger[] { BigInteger.ONE });
        assertEquals(BigInteger.valueOf(2), restored[0]);
        assertEquals(BigInteger.ONE, restored[1]);
        model.verify(model.complete(restored));
        ImProfile.Solve profile = new ImProfile.Solve();
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(1), budget(), profile);
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertEquals(BigInteger.ZERO, result.objectives.get(0));
        assertTrue(profile.zeroSubstitutionAccepted);
        model.verify(result.vector);
    }

    @Test
    public void linkedEqualityEliminationMatchesOriginalOracle() throws Exception {
        IntegerModel model = linkedChain();
        IntegerModel reduced = LinkedOutputElimination.apply(model);
        assertEquals(2, reduced.variables.size());
        assertEquals(2, reduced.structuralColumns);
        assertEquals(0, reduced.activityLinks.size());
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(1), budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertEquals(exhaustive(model, 1), result.objectives);
        model.verify(result.vector);
    }

    @Test
    public void linkedOutputProducerIsNotCollapsed() throws Exception {
        IntegerModel model = linkedChain();
        assertNull(ZeroDeficitSubstitution.apply(model, budget()));
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(1), budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        model.verify(result.vector);
        for (BigInteger deficit : result.deficits) {
            assertEquals(BigInteger.ZERO, deficit);
        }
    }

    @Test
    public void producerSeedAndAuxiliaryConstraintsRejectSubstitution() throws Exception {
        List<IAEItemStack> keys = keys(3);
        List<IntegerModel.Variable> variables = new ArrayList<>();
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        for (int col = 0; col < 2; col++) {
            variables.add(new IntegerModel.Variable(Mockito.mock(ICraftingPatternDetails.class), Collections.emptyMap(),
                    null, Collections.emptyMap(), col));
        }
        columns.add(map(0, BigInteger.ONE, 2, BigInteger.ONE.negate()));
        columns.add(map(1, BigInteger.ONE, 0, BigInteger.ONE.negate()));
        columns.add(Collections.emptyMap());
        columns.add(Collections.singletonMap(2, BigInteger.ONE));
        int structural = columns.size();
        for (int row = 0; row < 3; row++) {
            columns.add(Collections.singletonMap(row, BigInteger.ONE));
        }
        IntegerModel.ActivityKind[] kinds = { IntegerModel.ActivityKind.EXECUTION, IntegerModel.ActivityKind.EXECUTION,
                IntegerModel.ActivityKind.SEED_ACTIVATION, IntegerModel.ActivityKind.INVENTORY_SOURCE };
        BigInteger[] lower = new BigInteger[7];
        BigInteger[] upper = new BigInteger[7];
        Arrays.fill(lower, BigInteger.ZERO);
        upper[2] = BigInteger.ONE;
        upper[3] = BigInteger.valueOf(5);
        BigInteger[] cost = new BigInteger[7];
        Arrays.fill(cost, BigInteger.ZERO);
        cost[4] = cost[5] = cost[6] = BigInteger.ONE;
        Map<Integer, BigInteger> activation = new TreeMap<>();
        activation.put(0, BigInteger.ONE);
        activation.put(2, BigInteger.ONE.negate());
        Map<Integer, BigInteger> stock = new TreeMap<>();
        stock.put(3, BigInteger.ONE);
        stock.put(2, BigInteger.ONE.negate());
        IntegerModel model = new IntegerModel(IntegerModel.resourceSnapshots(keys), keys, variables, structural, kinds,
                columns, Collections.emptyList(),
                Collections.singletonList(new IntegerModel.SeedActivation(0, 2, 2, BigInteger.ONE)),
                Arrays.asList(new IntegerModel.CoverRow(activation, BigInteger.ZERO),
                        new IntegerModel.CoverRow(stock, BigInteger.ZERO)),
                new BigInteger[] { BigInteger.ZERO, BigInteger.ONE, BigInteger.ZERO }, cost, lower, upper,
                new int[] { 4, 5, 6 }, new int[] { -1, -1, 3 }, new boolean[3], 0);
        assertNull(ZeroDeficitSubstitution.apply(model, budget()));
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(1), budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        model.verify(result.vector);
    }

    private static IntegerModel linkedChain() {
        IntegerModel source = chain(1, BigInteger.ONE, true);
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        columns.add(source.columns.get(0));
        columns.add(source.columns.get(1));
        columns.add(Collections.singletonMap(2, BigInteger.ONE));
        for (int row = 0; row < 3; row++) {
            columns.add(Collections.singletonMap(row, BigInteger.ONE));
        }
        IntegerModel.ActivityKind[] kinds = { IntegerModel.ActivityKind.EXECUTION, IntegerModel.ActivityKind.EXECUTION,
                IntegerModel.ActivityKind.LINKED_OUTPUT };
        BigInteger[] lower = new BigInteger[6];
        BigInteger[] upper = new BigInteger[6];
        Arrays.fill(lower, BigInteger.ZERO);
        upper[0] = upper[1] = BigInteger.valueOf(2);
        BigInteger[] cost = new BigInteger[6];
        Arrays.fill(cost, BigInteger.ZERO);
        cost[3] = cost[4] = cost[5] = BigInteger.ONE;
        Map<Integer, BigInteger> forward = new TreeMap<>();
        forward.put(0, BigInteger.ONE);
        forward.put(2, BigInteger.ONE.negate());
        Map<Integer, BigInteger> reverse = new TreeMap<>();
        reverse.put(0, BigInteger.ONE.negate());
        reverse.put(2, BigInteger.ONE);
        return new IntegerModel(source.resources, source.keys, source.variables, 3, kinds, columns,
                Collections.singletonList(new IntegerModel.ActivityLink(0, 2)), Collections.emptyList(),
                Collections.singletonList(new IntegerModel.CoverRow(forward, BigInteger.ZERO, reverse)), source.b(), cost,
                lower, upper, new int[] { 3, 4, 5 }, new int[] { -1, -1, -1 }, new boolean[3], 0);
    }

    private static IntegerModel chain(int links, BigInteger demand, boolean zero) {
        int rows = links + 2;
        List<IAEItemStack> keys = keys(rows);
        List<IntegerModel.Variable> variables = new ArrayList<>();
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        BigInteger[] lower = new BigInteger[rows + links + 1];
        BigInteger[] upper = new BigInteger[rows + links + 1];
        for (int col = 0; col <= links; col++) {
            variables.add(new IntegerModel.Variable(Mockito.mock(ICraftingPatternDetails.class), Collections.emptyMap(),
                    BigInteger.valueOf(2), Collections.emptyMap(), col));
            Map<Integer, BigInteger> column = new TreeMap<>();
            column.put(col, BigInteger.ONE);
            if (col == 0) {
                column.put(rows - 1, BigInteger.ONE.negate());
            } else {
                column.put(col - 1, BigInteger.ONE.negate());
            }
            columns.add(column);
            lower[col] = BigInteger.ZERO;
            upper[col] = BigInteger.valueOf(2);
        }
        int structural = columns.size();
        int[] deficits = new int[rows];
        BigInteger[] cost = new BigInteger[rows + structural];
        Arrays.fill(cost, BigInteger.ZERO);
        BigInteger[] rhs = new BigInteger[rows];
        Arrays.fill(rhs, BigInteger.ZERO);
        rhs[links] = demand;
        rhs[rows - 1] = zero ? demand.negate() : BigInteger.ZERO;
        for (int row = 0; row < rows; row++) {
            deficits[row] = columns.size();
            columns.add(Collections.singletonMap(row, BigInteger.ONE));
            lower[structural + row] = BigInteger.ZERO;
            cost[structural + row] = BigInteger.ONE;
        }
        IntegerModel.ActivityKind[] kinds = new IntegerModel.ActivityKind[structural];
        Arrays.fill(kinds, IntegerModel.ActivityKind.EXECUTION);
        int[] sources = new int[rows];
        Arrays.fill(sources, -1);
        return new IntegerModel(IntegerModel.resourceSnapshots(keys), keys, variables, structural, kinds, columns,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), rhs, cost, lower, upper,
                deficits, sources, new boolean[rows], 0);
    }

    private static List<BigInteger> exhaustive(IntegerModel model, int links) {
        int variables = links + 1;
        int[] digits = new int[variables];
        boolean[] demand = new boolean[model.keys.size()];
        demand[links] = true;
        List<BigInteger> best = null;
        while (true) {
            BigInteger[] executions = new BigInteger[variables];
            for (int col = 0; col < variables; col++) {
                executions[col] = BigInteger.valueOf(digits[col]);
            }
            List<BigInteger> current = IntegerSolver.evaluateObjectives(model, demand, model.complete(executions));
            if (best == null || compare(current, best) < 0) {
                best = current;
            }
            int at = variables - 1;
            while (at >= 0) {
                digits[at]++;
                if (digits[at] <= 2) {
                    break;
                }
                digits[at--] = 0;
            }
            if (at < 0) {
                return best;
            }
        }
    }

    private static List<IAEItemStack> keys(int size) {
        List<IAEItemStack> result = new ArrayList<>();
        for (int index = 0; index < size; index++) {
            result.add(RecursiveCraftingHelper.canon(ImTestSupport.key(index)));
        }
        return result;
    }

    private static Map<Integer, BigInteger> map(int firstRow, BigInteger first, int secondRow, BigInteger second) {
        Map<Integer, BigInteger> result = new TreeMap<>();
        result.put(firstRow, first);
        result.put(secondRow, second);
        return result;
    }

    private static int compare(List<BigInteger> left, List<BigInteger> right) {
        for (int index = 0; index < left.size(); index++) {
            int comparison = left.get(index).compareTo(right.get(index));
            if (comparison != 0) {
                return comparison;
            }
        }
        return 0;
    }

    private static SearchBudget budget() {
        return new SearchBudget(50000, 500000, 4000000, System.nanoTime() + 10000000000L);
    }
}

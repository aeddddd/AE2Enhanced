package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.minecraft.init.Blocks;

import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

public class IntegerCandidateRepairTest {
    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static BigInteger objective(IntegerModel model, BigInteger[] vector) {
        BigInteger result = BigInteger.ZERO;
        int[] deficits = model.deficitCol();
        for (int col = 0; col < model.cost().length; col++) {
            result = result.add(model.cost()[col].multiply(vector[col]));
        }
        assertEquals(deficits.length + 2, vector.length);
        return result;
    }

    private static SearchBudget budget() {
        return new SearchBudget(20000, 200000, 1000000, System.nanoTime() + 10000000000L);
    }

    @Test
    public void coordinateBreakpointsRecoverFromMisleadingRounding() throws Exception {
        IntegerModel model = IntegerSolverTest.model(new BigInteger[][] {
                { BigInteger.ONE.negate(), BigInteger.valueOf(2) },
                { BigInteger.ONE, BigInteger.ONE.negate() } },
                new BigInteger[] { BigInteger.valueOf(2), BigInteger.ONE.negate() },
                new boolean[] { true, false }, null);
        BigInteger[] initial = model.complete(new BigInteger[] { BigInteger.ONE, BigInteger.ONE });
        assertEquals(BigInteger.ONE, objective(model, initial));
        BigInteger[] repaired = IntegerCandidateRepair.improve(model, initial, model.cost(), new BigInteger[0][],
                new BigInteger[0], IntegerSolver.rootBounds(model, model.columns.size()), budget());
        assertArrayEquals(new BigInteger[] { BigInteger.ZERO, BigInteger.ONE }, Arrays.copyOf(repaired, 2));
        assertEquals(BigInteger.ZERO, objective(model, repaired));
        model.verify(repaired);
    }

    @Test
    public void solverStillRequiresCertifiedIntegerOptimality() throws Exception {
        IntegerModel model = IntegerSolverTest.model(new BigInteger[][] {
                { BigInteger.ONE.negate(), BigInteger.valueOf(2) },
                { BigInteger.ONE, BigInteger.ONE.negate() },
                { BigInteger.ONE.negate(), BigInteger.ONE.negate() } },
                new BigInteger[] { BigInteger.valueOf(2), BigInteger.ONE.negate(), BigInteger.valueOf(-2) },
                new boolean[] { true, false, false }, null);
        ImProfile.Solve profile = new ImProfile.Solve();
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(0), budget(), profile);
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertEquals(BigInteger.ZERO, result.objectives.get(0));
        assertEquals(result.objectives, result.lowerBounds);
        assertTrue(profile.phases.get(0).firstCandidateNanos >= 0L);
    }

    @Test
    public void zeroObjectiveIntegerCandidateClosesStageWithoutLp() throws Exception {
        IntegerModel model = IntegerSolverTest.model(new BigInteger[][] {
                { BigInteger.ONE.negate(), BigInteger.valueOf(2) },
                { BigInteger.valueOf(2), BigInteger.ONE.negate() } },
                new BigInteger[] { BigInteger.ONE, BigInteger.ONE }, new boolean[] { true, true }, null);
        ImProfile.Solve profile = new ImProfile.Solve();
        IntegerSolver.Result result = IntegerSolver.solve(model, Arrays.asList(0, 1), budget(), profile);
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertEquals(BigInteger.ZERO, result.objectives.get(0));
        assertEquals(BigInteger.ZERO, result.objectives.get(1));
        assertEquals("ZERO_OBJECTIVE", profile.phases.get(0).rootBoundSource);
        assertEquals(0, profile.phases.get(0).pivots);
        assertEquals(0, profile.phases.get(0).rootLpNanos);
    }

    @Test
    public void linkedOutputInAnotherComponentCannotBeDropped() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack primary = SimulationEnv.block(Blocks.STONE);
        IAEItemStack linked = SimulationEnv.block(Blocks.DIRT);
        IAEItemStack emitted = SimulationEnv.block(Blocks.COBBLESTONE);
        env.addPattern(new ProcessingPatternBuilder(primary, linked).addPreciseInput(1, emitted).build());
        env.addEmitable(emitted);
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        stock.put(RecursiveCraftingHelper.canon(primary), BigInteger.ONE);
        Map<IAEItemStack, BigInteger> demands = new HashMap<>();
        demands.put(RecursiveCraftingHelper.canon(primary), BigInteger.ONE);
        demands.put(RecursiveCraftingHelper.canon(linked), BigInteger.valueOf(9475));
        IntegerModel model = IntegerModelBuilder.build(NetworkPatternIndex.of(env.craftingGrid()),
                Arrays.asList(primary, linked), stock, demands);
        BigInteger[] direct = model.complete(new BigInteger[] { BigInteger.valueOf(9475) });
        int[] deficitColumns = model.deficitCol();
        assertArrayEquals(new BigInteger[] { BigInteger.ZERO, BigInteger.ZERO },
                new BigInteger[] { direct[deficitColumns[0]], direct[deficitColumns[1]] },
                "keys=" + model.keys + " b=" + Arrays.toString(model.b()) + " columns=" + model.columns);
        IntegerSolver.ContinuousResult continuous = IntegerSolver.solveContinuousForTest(model, Arrays.asList(0, 1), budget(),
                null);
        assertEquals(ExactRelaxation.Status.OPTIMAL, continuous.status, continuous.reason);
        assertEquals(Rational.ZERO, continuous.objectives.get(0), "连续松弛没有找到已知零缺料点");
        ImProfile.Solve profile = new ImProfile.Solve();
        IntegerSolver.Result result = IntegerSolver.solve(model, Arrays.asList(0, 1), budget(), profile);
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        StringBuilder trace = new StringBuilder("objectives=").append(result.objectives).append(" vector=")
                .append(Arrays.toString(result.vector)).append(" columns=").append(model.columns);
        for (ImProfile.Phase phase : profile.phases) {
            trace.append(" stage=").append(phase.stage).append(",lp=").append(phase.rootLpObjective)
                    .append(",first=").append(phase.firstCandidateObjective).append(",incumbent=")
                    .append(phase.incumbentObjective).append(",accepted=").append(phase.repairAccepted);
        }
        assertArrayEquals(new BigInteger[] { BigInteger.valueOf(9475) }, result.executions, trace.toString());
        assertEquals(BigInteger.ZERO, result.objectives.get(0));
        assertEquals(BigInteger.valueOf(9475), result.objectives.get(2));
    }

    @Test
    public void fixedObjectiveRejectsImprovingButIncompatibleCoordinate() throws Exception {
        IntegerModel model = IntegerSolverTest.model(new BigInteger[][] {
                { BigInteger.ONE.negate(), BigInteger.valueOf(2) },
                { BigInteger.ONE, BigInteger.ONE.negate() } },
                new BigInteger[] { BigInteger.valueOf(2), BigInteger.ONE.negate() },
                new boolean[] { true, false }, null);
        BigInteger[] initial = model.complete(new BigInteger[] { BigInteger.ONE, BigInteger.ONE });
        BigInteger[][] fixedCosts = { model.cost() };
        BigInteger[] fixedValues = { objective(model, initial) };
        BigInteger[] repaired = IntegerCandidateRepair.improve(model, initial, IntegerSolver.stageCost(model,
                Collections.singletonList(0), 2), fixedCosts, fixedValues,
                IntegerSolver.rootBounds(model, model.columns.size()), budget());
        assertEquals(fixedValues[0], objective(model, repaired));
        assertTrue(repaired[0].add(repaired[1]).compareTo(initial[0].add(initial[1])) <= 0);
    }
}

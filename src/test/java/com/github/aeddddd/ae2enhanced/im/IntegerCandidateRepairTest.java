package com.github.aeddddd.ae2enhanced.im;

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

import com.github.aeddddd.ae2enhanced.im.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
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
                new BigInteger[0], IntegerSolver.rootBoundsForTest(model, model.columns.size()), budget());
        assertArrayEquals(new BigInteger[] { BigInteger.ZERO, BigInteger.ONE }, Arrays.copyOf(repaired, 2));
        assertEquals(BigInteger.ZERO, objective(model, repaired));
        model.verify(repaired);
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
                IntegerSolver.rootBoundsForTest(model, model.columns.size()), budget());
        assertEquals(fixedValues[0], objective(model, repaired));
        assertTrue(repaired[0].add(repaired[1]).compareTo(initial[0].add(initial[1])) <= 0);
    }
}

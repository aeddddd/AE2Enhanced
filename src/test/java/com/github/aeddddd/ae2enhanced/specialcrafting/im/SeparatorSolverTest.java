package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.ImTestSupport;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

public class SeparatorSolverTest {
    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    @Test
    public void sharedCycleBoundaryMatchesCompleteModel() throws Exception {
        SimulationEnv env = new SimulationEnv();
        for (int index = 0; index < 40; index++) {
            env.addPattern(new ProcessingPatternBuilder(ImTestSupport.key(index + 1))
                    .addPreciseInput(1, ImTestSupport.key(index)).build());
        }
        env.addPattern(new ProcessingPatternBuilder(ImTestSupport.key(0))
                .addPreciseInput(1, ImTestSupport.key(40)).build());
        env.addPattern(new ProcessingPatternBuilder(ImTestSupport.key(41))
                .addPreciseInput(1, ImTestSupport.key(0)).build());
        for (int index = 41; index < 80; index++) {
            env.addPattern(new ProcessingPatternBuilder(ImTestSupport.key(index + 1))
                    .addPreciseInput(1, ImTestSupport.key(index)).build());
        }
        env.addPattern(new ProcessingPatternBuilder(ImTestSupport.key(0))
                .addPreciseInput(1, ImTestSupport.key(80)).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        stock.put(RecursiveCraftingHelper.canon(ImTestSupport.key(0)), BigInteger.valueOf(5));
        Map<IAEItemStack, BigInteger> demands = new HashMap<>();
        demands.put(RecursiveCraftingHelper.canon(ImTestSupport.key(20)), BigInteger.valueOf(3));
        demands.put(RecursiveCraftingHelper.canon(ImTestSupport.key(60)), BigInteger.valueOf(2));
        IntegerModel model = IntegerModelBuilder.build(index, new ArrayList<>(index.keyGraphKeys()), stock, demands);
        List<Integer> demandRows = new ArrayList<>();
        for (int row = 0; row < model.keys.size(); row++) {
            if (demands.containsKey(model.keys.get(row))) {
                demandRows.add(row);
            }
        }
        ImProfile.Solve profile = new ImProfile.Solve();
        IntegerSolver.Result result = SeparatorSolver.trySolveForTest(model, demandRows,
                new SearchBudget(20000, 200000, 1000000, System.nanoTime() + 10000000000L), profile);
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        IntegerSolver.Result baseline = IntegerSolver.solve(model, demandRows,
                new SearchBudget(20000, 200000, 1000000, System.nanoTime() + 10000000000L));
        assertEquals(IntegerSolver.Status.OPTIMAL, baseline.status, baseline.reason);
        assertTrue(profile.kind.startsWith("SEPARATOR"), profile.kind);
        assertEquals(baseline.objectives, result.objectives);
        assertEquals(baseline.lowerBounds, result.lowerBounds);
        assertArrayEquals(baseline.deficits, result.deficits);
    }

    @Test
    public void conditionalRhsContainsEveryMasterCoefficient() throws Exception {
        SimulationEnv env = new SimulationEnv();
        for (int index = 0; index < 40; index++) {
            env.addPattern(new ProcessingPatternBuilder(ImTestSupport.key(index + 1))
                    .addPreciseInput(1, ImTestSupport.key(index)).build());
        }
        env.addPattern(new ProcessingPatternBuilder(ImTestSupport.key(0))
                .addPreciseInput(1, ImTestSupport.key(40)).build());
        env.addPattern(new ProcessingPatternBuilder(ImTestSupport.key(41))
                .addPreciseInput(1, ImTestSupport.key(0)).build());
        for (int index = 41; index < 80; index++) {
            env.addPattern(new ProcessingPatternBuilder(ImTestSupport.key(index + 1))
                    .addPreciseInput(1, ImTestSupport.key(index)).build());
        }
        env.addPattern(new ProcessingPatternBuilder(ImTestSupport.key(0))
                .addPreciseInput(1, ImTestSupport.key(80)).build());
        NetworkPatternIndex patternIndex = NetworkPatternIndex.of(env.craftingGrid());

        Map<IAEItemStack, BigInteger> demands = new HashMap<>();
        demands.put(RecursiveCraftingHelper.canon(ImTestSupport.key(20)), BigInteger.valueOf(3));
        demands.put(RecursiveCraftingHelper.canon(ImTestSupport.key(60)), BigInteger.valueOf(2));
        List<IAEItemStack> keys = new ArrayList<>();
        keys.add(ImTestSupport.key(20));
        keys.add(ImTestSupport.key(60));
        IntegerModel model = IntegerModelBuilder.build(patternIndex, new ArrayList<>(patternIndex.keyGraphKeys()),
                new HashMap<>(), demands);
        List<Integer> demandRows = new ArrayList<>();
        for (int row = 0; row < model.keys.size(); row++) {
            if (demands.containsKey(model.keys.get(row))) {
                demandRows.add(row);
            }
        }
        SeparatorModel decomposition = SeparatorModel.create(model, demandRows,
                new SearchBudget(1000, 10000, 1000000, System.nanoTime() + 10000000000L));
        assertNotNull(decomposition);
        Rational[] master = new Rational[model.structuralColumns];
        for (int col = 0; col < master.length; col++) {
            master[col] = Rational.ONE;
        }
        for (SeparatorModel.Part part : decomposition.parts) {
            IntegerSolver.Problem base = part.conditionalProblem(decomposition, master);
            for (int index = 0; index < base.sourceRows.length; index++) {
                int localRow = base.sourceRows[index];
                if (localRow < 0) {
                    continue;
                }
                Rational expected = Rational.of(part.model.rhs(localRow));
                int sourceRow = part.sourceRows[localRow];
                for (int col : decomposition.master.sourceColumns) {
                    java.math.BigInteger coefficient = model.columns.get(col).get(sourceRow);
                    if (coefficient != null) {
                        expected = expected.subtract(Rational.of(coefficient));
                    }
                }
                assertEquals(0, expected.compareTo(base.rhs.get(index)),
                        "row=" + sourceRow + " expected=" + expected + " actual=" + base.rhs.get(index));
            }
        }
    }
}

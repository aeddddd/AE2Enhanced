package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.minecraft.init.Blocks;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

public class LeontiefStructureTest {
    private static BigInteger[] executions(IntegerModel model, ICraftingPatternDetails growth, BigInteger first,
            ICraftingPatternDetails alternate, BigInteger second) {
        BigInteger[] result = new BigInteger[model.variables.size()];
        Arrays.fill(result, BigInteger.ZERO);
        for (int col = 0; col < result.length; col++) {
            if (model.variables.get(col).pattern == growth) {
                result[col] = first;
            } else if (model.variables.get(col).pattern == alternate) {
                result[col] = second;
            }
        }
        return result;
    }

    @Test
    public void classifiesDagGainfreeGainingAndJointComponents() {
        IntegerModel dag = IntegerSolverTest.model(new BigInteger[][] {
                { BigInteger.valueOf(2), BigInteger.ZERO }, { BigInteger.ONE.negate(), BigInteger.valueOf(3) } },
                new BigInteger[] { BigInteger.valueOf(3), BigInteger.ZERO }, new boolean[] { true, false }, null);
        LeontiefStructure.Summary dagSummary = LeontiefStructure.analyze(dag);
        assertTrue(dagSummary.isDag());
        assertEquals(0, dagSummary.jointActivities);

        IntegerModel gainfree = IntegerSolverTest.model(new BigInteger[][] {
                { BigInteger.ONE, BigInteger.ONE.negate() },
                { BigInteger.valueOf(-2), BigInteger.valueOf(2) } },
                new BigInteger[] { BigInteger.ONE, BigInteger.ZERO }, new boolean[] { true, false }, null);
        assertEquals(LeontiefStructure.Kind.GAINFREE, LeontiefStructure.analyze(gainfree).overall());

        IntegerModel gaining = IntegerSolverTest.model(new BigInteger[][] {
                { BigInteger.valueOf(2), BigInteger.ONE.negate() },
                { BigInteger.ONE.negate(), BigInteger.ONE } },
                new BigInteger[] { BigInteger.ONE, BigInteger.ZERO }, new boolean[] { true, false }, null);
        assertEquals(LeontiefStructure.Kind.GAINING, LeontiefStructure.analyze(gaining).overall());

        IntegerModel joint = IntegerSolverTest.model(new BigInteger[][] {
                { BigInteger.ONE, BigInteger.ZERO }, { BigInteger.ONE.negate(), BigInteger.ONE },
                { BigInteger.ONE.negate(), BigInteger.ZERO } },
                new BigInteger[] { BigInteger.ONE, BigInteger.ZERO, BigInteger.ZERO },
                new boolean[] { true, false, false }, null);
        LeontiefStructure.Summary jointSummary = LeontiefStructure.analyze(joint);
        assertEquals(1, jointSummary.jointActivities);
        assertEquals(LeontiefStructure.Kind.JOINT_INTEGER, jointSummary.rowKinds[0]);
        assertEquals(LeontiefStructure.Kind.MIXED, jointSummary.overall());
    }

    @Test
    public void dagUsesExactIntegerBreakpointsWithoutLpSearch() throws Exception {
        IntegerModel model = IntegerSolverTest.model(new BigInteger[][] {
                { BigInteger.valueOf(2), BigInteger.ZERO }, { BigInteger.ONE.negate(), BigInteger.valueOf(3) } },
                new BigInteger[] { BigInteger.ONE.shiftLeft(53).add(BigInteger.ONE), BigInteger.ZERO },
                new boolean[] { true, false }, null);
        ImProfile.Solve profile = new ImProfile.Solve();
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(0),
                new SearchBudget(20000, 200000, 1000000, System.nanoTime() + 10000000000L), profile);
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertEquals("DAG-CLOSED", profile.kind);
        assertEquals(0, result.nodes);
        assertEquals(0, result.pivots);
        assertTrue(result.closedForm);
        BigInteger rootCount = BigInteger.ONE.shiftLeft(52).add(BigInteger.ONE);
        assertArrayEquals(new BigInteger[] { rootCount, rootCount.add(BigInteger.valueOf(2)).divide(BigInteger.valueOf(3)) },
                result.executions);
        assertArrayEquals(new BigInteger[] { BigInteger.ZERO, BigInteger.ZERO }, result.deficits);
    }

    @Test
    public void dagWithPositiveDeficitUsesGlobalIntegerObjective() throws Exception {
        IntegerModel model = IntegerSolverTest.model(new BigInteger[][] { { BigInteger.ONE },
                { BigInteger.valueOf(-2) } }, new BigInteger[] { BigInteger.ONE, BigInteger.ZERO },
                new boolean[] { true, false }, null);
        ImProfile.Solve profile = new ImProfile.Solve();
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(0),
                new SearchBudget(20000, 200000, 1000000, System.nanoTime() + 10000000000L), profile);
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertFalse(profile.kind.equals("DAG-CLOSED"));
        assertArrayEquals(new BigInteger[] { BigInteger.ZERO }, result.executions);
        assertEquals(Arrays.asList(BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO, BigInteger.ZERO, BigInteger.ZERO),
                result.objectives);
    }

    @Test
    public void linkedActivitiesArePackedAfterAllExecutions() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = com.github.aeddddd.ae2enhanced.test.support.ImTestSupport.key(1);
        IAEItemStack b = com.github.aeddddd.ae2enhanced.test.support.ImTestSupport.key(2);
        IAEItemStack c = com.github.aeddddd.ae2enhanced.test.support.ImTestSupport.key(3);
        IAEItemStack x = com.github.aeddddd.ae2enhanced.test.support.ImTestSupport.key(4);
        IAEItemStack y = com.github.aeddddd.ae2enhanced.test.support.ImTestSupport.key(5);
        env.addPattern(new ProcessingPatternBuilder(a, b).addPreciseInput(1, x).build());
        env.addPattern(new ProcessingPatternBuilder(c, b).addPreciseInput(1, y).build());
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        stock.put(RecursiveCraftingHelper.canon(x), BigInteger.ONE);
        stock.put(RecursiveCraftingHelper.canon(y), BigInteger.ONE);
        Map<IAEItemStack, BigInteger> demand = new HashMap<>();
        demand.put(RecursiveCraftingHelper.canon(a), BigInteger.ONE);
        demand.put(RecursiveCraftingHelper.canon(c), BigInteger.ONE);
        IntegerModel model = IntegerModelBuilder.build(NetworkPatternIndex.of(env.craftingGrid()),
                Arrays.asList(a, b, c), stock, demand);
        assertEquals(2, model.activityLinks.size());
        assertEquals(IntegerModel.ActivityKind.EXECUTION, model.kind(0));
        assertEquals(IntegerModel.ActivityKind.EXECUTION, model.kind(1));
        for (IntegerModel.ActivityLink link : model.activityLinks) {
            assertTrue(link.outputColumn >= model.variables.size());
        }
        BigInteger[] vector = model.complete(new BigInteger[] { BigInteger.ONE, BigInteger.ONE });
        for (int row = 0; row < model.keys.size(); row++) {
            assertEquals(BigInteger.ZERO, vector[model.deficitCol()[row]]);
        }
    }

    @Test
    public void seedActivationCoversZeroSingleRepeatedAndAlternativeExecutions() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = SimulationEnv.block(Blocks.STONE);
        IAEItemStack raw = SimulationEnv.block(Blocks.DIRT);
        ICraftingPatternDetails growth = env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(a, 2))
                .addPreciseInput(1, a).build());
        ICraftingPatternDetails alternate = env.addPattern(new ProcessingPatternBuilder(a)
                .addPreciseInput(1, raw).build());
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        stock.put(RecursiveCraftingHelper.canon(a), BigInteger.ONE);
        stock.put(RecursiveCraftingHelper.canon(raw), BigInteger.ONE);
        Map<IAEItemStack, BigInteger> demand = new HashMap<>();
        demand.put(RecursiveCraftingHelper.canon(a), BigInteger.ZERO);
        IntegerModel model = IntegerModelBuilder.build(NetworkPatternIndex.of(env.craftingGrid()),
                Collections.singletonList(a), stock, demand);
        assertEquals(1, model.seedActivations.size());
        BigInteger[] inactive = model.complete(executions(model, growth, BigInteger.ZERO, alternate, BigInteger.ZERO));
        assertEquals(BigInteger.ZERO, inactive[model.seedActivations.get(0).activationColumn]);
        assertEquals(BigInteger.ZERO, inactive[model.sourceCol()[0]]);
        BigInteger[] single = model.complete(executions(model, growth, BigInteger.ONE, alternate, BigInteger.ZERO));
        BigInteger[] repeated = model.complete(executions(model, growth, BigInteger.TEN, alternate, BigInteger.ZERO));
        assertEquals(BigInteger.ONE, single[model.seedActivations.get(0).activationColumn]);
        assertEquals(BigInteger.ONE, repeated[model.seedActivations.get(0).activationColumn]);
        assertEquals(BigInteger.ONE, single[model.sourceCol()[0]]);
        assertEquals(BigInteger.ONE, repeated[model.sourceCol()[0]]);
        BigInteger[] alternative = model.complete(executions(model, growth, BigInteger.ZERO, alternate, BigInteger.ONE));
        assertEquals(BigInteger.ZERO, alternative[model.seedActivations.get(0).activationColumn]);

        IntegerModel withoutStock = IntegerModelBuilder.build(NetworkPatternIndex.of(env.craftingGrid()),
                Collections.singletonList(a), Collections.emptyMap(), demand);
        assertThrows(ArithmeticException.class, () -> withoutStock.complete(
                executions(withoutStock, growth, BigInteger.ONE, alternate, BigInteger.ZERO)));
        BigInteger[] idle = withoutStock.complete(executions(withoutStock, growth, BigInteger.ZERO, alternate,
                BigInteger.ZERO));
        assertTrue(Arrays.asList(idle).stream().allMatch(BigInteger.ZERO::equals), Arrays.toString(idle));
    }
}

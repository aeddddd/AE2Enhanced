package com.github.aeddddd.ae2enhanced.im;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.minecraft.init.Blocks;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.im.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.ImTestSupport;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.ReusePatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

public class IntegerCraftingPlannerTest {
    private static IntegerPlan solve(SimulationEnv env, IAEItemStack root, long target) throws Exception {
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        for (IAEItemStack stack : env.networkStorage()) {
            if (stack.getStackSize() > 0) {
                stock.merge(RecursiveCraftingHelper.canon(stack), BigInteger.valueOf(stack.getStackSize()),
                        BigInteger::add);
            }
        }
        return IntegerCraftingPlanner.solve(NetworkPatternIndex.of(env.craftingGrid()), root,
                BigInteger.valueOf(target), stock,
                new SearchBudget(20000, 200000, 1000000, System.nanoTime() + 10000000000L));
    }

    private static BigInteger count(IntegerPlan plan, ICraftingPatternDetails pattern) {
        BigInteger result = BigInteger.ZERO;
        for (IntegerPlan.Execution execution : plan.executions) {
            if (execution.pattern == pattern) {
                result = result.add(execution.count);
            }
        }
        return result;
    }

    @Test
    public void stockSourceCoversConsumedInputWithoutDeficit() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack input = SimulationEnv.block(Blocks.STONE);
        IAEItemStack output = SimulationEnv.block(Blocks.DIRT);
        env.addPattern(new ProcessingPatternBuilder(output).addPreciseInput(1, input).build());
        env.addStoredItem(SimulationEnv.mult(input, 20));
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        stock.put(RecursiveCraftingHelper.canon(input), BigInteger.valueOf(20));
        Map<IAEItemStack, BigInteger> demand = new HashMap<>();
        demand.put(RecursiveCraftingHelper.canon(output), BigInteger.TEN);
        IntegerModel model = IntegerModelBuilder.build(NetworkPatternIndex.of(env.craftingGrid()),
                java.util.Collections.singletonList(output), stock, demand);
        IntegerSolver.Result result = IntegerSolver.solve(model, java.util.Collections.singletonList(0),
                new SearchBudget(20000, 200000, 1000000, System.nanoTime() + 10000000000L));
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertArrayEquals(new BigInteger[] { BigInteger.ZERO, BigInteger.ZERO }, result.deficits,
                "rhs=" + java.util.Arrays.toString(model.b()) + " sources=" + java.util.Arrays.toString(model.sourceCol())
                        + " executions=" + java.util.Arrays.toString(result.executions));
    }

    @Test
    public void dagProducesExactExecutionExtractionAndWitness() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack input = SimulationEnv.block(Blocks.STONE);
        IAEItemStack output = SimulationEnv.block(Blocks.DIRT);
        ICraftingPatternDetails pattern = env.addPattern(new ProcessingPatternBuilder(output)
                .addPreciseInput(1, input).build());
        env.addStoredItem(SimulationEnv.mult(input, 20));
        IntegerPlan plan = solve(env, output, 10);
        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason + " missing=" + plan.missing + " executions=" + plan.executions.size());
        assertEquals(BigInteger.TEN, count(plan, pattern));
        assertEquals(BigInteger.TEN, plan.initialExtractions.get(RecursiveCraftingHelper.canon(input)));
        assertTrue(plan.missing.isEmpty());
        assertNotNull(plan.witness);
        assertEquals(1, plan.witness.steps.size());
    }

    @Test
    public void upstreamShortageIsExactInfeasibleRatherThanRounded() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack input = SimulationEnv.block(Blocks.STONE);
        IAEItemStack output = SimulationEnv.block(Blocks.DIRT);
        ICraftingPatternDetails pattern = env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(output, 2))
                .addPreciseInput(3, input).build());
        env.addStoredItem(SimulationEnv.mult(input, 2));
        IntegerPlan plan = solve(env, output, 1);
        assertEquals(IntegerPlan.Status.INFEASIBLE, plan.status, plan.reason + " missing=" + plan.missing + " executions=" + plan.executions.size());
        assertEquals(BigInteger.ONE, count(plan, pattern));
        assertEquals(BigInteger.ONE, plan.missing.get(RecursiveCraftingHelper.canon(input)));
    }

    @Test
    public void substitutePlanUsesExactVariantAndCanSchedule() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack encoded = SimulationEnv.block(Blocks.STONE);
        IAEItemStack alternate = SimulationEnv.block(Blocks.DIRT);
        IAEItemStack output = SimulationEnv.block(Blocks.COBBLESTONE);
        ICraftingPatternDetails pattern = env.addPattern(new ReusePatternBuilder(output).addPreciseInput(1, encoded)
                .nativeStyleSubstituteList().substituteAlternatives(encoded, alternate).canSubstitute(true).build());
        env.addStoredItem(SimulationEnv.mult(alternate, 10));
        IntegerPlan plan = solve(env, output, 5);
        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason + " missing=" + plan.missing + " executions=" + plan.executions.size());
        assertEquals(BigInteger.valueOf(5), count(plan, pattern));
        assertEquals(1, plan.executions.size());
        assertTrue(plan.executions.get(0).variantInputs.containsKey(RecursiveCraftingHelper.canon(alternate)));
        assertNotNull(plan.witness);
    }

    @Test
    public void emitterProducesObligationWithoutMissing() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack emitted = SimulationEnv.block(Blocks.STONE);
        IAEItemStack output = SimulationEnv.block(Blocks.DIRT);
        env.addPattern(new ProcessingPatternBuilder(output).addPreciseInput(2, emitted).build());
        env.addStoredItem(SimulationEnv.mult(emitted, 3));
        env.addEmitable(emitted);
        IntegerPlan plan = solve(env, output, 5);
        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason + " missing=" + plan.missing + " executions=" + plan.executions.size());
        assertTrue(plan.missing.isEmpty());
        assertEquals(BigInteger.valueOf(7), plan.emissions.get(RecursiveCraftingHelper.canon(emitted)));
        assertEquals(BigInteger.valueOf(3), plan.initialExtractions.get(RecursiveCraftingHelper.canon(emitted)));
    }

    @Test
    public void productiveCycleWithoutSeedIsUnresolvedEvenWithNetBalance() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = SimulationEnv.block(Blocks.STONE);
        IAEItemStack b = SimulationEnv.block(Blocks.DIRT);
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(b, 2)).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(1, b).build());
        IntegerPlan plan = solve(env, a, 8);
        assertEquals(IntegerPlan.Status.UNRESOLVED, plan.status);
        assertTrue(plan.missing.isEmpty());
        assertTrue(plan.reason.contains("调度"));
    }

    @Test
    public void repeatedRequestsRecomputeStockAndDoNotMixRoots() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = SimulationEnv.block(Blocks.STONE);
        IAEItemStack b = SimulationEnv.block(Blocks.DIRT);
        IAEItemStack raw = SimulationEnv.block(Blocks.SAND);
        env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(2, raw).build());
        env.addPattern(new ProcessingPatternBuilder(b).addPreciseInput(1, a).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        assertEquals(BigInteger.valueOf(2), IntegerCraftingPlanner.solve(index, a, BigInteger.ONE, stock,
                new SearchBudget(100, 100, 10000, Long.MAX_VALUE)).missing.get(raw));
        stock.put(RecursiveCraftingHelper.canon(raw), BigInteger.valueOf(4));
        assertTrue(IntegerCraftingPlanner.solve(index, a, BigInteger.valueOf(2), stock,
                new SearchBudget(100, 100, 10000, Long.MAX_VALUE)).materializable());
        IntegerPlan changed = IntegerCraftingPlanner.solve(index, b, BigInteger.valueOf(3), stock,
                new SearchBudget(100, 100, 10000, Long.MAX_VALUE));
        assertEquals(2, changed.executions.size());
        assertEquals(BigInteger.valueOf(2), changed.missing.get(raw));
    }

    @Test
    public void exhaustedBudgetDoesNotReportAnOptionalSeed() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = SimulationEnv.block(Blocks.STONE);
        IAEItemStack b = SimulationEnv.block(Blocks.DIRT);
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(a, 2)).withPriority(10)
                .addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(1, b).build());
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        stock.put(RecursiveCraftingHelper.canon(b), BigInteger.ONE);
        IntegerPlan plan = IntegerCraftingPlanner.solve(NetworkPatternIndex.of(env.craftingGrid()), a,
                BigInteger.ONE, stock, new SearchBudget(0, 0, 1, Long.MAX_VALUE));
        assertTrue(plan.status == IntegerPlan.Status.UNRESOLVED || plan.materializable(), plan.reason);
        assertTrue(plan.missing.isEmpty());
    }

    @Test
    public void unrelatedSeedCannotExplainAStalledCycle() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = SimulationEnv.block(Blocks.STONE);
        IAEItemStack b = SimulationEnv.block(Blocks.DIRT);
        IAEItemStack unused = SimulationEnv.block(Blocks.SAND);
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(b, 2)).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(1, b).build());
        env.addPattern(new ProcessingPatternBuilder(a, unused).addPreciseInput(1, unused).build());
        IntegerPlan plan = solve(env, a, 8);
        assertEquals(IntegerPlan.Status.UNRESOLVED, plan.status, plan.reason);
        assertTrue(plan.missing.isEmpty());
    }

    @Test
    public void selfGrowthUsesBatchedWitnessForHugeCount() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = SimulationEnv.block(Blocks.STONE);
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(a, 2)).addPreciseInput(1, a).build());
        env.addStoredItem(a);
        IntegerPlan plan = solve(env, a, 1000000);
        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason + " missing=" + plan.missing + " executions=" + plan.executions.size());
        assertNotNull(plan.witness);
        assertTrue(plan.witness.steps.size() < 32);
        assertEquals(BigInteger.valueOf(1000000), count(plan, plan.executions.get(0).pattern));
    }

    @Test
    public void byproductRequestUsesIndependentPrimaryRecipe() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack primary = ImTestSupport.key(1);
        IAEItemStack bucket = ImTestSupport.key(2);
        IAEItemStack input = ImTestSupport.key(3);
        IAEItemStack independentInput = ImTestSupport.key(4);
        ICraftingPatternDetails byproduct = env.addPattern(new ProcessingPatternBuilder(primary, bucket)
                .addPreciseInput(1, input).build());
        ICraftingPatternDetails independent = env.addPattern(new ProcessingPatternBuilder(bucket)
                .addPreciseInput(1, independentInput).build());
        env.addStoredItem(SimulationEnv.mult(input, 20));
        env.addStoredItem(SimulationEnv.mult(independentInput, 20));
        IntegerPlan plan = solve(env, bucket, 5);
        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason + " missing=" + plan.missing + " executions=" + plan.executions.size());
        assertEquals(BigInteger.valueOf(5), count(plan, independent));
        assertEquals(BigInteger.ZERO, count(plan, byproduct));
    }

    @Test
    public void byproductWithoutPrimaryRecipeCannotBeRequested() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack primary = ImTestSupport.key(1);
        IAEItemStack bucket = ImTestSupport.key(2);
        IAEItemStack input = ImTestSupport.key(3);
        ICraftingPatternDetails byproduct = env.addPattern(new ProcessingPatternBuilder(primary, bucket)
                .addPreciseInput(1, input).build());
        env.addStoredItem(SimulationEnv.mult(input, 20));
        IntegerPlan plan = solve(env, bucket, 5);
        assertEquals(IntegerPlan.Status.INFEASIBLE, plan.status, plan.reason + " missing=" + plan.missing + " executions=" + plan.executions.size());
        assertEquals(BigInteger.ZERO, count(plan, byproduct));
        assertEquals(BigInteger.valueOf(5), plan.missing.get(RecursiveCraftingHelper.canon(bucket)));
    }

    @Test
    public void selectedPrimaryRecipeCreditsByproductWithoutDrivingIt() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack primary = ImTestSupport.key(1);
        IAEItemStack bucket = ImTestSupport.key(2);
        IAEItemStack input = ImTestSupport.key(3);
        ICraftingPatternDetails pattern = env.addPattern(new ProcessingPatternBuilder(primary, bucket)
                .addPreciseInput(1, input).build());
        env.addStoredItem(SimulationEnv.mult(input, 20));
        IntegerPlan plan = solve(env, primary, 5);
        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason + " missing=" + plan.missing + " executions=" + plan.executions.size());
        assertEquals(BigInteger.valueOf(5), count(plan, pattern));
        assertEquals(BigInteger.valueOf(5), plan.witness.finalStock.get(RecursiveCraftingHelper.canon(bucket)));
    }

    @Test
    public void catalyticByproductIsSuppliedAcrossRequestUnits() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = ImTestSupport.key(1);
        IAEItemStack x = ImTestSupport.key(2);
        IAEItemStack b = ImTestSupport.key(3);
        ICraftingPatternDetails first = env.addPattern(new ProcessingPatternBuilder(x, b)
                .addPreciseInput(1, a).build());
        ICraftingPatternDetails second = env.addPattern(new ProcessingPatternBuilder(a)
                .addPreciseInput(1, b).build());
        env.addStoredItem(a);
        IntegerPlan plan = solve(env, x, 10);
        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason + " missing=" + plan.missing + " executions=" + plan.executions.size());
        assertEquals(BigInteger.TEN, count(plan, first));
        assertEquals(BigInteger.valueOf(9), count(plan, second));
        assertEquals(BigInteger.ONE, plan.witness.finalStock.get(RecursiveCraftingHelper.canon(b)));
    }

    @Test
    public void jointDemandAndConversionAreSolvedTogether() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = ImTestSupport.key(1);
        IAEItemStack b = ImTestSupport.key(2);
        IAEItemStack c = ImTestSupport.key(3);
        IAEItemStack d = ImTestSupport.key(4);
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(b, 2)).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(c, 2)).addPreciseInput(1, b).build());
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(a, 2)).addPreciseInput(1, c).build());
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(d, 2)).addPreciseInput(1, c).build());
        env.addPattern(new ProcessingPatternBuilder(c).addPreciseInput(2, d).build());
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        stock.put(RecursiveCraftingHelper.canon(a), BigInteger.ONE);
        Map<IAEItemStack, BigInteger> demands = new java.util.LinkedHashMap<>();
        for (IAEItemStack key : java.util.Arrays.asList(a, b, c, d)) {
            demands.put(RecursiveCraftingHelper.canon(key), BigInteger.ONE);
        }
        IntegerModel model = IntegerModelBuilder.build(NetworkPatternIndex.of(env.craftingGrid()),
                java.util.Arrays.asList(a, b, c, d), stock, demands);
        IntegerSolver.Result result = IntegerSolver.solve(model, java.util.Arrays.asList(0, 1, 2, 3),
                new SearchBudget(20000, 200000, 1000000, System.nanoTime() + 10000000000L));
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertEquals(BigInteger.ZERO, result.objectives.get(0));
        assertEquals(BigInteger.ZERO, result.objectives.get(1));
        assertEquals(BigInteger.valueOf(6), result.objectives.get(2));
        for (BigInteger deficit : result.deficits) {
            assertEquals(BigInteger.ZERO, deficit);
        }
    }
}

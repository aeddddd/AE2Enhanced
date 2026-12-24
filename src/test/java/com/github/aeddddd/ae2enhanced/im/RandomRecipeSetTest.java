package com.github.aeddddd.ae2enhanced.im;

import java.io.BufferedWriter;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RandomRecipeSetTest {
    @Test
    void v1SeedAndStockStayReplayable() {
        RandomRecipeSet set = new RandomRecipeSet(42, 3);
        assertEquals("[0\t1\t{1=6}, 0\t3\t{1=10}, 0\t2\t{2=4, 3=7, 4=8}]", set.recipes.toString());
        assertEquals(Collections.singletonMap(1, BigInteger.valueOf(60)), set.stockFor(BigInteger.TEN));
    }

    @Test
    void cyclesAndContainersKeepAnAcyclicSupplyRoute() {
        boolean back = false, gain = false, reusable = false, filled = false;
        for (long seed = 42; seed < 74; seed++) {
            RandomRecipeSet set = new RandomRecipeSet(seed, 20, true);
            assertEquals(set.recipes.toString(), new RandomRecipeSet(seed, 20, true).recipes.toString());
            assertEquals(set.recipes.subList(0, 10).toString(), new RandomRecipeSet(seed, 10, true).recipes.toString());
            Set<Integer> produced = new HashSet<>();
            Set<String> distinct = new HashSet<>();
            for (RandomRecipeSet.Recipe recipe : set.recipes) {
                assertTrue(distinct.add(recipe.toString()));
                boolean first = produced.add(recipe.output);
                for (int input : recipe.inputs.keySet()) {
                    if (first && input >= 0) assertTrue(input > recipe.output);
                    back |= input >= 0 && input < recipe.output;
                    gain |= input == recipe.output && recipe.count > recipe.inputs.get(input);
                    reusable |= input == RandomRecipeSet.EMPTY;
                    filled |= input == RandomRecipeSet.FILLED;
                }
            }
            Map<Integer, BigInteger> stock = set.stockFor(BigInteger.TEN);
            assertTrue(Collections.disjoint(stock.keySet(), produced));
            assertTrue(stock.getOrDefault(RandomRecipeSet.EMPTY, BigInteger.ZERO).compareTo(BigInteger.ONE) <= 0);
        }
        assertTrue(back && gain && reusable && filled);
    }

    @Test
    void explicitContainerReturnIsVisibleToPlanner() {
        AE2TestBootstrap.boot();
        for (int input : new int[] { RandomRecipeSet.EMPTY, RandomRecipeSet.FILLED }) {
            assertEquals(Collections.singletonMap(key(RandomRecipeSet.EMPTY), 1L),
                    RecipeMathematics.returnsPerCraft(new ProcessingPatternBuilder(key(0))
                            .addPreciseInput(1, key(input)).build(key(RandomRecipeSet.EMPTY))));
        }
        assertTrue(RecipeMathematics.returnsPerCraft(new ProcessingPatternBuilder(key(0))
                .addPreciseInput(1, key(1)).build()).isEmpty());
    }

    @Test
    void deterministicConnectedAndAcyclic() {
        assertThrows(IllegalArgumentException.class, () -> new RandomRecipeSet(0, 0));
        for (long seed = -16; seed < 16; seed++) {
            RandomRecipeSet set = new RandomRecipeSet(seed, 128);
            assertEquals(128, set.recipes.size());
            assertEquals(set.recipes.toString(), new RandomRecipeSet(seed, 128).recipes.toString());
            assertEquals(set.recipes.subList(0, 16).toString(), new RandomRecipeSet(seed, 16).recipes.toString());
            Set<String> seen = new HashSet<>();
            Set<Integer> reached = new HashSet<>();
            reached.add(0);
            for (RandomRecipeSet.Recipe recipe : set.recipes) {
                assertTrue(seen.add(recipe.toString()));
                assertTrue(reached.contains(recipe.output));
                assertFalse(recipe.inputs.isEmpty());
                for (int id : recipe.inputs.keySet()) {
                    assertTrue(id > recipe.output && id < set.items);
                    reached.add(id);
                }
            }
            assertEquals(set.items, reached.size());
        }
    }

    private static IAEItemStack key(int id) {
        ItemStack stack = new ItemStack(Blocks.STONE);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setInteger("randomRecipeId", id);
        stack.setTagCompound(tag);
        return AEItemStack.fromItemStack(stack);
    }

    private static NetworkPatternIndex index(RandomRecipeSet set) {
        SimulationEnv env = new SimulationEnv();
        for (RandomRecipeSet.Recipe recipe : set.recipes) {
            ProcessingPatternBuilder builder = new ProcessingPatternBuilder(
                    SimulationEnv.mult(key(recipe.output), recipe.count));
            recipe.inputs.forEach((id, count) -> builder.addPreciseInput(count, key(id)));
            env.addPattern(recipe.returnsContainer() ? builder.build(key(RandomRecipeSet.EMPTY)) : builder.build());
        }
        return NetworkPatternIndex.of(env.craftingGrid());
    }

    private static Map<IAEItemStack, BigInteger> stock(RandomRecipeSet set, BigInteger amount, int percent) {
        Map<IAEItemStack, BigInteger> stock = new LinkedHashMap<>();
        set.stockFor(amount).forEach((id, count) -> {
            BigInteger available = count.multiply(BigInteger.valueOf(percent)).divide(BigInteger.valueOf(100));
            if (available.signum() > 0) stock.put(key(id), available);
        });
        return stock;
    }

    @Test
    void cyclicNetworkCanUseItsInitialSupply() throws Exception {
        AE2TestBootstrap.boot();
        RandomRecipeSet set = new RandomRecipeSet(43, 6, true);
        assertEquals("0\t2\t{0=1, 3=6, 4=6, 5=3}", set.recipes.get(2).toString());
        Map<IAEItemStack, BigInteger> supplied = stock(set, BigInteger.TEN, 100);
        assertEquals(BigInteger.ONE, supplied.get(key(RandomRecipeSet.EMPTY)));
        IntegerPlan plan = IntegerCraftingPlanner.solve(index(set), key(0), BigInteger.TEN, supplied,
                new SearchBudget(20000, 100000, 1000000, Long.MAX_VALUE));
        assertTrue(plan.materializable(), plan.reason);
    }

    @Test
    void generatedGrowthActuallyReusesOneContainer() throws Exception {
        AE2TestBootstrap.boot();
        NetworkPatternIndex network = index(new RandomRecipeSet(45, 9, true));
        Map<IAEItemStack, BigInteger> stock = new LinkedHashMap<>();
        stock.put(key(5), BigInteger.valueOf(2));
        stock.put(key(9), BigInteger.valueOf(4));
        stock.put(key(12), BigInteger.valueOf(8));
        stock.put(key(RandomRecipeSet.EMPTY), BigInteger.ONE);
        IntegerPlan plan = IntegerCraftingPlanner.solve(network, key(5), BigInteger.valueOf(12), stock,
                new SearchBudget(20000, 100000, 1000000, Long.MAX_VALUE));
        assertTrue(plan.materializable(), plan.reason);
        // 只有第九条路线可启动。检查每次执行前的投入，不能先把下一轮的返还算进来。
        Map<IAEItemStack, BigInteger> available = new LinkedHashMap<>(stock);
        int crafts = 0;
        for (ScheduleWitness.Step step : plan.witness.steps) {
            assertEquals(1, step.roundSize);
            assertEquals(key(5), step.execution.pattern.getPrimaryOutput());
            assertEquals(8L, step.execution.pattern.getPrimaryOutput().getStackSize());
            int copies = step.count.multiply(step.repetitions).intValueExact();
            for (int i = 0; i < copies; i++) {
                crafts++;
                for (IAEItemStack stack : step.execution.pattern.getCondensedInputs()) {
                    BigInteger left = available.get(stack).subtract(BigInteger.valueOf(stack.getStackSize()));
                    assertTrue(left.signum() >= 0);
                    available.put(stack, left);
                }
                available.merge(key(5), BigInteger.valueOf(8), BigInteger::add);
                RecipeMathematics.returnsPerCraft(step.execution.pattern).forEach((id, n) ->
                        available.merge(id, BigInteger.valueOf(n), BigInteger::add));
            }
        }
        assertEquals(2, crafts);
        assertEquals(BigInteger.valueOf(14), available.get(key(5)));
        assertEquals(BigInteger.ONE, available.get(key(RandomRecipeSet.EMPTY)));
    }

    @Test
    void multipleDeliveryRowsCloseWithinOriginalBudget() throws Exception {
        AE2TestBootstrap.boot();
        BigInteger amount = BigInteger.valueOf(64);
        for (int seed : new int[] { 44, 48 }) {
            RandomRecipeSet set = new RandomRecipeSet(seed, 20);
            NetworkPatternIndex network = index(set);
            for (int percent : new int[] { 60, 95, 100 }) {
                Map<IAEItemStack, BigInteger> supplied = stock(set, amount, percent);
                SearchBudget budget = new SearchBudget(20000, 100000, 1000000, Long.MAX_VALUE);
                IntegerPlan plan = IntegerCraftingPlanner.solve(network, key(0), amount, supplied, budget);
                String context = "v1 seed=" + seed + " pct=" + percent + " " + plan.reason;
                assertFalse(plan.approximate, context);
                assertTrue(plan.nodes <= 20000 && plan.pivots <= 100000, context);
                if (percent == 100) {
                    assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, context);
                    assertTrue(plan.materializable(), context);
                    assertTrue(plan.witness.finalStock.get(key(0)).compareTo(amount) >= 0);
                } else {
                    assertEquals(IntegerPlan.Status.INFEASIBLE, plan.status, context);
                    assertFalse(plan.missing.isEmpty(), context);
                    assertFalse(plan.materializable());
                    assertNull(plan.verifyPartialWitnessForTest(network, supplied), context);
                }
            }
        }
    }

    @Test
    void cyclicProductionClosesWithoutExhaustingTheOrderBudget() throws Exception {
        AE2TestBootstrap.boot();
        RandomRecipeSet set = new RandomRecipeSet(61, 20, true);
        NetworkPatternIndex network = index(set);
        BigInteger amount = BigInteger.valueOf(64);
        for (int percent : new int[] { 60, 95 }) {
            Map<IAEItemStack, BigInteger> supplied = stock(set, amount, percent);
            IntegerPlan plan = IntegerCraftingPlanner.solve(network, key(0), amount, supplied,
                    new SearchBudget(20000, 100000, 1000000, Long.MAX_VALUE));
            assertEquals(IntegerPlan.Status.INFEASIBLE, plan.status, "seed=61 pct=" + percent);
            assertFalse(plan.approximate);
            assertFalse(plan.missing.isEmpty());
            assertFalse(plan.materializable());
            assertNull(plan.verifyPartialWitnessForTest(network, supplied));
        }
    }

    @Test
    void jointShortageSurvivesApproximateLocalChoiceAndRankSearch() throws Exception {
        AE2TestBootstrap.boot();
        RandomRecipeSet set = new RandomRecipeSet(43, 20, true);
        NetworkPatternIndex network = index(set);
        BigInteger amount = BigInteger.valueOf(64);
        for (int percent : new int[] { 60, 95, 100 }) {
            Map<IAEItemStack, BigInteger> supplied = stock(set, amount, percent);
            SearchBudget budget = new SearchBudget(20000, 100000, 1000000, Long.MAX_VALUE);
            IntegerPlan plan = IntegerCraftingPlanner.solve(network, key(0), amount, supplied, budget);
            String context = "seed=43 pct=" + percent + " " + plan.reason;
            assertTrue(budget.nodes() < 20000, context);
            assertTrue(budget.pivots() < 100000, context);
            assertEquals(BigInteger.ZERO, plan.rootDeficit);
            if (percent == 100) {
                assertTrue(plan.materializable(), context);
                assertTrue(plan.witness.finalStock.get(key(0)).compareTo(amount) >= 0);
                continue;
            }
            assertEquals(IntegerPlan.Status.INFEASIBLE, plan.status, context);
            assertTrue(plan.approximate, context);
            assertFalse(plan.materializable());
            assertNull(plan.witness);
            assertFalse(plan.missing.isEmpty());
            assertEquals(BigInteger.valueOf(percent == 60 ? 268 : 60),
                    plan.executions.stream().map(e -> e.count).reduce(BigInteger.ZERO, BigInteger::add));
            if (percent == 95) assertEquals(Collections.singletonMap(key(17), BigInteger.ONE), plan.missing);
            if (percent == 60) assertTrue(budget.pivots() < 20000, context);
            assertEquals(BigInteger.valueOf(percent == 60 ? 10 : 1), plan.upperBound, context);
            assertNull(plan.lowerBound);
            assertTrue(plan.partialStepsForTest() > 0);
            assertNull(plan.verifyPartialWitnessForTest(network, supplied));
        }
    }

    @Test
    void generatedPatternsReachPlanner() throws Exception {
        AE2TestBootstrap.boot();
        for (int seed = 0; seed < 8; seed++) {
            RandomRecipeSet set = new RandomRecipeSet(seed, 6);
            NetworkPatternIndex index = index(set);
            SearchBudget budget = new SearchBudget(20000, 100000, 1000000, Long.MAX_VALUE);
            assertEquals(6, index.requestClosure(key(0), budget).eligible.size(), "seed=" + seed);
            IntegerPlan plan = IntegerCraftingPlanner.solve(index, key(0), BigInteger.TEN,
                    stock(set, BigInteger.TEN, 100), budget);
            assertNotNull(plan.witness, "seed=" + seed + " " + plan.reason);
            assertTrue(plan.missing.isEmpty());
            IntegerPlan empty = IntegerCraftingPlanner.solve(index, key(0), BigInteger.TEN,
                    Collections.emptyMap(), new SearchBudget(20000, 100000, 1000000, Long.MAX_VALUE));
            assertFalse(empty.materializable(), "seed=" + seed);
        }
    }

    @Tag("benchmark")
    @Test
    void sweep() throws Exception {
        boolean generateOnly = Boolean.getBoolean("ae2e.random.generateOnly");
        String version = System.getProperty("ae2e.random.version", "v2");
        assertTrue(version.equals("v1") || version.equals("v2"));
        boolean cycles = version.equals("v2");
        if (!generateOnly) AE2TestBootstrap.boot();
        long seed = Long.parseLong(System.getProperty("ae2e.random.seed", "0"));
        int size = Integer.parseInt(System.getProperty("ae2e.random.size", "20"));
        int runs = Integer.parseInt(System.getProperty("ae2e.random.runs", "1"));
        BigInteger amount = new BigInteger(System.getProperty("ae2e.random.amount", "64"));
        assertTrue(runs > 0 && size > 0 && amount.signum() > 0);
        Path dir = Paths.get("build", "random-recipes", version, seed + "-" + size + "-" + runs + "-" + amount
                + (generateOnly ? "-recipes" : ""));
        Files.createDirectories(dir);
        try (BufferedWriter report = Files.newBufferedWriter(dir.resolve("results.tsv"))) {
            report.write("seed\tsize\tamount\tstockPct\tstatus\tapproximate\tnodes\tpivots\tus\tknownFeasibleMiss\treason\n");
            for (int i = 0; i < runs; i++) {
                long current = Math.addExact(seed, i);
                RandomRecipeSet set = new RandomRecipeSet(current, size, cycles);
                try (BufferedWriter file = Files.newBufferedWriter(dir.resolve(current + ".tsv"))) {
                    file.write("output\tcount\tinputs" + (cycles ? "\treturns" : "") + "\n");
                    for (RandomRecipeSet.Recipe recipe : set.recipes) {
                        file.write(recipe + (cycles ? recipe.returnsContainer() ? "\t{-1=1}" : "\t{}" : "") + "\n");
                    }
                }
                if (generateOnly) continue;
                NetworkPatternIndex index = index(set);
                for (int percent : new int[] { 0, 60, 95, 100 }) {
                    Map<IAEItemStack, BigInteger> stock = stock(set, amount, percent);
                    SearchBudget budget = new SearchBudget(20000, 100000, 1000000, Long.MAX_VALUE);
                    long start = System.nanoTime();
                    IntegerPlan plan = IntegerCraftingPlanner.solve(index, key(0), amount, stock, budget);
                    long us = (System.nanoTime() - start) / 1000;
                    report.write(current + "\t" + size + "\t" + amount + "\t" + percent + "\t" + plan.status
                            + "\t" + plan.approximate + "\t" + budget.nodes() + "\t" + budget.pivots()
                            + "\t" + us + "\t" + (percent == 100 && !plan.materializable())
                            + "\t" + String.valueOf(plan.reason).replaceAll("[\\t\\r\\n]", " ") + "\n");
                    report.flush();
                    String context = version + " seed=" + current + " pct=" + percent;
                    if (plan.partialWitness != null) {
                        assertNull(plan.verifyPartialWitnessForTest(index, stock), context);
                    }
                    if (plan.status == IntegerPlan.Status.OPTIMAL || plan.status == IntegerPlan.Status.FEASIBLE) {
                        assertTrue(plan.materializable(), context);
                        assertTrue(plan.witness.finalStock.getOrDefault(key(0), BigInteger.ZERO)
                                .compareTo(amount) >= 0, context);
                    }
                    if (percent == 0) assertFalse(plan.materializable(), "seed=" + current);
                    if (percent == 100 && plan.status != IntegerPlan.Status.UNRESOLVED) {
                        assertTrue(plan.materializable(), "seed=" + current);
                    }
                }
            }
        }
    }
}

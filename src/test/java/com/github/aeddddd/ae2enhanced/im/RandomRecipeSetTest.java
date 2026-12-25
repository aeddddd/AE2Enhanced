package com.github.aeddddd.ae2enhanced.im;

import java.io.BufferedWriter;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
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

    private static SearchBudget budget(int nodes) {
        return new SearchBudget(nodes, 100000, 1000000, Long.MAX_VALUE);
    }

    // 小规模回归逐次扣毛投入，再入账样板产出和容器返还。独立核对重复段和全部执行次数。
    private static IntegerPlan assertDelivery(NetworkPatternIndex network, int target,
            Map<IAEItemStack, BigInteger> supplied, int maxRuns, int nodes) throws InterruptedException {
        BigInteger amount = BigInteger.valueOf(target);
        Map<IAEItemStack, BigInteger> inventory = new LinkedHashMap<>(supplied);
        SearchBudget budget = budget(nodes);
        IntegerPlan plan = IntegerCraftingPlanner.solve(network, key(0), amount, supplied, budget);
        assertTrue(plan.materializable(), plan.status + ": " + plan.reason);
        assertEquals(budget.nodes(), plan.nodes);
        assertEquals(budget.pivots(), plan.pivots);
        assertTrue(plan.nodes <= nodes && plan.pivots <= 100000);
        assertEquals(inventory, plan.witness.initialStock);
        assertEquals(inventory, supplied);
        assertEquals(plan.approximate, plan.status == IntegerPlan.Status.FEASIBLE);
        replay(plan, plan.witness, inventory, supplied, maxRuns);
        return plan;
    }

    private static void replay(IntegerPlan plan, ScheduleWitness witness, Map<IAEItemStack, BigInteger> inventory,
            Map<IAEItemStack, BigInteger> supplied, int maxRuns) {
        assertEquals(supplied, witness.initialStock);
        Map<IntegerPlan.Execution, Integer> remaining = new IdentityHashMap<>();
        for (IntegerPlan.Execution job : plan.executions) remaining.put(job, job.count.intValueExact());
        int runs = remaining.values().stream().mapToInt(Integer::intValue).sum();
        assertTrue(runs > 0 && runs <= maxRuns, "执行次数 " + runs + "，已有路线 " + maxRuns);
        List<ScheduleWitness.Step> steps = witness.steps;
        for (int from = 0; from < steps.size();) {
            ScheduleWitness.Step first = steps.get(from);
            int end = from + first.roundSize;
            assertTrue(end > from && end <= steps.size());
            for (int round = 0; round < first.repetitions.intValueExact(); round++) {
                for (ScheduleWitness.Step step : steps.subList(from, end)) {
                    IntegerPlan.Execution job = step.execution;
                    int count = step.count.intValueExact();
                    assertTrue(count > 0 && count <= remaining.get(job));
                    remaining.put(job, remaining.get(job) - count);
                    for (int i = 0; i < count; i++) {
                        for (IAEItemStack input : job.pattern.getCondensedInputs()) {
                            BigInteger left = inventory.getOrDefault(input, BigInteger.ZERO)
                                    .subtract(BigInteger.valueOf(input.getStackSize()));
                            assertTrue(left.signum() >= 0, "未覆盖毛投入 " + input);
                            inventory.put(input, left);
                        }
                        for (IAEItemStack out : job.pattern.getCondensedOutputs()) {
                            inventory.merge(out, BigInteger.valueOf(out.getStackSize()), BigInteger::add);
                        }
                        RecipeMathematics.returnsPerCraft(job.pattern).forEach((item, qty) ->
                                inventory.merge(item, BigInteger.valueOf(qty), BigInteger::add));
                    }
                }
            }
            from = end;
        }
        assertTrue(remaining.values().stream().allMatch(n -> n == 0));
        Map<IAEItemStack, BigInteger> actual = new LinkedHashMap<>(witness.finalStock);
        inventory.values().removeIf(n -> n.signum() == 0);
        actual.values().removeIf(n -> n.signum() == 0);
        assertEquals(inventory, actual);
        assertTrue(inventory.get(key(0)).subtract(supplied.getOrDefault(key(0), BigInteger.ZERO))
                .compareTo(plan.target) >= 0);
    }

    private static void assertRefill(NetworkPatternIndex network, Map<IAEItemStack, BigInteger> supplied,
            IntegerPlan quote) throws InterruptedException {
        assertEquals(IntegerPlan.Status.INFEASIBLE, quote.status, quote.reason);
        assertFalse(quote.materializable());
        assertTrue(quote.approximate);
        assertNull(quote.lowerBound);
        assertNull(quote.witness);
        assertTrue(quote.initialExtractions.isEmpty() && quote.emissions.isEmpty());
        assertTrue(quote.exclusion != SupplyGraph.Proof.NONE || quote.partialStepsForTest() > 0);
        assertNull(quote.verifyPartialWitnessForTest(network, supplied));
        assertNotNull(quote.replenishedWitness);
        assertFalse(quote.missing.isEmpty());
        Map<IAEItemStack, BigInteger> filled = new LinkedHashMap<>(supplied);
        for (Map.Entry<IAEItemStack, BigInteger> e : quote.missing.entrySet()) {
            assertTrue(network.patternsFor(e.getKey()).isEmpty(), "可生产的中间品不应计作纯原料");
            filled.merge(e.getKey(), e.getValue(), BigInteger::add);
        }
        replay(quote, quote.replenishedWitness, new LinkedHashMap<>(filled), filled, 100000);
        assertDelivery(network, quote.target.intValueExact(), filled, 100000, 20000);
    }

    @Test
    void loopStartupAndSupplyExclusionsSurviveIndependentReorders() throws Exception {
        AE2TestBootstrap.boot();
        for (int[] sample : new int[][] {{56, 20, 0, 417, 64}, {56, 20, 95, 3, 64}, {8100, 64, 60, 59, 64},
                {5003, 8, 60, 827, 1024}, {11207, 24, 0, 807, 256},
                {8200, 96, 95, 36, 64}, {12101, 96, 95, 14, 64}}) {
            RandomRecipeSet recipes = new RandomRecipeSet(sample[0], sample[1], true);
            NetworkPatternIndex network = index(recipes);
            BigInteger target = BigInteger.valueOf(sample[4]);
            Map<IAEItemStack, BigInteger> initial = stock(recipes, target, sample[2]);
            IntegerPlan plan = IntegerCraftingPlanner.solve(network, key(0), target, initial, budget(20000));
            assertRefill(network, initial, plan);
            assertTrue(plan.upperBound.compareTo(BigInteger.valueOf(sample[3])) <= 0, "seed=" + sample[0]);
            if (sample[2] == 0) assertEquals(SupplyGraph.Proof.NO_START, plan.exclusion);
        }
    }

    @Test
    void fiveActivityGrowthStartupRetainsBothBorrowedMaterials() throws Exception {
        AE2TestBootstrap.boot();
        NetworkPatternIndex network = index(new RandomRecipeSet(24700, 36, true));
        Map<IAEItemStack, BigInteger> mixed = new LinkedHashMap<>();
        for (int[] pair : new int[][] {{-1, 1}, {2, 39}, {3, 10}, {6, 4637}, {8, 280}, {11, 712},
                {19, 2566}, {20, 5132}, {21, 885}, {24, 1779}}) {
            mixed.put(key(pair[0]), BigInteger.valueOf(pair[1]));
        }
        SearchBudget check = budget(20000);
        Map<IAEItemStack, BigInteger> keep = GrowthSeeds.reserves(network, network.requestClosure(key(0), check),
                mixed, check);
        assertEquals(2, keep.size());
        assertEquals(BigInteger.valueOf(4), keep.get(key(2)));
        assertEquals(BigInteger.valueOf(5), keep.get(key(6)));
        IntegerPlan quote = IntegerCraftingPlanner.solve(network, key(0), BigInteger.valueOf(55), mixed, budget(20000));
        assertEquals(Collections.singletonMap(key(28), BigInteger.valueOf(2)), quote.missing);
        assertRefill(network, mixed, quote);
        keep.forEach((k, amount) -> assertTrue(quote.replenishedWitness.finalStock.get(k).compareTo(amount) >= 0));
    }

    @Test
    void sharedStartupNeedsExtraSupplyBeforeTheFirstContainerReturns() throws Exception {
        AE2TestBootstrap.boot();
        RandomRecipeSet set = new RandomRecipeSet(18501, 20, true);
        NetworkPatternIndex network = index(set);
        Map<IAEItemStack, BigInteger> supplied = stock(set, BigInteger.valueOf(119), 95);
        assertFalse(supplied.containsKey(key(RandomRecipeSet.EMPTY)));
        assertEquals("1\t1\t{16=3}", set.recipes.get(17).toString());
        for (int limit : new int[] { 512, 20000 }) {
            IntegerPlan plan = assertDelivery(network, 119, supplied, 148, limit);
            // #0 先用掉 5 件换回首个空桶，#11 还要 2 件才能开始。
            assertEquals(BigInteger.valueOf(21), plan.initialExtractions.get(key(16)));
            assertEquals(IntegerPlan.Status.FEASIBLE, plan.status);
            assertNull(plan.gapForTest());
        }
    }

    @Test
    void alternativeSeedSuppliersCanStartAtAllThreeStockLevels() throws Exception {
        AE2TestBootstrap.boot();
        RandomRecipeSet set = new RandomRecipeSet(19703, 32, true);
        NetworkPatternIndex network = index(set);
        for (int percent : new int[] { 60, 95, 100 }) {
            IntegerPlan plan = assertDelivery(network, 124, stock(set, BigInteger.valueOf(124), percent), 593, 20000);
            assertEquals(IntegerPlan.Status.FEASIBLE, plan.status);
            assertEquals(BigInteger.ZERO, plan.upperBound);
            assertNull(plan.gapForTest());
        }
    }

    @Test
    void growingTheRootCanBeatTheFirstProductionRoute() throws Exception {
        AE2TestBootstrap.boot();
        RandomRecipeSet set = new RandomRecipeSet(19702, 32, true);
        IntegerPlan plan = assertDelivery(index(set), 124, stock(set, BigInteger.valueOf(124), 100), 58, 20000);
        assertEquals(IntegerPlan.Status.FEASIBLE, plan.status);
    }

    @Test
    void replenishingAStalledProjectionUnlocksDirectProduction() throws Exception {
        AE2TestBootstrap.boot();
        NetworkPatternIndex network = index(new RandomRecipeSet(12000, 64, true));
        IntegerPlan empty = IntegerCraftingPlanner.solve(network, key(0), BigInteger.valueOf(64),
                Collections.emptyMap(), budget(20000));
        assertFalse(empty.materializable());
        Map<IAEItemStack, BigInteger> refill = Collections.singletonMap(key(10), BigInteger.valueOf(96));
        assertRefill(network, Collections.emptyMap(), empty);
        assertEquals(SupplyGraph.Proof.NO_START, empty.exclusion);
        assertEquals(refill, IntegerCraftingPlanner.solveUnits(network, key(0), BigInteger.valueOf(64),
                Collections.emptyMap(), budget(20000)).missing);
        assertEquals(IntegerPlan.Status.FEASIBLE, assertDelivery(network, 64, refill, 32, 20000).status);
    }

    @Test
    void largeNetworkPrecheckPreservesExactShortageWhenNothingCanStart() throws Exception {
        AE2TestBootstrap.boot();
        SimulationEnv env = new SimulationEnv();
        for (int i = 0; i < 127; i++) {
            env.addPattern(new ProcessingPatternBuilder(key(i)).addPreciseInput(1, key(i + 1)).build());
        }
        IAEItemStack raw = key(128);
        IAEItemStack tool = key(RandomRecipeSet.EMPTY);
        env.addPattern(new ProcessingPatternBuilder(key(127)).addPreciseInput(2, raw)
                .addPreciseInput(1, tool).build(tool));
        NetworkPatternIndex network = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> supplied = new LinkedHashMap<>();
        supplied.put(raw, BigInteger.ONE);
        supplied.put(tool, BigInteger.ONE);
        IntegerPlan shortage = IntegerCraftingPlanner.solve(network, key(0), BigInteger.ONE, supplied, budget(20000));
        assertEquals(IntegerPlan.Status.INFEASIBLE, shortage.status, shortage.reason);
        assertFalse(shortage.approximate);
        assertFalse(shortage.materializable());
        assertEquals(Collections.singletonMap(raw, BigInteger.ONE), shortage.missing);
        supplied.put(raw, BigInteger.valueOf(2));
        assertDelivery(network, 1, supplied, 128, 20000);
    }

    @Test
    void largeNetworkShortageRequiresAReplayablePrefixAndCannotCommit() throws Exception {
        AE2TestBootstrap.boot();
        RandomRecipeSet set = new RandomRecipeSet(12201, 209, true);
        NetworkPatternIndex network = index(set);
        BigInteger target = BigInteger.valueOf(64);
        Map<IAEItemStack, BigInteger> supplied = stock(set, target, 95);
        IntegerPlan plan = IntegerCraftingPlanner.solve(network, key(0), target, supplied, budget(20000));
        assertEquals(IntegerPlan.Status.INFEASIBLE, plan.status, plan.reason);
        assertTrue(plan.approximate);
        assertFalse(plan.materializable());
        assertEquals(2, plan.missing.size());
        assertEquals(BigInteger.valueOf(7), plan.missing.get(key(RandomRecipeSet.FILLED)));
        assertEquals(BigInteger.valueOf(50), plan.missing.get(key(111)));
        assertRefill(network, supplied, plan);
        assertNull(plan.witness);
        assertNull(plan.gapForTest());
        assertTrue(plan.partialStepsForTest() > 0);
        assertNull(plan.verifyPartialWitnessForTest(network, supplied));
    }

    @Test
    void mixedStockPreservesTheSeedAndUsesTheActualContainer() throws Exception {
        AE2TestBootstrap.boot();
        NetworkPatternIndex network = index(new RandomRecipeSet(19601, 18, true));
        Map<IAEItemStack, BigInteger> mixed = new LinkedHashMap<>();
        for (int[] pair : new int[][] {{-2, 8}, {-1, 1}, {1, 10}, {2, 42}, {3, 27}, {4, 15}, {10, 4}}) {
            mixed.put(key(pair[0]), BigInteger.valueOf(pair[1]));
        }
        IntegerPlan plan = assertDelivery(network, 61, mixed, 14, 20000);
        assertEquals(IntegerPlan.Status.FEASIBLE, plan.status);
        assertEquals(IntegerPlan.Status.OPTIMAL, IntegerCraftingPlanner.solveUnits(network, key(0),
                BigInteger.valueOf(61), mixed, budget(20000)).status);
        SearchBudget check = budget(20000);
        assertEquals(Collections.singletonMap(key(2), BigInteger.valueOf(4)),
                GrowthSeeds.reserves(network, network.requestClosure(key(0), check), mixed, check));
        assertTrue(plan.witness.finalStock.get(key(2)).compareTo(BigInteger.valueOf(4)) >= 0);
    }

    @Test
    void largeIndexRechecksQuantitiesEvenWhenTheStockKeysDoNotChange() throws Exception {
        AE2TestBootstrap.boot();
        NetworkPatternIndex network = index(new RandomRecipeSet(8300, 209, true));
        for (int qty : new int[] { 44, 43, 44 }) {
            Map<IAEItemStack, BigInteger> supplied = Collections.singletonMap(key(11), BigInteger.valueOf(qty));
            if (qty == 44) {
                IntegerPlan plan = assertDelivery(network, 64, supplied, 22, 20000);
                assertEquals(BigInteger.valueOf(66), plan.witness.finalStock.get(key(0)));
            } else {
                assertFalse(IntegerCraftingPlanner.solve(network, key(0), BigInteger.valueOf(64), supplied,
                        budget(20000)).materializable());
            }
        }
    }

    @Test
    void onlyLargeRingProjectionsUseStockDependentExclusion() throws Exception {
        AE2TestBootstrap.boot();
        for (int size : new int[] { 31, 32 }) {
            SimulationEnv env = new SimulationEnv();
            for (int i = 0; i < size; i++) {
                env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(key((i + 1) % size), i == size - 1 ? 3 : 2))
                        .addPreciseInput(2, key(i)).build());
            }
            NetworkPatternIndex ring = NetworkPatternIndex.build(env.craftingGrid());
            IntegerCraftingPlanner.Closure closure = ring.requestClosure(key(0), budget(20000));
            GrowthSeeds first = null;
            for (int qty : new int[] { 1, 2, 1, 3 }) {
                Map<IAEItemStack, BigInteger> stock = Collections.singletonMap(key(1), BigInteger.valueOf(qty));
                assertEquals(qty < 2 ? Collections.emptyMap() : Collections.singletonMap(key(1), BigInteger.valueOf(2)),
                        GrowthSeeds.reserves(ring, closure, stock, budget(20000)));
                if (first == null) first = closure.growth;
                if (qty == 2) assertEquals(size == 31, first == closure.growth);
            }
        }
    }

    @Test
    void startupBudgetNeverConvertsCancellationOrAnEmptyPrefixToShortage() throws Exception {
        AE2TestBootstrap.boot();
        RandomRecipeSet set = new RandomRecipeSet(18501, 20, true);
        NetworkPatternIndex network = index(set);
        BigInteger amount = BigInteger.valueOf(119);
        Map<IAEItemStack, BigInteger> supplied = stock(set, amount, 95);
        IntegerPlan expired = IntegerCraftingPlanner.solve(network, key(0), amount, supplied,
                new SearchBudget(20000, 100000, 1000000, System.nanoTime() - 1));
        assertEquals(IntegerPlan.Status.UNRESOLVED, expired.status);
        assertFalse(expired.materializable());
        for (int limit : new int[] { 0, 476 }) {
            IntegerPlan limited = IntegerCraftingPlanner.solve(network, key(0), amount, supplied, budget(limit));
            assertTrue(limited.nodes <= limit + 1);
            if (limit == 476) assertEquals(IntegerPlan.Status.INFEASIBLE, limited.status);
            if (limited.status == IntegerPlan.Status.INFEASIBLE) {
                assertTrue(limited.approximate && !limited.missing.isEmpty() && limited.partialStepsForTest() > 0);
                assertFalse(limited.materializable());
                assertNull(limited.verifyPartialWitnessForTest(network, supplied));
            } else {
                assertTrue(limited.materializable() || limited.status == IntegerPlan.Status.UNRESOLVED);
            }
        }
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () ->
                    IntegerCraftingPlanner.solve(network, key(0), amount, supplied, budget(20000)));
        } finally {
            Thread.interrupted();
        }
    }

    private static GrowthSeeds.Move transfer(int from, int to, int in, int out) {
        GrowthSeeds.Move move = new GrowthSeeds.Move();
        move.inputs.put(key(from), BigInteger.valueOf(in));
        move.delta.put(key(from), BigInteger.valueOf(-in));
        move.delta.put(key(to), BigInteger.valueOf(out));
        return move;
    }

    @Test
    void projectionOnlyRulesOutUnreachableOrUncompensatedReturnsWithinTheLimit() throws Exception {
        AE2TestBootstrap.boot();
        Map<IAEItemStack, BigInteger> one = Collections.singletonMap(key(0), BigInteger.ONE);
        Map<IAEItemStack, BigInteger> two = Collections.singletonMap(key(0), BigInteger.valueOf(2));
        for (int size : new int[] { 31, 32, 512, 513 }) {
            List<GrowthSeeds.Move> ring = new ArrayList<>();
            for (int i = size - 1; i >= 0; i--) {
                ring.add(transfer(i, (i + 1) % size, 2, i == size - 1 ? 3 : 2));
            }
            assertEquals(size <= 512, GrowthSeeds.noReturn(ring, one, budget(20000)));
            assertFalse(GrowthSeeds.noReturn(ring, two, budget(20000)));
            assertThrows(SearchBudget.BudgetException.class, () ->
                    GrowthSeeds.requireNoReturnAfterExhaustion(ring, two.keySet(), two, budget(20000)));
            ring.set(0, transfer(size - 1, size, 2, 3));
            assertEquals(size <= 512, GrowthSeeds.noReturn(ring, two, budget(20000)));
            if (size > 512) {
                assertThrows(SearchBudget.BudgetException.class, () ->
                        GrowthSeeds.requireNoReturnAfterExhaustion(ring, two.keySet(), two, budget(20000)));
            } else {
                GrowthSeeds.requireNoReturnAfterExhaustion(ring, two.keySet(), two, budget(20000));
            }
        }
        List<GrowthSeeds.Move> tail = new ArrayList<>();
        tail.add(transfer(0, 1, 1, 1));
        tail.add(transfer(1, 2, 1, 2));
        tail.add(transfer(2, 1, 1, 1));
        assertFalse(GrowthSeeds.noReturn(tail, one, budget(20000)));
    }

    @Test
    void failedNestedSearchChargesItsParentAndPreservesCancellation() throws Exception {
        SearchBudget parent = new SearchBudget(12, 96, 100, Long.MAX_VALUE);
        assertNull(parent.probe(7));
        assertNull(parent.probe(Long.MAX_VALUE));
        SearchBudget child = parent.probe(6);
        assertNotNull(child);
        SearchBudget inner = child.probe(2);
        assertNotNull(inner);
        inner.enterPivot();
        inner.enterNode();
        inner.enterNode();
        assertThrows(SearchBudget.BudgetException.class, inner::enterNode);
        child.charge(inner);
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> parent.charge(child));
        } finally {
            Thread.interrupted();
        }
        assertEquals(inner.nodes(), parent.nodes());
        assertEquals(1, parent.pivots());
        assertNull(parent.probe(6));
        SearchBudget timed = new SearchBudget(12, 96, 100, System.nanoTime() + 10000000000L);
        assertTrue(timed.probe(6).hasWallDeadlineForTest());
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
                IntegerPlan plan = IntegerCraftingPlanner.solveUnits(network, key(0), amount, supplied, budget);
                String context = "v1 seed=" + seed + " pct=" + percent + " " + plan.reason;
                IntegerPlan production = IntegerCraftingPlanner.solve(network, key(0), amount, supplied, budget(20000));
                if (percent == 100) assertTrue(production.materializable(), context);
                else assertRefill(network, supplied, production);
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
            IntegerPlan plan = IntegerCraftingPlanner.solveUnits(network, key(0), amount, supplied,
                    new SearchBudget(20000, 100000, 1000000, Long.MAX_VALUE));
            assertEquals(IntegerPlan.Status.INFEASIBLE, plan.status, "seed=61 pct=" + percent);
            IntegerPlan quote = IntegerCraftingPlanner.solve(network, key(0), amount, supplied, budget(20000));
            assertEquals(Collections.singletonMap(key(RandomRecipeSet.EMPTY), BigInteger.ONE), quote.missing);
            assertRefill(network, supplied, quote);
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
            IntegerPlan plan = IntegerCraftingPlanner.solveUnits(network, key(0), amount, supplied, budget);
            String context = "seed=43 pct=" + percent + " " + plan.reason;
            IntegerPlan production = IntegerCraftingPlanner.solve(network, key(0), amount, supplied, budget(20000));
            if (percent == 100) assertTrue(production.materializable(), context);
            else {
                assertRefill(network, supplied, production);
                assertEquals(Collections.singletonMap(key(18), BigInteger.valueOf(percent == 60 ? 15 : 1)),
                        production.missing);
            }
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
        long unresolved = 0, missed = 0, failedReorders = 0, overLimit = 0, fast = 0;
        try (BufferedWriter report = Files.newBufferedWriter(dir.resolve("results.tsv"))) {
            report.write("seed\tsize\tamount\tstockPct\tstatus\tapproximate\tnodes\tpivots\tus\tknownFeasibleMiss"
                    + "\treason\tupperBound\treorder\tfreshUs\n");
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
                    if (us < 50000) fast++;
                    if (us >= 500000) overLimit++;
                    if (plan.status == IntegerPlan.Status.UNRESOLVED) unresolved++;
                    if (percent == 100 && !plan.materializable()) missed++;
                    String reorder = "-";
                    long freshUs = 0;
                    if (plan.status == IntegerPlan.Status.INFEASIBLE) {
                        Map<IAEItemStack, BigInteger> filled = new LinkedHashMap<>(stock);
                        plan.missing.forEach((k, n) -> filled.merge(k, n, BigInteger::add));
                        long again = System.nanoTime();
                        IntegerPlan fresh = IntegerCraftingPlanner.solve(index, key(0), amount, filled, budget(20000));
                        freshUs = (System.nanoTime() - again) / 1000;
                        reorder = fresh.status.name();
                        if (freshUs >= 500000) overLimit++;
                        if (!fresh.materializable()) failedReorders++;
                    }
                    report.write(current + "\t" + size + "\t" + amount + "\t" + percent + "\t" + plan.status
                            + "\t" + plan.approximate + "\t" + budget.nodes() + "\t" + budget.pivots()
                            + "\t" + us + "\t" + (percent == 100 && !plan.materializable())
                            + "\t" + String.valueOf(plan.reason).replaceAll("[\\t\\r\\n]", " ")
                            + "\t" + plan.upperBound + "\t" + reorder + "\t" + freshUs + "\n");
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
                }
            }
        }
        // 只在显式 benchmark 中按整组验收，保留所有未决、超时和补后重算失败的样本。
        if (!generateOnly) {
            assertEquals(0, unresolved, "未决订单，见 " + dir);
            assertEquals(0, missed, "已知可交付的订单未交付，见 " + dir);
            assertEquals(0, failedReorders, "补料后重新下单失败，见 " + dir);
            assertEquals(0, overLimit, "求解达到或超过 500ms，见 " + dir);
            if (size <= 20) assertTrue(fast > 2L * runs, "小订单在 50ms 内完成的比例未过半，见 " + dir);
        }
    }
}

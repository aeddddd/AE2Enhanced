package com.github.aeddddd.ae2enhanced.im;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.test.support.ImTestSupport;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.ReusePatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** 外部普通配方为自增殖活动提供首次启动种子的语义。 */
public class SeedProviderStartupTest {
    private static final BigInteger ONE = BigInteger.ONE;

    private static SearchBudget budget() {
        return new SearchBudget(20000, 200000, 1000000, System.nanoTime() + 10000000000L);
    }

    private static IntegerPlan solve(SimulationEnv env, IAEItemStack root, BigInteger target) throws Exception {
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        for (IAEItemStack stack : env.networkStorage()) {
            if (stack.getStackSize() > 0) {
                stock.merge(RecursiveCraftingHelper.canon(stack), BigInteger.valueOf(stack.getStackSize()),
                        BigInteger::add);
            }
        }
        return IntegerCraftingPlanner.solve(NetworkPatternIndex.of(env.craftingGrid()), root, target, stock, budget());
    }

    private static IntegerModel model(SimulationEnv env, IAEItemStack root, Map<IAEItemStack, BigInteger> stock,
            BigInteger demand) {
        Map<IAEItemStack, BigInteger> demands = new HashMap<>();
        demands.put(RecursiveCraftingHelper.canon(root), demand);
        return IntegerModelBuilder.build(NetworkPatternIndex.of(env.craftingGrid()),
                Collections.singletonList(root), stock, demands);
    }

    private static IntegerModel model(SimulationEnv env, List<IAEItemStack> keys, IAEItemStack root,
            Map<IAEItemStack, BigInteger> stock, BigInteger demand) {
        Map<IAEItemStack, BigInteger> demands = new HashMap<>();
        demands.put(RecursiveCraftingHelper.canon(root), demand);
        return IntegerModelBuilder.build(NetworkPatternIndex.of(env.craftingGrid()), keys, stock, demands);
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
    public void addingAStartupRequirementPreservesTheAlternativeSeedSupplier() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack raw = ImTestSupport.key(1);
        IAEItemStack root = ImTestSupport.key(2);
        ICraftingPatternDetails source = env.addPattern(new ProcessingPatternBuilder(root)
                .addPreciseInput(1, raw).build());
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(root, 2)).addPreciseInput(1, root).build());
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(root, 3)).addPreciseInput(2, root).build());
        // 普通样板只能供一件，两个同层增殖样板须按 1→2→3 的顺序执行。
        IntegerModel original = model(env, Arrays.asList(raw, root), root,
                Collections.singletonMap(raw, ONE), BigInteger.valueOf(3));
        BigInteger[] once = { ONE, ONE, ONE };
        assertThrows(ArithmeticException.class, () -> original.complete(once));
        IntegerModel alternate = original.alternateSources(budget());
        assertNotNull(alternate);
        assertThrows(SearchBudget.BudgetException.class, () ->
                original.alternateSources(new SearchBudget(100, 100, 1000, System.nanoTime() - 1)));
        BigInteger[] expected = alternate.complete(once);
        int column = 0;
        while (original.variables.get(column).pattern != source) column++;
        IntegerModel.CoverRow requireSource = new IntegerModel.CoverRow(Collections.singletonMap(column, ONE), ONE);
        IntegerModel retry = alternate.requiringStartup(Collections.singletonList(requireSource));
        assertArrayEquals(expected, retry.complete(once));
        assertThrows(ArithmeticException.class, () -> original.complete(once));

        // 没有普通供应时，私有模型允许低门槛列供种，但这种放宽不能凭空启动第一批。
        SimulationEnv loop = new SimulationEnv();
        loop.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(root, 2)).addPreciseInput(1, root).build());
        loop.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(root, 3)).addPreciseInput(2, root).build());
        IntegerModel closed = model(loop, root, Collections.emptyMap(), ONE);
        IntegerModel relaxed = closed.alternateSources(budget());
        assertNotNull(relaxed);
        IntegerModel.SeedActivation larger = closed.seedActivations.stream()
                .filter(seed -> seed.amount.equals(BigInteger.valueOf(2))).findFirst().get();
        assertEquals(BigInteger.ZERO, closed.upper()[larger.activationColumn]);
        assertEquals(ONE, relaxed.upper()[larger.activationColumn]);
        assertArrayEquals(relaxed.upper(), relaxed.requiringStartup(Collections.emptyList()).upper());
        assertFalse(solve(loop, root, ONE).materializable());
    }

    @Test
    public void ordinaryRecipeProvidesStartupForSelfSustainingRoute() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack fluid = ImTestSupport.key(1);
        IAEItemStack bottle = ImTestSupport.key(2);
        ICraftingPatternDetails starter = env.addPattern(new ProcessingPatternBuilder(
                SimulationEnv.mult(fluid, 900)).addPreciseInput(1, bottle).build());
        ICraftingPatternDetails growth = env.addPattern(new ProcessingPatternBuilder(
                SimulationEnv.mult(fluid, 40000)).addPreciseInput(10, bottle).addPreciseInput(100, fluid).build());
        env.addStoredItem(SimulationEnv.mult(bottle, 2000));
        env.addStoredItem(fluid);

        IntegerPlan plan = solve(env, fluid, new BigInteger("5372120"));

        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason + " missing=" + plan.missing);
        assertTrue(plan.missing.isEmpty(), "普通配方启动后不应再缺 99 流体: " + plan.missing);
        assertTrue(plan.materializable(), plan.reason);
        assertNotNull(plan.witness);
        assertEquals(ONE, count(plan, starter), "必须执行一次普通配方提供启动流体");
        assertEquals(BigInteger.valueOf(135), count(plan, growth));
    }

    @Test
    public void fourBottlesCanSupplyStartupButNotAllProduction() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack fluid = ImTestSupport.key(1);
        IAEItemStack bottle = ImTestSupport.key(2);
        ICraftingPatternDetails starter = env.addPattern(new ProcessingPatternBuilder(
                SimulationEnv.mult(fluid, 900)).addPreciseInput(1, bottle).build());
        ICraftingPatternDetails growth = env.addPattern(new ProcessingPatternBuilder(
                SimulationEnv.mult(fluid, 40000)).addPreciseInput(10, bottle).addPreciseInput(100, fluid).build());
        env.addStoredItem(SimulationEnv.mult(bottle, 4));
        env.addStoredItem(fluid);

        IntegerPlan plan = solve(env, fluid, BigInteger.valueOf(5372120));
        assertEquals(IntegerPlan.Status.INFEASIBLE, plan.status, plan.reason);
        assertFalse(plan.materializable());
        assertEquals(ONE, count(plan, starter));
        assertEquals(BigInteger.valueOf(135), count(plan, growth));
        assertEquals(Collections.singletonMap(RecursiveCraftingHelper.canon(bottle), BigInteger.valueOf(1347)),
                plan.missing);
        assertTrue(plan.partialStepsForTest() > 0);
    }

    @Test
    public void ordinaryChainCanSupplyAllTenSeedsEvenWhenAnotherRouteIsShorter() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack raw = ImTestSupport.key(1);
        IAEItemStack intermediate = ImTestSupport.key(2);
        IAEItemStack root = ImTestSupport.key(3);
        ICraftingPatternDetails small = env.addPattern(new ProcessingPatternBuilder(root)
                .addPreciseInput(1, raw).build());
        env.addPattern(new ProcessingPatternBuilder(intermediate).addPreciseInput(1, raw).build());
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(root, 10))
                .addPreciseInput(1, intermediate).build());
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(root, 20)).addPreciseInput(10, root).build());
        IntegerModel model = model(env, Arrays.asList(raw, root, intermediate), root,
                Collections.singletonMap(RecursiveCraftingHelper.canon(raw), ONE), BigInteger.valueOf(20));
        BigInteger[] counts = model.variables.stream().map(v -> v.pattern == small ? BigInteger.ZERO : ONE)
                .toArray(BigInteger[]::new);
        assertEquals(4, counts.length);
        assertEquals(BigInteger.ZERO, model.shortageCost(model.complete(counts)));
    }

    @Test
    public void stockCatalystRecipeCanProvideStartup() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack fluid = ImTestSupport.key(15);
        IAEItemStack bottle = ImTestSupport.key(16);
        ICraftingPatternDetails starter = env.addPattern(new ReusePatternBuilder(
                SimulationEnv.mult(fluid, 900)).addPreciseInput(1, bottle).reused(bottle).build());
        ICraftingPatternDetails growth = env.addPattern(new ProcessingPatternBuilder(
                SimulationEnv.mult(fluid, 40000)).addPreciseInput(100, fluid).build());
        env.addStoredItem(SimulationEnv.mult(bottle, 4));
        env.addStoredItem(fluid);

        IntegerPlan plan = solve(env, fluid, BigInteger.valueOf(100000));

        assertTrue(plan.materializable(), plan.reason + " missing=" + plan.missing);
        assertTrue(plan.missing.isEmpty());
        assertNotNull(plan.witness);
        assertTrue(count(plan, starter).signum() > 0, "库存催化剂配方也应在更早轮次提供启动流体");
        assertTrue(count(plan, growth).signum() > 0);
    }

    @Test
    public void zeroStockWithoutOrdinaryProviderDoesNotSelfStart() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack fluid = ImTestSupport.key(3);
        ICraftingPatternDetails growth = env.addPattern(new ProcessingPatternBuilder(
                SimulationEnv.mult(fluid, 40000)).addPreciseInput(100, fluid).build());

        IntegerModel model = model(env, fluid, new HashMap<>(), BigInteger.valueOf(1000));
        assertThrows(ArithmeticException.class, () -> model.complete(new BigInteger[] { ONE }),
                "没有库存/普通配方时不能用本轮产出伪造首次启动");

        IntegerPlan plan = solve(env, fluid, BigInteger.valueOf(1000));
        assertTrue(plan.status == IntegerPlan.Status.INFEASIBLE
                || plan.status == IntegerPlan.Status.UNRESOLVED, plan.status + " " + plan.reason);
        assertFalse(plan.materializable(), plan.reason);
        assertFalse(plan.missing.isEmpty(), "零库存启动必须显式留下缺料");
    }

    @Test
    public void sufficientStockKeepsSeedBehaviour() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack fluid = ImTestSupport.key(4);
        ICraftingPatternDetails growth = env.addPattern(new ProcessingPatternBuilder(
                SimulationEnv.mult(fluid, 40000)).addPreciseInput(100, fluid).build());
        env.addStoredItem(SimulationEnv.mult(fluid, 100));

        IntegerPlan plan = solve(env, fluid, BigInteger.valueOf(1000));

        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason + " missing=" + plan.missing);
        assertTrue(plan.missing.isEmpty());
        assertTrue(plan.materializable(), plan.reason);
        assertNotNull(plan.witness);
        assertEquals(ONE, count(plan, growth));
    }

    @Test
    public void shortStockReportsExactStartupDeficit() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack fluid = ImTestSupport.key(5);
        ICraftingPatternDetails growth = env.addPattern(new ProcessingPatternBuilder(
                SimulationEnv.mult(fluid, 40000)).addPreciseInput(100, fluid).build());
        env.addStoredItem(SimulationEnv.mult(fluid, 99));

        IntegerPlan plan = solve(env, fluid, BigInteger.valueOf(1000));

        assertFalse(plan.materializable(), plan.reason);
        assertEquals(BigInteger.ONE, plan.missing.get(RecursiveCraftingHelper.canon(fluid)),
                "库存 99 只差 1 个启动流体");
        assertTrue(count(plan, growth).signum() > 0);
    }

    @Test
    public void mutualSeedCycleCannotBootstrapFromNothing() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = ImTestSupport.key(6);
        IAEItemStack b = ImTestSupport.key(7);
        ICraftingPatternDetails first = env.addPattern(new ProcessingPatternBuilder(a, b)
                .addPreciseInput(1, b).build());
        ICraftingPatternDetails second = env.addPattern(new ProcessingPatternBuilder(b, a)
                .addPreciseInput(1, a).build());

        IntegerModel model = model(env, Arrays.asList(a, b), a, new HashMap<>(),
                BigInteger.valueOf(100));
        BigInteger[] mutual = new BigInteger[model.variables.size()];
        for (int col = 0; col < mutual.length; col++) {
            mutual[col] = BigInteger.valueOf(100);
        }
        assertThrows(ArithmeticException.class, () -> model.complete(mutual),
                "互相供种但没有初始库存时必须拒绝启动");

        IntegerPlan plan = solve(env, a, BigInteger.valueOf(100));
        assertTrue(plan.status == IntegerPlan.Status.INFEASIBLE
                || plan.status == IntegerPlan.Status.UNRESOLVED, plan.status + " " + plan.reason);
        assertFalse(plan.materializable(), plan.reason);
        assertFalse(plan.missing.isEmpty(), "互相供种不能凭空启动");
    }

    @Test
    public void ordinaryConsumerOfSeededOutputIsNotAStartupProvider() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack root = ImTestSupport.key(8);
        IAEItemStack intermediate = ImTestSupport.key(9);
        ICraftingPatternDetails consumer = env.addPattern(new ProcessingPatternBuilder(
                SimulationEnv.mult(root, 100)).addPreciseInput(1, intermediate).build());
        ICraftingPatternDetails seeded = env.addPattern(new ProcessingPatternBuilder(root,
                SimulationEnv.mult(intermediate, 100)).addPreciseInput(1, root).build());

        IntegerModel model = model(env, root, new HashMap<>(), BigInteger.valueOf(100));
        BigInteger[] both = new BigInteger[model.variables.size()];
        for (int col = 0; col < both.length; col++) {
            both[col] = ONE;
        }
        assertThrows(ArithmeticException.class, () -> model.complete(both),
                "普通消费者依赖种子产出时不能反过来为种子提供启动");

        IntegerPlan plan = solve(env, root, BigInteger.valueOf(100));
        assertFalse(plan.materializable(), plan.reason);
        assertFalse(plan.missing.isEmpty());
    }

    @Test
    public void returnedInputIsNotAStartupProvider() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack root = ImTestSupport.key(13);
        IAEItemStack waste = ImTestSupport.key(14);
        ICraftingPatternDetails returner = env.addPattern(new ReusePatternBuilder(waste)
                .addPreciseInput(10, root).reused(root).build());
        ICraftingPatternDetails growth = env.addPattern(new ProcessingPatternBuilder(
                SimulationEnv.mult(root, 2)).addPreciseInput(1, root).build());

        IntegerModel model = model(env, Arrays.asList(root, waste), root, new HashMap<>(), BigInteger.TEN);
        BigInteger[] both = new BigInteger[model.variables.size()];
        for (int col = 0; col < both.length; col++) {
            both[col] = ONE;
        }
        assertThrows(ArithmeticException.class, () -> model.complete(both),
                "消耗 10 个再返还 1 个不是净供种");

        IntegerPlan plan = solve(env, root, BigInteger.TEN);
        assertFalse(plan.materializable(), plan.reason);
        assertFalse(plan.missing.isEmpty());
    }

    @Test
    public void equalYieldRoutesMustIncludeUpstreamScarcity() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack raw = ImTestSupport.key(10);
        IAEItemStack intermediate = ImTestSupport.key(11);
        IAEItemStack root = ImTestSupport.key(12);
        env.addPattern(new ProcessingPatternBuilder(intermediate).addPreciseInput(1, raw).build());
        ICraftingPatternDetails start = env.addPattern(new ProcessingPatternBuilder(root)
                .addPreciseInput(1, intermediate).build());
        ICraftingPatternDetails grow = env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(root, 2))
                .addPreciseInput(1, root).build());
        env.addStoredItem(raw);

        IntegerPlan plan = solve(env, root, BigInteger.TEN);
        assertTrue(plan.materializable(), plan.reason + " missing=" + plan.missing);
        assertEquals(ONE, count(plan, start));
        assertEquals(BigInteger.valueOf(9), count(plan, grow));
        assertEquals(ONE, plan.initialExtractions.get(raw));
    }

    @Test
    public void chainOfOrdinaryProvidersCanSeedDownstreamGrowth() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack raw = ImTestSupport.key(10);
        IAEItemStack intermediate = ImTestSupport.key(11);
        IAEItemStack root = ImTestSupport.key(12);
        ICraftingPatternDetails first = env.addPattern(new ProcessingPatternBuilder(intermediate)
                .addPreciseInput(1, raw).build());
        ICraftingPatternDetails second = env.addPattern(new ProcessingPatternBuilder(root)
                .addPreciseInput(1, intermediate).build());
        // 自增殖路线每次净增 3，使最小执行数组合唯一，避免与普通配方打平后
        // 被后段 rank 决胜拉回普通配方，导致链外原料被重复计入。
        ICraftingPatternDetails growth = env.addPattern(new ProcessingPatternBuilder(
                SimulationEnv.mult(root, 4)).addPreciseInput(1, root).build());
        env.addStoredItem(raw);

        IntegerPlan plan = solve(env, root, BigInteger.TEN);

        assertTrue(plan.materializable(), plan.reason + " missing=" + plan.missing);
        assertTrue(plan.missing.isEmpty());
        assertNotNull(plan.witness);
        assertEquals(ONE, count(plan, first));
        assertEquals(ONE, count(plan, second), "普通配方链必须先把中间物推进到根资源");
        assertEquals(BigInteger.valueOf(3), count(plan, growth));
    }
}

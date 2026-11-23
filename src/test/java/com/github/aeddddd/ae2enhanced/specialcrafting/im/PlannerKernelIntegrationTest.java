package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.minecraft.init.Blocks;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecipeUnitPartition;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/** 多需求小核接入真实 IntegerCraftingPlanner。 */
public class PlannerKernelIntegrationTest {
    private static final BigInteger ZERO = BigInteger.ZERO;
    private static final BigInteger ONE = BigInteger.ONE;

    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static IAEItemStack a() {
        return SimulationEnv.block(Blocks.DIRT);
    }

    private static IAEItemStack b() {
        return SimulationEnv.block(Blocks.COBBLESTONE);
    }

    private static IAEItemStack c() {
        return SimulationEnv.block(Blocks.GRAVEL);
    }

    private static IAEItemStack d() {
        return SimulationEnv.block(Blocks.SAND);
    }

    private static IAEItemStack e() {
        return SimulationEnv.block(Blocks.GLASS);
    }

    private static IAEItemStack rawR() {
        return SimulationEnv.block(Blocks.STONE);
    }

    private static IAEItemStack canon(IAEItemStack stack) {
        return RecursiveCraftingHelper.canon(stack);
    }

    private static SearchBudget budget() {
        return new SearchBudget(200000, 2000000, 50000000, System.nanoTime() + 60000000000L);
    }

    private static Map<IAEItemStack, BigInteger> stock(Object... pairs) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            IAEItemStack key = canon((IAEItemStack) pairs[index]);
            BigInteger amount = BigInteger.valueOf(((Number) pairs[index + 1]).longValue());
            if (amount.signum() > 0) {
                result.put(key, amount);
            }
        }
        return result;
    }

    private static ICraftingPatternDetails pattern(IAEItemStack root, long output, IAEItemStack... inputs) {
        ProcessingPatternBuilder builder = new ProcessingPatternBuilder(SimulationEnv.mult(root, output));
        for (IAEItemStack input : inputs) {
            builder.addPreciseInput(1, input);
        }
        return builder.build();
    }

    private static NetworkPatternIndex index(SimulationEnv env, ICraftingPatternDetails... patterns) {
        for (ICraftingPatternDetails pattern : patterns) {
            env.addPattern(pattern);
        }
        return NetworkPatternIndex.of(env.craftingGrid());
    }

    /** 直接按规划器同款口径解单元模型，作为对照基准。 */
    private static IntegerSolver.Result directUnitSolve(NetworkPatternIndex index, IAEItemStack root,
            BigInteger target, Map<IAEItemStack, BigInteger> stock) throws InterruptedException {
        RecipeUnitPartition partition = index.requestPartition();
        List<IAEItemStack> keys = partition.members(partition.find(canon(root)));
        Map<IAEItemStack, BigInteger> demands = new LinkedHashMap<>();
        demands.put(canon(root), target.add(stock.getOrDefault(canon(root), ZERO)));
        IntegerModel model = IntegerModelBuilder.build(index, keys, stock, demands);
        List<Integer> demandRows = new ArrayList<>();
        for (int row = 0; row < model.keys.size(); row++) {
            if (demands.getOrDefault(model.keys.get(row), ZERO).signum() > 0) {
                demandRows.add(row);
            }
        }
        IntegerSolver.Result result = IntegerSolver.solve(model, demandRows, budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        return result;
    }

    private static Map<String, BigInteger> executionCounts(List<IntegerPlan.Execution> executions) {
        Map<String, BigInteger> counts = new LinkedHashMap<>();
        for (IntegerPlan.Execution execution : executions) {
            counts.merge(RecursiveCraftingHelper.canon(execution.pattern.getPrimaryOutput()).toString(),
                    execution.count, BigInteger::add);
        }
        return counts;
    }

    private static Map<String, BigInteger> positiveCounts(IntegerSolver.Result result, IntegerModel model) {
        Map<String, BigInteger> counts = new LinkedHashMap<>();
        for (int column = 0; column < result.executions.length; column++) {
            if (result.executions[column].signum() > 0) {
                counts.merge(RecursiveCraftingHelper.canon(model.variables.get(column).pattern.getPrimaryOutput())
                        .toString(), result.executions[column], BigInteger::add);
            }
        }
        return counts;
    }

    private static boolean anyKernelUsed(ImProfile profile) {
        for (ImProfile.Unit unit : profile.units) {
            if (unit.kernelUsed) {
                return true;
            }
        }
        return false;
    }

    @Test
    public void twoActivityCycleIsAdoptedByPlanner() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = index(env,
                pattern(a(), 2, b(), rawR()),
                pattern(b(), 2, a()));
        Map<IAEItemStack, BigInteger> stock = stock(a(), 1, b(), 1, rawR(), 4);
        BigInteger target = BigInteger.valueOf(2);
        ImProfile profile = new ImProfile();
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, a(), target, stock, budget(), profile);
        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason);
        assertTrue(plan.missing.isEmpty(), "无缺料: " + plan.missing);
        assertNotNull(plan.witness);
        assertTrue(anyKernelUsed(profile), "双活动循环单元必须走小核");
        boolean kind = false;
        for (ImProfile.Unit unit : profile.units) {
            if (unit.kernelUsed) {
                kind = "CYCLE".equals(unit.kernelKind);
            }
        }
        assertTrue(kind);

        IntegerSolver.Result direct = directUnitSolve(index, a(), target, stock);
        IntegerModel directModel = IntegerModelBuilder.build(index,
                index.requestPartition().members(index.requestPartition().find(canon(a()))), stock,
                singletonDemand(a(), target, stock));
        assertEquals(positiveCounts(direct, directModel), executionCounts(plan.executions),
                "小核接入后的执行必须与直接单元求解一致");
        Map<IAEItemStack, BigInteger> directMissing = new LinkedHashMap<>();
        for (int row = 0; row < direct.deficits.length; row++) {
            if (direct.deficits[row].signum() > 0) {
                directMissing.put(directModel.keys.get(row), direct.deficits[row]);
            }
        }
        assertEquals(directMissing, plan.missing);

        ImProfile repeated = new ImProfile();
        IntegerPlan again = IntegerCraftingPlanner.solve(index, a(), target, stock, budget(), repeated);
        assertEquals(plan.status, again.status);
        assertEquals(executionCounts(plan.executions), executionCounts(again.executions));
        assertEquals(plan.missing, again.missing);
        assertTrue(anyKernelUsed(repeated));
    }

    private static Map<IAEItemStack, BigInteger> singletonDemand(IAEItemStack root, BigInteger target,
            Map<IAEItemStack, BigInteger> stock) {
        Map<IAEItemStack, BigInteger> demands = new LinkedHashMap<>();
        demands.put(canon(root), target.add(stock.getOrDefault(canon(root), ZERO)));
        return demands;
    }

    @Test
    public void threeActivityCycleIsAdoptedByPlanner() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = index(env,
                pattern(a(), 2, c(), rawR()),
                pattern(b(), 2, a()),
                pattern(c(), 2, b()));
        Map<IAEItemStack, BigInteger> stock = stock(a(), 1, b(), 1, c(), 1, rawR(), 3);
        ImProfile profile = new ImProfile();
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, a(), ONE, stock, budget(), profile);
        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason);
        assertTrue(anyKernelUsed(profile), "三活动循环单元必须走小核");

        IntegerSolver.Result direct = directUnitSolve(index, a(), ONE, stock);
        IntegerModel directModel = IntegerModelBuilder.build(index,
                index.requestPartition().members(index.requestPartition().find(canon(a()))), stock,
                singletonDemand(a(), ONE, stock));
        assertEquals(positiveCounts(direct, directModel), executionCounts(plan.executions));
    }

    @Test
    public void nonKernelShapedUnitFallsBack() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = index(env,
                pattern(a(), 2, b()),
                pattern(b(), 2, c()),
                pattern(c(), 2, d()),
                pattern(d(), 2, e()),
                pattern(e(), 2, a()));
        Map<IAEItemStack, BigInteger> stock = stock(a(), 1, b(), 1, c(), 1, d(), 1, e(), 1);
        ImProfile profile = new ImProfile();
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, a(), ONE, stock, budget(), profile);
        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason);
        for (ImProfile.Unit unit : profile.units) {
            assertTrue(!unit.kernelUsed, "五活动环超出小核形状，必须回退");
        }
        IntegerSolver.Result direct = directUnitSolve(index, a(), ONE, stock);
        IntegerModel directModel = IntegerModelBuilder.build(index,
                index.requestPartition().members(index.requestPartition().find(canon(a()))), stock,
                singletonDemand(a(), ONE, stock));
        assertEquals(positiveCounts(direct, directModel), executionCounts(plan.executions));
    }

    @Test
    public void upstreamMultiDemandUnitUsesKernel() throws Exception {
        SimulationEnv env = new SimulationEnv();
        NetworkPatternIndex index = index(env,
                pattern(a(), 1, b(), c()),
                pattern(b(), 2, c()),
                pattern(c(), 2, b()));
        Map<IAEItemStack, BigInteger> stock = stock(b(), 1);
        ImProfile profile = new ImProfile();
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, a(), ONE, stock, budget(), profile);
        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason);
        assertTrue(plan.missing.isEmpty(), "无缺料: " + plan.missing);
        assertNotNull(plan.witness);
        assertTrue(anyKernelUsed(profile), "上游 B/C 双需求单元必须走多需求小核");
        assertTrue(executionCounts(plan.executions).containsKey(canon(b()).toString()));
        assertTrue(executionCounts(plan.executions).containsKey(canon(c()).toString()));
    }

    @Test
    public void missingMaterialAndWitnessFailureStayHonest() throws Exception {
        SimulationEnv missingEnv = new SimulationEnv();
        NetworkPatternIndex missingIndex = index(missingEnv,
                pattern(a(), 2, b(), rawR()),
                pattern(b(), 2, a()));
        IntegerPlan missingPlan = IntegerCraftingPlanner.solve(missingIndex, a(), ONE, stock(a(), 1, b(), 1),
                budget(), new ImProfile());
        assertEquals(IntegerPlan.Status.INFEASIBLE, missingPlan.status, missingPlan.reason);
        assertTrue(missingPlan.missing.containsKey(canon(rawR())), "缺料必须如实报告: " + missingPlan.missing);
        assertEquals(null, missingPlan.witness);

        SimulationEnv blockedEnv = new SimulationEnv();
        NetworkPatternIndex blockedIndex = index(blockedEnv,
                pattern(a(), 2, b()),
                pattern(b(), 2, a()));
        IntegerPlan blocked = IntegerCraftingPlanner.solve(blockedIndex, a(), ONE, stock(), budget(),
                new ImProfile());
        assertEquals(IntegerPlan.Status.UNRESOLVED, blocked.status, blocked.reason);
        assertEquals(null, blocked.witness, "无法启动的循环不能伪造见证");
    }
}

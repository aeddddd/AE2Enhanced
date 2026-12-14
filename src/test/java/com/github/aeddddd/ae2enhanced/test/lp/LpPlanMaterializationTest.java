package com.github.aeddddd.ae2enhanced.test.lp;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.im.IntegerCraftingPlanner;
import com.github.aeddddd.ae2enhanced.im.IntegerPlan;
import com.github.aeddddd.ae2enhanced.im.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.im.SearchBudget;
import com.github.aeddddd.ae2enhanced.test.support.ImTestSupport.MiniWeb;
import com.github.aeddddd.ae2enhanced.test.support.PlanView;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import net.minecraft.init.Blocks;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.github.aeddddd.ae2enhanced.test.support.ImTestSupport.buildMiniWeb;
import static com.github.aeddddd.ae2enhanced.test.support.ImTestSupport.canon;
import static com.github.aeddddd.ae2enhanced.test.support.SimulationEnv.block;
import static com.github.aeddddd.ae2enhanced.test.support.SimulationEnv.mult;
import static org.junit.jupiter.api.Assertions.*;

/**
 * M5 物化与对账测试:LP 路径全链(求解 → 重演对账 → 物化原生树 → dive/populatePlan).
 * <p>断言 patternTimes(树遍历 crafts 聚合)、usedItems(populatePlan)、
 * missingItems(dive 记账)与手工推导一致.</p>
 */
public class LpPlanMaterializationTest {

    /** 催化合并单元:1A→1X+1B, 1B→1A,种子 A=1,请求 X=10 → p1=10, p2=9, used=A×1. */
    @Test
    public void catalyticMergedUnit() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = block(Blocks.STONE);
        IAEItemStack x = block(Blocks.COBBLESTONE);
        IAEItemStack b = block(Blocks.DIRT);
        ICraftingPatternDetails p1 = env.addPattern(new ProcessingPatternBuilder(x, b)
                .addPreciseInput(1, a).build());
        ICraftingPatternDetails p2 = env.addPattern(new ProcessingPatternBuilder(a)
                .addPreciseInput(1, b).build());
        env.addStoredItem(a);

        PlanView plan = PlanView.of(env.runIm(mult(x, 10)));
        assertFalse(plan.simulation(), "计划应成功: " + plan.missingItems());
        assertEquals(10L, plan.patternTimes().getOrDefault(p1, 0L));
        assertEquals(9L, plan.patternTimes().getOrDefault(p2, 0L));
        assertEquals(1L, plan.usedItems().getOrDefault(canon(a), 0L), "used = 种子 A×1");
        assertTrue(plan.missingItems().isEmpty(), "不应缺料: " + plan.missingItems());
    }

    /** 跨单元链:X←A(原料),库存 A=4,请求 X=10 → used=A×4, missing=A×6,模拟标志. */
    @Test
    public void crossUnitChainMissing() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack x = block(Blocks.STONE);
        IAEItemStack a = block(Blocks.COBBLESTONE);
        ICraftingPatternDetails px = env.addPattern(new ProcessingPatternBuilder(x)
                .addPreciseInput(1, a).build());
        env.addStoredItem(mult(a, 4));

        PlanView plan = PlanView.of(env.runIm(mult(x, 10)));
        assertTrue(plan.simulation(), "缺料计划应置模拟标志");
        assertEquals(10L, plan.patternTimes().getOrDefault(px, 0L));
        // usedItems 口径:ImCraftingJob.populatePlan 会把 missing 条目回注 plan 列表
        // (既有显示修复,LP 路径同)——used 4 + missing 6 合并显示为 10
        assertEquals(10L, plan.usedItems().getOrDefault(canon(a), 0L), "used(4) + missing 回注(6)");
        assertEquals(6L, plan.missingItems().getOrDefault(canon(a), 0L));
    }

    @Test
    public void costlyRecipeShowsInputsInsteadOfMissingItsOwnOutput() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack root = block(Blocks.STONE);
        IAEItemStack raw = block(Blocks.DIRT);
        ICraftingPatternDetails recipe = env.addPattern(new ProcessingPatternBuilder(root)
                .addPreciseInput(9, raw).build());
        env.addStoredItem(mult(raw, 2));
        env.addStoredItem(mult(root, 64));

        PlanView view = PlanView.of(env.runIm(root));
        assertFalse(view.usedItems().containsKey(canon(root)));
        assertTrue(view.simulation());
        assertEquals(1L, view.patternTimes().getOrDefault(recipe, 0L));
        assertEquals(7L, view.missingItems().getOrDefault(canon(raw), 0L));
        assertFalse(view.missingItems().containsKey(canon(root)));
        assertEquals(9L, view.usedItems().getOrDefault(canon(raw), 0L));
    }

    @Test
    public void competingRecipesExpandTheCheaperShortage() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack root = block(Blocks.STONE);
        IAEItemStack a = block(Blocks.DIRT);
        IAEItemStack b = block(Blocks.COBBLESTONE);
        env.addPattern(new ProcessingPatternBuilder(root).addPreciseInput(9, a).build());
        ICraftingPatternDetails cheaper = env.addPattern(new ProcessingPatternBuilder(root)
                .addPreciseInput(8, b).build());

        PlanView view = PlanView.of(env.runIm(root));
        assertTrue(view.simulation());
        assertEquals(1L, view.patternTimes().getOrDefault(cheaper, 0L));
        assertEquals(8L, view.missingItems().getOrDefault(canon(b), 0L));
        assertEquals(1, view.missingItems().size());
    }

    @Test
    public void jointDemandExpandsBothPrimaryRecipesWithLinkedOutputs() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack root = block(Blocks.STONE);
        IAEItemStack a = block(Blocks.DIRT);
        IAEItemStack b = block(Blocks.SAND);
        IAEItemStack shared = block(Blocks.GRAVEL);
        IAEItemStack leaf = block(Blocks.COBBLESTONE);
        env.addPattern(new ProcessingPatternBuilder(root).addPreciseInput(1, a).addPreciseInput(1, b).build());
        env.addPattern(new ProcessingPatternBuilder(a, shared).addPreciseInput(9, leaf).build());
        env.addPattern(new ProcessingPatternBuilder(b, shared).addPreciseInput(7, leaf).build());
        PlanView view = PlanView.of(env.runIm(root));
        assertTrue(view.simulation());
        assertEquals(3, view.patternTimes().size());
        assertEquals(1, view.missingItems().size());
        assertEquals(16L, view.missingItems().getOrDefault(canon(leaf), 0L));
    }

    @Test
    public void seededAlternativesSelectTheRunnableRoute() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack root = block(Blocks.STONE);
        IAEItemStack catalyst = block(Blocks.DIRT);
        IAEItemStack leaf = block(Blocks.SAND);
        env.addPattern(new ProcessingPatternBuilder(root, catalyst).withPriority(10)
                .addPreciseInput(1, catalyst).build());
        ICraftingPatternDetails alternative = env.addPattern(new ProcessingPatternBuilder(root)
                .addPreciseInput(3, leaf).build());
        env.addStoredItem(mult(leaf, 3));
        PlanView view = PlanView.of(env.runIm(root));
        assertFalse(view.simulation());
        assertEquals(1L, view.patternTimes().getOrDefault(alternative, 0L));
        assertTrue(view.missingItems().isEmpty());
    }

    @Test
    public void missingSeedOnlyChargesTheChosenAlternativeOnce() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack root = block(Blocks.STONE);
        IAEItemStack a = block(Blocks.DIRT);
        IAEItemStack b = block(Blocks.SAND);
        env.addPattern(new ProcessingPatternBuilder(root, a).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(root, mult(b, 3)).addPreciseInput(3, b).build());
        PlanView view = PlanView.of(env.runIm(mult(root, 7)));
        assertTrue(view.simulation());
        assertEquals(1, view.patternTimes().size());
        assertEquals(1, view.missingItems().size());
        assertEquals(1L, view.missingItems().getOrDefault(canon(a), 0L));
    }

    @Test
    public void selfGrowthAlternativesSeparateProductionAndStartup() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack root = block(Blocks.STONE);
        ICraftingPatternDetails cheaper = env.addPattern(new ProcessingPatternBuilder(mult(root, 2))
                .addPreciseInput(1, root).build());
        env.addPattern(new ProcessingPatternBuilder(mult(root, 3)).addPreciseInput(2, root).build());
        PlanView view = PlanView.of(env.runIm(root));
        assertTrue(view.simulation());
        assertEquals(1L, view.patternTimes().getOrDefault(cheaper, 0L));
        assertEquals(1L, view.missingItems().getOrDefault(canon(root), 0L));
    }

    @Test
    public void alternativeWithPartialReturnStillNeedsLastInput() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack root = block(Blocks.STONE);
        IAEItemStack raw = block(Blocks.DIRT);
        env.addPattern(new ProcessingPatternBuilder(root, raw).addPreciseInput(4, raw).build());
        env.addPattern(new ProcessingPatternBuilder(root).addPreciseInput(9, block(Blocks.SAND)).build());
        env.addStoredItem(mult(raw, 3));
        PlanView view = PlanView.of(env.runIm(root));
        assertTrue(view.simulation());
        assertEquals(1L, view.missingItems().getOrDefault(canon(raw), 0L));
        assertEquals(4L, view.usedItems().getOrDefault(canon(raw), 0L));
    }

    @Test
    public void unusedConsumerCannotBorrowTheLastReturn() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack root = block(Blocks.STONE);
        IAEItemStack raw = block(Blocks.DIRT);
        env.addPattern(new ProcessingPatternBuilder(root, raw).addPreciseInput(4, raw).build());
        env.addPattern(new ProcessingPatternBuilder(root).addPreciseInput(9, raw).build());
        env.addStoredItem(mult(raw, 3));
        PlanView view = PlanView.of(env.runIm(root));
        assertTrue(view.simulation());
        assertEquals(1L, view.missingItems().getOrDefault(canon(raw), 0L));
        assertEquals(4L, view.usedItems().getOrDefault(canon(raw), 0L));
    }

    @Test
    public void shortageShowsOnlyTheRequiredRootSeed() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack root = block(Blocks.STONE);
        env.addPattern(new ProcessingPatternBuilder(mult(root, 2)).addPreciseInput(1, root)
                .addPreciseInput(1, block(Blocks.SAND)).build());
        env.addStoredItem(mult(root, 10));
        PlanView view = PlanView.of(env.runIm(root));
        assertTrue(view.simulation());
        assertEquals(1L, view.usedItems().getOrDefault(canon(root), 0L));
    }

    @Test
    public void mixedBatchSizesMinimizeExpandedShortage() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack root = block(Blocks.STONE);
        IAEItemStack a = block(Blocks.DIRT);
        IAEItemStack b = block(Blocks.COBBLESTONE);
        env.addPattern(new ProcessingPatternBuilder(mult(root, 2)).addPreciseInput(5, a).build());
        env.addPattern(new ProcessingPatternBuilder(root).addPreciseInput(3, b).build());

        PlanView view = PlanView.of(env.runIm(mult(root, 3)));
        assertTrue(view.simulation());
        assertEquals(2, view.patternTimes().size());
        assertEquals(5L, view.missingItems().getOrDefault(canon(a), 0L));
        assertEquals(3L, view.missingItems().getOrDefault(canon(b), 0L));
    }

    @Test
    public void partialReturnIsOnlyAvailableAfterTheFirstCraft() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack root = block(Blocks.STONE);
        IAEItemStack raw = block(Blocks.DIRT);
        env.addPattern(new ProcessingPatternBuilder(root, raw).addPreciseInput(4, raw).build());
        env.addStoredItem(mult(raw, 3));

        PlanView view = PlanView.of(env.runIm(mult(root, 2)));
        assertTrue(view.simulation());
        assertEquals(4L, view.missingItems().getOrDefault(canon(raw), 0L));
        assertEquals(7L, view.usedItems().getOrDefault(canon(raw), 0L));
    }

    @Test
    public void costlyIntermediateShowsRemainingBatchesAndLeafDeficit() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack root = block(Blocks.STONE);
        IAEItemStack mid = block(Blocks.COBBLESTONE);
        IAEItemStack raw = block(Blocks.DIRT);
        env.addPattern(new ProcessingPatternBuilder(root).addPreciseInput(5, mid).build());
        ICraftingPatternDetails recipe = env.addPattern(new ProcessingPatternBuilder(mult(mid, 2))
                .addPreciseInput(9, raw).build());
        env.addStoredItem(mid);
        env.addStoredItem(mult(raw, 9));

        PlanView view = PlanView.of(env.runIm(root));
        assertTrue(view.simulation());
        assertEquals(2L, view.patternTimes().getOrDefault(recipe, 0L));
        assertEquals(9L, view.missingItems().getOrDefault(canon(raw), 0L));
        assertFalse(view.missingItems().containsKey(canon(mid)));
    }

    /** 无种子自增环必须显示为缺 1 个种子，而不是“未解出但无缺料”。 */
    @Test
    public void noSeedDupIsInfeasibleWithMissingSeed() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = block(Blocks.STONE);
        ICraftingPatternDetails dup = env.addPattern(new ProcessingPatternBuilder(mult(a, 2))
                .addPreciseInput(1, a).build());
        com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob job =
                (com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob) env.runIm(mult(a, 10));
        assertEquals(com.github.aeddddd.ae2enhanced.im.IntegerPlan.Status.INFEASIBLE,
                job.integerPlanForTest().status);
        assertTrue(PlanView.of(job).simulation());
        assertEquals(1L, PlanView.of(job).missingItems().getOrDefault(canon(a), 0L));
        assertEquals(BigInteger.ONE, job.integerPlanForTest().rootDeficit);
        assertEquals(10L, PlanView.of(job).patternTimes().getOrDefault(dup, 0L));
        assertFalse(job.integerPlanForTest().materializable());
    }

    /** 有种子自增环:库存 A=1,请求 10 → 全额生产 dup=10, used=A×1(点火种子,期末返还),无缺失. */
    @Test
    public void seededDupMaterialized() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = block(Blocks.STONE);
        ICraftingPatternDetails dup = env.addPattern(new ProcessingPatternBuilder(mult(a, 2))
                .addPreciseInput(1, a).build());
        env.addStoredItem(a);

        PlanView plan = PlanView.of(env.runIm(mult(a, 10)));
        assertFalse(plan.simulation(), "计划应成功: " + plan.missingItems());
        assertEquals(10L, plan.patternTimes().getOrDefault(dup, 0L));
        assertEquals(1L, plan.usedItems().getOrDefault(canon(a), 0L), "used = 种子 A×1");
        assertTrue(plan.missingItems().isEmpty());
    }

    /** 25 号种子可先增殖，再沿链交付；局部候选缺料不能掩盖可执行路线。 */
    @Test
    public void miniWebWithOneSeedCanDeliverTheOrder() {
        SimulationEnv env = new SimulationEnv();
        MiniWeb web = buildMiniWeb(env);
        env.addStoredItem(web.keys[25]);
        com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob job =
                (com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob) env.runIm(mult(web.keys[0], 100));
        IntegerPlan integerPlan = job.integerPlanForTest();
        assertTrue(integerPlan.materializable(), integerPlan.reason + " " + integerPlan.missing);
        assertEquals(BigInteger.valueOf(100), integerPlan.target);
        assertEquals(BigInteger.ONE, integerPlan.initialExtractions.get(canon(web.keys[25])));
        assertTrue(integerPlan.missing.isEmpty());
        assertFalse(PlanView.of(job).simulation());
    }

    /** 额外的原料没有来源，即使环能运行，缺料候选也只能提供可重放前缀。 */
    @Test
    public void miniWebApproximateShortfallHasReplayablePrefix() throws Exception {
        SimulationEnv env = new SimulationEnv();
        MiniWeb web = buildMiniWeb(env);
        IAEItemStack target = block(Blocks.OBSIDIAN);
        IAEItemStack raw = block(Blocks.GOLD_BLOCK);
        IAEItemStack available = block(Blocks.IRON_BLOCK);
        IAEItemStack intermediate = block(Blocks.COAL_BLOCK);
        env.addPattern(new ProcessingPatternBuilder(intermediate).addPreciseInput(1, available).build());
        env.addPattern(new ProcessingPatternBuilder(target).addPreciseInput(100, web.keys[0])
                .addPreciseInput(1, raw).addPreciseInput(1, intermediate).build());
        Map<IAEItemStack, BigInteger> stock = new LinkedHashMap<>();
        stock.put(canon(available), BigInteger.ONE);
        stock.put(canon(web.keys[25]), BigInteger.ONE);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        IntegerPlan integerPlan = IntegerCraftingPlanner.solve(index, target, BigInteger.ONE,
                new LinkedHashMap<>(stock), new SearchBudget(0, 0, 1, Long.MAX_VALUE));
        assertEquals(IntegerPlan.Status.INFEASIBLE, integerPlan.status, integerPlan.reason);
        assertTrue(integerPlan.approximate);
        assertTrue(integerPlan.reason.contains("未证明全局不可行"), integerPlan.reason);
        assertTrue(integerPlan.partialStepsForTest() > 0);
        assertFalse(integerPlan.materializable());
        assertEquals(BigInteger.ONE, integerPlan.missing.get(canon(raw)));
        assertNull(integerPlan.verifyPartialWitnessForTest(index, stock));
    }

    /** 发射台键:请求 100 全由发射满足,无执行/无 used/无缺失. */
    @Test
    public void emitterMaterialized() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack e = block(Blocks.STONE);
        env.addEmitable(e);

        PlanView plan = PlanView.of(env.runIm(mult(e, 100)));
        assertFalse(plan.simulation(), "发射台计划应成功");
        assertTrue(plan.patternTimes().isEmpty(), "发射台不应有样板执行");
        assertTrue(plan.usedItems().isEmpty(), "发射台不应有 used: " + plan.usedItems());
        assertTrue(plan.missingItems().isEmpty());
    }

    /** 全额生产:请求物自身库存不抵交付——库存 X 不动,照常生产 X×10,
     * 实取原料 a×10(与原生 CraftingJob.ignore(output) 同语义). */
    @Test
    public void stockDirectDelivery() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack x = block(Blocks.STONE);
        IAEItemStack a = block(Blocks.COBBLESTONE);
        ICraftingPatternDetails p = env.addPattern(
                new ProcessingPatternBuilder(x).addPreciseInput(1, a).build());
        env.addStoredItem(mult(x, 64));
        env.addStoredItem(mult(a, 64));

        PlanView plan = PlanView.of(env.runIm(mult(x, 10)));
        assertFalse(plan.simulation());
        assertEquals(10L, plan.patternTimes().getOrDefault(p, 0L), "库存不抵交付,全额生产");
        assertEquals(10L, plan.usedItems().getOrDefault(canon(a), 0L), "used = 原料 a×10");
        assertEquals(0L, plan.usedItems().getOrDefault(canon(x), 0L), "used 不含请求物本身");
        assertTrue(plan.missingItems().isEmpty());
    }

    /** 执行层端到端:催化合并单元计划提交执行——完成、无死锁、CPU 无残留、交付足额. */
    @Test
    public void catalyticExecutionEndToEnd() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = block(Blocks.STONE);
        IAEItemStack x = block(Blocks.COBBLESTONE);
        IAEItemStack b = block(Blocks.DIRT);
        ICraftingPatternDetails p1 = env.addPattern(new ProcessingPatternBuilder(x, b)
                .addPreciseInput(1, a).build());
        ICraftingPatternDetails p2 = env.addPattern(new ProcessingPatternBuilder(a)
                .addPreciseInput(1, b).build());
        env.addStoredItem(a);

        PlanView plan = PlanView.of(env.runIm(mult(x, 10)));
        assertFalse(plan.simulation());
        Map<IAEItemStack, Long> network = new LinkedHashMap<>();
        network.put(canon(a), 1L);
        for (List<ICraftingPatternDetails> order : com.github.aeddddd.ae2enhanced.test.support.ExecutionHarness
                .pushOrders(java.util.Arrays.asList(p1, p2))) {
            com.github.aeddddd.ae2enhanced.test.support.ExecutionHarness.Result result =
                    com.github.aeddddd.ae2enhanced.test.support.ExecutionHarness.execute(plan, network,
                            com.github.aeddddd.ae2enhanced.test.support.ExecutionHarness.Options
                                    .gameDefaults(), order);
            assertTrue(result.completed, "订单应完成 [ticks=" + result.ticks + "]");
            assertFalse(result.deadlock);
            result.cpuInventory.forEach((k, v) -> assertEquals(0L, (long) v, "CPU 残留 " + k));
            assertEquals(10L, result.delivered);
        }
    }

    /** 执行层端到端:有种子自增环计划(used=种子 1,crafts=9)提交执行. */
    @Test
    public void seededDupExecutionEndToEnd() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = block(Blocks.STONE);
        ICraftingPatternDetails dup = env.addPattern(new ProcessingPatternBuilder(mult(a, 2))
                .addPreciseInput(1, a).build());
        env.addStoredItem(a);

        PlanView plan = PlanView.of(env.runIm(mult(a, 10)));
        assertFalse(plan.simulation());
        Map<IAEItemStack, Long> network = new LinkedHashMap<>();
        network.put(canon(a), 1L);
        com.github.aeddddd.ae2enhanced.test.support.ExecutionHarness.Result result =
                com.github.aeddddd.ae2enhanced.test.support.ExecutionHarness.execute(plan, network,
                        com.github.aeddddd.ae2enhanced.test.support.ExecutionHarness.Options
                                .gameDefaults(),
                        java.util.Collections.singletonList(dup));
        assertTrue(result.completed, "订单应完成 [ticks=" + result.ticks + "]");
        assertFalse(result.deadlock);
        result.cpuInventory.forEach((k, v) -> assertEquals(0L, (long) v, "CPU 残留 " + k));
        assertEquals(10L, result.delivered);
    }

    // ===== 工具(公共助手见 ImTestSupport) =====
}

package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import net.minecraft.item.Item;

import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RequestConfigSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;
import com.github.aeddddd.ae2enhanced.test.lp.SnapshotPlanSupport;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/**
 * 真实快照 FULL 库存（每键 2^40）下的递归升维请求：单元内存在回边不落在目标行的环，
 * 通用需求路径必须经库存边界断环后给出候选，而不是 UNRESOLVED。
 *
 * <p>只按快照内容重建资源与请求，生产逻辑不读物品名；请求键仅用于定位测试目标。
 * 完整结论必须可物化且有完整见证；近似缺料必须带精确缺料与可重放的部分见证。</p>
 */
@Tag("benchmark")
public class RealStockPathCandidateTest {
    private static final String SNAPSHOT_PATH = "research/plansnapshot/plansnapshot-20260915-211027.json";
    private static final String REQUEST_ID = "contenttweaker:recursion_of_dimensional_ascension";
    private static final long DEADLINE_NANOS = 60_000_000_000L;

    @BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    @Test
    public void fullStockAscensionRequestIsResolved() throws Exception {
        File file = new File(SNAPSHOT_PATH);
        assertTrue(file.isFile(), "缺少真实计划快照: " + SNAPSHOT_PATH
                + "；请把开发实例 logs/ae2enhanced/ 下的 plansnapshot-*.json 复制到 research/plansnapshot/，"
                + "再运行 ./gradlew test --tests '*RealStockPathCandidateTest*' -PtestIncludeTags=benchmark");
        PlanSnapshot snapshot = PlanSnapshot.load(file);
        com.github.aeddddd.ae2enhanced.diag.DiagSwitch.setOverride(
                com.github.aeddddd.ae2enhanced.diag.DiagSwitch.SPECIAL_CRAFTING, false);
        Map<String, Item> items = new HashMap<>();
        SimulationEnv env = SnapshotPlanSupport.envOf(snapshot, items);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        assertNotNull(index, "快照模拟网格必须提供样板索引");

        List<PlanSnapshot.StackRef> requests = ascensionRequests(snapshot, items);
        assertFalse(requests.isEmpty(), "快照必须包含递归升维请求");
        PlanSnapshot.StackRef base = null;
        for (PlanSnapshot.StackRef request : requests) {
            if (request.nbt == null || request.nbt.isEmpty()) {
                base = request;
                break;
            }
        }
        assertNotNull(base, "递归升维基底请求必须存在");

        Inputs inputs = new Inputs(snapshot, env, index, items, RequestConfigSnapshot.capture());
        assertLegal(inputs, base);
        for (PlanSnapshot.StackRef request : requests) {
            Attempt attempt = solve(inputs, request);
            assertNotEquals(IntegerPlan.Status.UNRESOLVED, attempt.plan.status,
                    "递归升维变体不得 UNRESOLVED: " + request.nbt + " " + attempt.plan.reason);
        }
    }

    /** 固定快照里 id 相同、按内容去重的请求（基底与 I–V 变体），数量固定为 1。 */
    private static List<PlanSnapshot.StackRef> ascensionRequests(PlanSnapshot snapshot, Map<String, Item> items) {
        List<PlanSnapshot.StackRef> requests = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        for (PlanSnapshot.PatternEntry entry : snapshot.patterns) {
            for (PlanSnapshot.StackRef ref : entry.outputs) {
                if (ref == null || !REQUEST_ID.equals(ref.id)) {
                    continue;
                }
                String key = StableOrder.keyOf(SnapshotPlanSupport.toAe(ref, items));
                if (keys.contains(key)) {
                    continue;
                }
                keys.add(key);
                PlanSnapshot.StackRef copy = new PlanSnapshot.StackRef();
                copy.id = ref.id;
                copy.meta = ref.meta;
                copy.nbt = ref.nbt;
                copy.count = 1;
                requests.add(copy);
            }
        }
        return requests;
    }

    private static final class Inputs {
        final PlanSnapshot snapshot;
        final SimulationEnv env;
        final NetworkPatternIndex index;
        final Map<String, Item> items;
        final RequestConfigSnapshot config;

        Inputs(PlanSnapshot snapshot, SimulationEnv env, NetworkPatternIndex index, Map<String, Item> items,
                RequestConfigSnapshot config) {
            this.snapshot = snapshot;
            this.env = env;
            this.index = index;
            this.items = items;
            this.config = config;
        }
    }

    private static final class Attempt {
        final IntegerPlan plan;
        /** 规划前原始库存，用于部分见证重放。 */
        final Map<IAEItemStack, BigInteger> replayStock;

        Attempt(IntegerPlan plan, Map<IAEItemStack, BigInteger> replayStock) {
            this.plan = plan;
            this.replayStock = replayStock;
        }
    }

    private static Attempt solve(Inputs inputs, PlanSnapshot.StackRef request) throws InterruptedException {
        IAEItemStack root = SnapshotPlanSupport.toAe(request, inputs.items);
        SnapshotPlanSupport.StockSet stockSet = SnapshotPlanSupport.stockFor(
                SnapshotPlanSupport.StockMode.FULL, inputs.snapshot, inputs.env, inputs.index, null,
                inputs.items, root);
        assertTrue(stockSet.available, "FULL 库存必须可用: " + stockSet.detail);
        Map<IAEItemStack, BigInteger> replayStock = new LinkedHashMap<>(stockSet.stock);
        SearchBudget budget = new SearchBudget(inputs.config.imNodeBudget, inputs.config.imPivotBudget,
                inputs.config.imTableauCellBudget, System.nanoTime() + DEADLINE_NANOS);
        IntegerPlan plan = IntegerCraftingPlanner.solve(inputs.index, root, BigInteger.ONE,
                new LinkedHashMap<>(replayStock), budget);
        System.out.printf("[REAL-STOCK] %s nbt=%s 状态=%s 执行=%d 缺料=%d 见证=%s 部分=%d 可物化=%s 原因=%s%n",
                StableOrder.keyOf(root), request.nbt, plan.status, plan.executions.size(), plan.missing.size(),
                plan.witness == null ? 0 : plan.witness.steps.size(), plan.partialStepsForTest(), plan.materializable(),
                plan.reason);
        return new Attempt(plan, replayStock);
    }

    private static void assertLegal(Inputs inputs, PlanSnapshot.StackRef request) throws InterruptedException {
        Attempt attempt = solve(inputs, request);
        IntegerPlan plan = attempt.plan;
        assertNotEquals(IntegerPlan.Status.UNRESOLVED, plan.status,
                "FULL 库存下递归升维请求必须给出结论: " + plan.reason);
        if (plan.status == IntegerPlan.Status.INFEASIBLE) {
            assertTrue(plan.approximate, "缺料来自近似候选，必须保持近似标记");
            assertFalse(plan.missing.isEmpty(), "近似缺料必须给出精确缺料");
            assertNull(plan.witness, "近似缺料不得混用完整见证");
            assertTrue(plan.partialStepsForTest() > 0, "近似缺料必须给出非空部分见证");
            assertNull(plan.verifyPartialWitnessForTest(inputs.index, attempt.replayStock),
                    "部分见证必须能用规划前原始库存重放");
            return;
        }
        assertTrue(plan.materializable(), "完整结论必须可物化: " + plan.reason);
        assertNotNull(plan.witness, "完整结论必须携带完整调度见证");
        assertTrue(plan.missing.isEmpty(), "完整结论不得有缺料: " + plan.missing);
        assertEquals(0, plan.partialStepsForTest(), "完整结论不得混用部分见证");
    }
}

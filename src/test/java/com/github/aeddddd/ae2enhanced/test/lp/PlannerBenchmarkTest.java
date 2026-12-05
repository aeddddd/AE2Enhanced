package com.github.aeddddd.ae2enhanced.test.lp;

import java.io.File;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import net.minecraft.item.Item;

import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.RequestConfigSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;
import com.github.aeddddd.ae2enhanced.specialcrafting.im.ImProfile;
import com.github.aeddddd.ae2enhanced.specialcrafting.im.IntegerCraftingPlanner;
import com.github.aeddddd.ae2enhanced.specialcrafting.im.IntegerPlan;
import com.github.aeddddd.ae2enhanced.specialcrafting.im.SearchBudget;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/**
 * 计划器的统一真实快照入口。
 *
 * <p>请求默认按上游闭包规模（键数 → 内部边数 → 根键 SCC 大小 → StableOrder）
 * 从简到繁排序，根请求作为复杂终点追加；库存支持
 * {@code ZERO/SEED/RANDOM/SNAPSHOT/FULL} 梯度，并保留既有
 * {@code LEAVES}（无样板叶 2^4096）语义。</p>
 *
 * <pre>
 * ./gradlew test --tests '*PlannerBenchmarkTest*' -PtestIncludeTags=benchmark \
 *   -Dae2e.planreplay=research/plansnapshot/plansnapshot-20260915-211027.json \
 *   -Dae2e.benchRequests=20 -Dae2e.benchStock=GRADIENT -Dae2e.benchDeadlineMs=1000
 * </pre>
 */
@Tag("benchmark")
public class PlannerBenchmarkTest {
    private static final long[] DEFAULT_COUNTS = { 1, 64, 1024, 65536, 1000000 };

    private static BigInteger missingTotal(IntegerPlan plan) {
        BigInteger total = BigInteger.ZERO;
        for (BigInteger value : plan.missing.values()) {
            total = total.add(value);
        }
        return total;
    }

    /** 既有公开入口：{@code infinite=false} 为快照库存，{@code true} 叠加无样板叶 2^4096。 */
    public static Map<IAEItemStack, BigInteger> stockOf(PlanSnapshot snapshot, SimulationEnv env,
            NetworkPatternIndex index, Map<String, Item> items, IAEItemStack root, boolean infinite) {
        return SnapshotPlanSupport.leavesStock(snapshot, env, index, items, root, infinite);
    }

    /** 既有随机请求生成（legacy）：环内/环外交替 + 固定数量阶梯。 */
    private static List<PlanSnapshot.StackRef> buildRequests(PlanSnapshot snapshot, int requestCount) {
        List<PlanSnapshot.StackRef> requests = new ArrayList<>();
        requests.add(snapshot.root);
        List<PlanSnapshot.StackRef> pool = new ArrayList<>();
        for (PlanSnapshot.PatternEntry entry : snapshot.patterns) {
            if (entry.outputs == null) {
                continue;
            }
            for (PlanSnapshot.StackRef ref : entry.outputs) {
                if (ref != null && ref.id != null) {
                    pool.add(ref);
                }
            }
        }
        Map<String, Item> graphItems = new HashMap<>();
        SnapshotGraph graph = SnapshotGraph.analyze(SnapshotPlanSupport.envOf(snapshot, graphItems));
        Set<String> bigScc = graph.largestSccKeys();
        List<PlanSnapshot.StackRef> inScc = new ArrayList<>();
        List<PlanSnapshot.StackRef> outScc = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (PlanSnapshot.StackRef ref : pool) {
            String key = StableOrder.keyOf(SnapshotPlanSupport.toAe(ref, graphItems));
            if (seen.add(key)) {
                (bigScc.contains(key) ? inScc : outScc).add(ref);
            }
        }
        Random random = new Random(42);
        for (int index = 0; index < requestCount; index++) {
            PlanSnapshot.StackRef base;
            if (index % 2 == 0 && !inScc.isEmpty()) {
                base = inScc.get(random.nextInt(inScc.size()));
            } else if (!outScc.isEmpty()) {
                base = outScc.get(random.nextInt(outScc.size()));
            } else {
                base = inScc.get(random.nextInt(inScc.size()));
            }
            PlanSnapshot.StackRef request = new PlanSnapshot.StackRef();
            request.id = base.id;
            request.meta = base.meta;
            request.nbt = base.nbt;
            request.count = new long[] { 1, 64, 1024, 65536, 1000000 }[index % 5];
            requests.add(request);
        }
        return requests;
    }

    private static long[] requestCounts() {
        String spec = System.getProperty("ae2e.benchCounts");
        if (spec == null || spec.trim().isEmpty()) {
            return DEFAULT_COUNTS.clone();
        }
        String[] tokens = spec.split(",");
        long[] counts = new long[tokens.length];
        for (int i = 0; i < tokens.length; i++) {
            counts[i] = Math.max(1L, Long.parseLong(tokens[i].trim()));
        }
        return counts;
    }

    private static List<PlanSnapshot.StackRef> complexityRequests(List<SnapshotPlanSupport.RankedRequest> ranked) {
        long[] counts = requestCounts();
        List<PlanSnapshot.StackRef> requests = new ArrayList<>();
        for (int i = 0; i < ranked.size(); i++) {
            SnapshotPlanSupport.RankedRequest rankedRequest = ranked.get(i);
            PlanSnapshot.StackRef base = rankedRequest.ref;
            PlanSnapshot.StackRef request = new PlanSnapshot.StackRef();
            request.id = base.id;
            request.meta = base.meta;
            request.nbt = base.nbt;
            request.count = rankedRequest.root ? Math.max(1L, base.count)
                    : counts[i % counts.length];
            requests.add(request);
        }
        return requests;
    }

    private static SnapshotGraph.ClosureStats statsOf(SnapshotGraph graph, Map<String, Item> items,
            PlanSnapshot.StackRef ref) {
        IAEItemStack stack = SnapshotPlanSupport.toAe(ref, items);
        return stack == null ? new SnapshotGraph.ClosureStats(0, 0, 0) : graph.closureStats(stack);
    }

    private static final class RequestInfo {
        final String complexity;

        RequestInfo(String complexity) {
            this.complexity = complexity;
        }
    }

    private static final class ModeSummary {
        final SnapshotPlanSupport.StockMode mode;
        int cells;
        int available;
        int unavailable;
        int optimal;
        int feasible;
        int infeasible;
        int unresolved;
        int legal;
        int perfPass;
        int overBudget;
        long totalMs;

        ModeSummary(SnapshotPlanSupport.StockMode mode) {
            this.mode = mode;
        }

        void record(IntegerPlan plan, boolean withinDeadline) {
            this.cells++;
            this.available++;
            switch (plan.status) {
                case OPTIMAL:
                    this.optimal++;
                    break;
                case FEASIBLE:
                    this.feasible++;
                    break;
                case INFEASIBLE:
                    this.infeasible++;
                    break;
                case UNRESOLVED:
                    this.unresolved++;
                    break;
                default:
                    break;
            }
            // 合法结果包含所有非 UNRESOLVED 且已通过 assertPlanSemantics 的状态：
            // 精确/近似 INFEASIBLE 带可重放缺料或前缀见证时仍是既定门槛接受的合法诊断结果。
            boolean legalResult = plan.status != IntegerPlan.Status.UNRESOLVED;
            if (legalResult) {
                this.legal++;
                if (withinDeadline) {
                    this.perfPass++;
                }
            }
            if (!withinDeadline) {
                this.overBudget++;
            }
            this.totalMs += plan.wallMs;
        }

        String line() {
            return "库存=" + this.mode + " 格=" + this.cells + " 可用=" + this.available
                    + " 不可用=" + this.unavailable
                    + " OPTIMAL=" + this.optimal + " FEASIBLE=" + this.feasible
                    + " INFEASIBLE=" + this.infeasible + " UNRESOLVED=" + this.unresolved
                    + " 合法结果=" + this.legal + " 性能通过=" + this.perfPass
                    + " 超墙钟=" + this.overBudget + " 规划总耗时=" + this.totalMs + "ms";
        }
    }

    @Test
    public void benchmark() throws Exception {
        String path = System.getProperty("ae2e.planreplay");
        File file = path != null ? new File(path) : SnapshotGraph.latestSnapshot();
        org.junit.jupiter.api.Assertions.assertTrue(file != null && file.isFile(),
                "缺少计划快照（当前路径: "
                        + (file == null ? "无 -Dae2e.planreplay 且 research/plansnapshot/ 下无 plansnapshot-*.json"
                                : file.getPath())
                        + "）；请设置 -Dae2e.planreplay=research/plansnapshot/plansnapshot-20260915-211027.json，"
                        + "再运行 ./gradlew test --tests '*PlannerBenchmarkTest*' -PtestIncludeTags=benchmark");
        PlanSnapshot snapshot = PlanSnapshot.load(file);
        com.github.aeddddd.ae2enhanced.diag.DiagSwitch.setOverride(
                com.github.aeddddd.ae2enhanced.diag.DiagSwitch.SPECIAL_CRAFTING, false);
        Map<String, Item> items = new HashMap<>();
        SimulationEnv orderEnv = SnapshotPlanSupport.envOf(snapshot, items);
        SnapshotPlanSupport.toAe(snapshot.root, items);
        SnapshotGraph graph = SnapshotGraph.analyze(orderEnv);

        String orderSpec = System.getProperty("ae2e.benchRequestOrder", "complexity");
        boolean legacyOrder = "legacy".equalsIgnoreCase(orderSpec) || "random".equalsIgnoreCase(orderSpec);
        String selection = System.getProperty("ae2e.benchRequestSelection", "first");
        if (!legacyOrder && !"first".equalsIgnoreCase(selection) && !"span".equalsIgnoreCase(selection)
                && !"stratified".equalsIgnoreCase(selection)) {
            throw new IllegalArgumentException("未知请求取样: " + selection + "（可选 first/span）");
        }
        boolean span = "span".equalsIgnoreCase(selection) || "stratified".equalsIgnoreCase(selection);
        int requestCount = Integer.getInteger("ae2e.benchRequests", 20);
        List<PlanSnapshot.StackRef> requests;
        List<RequestInfo> infos = new ArrayList<>();
        if (legacyOrder) {
            requests = buildRequests(snapshot, requestCount);
            for (PlanSnapshot.StackRef request : requests) {
                infos.add(new RequestInfo(statsOf(graph, items, request).toString()));
            }
        } else if ("complexity".equalsIgnoreCase(orderSpec)) {
            List<SnapshotPlanSupport.RankedRequest> ranked = SnapshotPlanSupport.rankRequests(snapshot,
                    graph, items, requestCount, span);
            requests = complexityRequests(ranked);
            for (int i = 0; i < ranked.size(); i++) {
                infos.add(new RequestInfo(ranked.get(i).complexityText()));
            }
        } else {
            throw new IllegalArgumentException("未知请求排序: " + orderSpec + "（可选 complexity/legacy）");
        }
        int repeatRoot = Integer.getInteger("ae2e.repeatRoot", 1);
        PlanSnapshot.StackRef rootRef = snapshot.root;
        for (int repeat = 1; repeat < repeatRoot; repeat++) {
            PlanSnapshot.StackRef copy = new PlanSnapshot.StackRef();
            copy.id = rootRef.id;
            copy.meta = rootRef.meta;
            copy.nbt = rootRef.nbt;
            copy.count = rootRef.count;
            requests.add(copy);
            infos.add(new RequestInfo(statsOf(graph, items, copy).toString()));
        }

        String stockSpec = System.getProperty("ae2e.benchStock");
        if (stockSpec == null || stockSpec.trim().isEmpty()) {
            stockSpec = Boolean.getBoolean("ae2e.benchInfiniteStock") ? "LEAVES" : "SNAPSHOT";
        }
        List<SnapshotPlanSupport.StockMode> modes = SnapshotPlanSupport.parseStockModes(stockSpec);
        List<IAEItemStack> matrixKnownKeys = null;
        if (modes.contains(SnapshotPlanSupport.StockMode.FULL)
                || modes.contains(SnapshotPlanSupport.StockMode.RANDOM)) {
            matrixKnownKeys = SnapshotPlanSupport.knownResourceKeys(snapshot, items,
                    SnapshotPlanSupport.toAe(snapshot.root, items));
            System.out.println("[BENCH] 全库存/随机库存已知资源键=" + matrixKnownKeys.size()
                    + "（跨请求复用解析结果）");
        }
        RequestConfigSnapshot config = RequestConfigSnapshot.capture();
        long deadlineMs = Math.max(1L, Long.getLong("ae2e.benchDeadlineMs", config.imFuseMs));
        boolean strictDeadline = Boolean.parseBoolean(System.getProperty("ae2e.benchStrictDeadline", "true"));

        System.out.println("[BENCH] 模型 IM 快照=" + file.getName() + " 请求数=" + requests.size()
                + " 排序=" + (legacyOrder ? "legacy" : "complexity")
                + " 取样=" + (legacyOrder ? "legacy" : span ? "span" : "first")
                + " 库存模式=" + modes + " 测试截止=" + deadlineMs + "ms"
                + " 墙钟断言=" + strictDeadline
                + " 随机种子=" + Long.getLong("ae2e.benchRandomSeed", 20260915L));

        Map<SnapshotPlanSupport.StockMode, ModeSummary> summaries = new EnumMap<>(
                SnapshotPlanSupport.StockMode.class);
        for (SnapshotPlanSupport.StockMode mode : modes) {
            summaries.put(mode, new ModeSummary(mode));
        }

        for (int requestIndex = 0; requestIndex < requests.size(); requestIndex++) {
            PlanSnapshot.StackRef request = requests.get(requestIndex);
            RequestInfo info = infos.get(requestIndex);
            long totalStart = System.nanoTime();
            SimulationEnv env = SnapshotPlanSupport.envOf(snapshot, items);
            IAEItemStack root = SnapshotPlanSupport.toAe(request, items);
            if (root == null) {
                System.out.println("[BENCH] #" + (requestIndex + 1) + " 请求无法重建，跳过");
                continue;
            }
            long target = Math.max(1L, request.count);
            long indexStart = System.nanoTime();
            NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
            long indexNanos = System.nanoTime() - indexStart;
            String requestText = request.id + "×" + target + " " + info.complexity;
            for (SnapshotPlanSupport.StockMode mode : modes) {
                ModeSummary summary = summaries.get(mode);
                long stockStart = System.nanoTime();
                SnapshotPlanSupport.StockSet stockSet = SnapshotPlanSupport.stockFor(mode, snapshot, env,
                        index, graph, items, root, matrixKnownKeys);
                long stockNanos = System.nanoTime() - stockStart;
                if (!stockSet.available) {
                    summary.unavailable++;
                    System.out.println("[BENCH] #" + (requestIndex + 1) + " " + requestText
                            + " 库存=" + mode + " 不可用：" + stockSet.detail);
                    continue;
                }
                Map<IAEItemStack, BigInteger> planStock = new LinkedHashMap<>(stockSet.stock);
                Map<IAEItemStack, BigInteger> replayStock = new LinkedHashMap<>(planStock);
                ImProfile profile = Boolean.getBoolean("ae2e.imProfile")
                        ? new ImProfile(Boolean.getBoolean("ae2e.imGcdTrace"))
                        : null;
                com.github.aeddddd.ae2enhanced.specialcrafting.im.ArithmeticProfile arithmetic = profile != null
                        ? profile.arithmetic
                        : Boolean.getBoolean("ae2e.imArithmetic")
                                ? new com.github.aeddddd.ae2enhanced.specialcrafting.im.ArithmeticProfile()
                                : null;
                SearchBudget budget = new SearchBudget(config.imNodeBudget, config.imPivotBudget,
                        config.imTableauCellBudget, System.nanoTime() + deadlineMs * 1000000L);
                long solveStart = System.nanoTime();
                IntegerPlan plan = IntegerCraftingPlanner.solve(index, root, BigInteger.valueOf(target),
                        planStock, budget, profile, arithmetic);
                long solveNanos = System.nanoTime() - solveStart;
                long plannerMs = solveNanos / 1000000L;

                boolean withinDeadline = plannerMs <= deadlineMs;
                System.out.println("[BENCH] #" + (requestIndex + 1) + "/" + requests.size() + " " + requestText
                        + " 库存=" + mode + "(" + stockSet.detail + ")"
                        + " 状态=" + plan.status
                        + " 执行=" + plan.executions.size() + " 缺料键=" + plan.missing.size()
                        + " 缺料量=" + missingTotal(plan)
                        + " 完整见证=" + (plan.witness == null ? 0 : plan.witness.steps.size())
                        + " 部分见证=" + plan.partialStepsForTest() + " 部分余量=" + plan.partialRemainingForTest()
                        + " U=" + (plan.upperBound == null ? "UNKNOWN" : plan.upperBound)
                        + " L=" + (plan.lowerBound == null ? "UNKNOWN" : plan.lowerBound)
                        + " gap=" + (plan.gapForTest() == null ? "UNKNOWN" : plan.gapForTest())
                        + " 节点=" + plan.nodes + " 主元=" + plan.pivots
                        + " index=" + indexNanos / 1000000L + "ms stock=" + stockNanos / 1000000L
                        + "ms planner=" + plannerMs + "ms total=" + (System.nanoTime() - totalStart) / 1000000L
                        + "ms 原因=" + plan.reason);
                if (profile != null) {
                    System.out.print(profile.report(Integer.getInteger("ae2e.imProfileUnits", 20)));
                } else if (arithmetic != null) {
                    System.out.print(arithmetic.report());
                }
                assertPlanSemantics(plan, index, replayStock,
                        mode == SnapshotPlanSupport.StockMode.LEAVES && !span);
                if (strictDeadline && (mode == SnapshotPlanSupport.StockMode.LEAVES
                        || plan.status != IntegerPlan.Status.UNRESOLVED)) {
                    // 默认严格：LEAVES 所有状态及其它模式的合法结果都不得超出墙钟。
                    org.junit.jupiter.api.Assertions.assertTrue(withinDeadline,
                            "结果超出测试截止: " + plannerMs + "ms > " + deadlineMs + "ms "
                                    + plan.status + " " + requestText);
                }
                summary.record(plan, withinDeadline);
            }
        }

        System.out.println("[BENCH-SUMMARY] 快照=" + file.getName() + " 请求=" + requests.size());
        for (SnapshotPlanSupport.StockMode mode : modes) {
            ModeSummary summary = summaries.get(mode);
            System.out.println("[BENCH-SUMMARY] " + summary.line());
        }
    }

    /**
     * 共用严格语义：完整计划必须可物化且无缺料；近似缺料必须精确缺料 + 非空部分见证
     * 并用规划前原始库存重放；近似结果不得伪报最优；UNRESOLVED 不进入合法/性能统计。
     */
    private static void assertPlanSemantics(IntegerPlan plan, NetworkPatternIndex index,
            Map<IAEItemStack, BigInteger> replayStock, boolean legacyLeaves) throws InterruptedException {
        if (plan.approximate && plan.status == IntegerPlan.Status.OPTIMAL) {
            org.junit.jupiter.api.Assertions.fail("近似结果不得伪报全局最优: " + plan.reason);
        }
        switch (plan.status) {
            case OPTIMAL:
            case FEASIBLE:
                org.junit.jupiter.api.Assertions.assertTrue(plan.materializable(),
                        "合法计划必须可物化（完整见证 + 无缺料）: " + plan.reason);
                org.junit.jupiter.api.Assertions.assertNotNull(plan.witness,
                        "合法计划必须携带完整调度见证");
                org.junit.jupiter.api.Assertions.assertTrue(plan.missing.isEmpty(),
                        "合法计划不得有缺料: " + plan.missing);
                org.junit.jupiter.api.Assertions.assertEquals(0, plan.partialStepsForTest(),
                        "合法计划不得混用部分见证");
                break;
            case INFEASIBLE:
                org.junit.jupiter.api.Assertions.assertFalse(plan.materializable(),
                        "不可行结果不得可物化");
                org.junit.jupiter.api.Assertions.assertFalse(plan.missing.isEmpty(),
                        "INFEASIBLE 必须给出精确缺料");
                if (plan.approximate) {
                    org.junit.jupiter.api.Assertions.assertNull(plan.witness,
                            "近似缺料不得混用完整见证");
                    org.junit.jupiter.api.Assertions.assertTrue(plan.partialStepsForTest() > 0,
                            "近似缺料必须给出非空部分见证");
                    org.junit.jupiter.api.Assertions.assertNull(plan.verifyPartialWitnessForTest(index, replayStock),
                            "近似缺料的部分见证必须能用规划前原始库存重放");
                }
                break;
            case UNRESOLVED:
                org.junit.jupiter.api.Assertions.assertFalse(plan.materializable(),
                        "未解决结果不得可物化");
                break;
            default:
                break;
        }
        if (legacyLeaves) {
            boolean exactOptimal = plan.status == IntegerPlan.Status.OPTIMAL && !plan.approximate;
            boolean approximateFeasible = plan.status == IntegerPlan.Status.FEASIBLE && plan.approximate
                    && plan.materializable();
            boolean approximateShortfall = plan.status == IntegerPlan.Status.INFEASIBLE && plan.approximate
                    && !plan.missing.isEmpty() && plan.witness == null && plan.partialStepsForTest() > 0;
            org.junit.jupiter.api.Assertions.assertTrue(exactOptimal || approximateFeasible || approximateShortfall,
                    "LEAVES 既有语义只接受精确最优/近似可行/近似缺料: " + plan.status + " " + plan.reason);
        }
    }
}

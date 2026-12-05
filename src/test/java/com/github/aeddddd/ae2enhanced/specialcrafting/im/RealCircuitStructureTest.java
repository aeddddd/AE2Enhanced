package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import net.minecraft.item.Item;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecipeMathematics;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;
import com.github.aeddddd.ae2enhanced.test.lp.PlannerBenchmarkTest;
import com.github.aeddddd.ae2enhanced.test.lp.SnapshotPlanSupport;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/**
 * 真实快照上的 {@link IntegerCircuit} 验证：五步主链、四个硬行结平、最终锭行作为环外净输出。
 *
 * <p>只读取快照构建原模型并做中性恢复；不搜索、不删资源、不声称最优或调度见证。
 * 快照下标经内容签名绑定到真实样板对象，不按物品名选择生产逻辑。</p>
 */
@Tag("benchmark")
public class RealCircuitStructureTest {
    private static final String SNAPSHOT_PATH = "research/plansnapshot/plansnapshot-20260915-211027.json";
    /** 快照样板下标: 条 → 碎片 → 救世 → 平衡战士精华 → 锭。 */
    private static final int[] PATH_INDICES = { 3240, 1459, 3800, 5043, 3945 };
    /** 本原执行次数: gcd = 1，前四个主产物行结平，锭行净 +511。 */
    private static final BigInteger[] EXECUTIONS = { BigInteger.ONE, BigInteger.valueOf(2),
            BigInteger.valueOf(32), BigInteger.valueOf(32), BigInteger.valueOf(128) };

    @BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    @Test
    public void evaluatesRealTrinityCircuit() throws Exception {
        File file = new File(SNAPSHOT_PATH);
        assertTrue(file.isFile(), "缺少真实计划快照: " + SNAPSHOT_PATH
                + "；请把开发实例 logs/ae2enhanced/ 下的 plansnapshot-*.json 复制到 research/plansnapshot/，"
                + "再运行 ./gradlew test --tests '*RealCircuitStructureTest*' -PtestIncludeTags=benchmark");
        PlanSnapshot snapshot = PlanSnapshot.load(file);
        Map<String, Item> items = new HashMap<>();
        SimulationEnv env = SnapshotPlanSupport.envOf(snapshot, items);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        assertNotNull(index, "快照模拟网格必须提供样板索引");

        ICraftingPatternDetails[] path = resolvePath(snapshot, items, signaturesOf(index));
        Set<IAEItemStack> products = new HashSet<>();
        for (ICraftingPatternDetails pattern : path) {
            products.add(RecursiveCraftingHelper.canon(pattern.getPrimaryOutput()));
        }
        Map<IAEItemStack, IAEItemStack> resources = new LinkedHashMap<>();
        for (ICraftingPatternDetails pattern : path) {
            for (IAEItemStack output : pattern.getCondensedOutputs()) {
                addResource(resources, output);
            }
            for (IAEItemStack input : pattern.getCondensedInputs()) {
                addResource(resources, input);
            }
            for (IAEItemStack returned : RecipeMathematics.returnsPerCraft(pattern).keySet()) {
                addResource(resources, returned);
            }
        }
        Set<IAEItemStack> excluded = new HashSet<>();
        for (IAEItemStack key : resources.keySet()) {
            if (!products.contains(key)) {
                excluded.add(key);
            }
        }

        IAEItemStack demanded = RecursiveCraftingHelper.canon(path[path.length - 1].getPrimaryOutput());
        Map<IAEItemStack, BigInteger> demands = Collections.singletonMap(demanded, BigInteger.ONE);
        IAEItemStack root = SnapshotPlanSupport.toAe(snapshot.root, items);
        Map<IAEItemStack, BigInteger> stock = PlannerBenchmarkTest.stockOf(snapshot, env, index, items, root, false);
        IntegerModel model = IntegerModelBuilder.build(index, new ArrayList<>(resources.keySet()), stock, demands,
                excluded);
        assertEquals(PATH_INDICES.length, model.variables.size(),
                "原模型主活动数应等于路径长度, 实际: " + describeActivityColumns(model));

        Map<ICraftingPatternDetails, Integer> columnOf = new IdentityHashMap<>();
        for (int column = 0; column < model.variables.size(); column++) {
            columnOf.put(model.variables.get(column).pattern, column);
        }
        int[] activities = new int[path.length];
        Set<Integer> distinctColumns = new HashSet<>();
        for (int at = 0; at < path.length; at++) {
            Integer column = columnOf.get(path[at]);
            assertNotNull(column, "路径样板未进入原模型: 主产物 " + StableOrder.keyOf(path[at].getPrimaryOutput()));
            activities[at] = column;
            assertTrue(distinctColumns.add(column), "路径样板映射到重复列: " + column);
        }

        Map<String, Integer> rowOf = new LinkedHashMap<>();
        for (int row = 0; row < model.keys.size(); row++) {
            rowOf.put(StableOrder.keyOf(model.keys.get(row)), row);
        }
        int[] hardRows = new int[path.length - 1];
        Set<Integer> distinctHardRows = new HashSet<>();
        for (int at = 0; at < hardRows.length; at++) {
            Integer row = rowOf.get(StableOrder.keyOf(RecursiveCraftingHelper.canon(path[at].getPrimaryOutput())));
            assertNotNull(row, "硬行主产物不在模型行中: 样板下标 " + PATH_INDICES[at]);
            assertTrue(distinctHardRows.add(row), "硬行不得重复: 行 " + row);
            hardRows[at] = row;
        }
        Integer outputRow = rowOf.get(StableOrder.keyOf(demanded));
        assertNotNull(outputRow, "最终输出行不在模型行中");
        for (int row : hardRows) {
            assertFalse(row == outputRow, "锭行必须作为环外净输出, 不能作为硬行");
        }

        BigInteger[] bBefore = model.b();
        BigInteger[] costBefore = model.cost();
        int columnsBefore = model.columns.size();
        int variablesBefore = model.variables.size();
        Map<Integer, Map<Integer, BigInteger>> pathColumnsBefore = new LinkedHashMap<>();
        for (int column : activities) {
            pathColumnsBefore.put(column, new TreeMap<>(model.columns.get(column)));
        }

        IntegerCircuit circuit = IntegerCircuit.of(model, activities, EXECUTIONS, hardRows);
        assertSame(model, circuit.source(), "电路必须引用原模型而不是副本");
        assertEquals(path.length, circuit.activityCountForTest());
        for (int row : hardRows) {
            BigInteger rowNet = BigInteger.ZERO;
            for (int at = 0; at < path.length; at++) {
                rowNet = rowNet.add(model.columns.get(activities[at]).getOrDefault(row, BigInteger.ZERO)
                        .multiply(EXECUTIONS[at]));
            }
            assertEquals(BigInteger.ZERO, rowNet, "硬行必须结平: " + StableOrder.keyOf(model.keys.get(row)));
        }

        IntegerCircuit.Result disabled = circuit.evaluate(BigInteger.ZERO);
        assertNull(disabled.reason);
        assertFalse(disabled.enabled());
        assertEquals(BigInteger.ZERO, disabled.multiplier);
        model.verify(disabled.vector);
        for (int column : activities) {
            assertEquals(BigInteger.ZERO, disabled.vector[column], "N=0 不应执行任何选中活动: 列 " + column);
        }
        assertNoHardDeficits(disabled, model, hardRows);
        if (stock.getOrDefault(demanded, BigInteger.ZERO).signum() > 0) {
            assertTrue(disabled.deficits.isEmpty(), "库存覆盖需求时 N=0 不应有缺料: " + describeDeficits(model, disabled));
            assertTrue(disabled.deficitFree);
        } else {
            assertEquals(BigInteger.ONE, disabled.deficits.get(outputRow), "N=0 时需求行缺料应恰为 1");
            assertFalse(disabled.deficitFree);
        }

        IntegerCircuit.Result baseline = circuit.evaluate(BigInteger.ONE);
        assertNull(baseline.reason);
        assertTrue(baseline.enabled());
        model.verify(baseline.vector);
        assertFalse(baseline.deficitFree, "环外边界必须保留真实缺料");
        assertFalse(baseline.deficits.isEmpty(), "环外边界缺料不得为空");
        for (int at = 0; at < path.length; at++) {
            assertEquals(EXECUTIONS[at], baseline.vector[activities[at]], "N=1 应按本原次数执行");
        }
        assertNoHardDeficits(baseline, model, hardRows);
        for (Map.Entry<Integer, BigInteger> entry : baseline.deficits.entrySet()) {
            assertTrue(entry.getValue().signum() > 0, "缺料量必须为正");
            IAEItemStack key = model.keys.get(entry.getKey());
            assertFalse(products.contains(key), "路径主产物行不应产生缺料: " + StableOrder.keyOf(key));
        }
        BigInteger net = BigInteger.ZERO;
        for (int at = 0; at < path.length; at++) {
            BigInteger coefficient = model.columns.get(activities[at]).getOrDefault(outputRow, BigInteger.ZERO);
            net = net.add(coefficient.multiply(EXECUTIONS[at]));
        }
        assertEquals(BigInteger.valueOf(511), net, "锭行应为环外净输出 511");

        BigInteger two = BigInteger.valueOf(2);
        IntegerCircuit.Result scaled = circuit.evaluate(two);
        assertNull(scaled.reason);
        model.verify(scaled.vector);
        assertFalse(scaled.deficitFree);
        assertFalse(scaled.deficits.isEmpty());
        for (int at = 0; at < path.length; at++) {
            assertEquals(EXECUTIONS[at].multiply(two), scaled.vector[activities[at]], "N=2 应按两倍本原次数执行");
        }
        assertNoHardDeficits(scaled, model, hardRows);
        for (Map.Entry<Integer, BigInteger> entry : baseline.deficits.entrySet()) {
            BigInteger grown = scaled.deficits.get(entry.getKey());
            assertNotNull(grown, "倍率增大不应消除边界缺料行: " + StableOrder.keyOf(model.keys.get(entry.getKey())));
            assertTrue(grown.compareTo(entry.getValue()) >= 0, "边界缺料不应随倍率减小");
        }
        for (Map.Entry<Integer, BigInteger> entry : scaled.deficits.entrySet()) {
            IAEItemStack key = model.keys.get(entry.getKey());
            assertFalse(products.contains(key), "N=2 路径主产物行不应产生缺料: " + StableOrder.keyOf(key));
        }

        verifyPartialDemand(model, activities, hardRows, demanded, BigInteger.ONE, index, stock);
        IntegerModel thousandModel = IntegerModelBuilder.build(index, new ArrayList<>(resources.keySet()), stock,
                Collections.singletonMap(demanded, BigInteger.valueOf(1000)), excluded);
        verifyPartialDemand(thousandModel, columnsFor(thousandModel, path), hardRowsFor(thousandModel, path), demanded,
                BigInteger.valueOf(1000), index, stock);

        assertArrayEquals(bBefore, model.b(), "求值不得修改源模型右端项");
        assertArrayEquals(costBefore, model.cost(), "求值不得修改源模型成本");
        assertEquals(columnsBefore, model.columns.size(), "求值不得修改源模型列数");
        assertEquals(variablesBefore, model.variables.size(), "求值不得修改源模型变量数");
        for (Map.Entry<Integer, Map<Integer, BigInteger>> entry : pathColumnsBefore.entrySet()) {
            assertEquals(entry.getValue(), model.columns.get(entry.getKey()), "求值不得修改源模型活动列");
        }

        System.out.println("[REAL-CIRCUIT] status=READY activities=" + circuit.activityCountForTest() + " indices="
                + Arrays.toString(PATH_INDICES) + " columns=" + Arrays.toString(activities) + " hardRows="
                + hardRows.length + " deficitRows=" + baseline.deficits.size() + " deficitFree="
                + baseline.deficitFree + " output=" + StableOrder.keyOf(demanded) + " net=" + net
                + " N0DeficitRows=" + disabled.deficits.size() + " N2DeficitRows=" + scaled.deficits.size()
                + " sourceColumns=" + model.columns.size());
        System.out.println("[REAL-CIRCUIT] boundaryTop=" + describeDeficits(model, baseline.deficits, 6));
    }

    private static int[] columnsFor(IntegerModel model, ICraftingPatternDetails[] path) {
        Map<ICraftingPatternDetails, Integer> columnOf = new IdentityHashMap<>();
        for (int column = 0; column < model.variables.size(); column++) {
            columnOf.put(model.variables.get(column).pattern, column);
        }
        int[] result = new int[path.length];
        for (int at = 0; at < path.length; at++) {
            Integer column = columnOf.get(path[at]);
            assertNotNull(column, "需求模型的路径样板缺失: " + PATH_INDICES[at]);
            result[at] = column;
        }
        return result;
    }

    private static int[] hardRowsFor(IntegerModel model, ICraftingPatternDetails[] path) {
        int[] result = new int[path.length - 1];
        for (int at = 0; at < result.length; at++) {
            result[at] = model.keys.indexOf(RecursiveCraftingHelper.canon(path[at].getPrimaryOutput()));
            assertTrue(result[at] >= 0, "需求模型的硬行缺失: " + PATH_INDICES[at]);
        }
        return result;
    }

    private static void verifyPartialDemand(IntegerModel model, int[] activities, int[] hardRows,
            IAEItemStack demanded, BigInteger demand, NetworkPatternIndex index, Map<IAEItemStack, BigInteger> stock)
            throws InterruptedException {
        assertEquals(demand, model.rhs(model.keys.indexOf(demanded)), "传播需求必须与源模型 rhs 一致");
        DemandPathPropagation.Candidate candidate = DemandPathPropagation.propagateForTest(model, activities, demanded, demand);
        assertNotNull(candidate.assignment, "部分电路传播被拒绝: " + candidate.reason);
        ExecutionAssignment.Result result = candidate.assignment.evaluate();
        assertNull(result.reason, "部分电路原模型恢复失败: " + result.reason);
        model.verify(result.vector);
        assertNoHardDeficits(result, model, hardRows);
        assertFalse(result.deficitFree, "部分电路不能隐藏有限环外边界的缺料");
        assertFalse(result.deficits.isEmpty(), "部分电路缺料不得为空");
        int last = activities[activities.length - 1];
        BigInteger outputCoefficient = model.columns.get(last).getOrDefault(model.keys.indexOf(demanded),
                BigInteger.ZERO);
        assertTrue(outputCoefficient.signum() > 0, "末活动必须净生产目标");
        BigInteger expectedLast = demand.add(outputCoefficient).subtract(BigInteger.ONE).divide(outputCoefficient);
        assertEquals(expectedLast, result.vector[last], "末活动次数必须由目标需求和矩阵产量决定");
        BigInteger net = BigInteger.ZERO;
        for (int at = 0; at < activities.length; at++) {
            net = net.add(model.columns.get(activities[at]).getOrDefault(model.keys.indexOf(demanded), BigInteger.ZERO)
                    .multiply(result.vector[activities[at]]));
        }
        int outputRow = model.keys.indexOf(demanded);
        int sourceColumn = model.sourceCol()[outputRow];
        BigInteger stockUsed = sourceColumn < 0 ? BigInteger.ZERO : result.vector[sourceColumn];
        BigInteger rootDeficit = result.deficits.getOrDefault(outputRow, BigInteger.ZERO);
        BigInteger accounted = rootDeficit;
        for (int column = 0; column < model.structuralColumns; column++) {
            BigInteger coefficient = model.columns.get(column).get(outputRow);
            if (coefficient != null) {
                accounted = accounted.add(coefficient.multiply(result.vector[column]));
            }
        }
        assertTrue(accounted.compareTo(demand) >= 0,
                "全部结构列与精确缺料必须覆盖目标: structuralActivity=" + accounted.subtract(rootDeficit)
                        + " selectedNet=" + net + " stock=" + stockUsed + " deficit=" + rootDeficit
                        + " demand=" + demand);
        assertFalse(net.equals(BigInteger.valueOf(511)), "需求不能被强迫放大到整圈净输出 511");
        BigInteger[] counts = new BigInteger[activities.length];
        for (int at = 0; at < activities.length; at++) {
            counts[at] = result.vector[activities[at]];
        }
        assertFalse(Arrays.equals(counts, EXECUTIONS), "部分传播不得退化为固定本原整圈");
        BigInteger[] fullCircuitReference = new BigInteger[EXECUTIONS.length];
        for (int at = 0; at < EXECUTIONS.length; at++) {
            fullCircuitReference[at] = EXECUTIONS[at].multiply(demand.add(BigInteger.valueOf(510))
                    .divide(BigInteger.valueOf(511)));
        }
        assertFalse(Arrays.equals(counts, fullCircuitReference), "部分传播不得退化为按 511 整圈倍增");
        System.out.println("[REAL-CIRCUIT-PARTIAL] demand=" + demand + " counts=" + Arrays.toString(counts)
                + " net=" + net + " accounted=" + accounted + " stockUsed=" + stockUsed + " rootDeficit="
                + rootDeficit + " deficitRows="
                + result.deficits.size() + " boundaryRows="
                + candidate.boundary.size() + " deficitFree=" + result.deficitFree);
        verifyPartialSchedule(index, stock, demanded, demand, model, activities, result);
        verifyGeneratedDemand(model, demanded, result, index);
    }

    private static void verifyPartialSchedule(NetworkPatternIndex index, Map<IAEItemStack, BigInteger> stock,
            IAEItemStack demanded, BigInteger demand, IntegerModel model, int[] activities,
            ExecutionAssignment.Result result) throws InterruptedException {
        List<IntegerPlan.Execution> executions = new ArrayList<>();
        for (int column : activities) {
            if (result.vector[column].signum() > 0) {
                IntegerModel.Variable variable = model.variables.get(column);
                executions.add(new IntegerPlan.Execution(variable.pattern, variable.variantInputs, result.vector[column]));
            }
        }
        IntegerScheduler.Result scheduled = IntegerScheduler.schedulePartial(index, executions, stock, demanded, demand,
                new SearchBudget(20000, 100000, 1000000, System.nanoTime() + 1000000000L));
        assertTrue(scheduled.witness != null || scheduled.partial != null,
                "真实电路必须返回完整见证或可重放的部分见证: " + scheduled.failure);
        if (scheduled.partial != null) {
            assertNull(scheduled.witness, "部分见证不得冒充完整见证");
            String failure = IntegerScheduler.verifyPartial(index, executions, stock,
                    Collections.singletonMap(RecursiveCraftingHelper.canon(demanded), demand), scheduled.partial);
            assertNull(failure, "真实部分见证重放失败: " + failure);
        }
        int steps = scheduled.witness != null ? scheduled.witness.steps.size() : scheduled.partial.steps.size();
        int remaining = scheduled.partial == null ? 0 : scheduled.partial.remaining.size();
        Object missing = scheduled.partial == null ? Collections.emptyMap() : scheduled.partial.missing;
        System.out.println("[REAL-CIRCUIT-WITNESS] demand=" + demand + " complete=" + (scheduled.witness != null)
                + " steps=" + steps + " remaining=" + remaining + " targetMissing=" + missing);
    }

    private static void verifyGeneratedDemand(IntegerModel model, IAEItemStack demanded,
            ExecutionAssignment.Result expected, NetworkPatternIndex index) {
        UnitDemandPathGenerator.Result generated = UnitDemandPathGenerator.generate(model, key -> false);
        assertTrue(generated.ready(), "通用单元需求路径生成失败: " + generated.reason);
        assertEquals(1, generated.paths.size(), "该真实边界模型应只有一个正需求");
        assertEquals(5, generated.paths.get(0).path.length, "通用生成器必须覆盖真实五活动路径");
        assertArrayEquals(expected.vector, generated.recovery.vector, "通用生成结果必须与人工映射的完整向量一致");
        assertTrue(generated.externalBoundary.isEmpty(), "已建行的环外边界不得从外部需求中消失或重复");
        assertTrue(generated.activationBoundary.isEmpty(), "无外部激活时不得伪造激活边界");
        assertFalse(generated.recovery.deficitFree, "通用生成器不得隐藏有限缺料");
        System.out.println("[REAL-CIRCUIT-GENERATED] demand=" + generated.paths.get(0).demand + " path="
                + Arrays.toString(generated.paths.get(0).path) + " alternatives=" + generated.alternatives
                + " externalRows=" + generated.externalBoundary.size());
    }

    private static Map<String, List<ICraftingPatternDetails>> signaturesOf(NetworkPatternIndex index) {
        Map<String, List<ICraftingPatternDetails>> bySignature = new HashMap<>();
        for (IAEItemStack key : StableOrder.sortedKeys(index.keyGraphKeys())) {
            for (ICraftingPatternDetails pattern : index.patternsFor(key)) {
                List<ICraftingPatternDetails> matches = bySignature.computeIfAbsent(StableOrder.signatureOf(pattern),
                        signature -> new ArrayList<>());
                if (!matches.contains(pattern)) {
                    matches.add(pattern);
                }
            }
        }
        return bySignature;
    }

    private static ICraftingPatternDetails[] resolvePath(PlanSnapshot snapshot, Map<String, Item> items,
            Map<String, List<ICraftingPatternDetails>> bySignature) {
        ICraftingPatternDetails[] path = new ICraftingPatternDetails[PATH_INDICES.length];
        Set<ICraftingPatternDetails> identities = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int at = 0; at < PATH_INDICES.length; at++) {
            int index = PATH_INDICES[at];
            assertTrue(index >= 0 && index < snapshot.patterns.size(), "快照样板下标越界: " + index);
            String signature = SnapshotPlanSupport.patternSignature(snapshot.patterns.get(index), items);
            assertFalse(signature.isEmpty(), "快照样板签名为空: 下标 " + index);
            List<ICraftingPatternDetails> matches = bySignature.get(signature);
            assertNotNull(matches, "快照样板签名在真实索引中缺失: 下标 " + index);
            assertEquals(1, matches.size(),
                    "快照样板签名在真实索引中冲突: 下标 " + index + " 匹配 " + matches.size() + " 个真实样板");
            path[at] = matches.get(0);
            assertTrue(identities.add(path[at]), "路径下标映射到重复的真实样板对象: 下标 " + index);
        }
        return path;
    }

    private static void addResource(Map<IAEItemStack, IAEItemStack> resources, IAEItemStack stack) {
        if (stack == null || stack.getStackSize() <= 0) {
            return;
        }
        IAEItemStack canon = RecursiveCraftingHelper.canon(stack);
        resources.putIfAbsent(canon, canon);
    }

    private static void assertNoHardDeficits(IntegerCircuit.Result result, IntegerModel model, int[] hardRows) {
        assertNoHardDeficits(result.deficits, model, hardRows);
    }

    private static void assertNoHardDeficits(ExecutionAssignment.Result result, IntegerModel model, int[] hardRows) {
        assertNoHardDeficits(result.deficits, model, hardRows);
    }

    private static void assertNoHardDeficits(Map<Integer, BigInteger> deficits, IntegerModel model, int[] hardRows) {
        for (int row : hardRows) {
            assertFalse(deficits.containsKey(row),
                    "硬行不应产生伪造缺料: " + StableOrder.keyOf(model.keys.get(row)));
        }
    }

    private static String describeActivityColumns(IntegerModel model) {
        List<String> keys = new ArrayList<>();
        for (IntegerModel.Variable variable : model.variables) {
            keys.add(StableOrder.keyOf(variable.pattern.getPrimaryOutput()));
        }
        return keys.toString();
    }

    private static String describeDeficits(IntegerModel model, IntegerCircuit.Result result) {
        return describeDeficits(model, result.deficits, 6);
    }

    private static String describeDeficits(IntegerModel model, Map<Integer, BigInteger> deficits, int limit) {
        List<String> rows = new ArrayList<>();
        for (Map.Entry<Integer, BigInteger> entry : deficits.entrySet()) {
            if (rows.size() >= limit) {
                break;
            }
            rows.add(StableOrder.keyOf(model.keys.get(entry.getKey())) + "=" + entry.getValue());
        }
        return rows.toString();
    }
}

package com.github.aeddddd.ae2enhanced.im;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.math.BigInteger;
import java.util.*;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/** 单元需求路径生成：生产者表、拓扑、首←末反馈、多需求一次结算与外部边界。 */
public class UnitDemandPathGeneratorTest {
    private static final BigInteger ZERO = BigInteger.ZERO;
    private static final BigInteger ONE = BigInteger.ONE;
    private static final Predicate<IAEItemStack> NO_EMITTER = key -> false;

    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static BigInteger value(long number) {
        return BigInteger.valueOf(number);
    }

    private static BigInteger[] zeros(int size) {
        BigInteger[] result = new BigInteger[size];
        Arrays.fill(result, ZERO);
        return result;
    }

    private static IAEItemStack block(int row) {
        Block[] available = { Blocks.STONE, Blocks.DIRT, Blocks.COBBLESTONE, Blocks.GRAVEL, Blocks.SAND, Blocks.GLASS,
                Blocks.NETHERRACK };
        return SimulationEnv.block(available[row]);
    }

    private static IAEItemStack canon(int row) {
        return RecursiveCraftingHelper.canon(block(row));
    }

    private static IAEItemStack nbtKey(String tag) {
        ItemStack stack = new ItemStack(Blocks.STONE);
        NBTTagCompound compound = new NBTTagCompound();
        compound.setString("variant", tag);
        stack.setTagCompound(compound);
        return RecursiveCraftingHelper.canon(AEItemStack.fromItemStack(stack));
    }

    private static IntegerModel matrix(BigInteger[][] a, BigInteger[] b) {
        List<IAEItemStack> keys = new ArrayList<>();
        for (int row = 0; row < a.length; row++) {
            keys.add(canon(row));
        }
        return model(keys, a, b, null, null);
    }

    private static IntegerModel model(List<IAEItemStack> keys, BigInteger[][] a, BigInteger[] b,
            Map<Integer, Map<IAEItemStack, BigInteger>> external,
            Map<Integer, Map<IAEItemStack, BigInteger>> activation) {
        return model(keys, a, b, external, activation, Collections.emptyMap());
    }

    private static IntegerModel model(List<IAEItemStack> keys, BigInteger[][] a, BigInteger[] b,
            Map<Integer, Map<IAEItemStack, BigInteger>> external,
            Map<Integer, Map<IAEItemStack, BigInteger>> activation, Map<Integer, BigInteger> stock) {
        int rows = a.length;
        int activities = a[0].length;
        List<IntegerModel.Variable> variables = new ArrayList<>();
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        List<BigInteger> lower = new ArrayList<>();
        List<BigInteger> uppers = new ArrayList<>();
        for (int column = 0; column < activities; column++) {
            Map<Integer, BigInteger> content = new TreeMap<>();
            for (int row = 0; row < rows; row++) {
                if (a[row][column].signum() != 0) {
                    content.put(row, a[row][column]);
                }
            }
            columns.add(content);
            Map<IAEItemStack, BigInteger> externalInputs = external == null ? Collections.emptyMap()
                    : external.getOrDefault(column, Collections.emptyMap());
            Map<IAEItemStack, BigInteger> activationInputs = activation == null ? Collections.emptyMap()
                    : activation.getOrDefault(column, Collections.emptyMap());
            IntegerModel.Variable variable = activationInputs.isEmpty()
                    ? new IntegerModel.Variable(Mockito.mock(ICraftingPatternDetails.class), Collections.emptyMap(),
                            null, externalInputs, column)
                    : new IntegerModel.Variable(Mockito.mock(ICraftingPatternDetails.class), Collections.emptyMap(),
                            null, externalInputs, column, activationInputs);
            variables.add(variable);
            lower.add(ZERO);
            uppers.add(null);
        }
        List<IntegerModel.ActivityKind> kinds = new ArrayList<>();
        for (int column = 0; column < activities; column++) {
            kinds.add(IntegerModel.ActivityKind.EXECUTION);
        }
        int[] sources = new int[rows];
        Arrays.fill(sources, -1);
        for (int row = 0; row < rows; row++) {
            BigInteger limit = stock.getOrDefault(row, ZERO);
            if (limit.signum() <= 0) {
                continue;
            }
            sources[row] = columns.size();
            columns.add(new TreeMap<>(Collections.singletonMap(row, ONE)));
            lower.add(ZERO);
            uppers.add(limit);
            kinds.add(IntegerModel.ActivityKind.INVENTORY_SOURCE);
        }
        int structural = columns.size();
        int[] deficitColumns = new int[rows];
        BigInteger[] cost = new BigInteger[structural + rows];
        Arrays.fill(cost, ZERO);
        for (int row = 0; row < rows; row++) {
            deficitColumns[row] = columns.size();
            columns.add(new TreeMap<>(Collections.singletonMap(row, ONE)));
            lower.add(ZERO);
            uppers.add(null);
            cost[deficitColumns[row]] = ONE;
        }
        return new IntegerModel(IntegerModel.resourceSnapshots(keys), keys, variables, structural,
                kinds.toArray(new IntegerModel.ActivityKind[0]), columns, Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), b, cost, lower.toArray(new BigInteger[0]),
                uppers.toArray(new BigInteger[0]), deficitColumns, sources, new boolean[rows], 0);
    }

    private static IntegerModel stockMatrix(BigInteger[][] a, BigInteger[] b, Map<Integer, BigInteger> stock) {
        List<IAEItemStack> keys = new ArrayList<>();
        for (int row = 0; row < a.length; row++) {
            keys.add(canon(row));
        }
        return model(keys, a, b, null, null, stock);
    }

    /** 4 行 3 活动开链：T ← B ← A ← RAW，末活动每次 4 个 T。 */
    private static IntegerModel chain(BigInteger demand) {
        return chain(demand, Collections.emptyMap());
    }

    private static IntegerModel chain(BigInteger demand, Map<Integer, BigInteger> stock) {
        BigInteger[][] a = new BigInteger[4][3];
        for (int row = 0; row < 4; row++) {
            Arrays.fill(a[row], ZERO);
        }
        a[0][2] = value(4);
        a[2][2] = value(-2);
        a[2][1] = value(2);
        a[1][1] = ONE.negate();
        a[1][0] = ONE;
        a[3][0] = ONE.negate();
        BigInteger[] b = { demand, ZERO, ZERO, ZERO };
        return stockMatrix(a, b, stock);
    }

    /**
     * 3 行 3 活动：目标 T ← A，A ← B ← A 构成环，目标行不被环消费。
     * {@code targetConsumes} 是目标生产者每次消耗 A 的数量。
     */
    private static IntegerModel ring(BigInteger demand, long targetConsumes, Map<Integer, BigInteger> stock) {
        BigInteger[][] a = new BigInteger[3][3];
        for (int row = 0; row < 3; row++) {
            Arrays.fill(a[row], ZERO);
        }
        a[0][0] = ONE;
        a[1][0] = value(-targetConsumes);
        a[1][1] = ONE;
        a[2][1] = ONE.negate();
        a[2][2] = ONE;
        a[1][2] = ONE.negate();
        BigInteger[] b = { demand, ZERO, ZERO };
        return stockMatrix(a, b, stock);
    }

    /** 5 活动类三一：本原 [1,2,32,32,128]、净 511，首活动消费末活动产出的目标行。 */
    private static IntegerModel trinity(BigInteger demand) {
        BigInteger[][] a = new BigInteger[5][5];
        for (int row = 0; row < 5; row++) {
            Arrays.fill(a[row], ZERO);
        }
        a[0][0] = ONE.negate();
        a[1][0] = value(2);
        a[1][1] = ONE.negate();
        a[2][1] = value(16);
        a[2][2] = ONE.negate();
        a[3][2] = ONE;
        a[3][3] = ONE.negate();
        a[4][3] = value(4);
        a[4][4] = ONE.negate();
        a[0][4] = value(4);
        BigInteger[] b = { demand, ZERO, ZERO, ZERO, ZERO };
        return matrix(a, b);
    }

    private static IntegerModel linkedModel(BigInteger demand) {
        List<IAEItemStack> keys = Arrays.asList(canon(0), canon(1), canon(2));
        Map<Integer, BigInteger> execution = new TreeMap<>();
        execution.put(0, ONE);
        execution.put(2, ONE.negate());
        Map<Integer, BigInteger> linked = new TreeMap<>();
        linked.put(1, ONE);
        List<IntegerModel.Variable> variables = Collections.singletonList(new IntegerModel.Variable(
                Mockito.mock(ICraftingPatternDetails.class), Collections.emptyMap(), null, Collections.emptyMap(), 0));
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        columns.add(execution);
        columns.add(linked);
        int structural = 2;
        int[] deficitColumns = new int[3];
        BigInteger[] cost = new BigInteger[structural + 3];
        Arrays.fill(cost, ZERO);
        for (int row = 0; row < 3; row++) {
            deficitColumns[row] = columns.size();
            columns.add(new TreeMap<>(Collections.singletonMap(row, ONE)));
            cost[deficitColumns[row]] = ONE;
        }
        IntegerModel.ActivityKind[] kinds = { IntegerModel.ActivityKind.EXECUTION,
                IntegerModel.ActivityKind.LINKED_OUTPUT };
        List<IntegerModel.ActivityLink> links = Collections.singletonList(new IntegerModel.ActivityLink(0, 1));
        int[] sources = { -1, -1, -1 };
        BigInteger[] lower = { ZERO, ZERO, ZERO, ZERO, ZERO };
        BigInteger[] upper = { null, null, null, null, null };
        return new IntegerModel(IntegerModel.resourceSnapshots(keys), keys, variables, structural, kinds, columns,
                links, Collections.emptyList(), Collections.emptyList(),
                new BigInteger[] { ZERO, demand, ZERO }, cost, lower, upper, deficitColumns, sources,
                new boolean[3], 0);
    }

    private static BigInteger[] executions(ExecutionAssignment assignment, IntegerModel model) {
        BigInteger[] executions = zeros(model.variables.size());
        for (int index = 0; index < assignment.columns().size(); index++) {
            executions[assignment.columns().get(index)] = assignment.counts().get(index);
        }
        return executions;
    }

    private static List<Integer> pathOf(UnitDemandPathGenerator.Result result, int index) {
        List<Integer> path = new ArrayList<>();
        for (int column : result.paths.get(index).path) {
            path.add(column);
        }
        return path;
    }

    @Test
    public void generatesUniqueProducerPathDeterministically() throws Exception {
        IntegerModel model = chain(value(5));
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertNull(result.reason);
        assertTrue(result.ready());
        assertEquals(1, result.paths.size());
        assertEquals(Arrays.asList(0, 1, 2), pathOf(result, 0));
        assertEquals(0, result.alternatives);
        assertEquals(value(2), result.assignment.countOf(0));
        assertEquals(value(2), result.assignment.countOf(1));
        assertEquals(value(2), result.assignment.countOf(2));
        assertTrue(result.externalBoundary.isEmpty());
        assertTrue(result.activationBoundary.isEmpty());
        assertArrayEquals(model.complete(executions(result.assignment, model)), result.recovery.vector);

        UnitDemandPathGenerator.Result repeated = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertEquals(pathOf(result, 0), pathOf(repeated, 0));
        assertEquals(result.assignment.columns(), repeated.assignment.columns());
        assertEquals(result.assignment.counts(), repeated.assignment.counts());
    }

    @Test
    public void choosesSmallestProducerAndCountsAlternatives() throws Exception {
        BigInteger[][] a = new BigInteger[2][2];
        Arrays.fill(a[0], ZERO);
        Arrays.fill(a[1], ZERO);
        a[0][0] = ONE;
        a[0][1] = ONE;
        IntegerModel model = matrix(a, new BigInteger[] { ONE, ZERO });
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertNull(result.reason);
        assertEquals(Collections.singletonList(0), pathOf(result, 0), "多生产者取最小列");
        assertEquals(1, result.alternatives);
        assertEquals(ONE, result.assignment.countOf(0));
        assertEquals(ZERO, result.assignment.countOf(1));
    }

    @Test
    public void coversJointInputBranchDag() throws Exception {
        BigInteger[][] a = new BigInteger[4][3];
        for (int row = 0; row < 4; row++) {
            Arrays.fill(a[row], ZERO);
        }
        a[1][0] = ONE;
        a[3][0] = ONE.negate();
        a[2][1] = ONE;
        a[3][1] = ONE.negate();
        a[0][2] = ONE;
        a[1][2] = ONE.negate();
        a[2][2] = ONE.negate();
        IntegerModel model = matrix(a, new BigInteger[] { value(2), ZERO, ZERO, ZERO });
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertNull(result.reason);
        assertEquals(Arrays.asList(0, 1, 2), pathOf(result, 0));
        assertEquals(value(2), result.assignment.countOf(2));
        assertEquals(value(2), result.assignment.countOf(0));
        assertEquals(value(2), result.assignment.countOf(1));
        assertArrayEquals(model.complete(executions(result.assignment, model)), result.recovery.vector);
    }

    @Test
    public void includesActivityLinkOutputsInProducerTable() throws Exception {
        IntegerModel model = linkedModel(value(2));
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertNull(result.reason);
        assertEquals(Collections.singletonList(0), pathOf(result, 0), "链接列正系数必须计入生产者表");
        assertEquals(value(2), result.assignment.countOf(0));
        assertEquals(value(2), result.recovery.vector[model.activityLinks.get(0).outputColumn]);
        assertArrayEquals(model.complete(executions(result.assignment, model)), result.recovery.vector);
    }

    @Test
    public void opensFirstLastFeedbackAndKeepsScale() throws Exception {
        UnitDemandPathGenerator.Result unit = UnitDemandPathGenerator.generate(trinity(ONE), NO_EMITTER);
        assertNull(unit.reason);
        assertEquals(Arrays.asList(0, 1, 2, 3, 4), pathOf(unit, 0));
        assertEquals(ONE, unit.assignment.countOf(0));
        assertEquals(ONE, unit.assignment.countOf(4));
        assertTrue(unit.recovery.deficits.isEmpty());

        IntegerModel thousandModel = trinity(value(1000));
        UnitDemandPathGenerator.Result thousand = UnitDemandPathGenerator.generate(thousandModel, NO_EMITTER);
        assertNull(thousand.reason);
        assertEquals(Arrays.asList(0, 1, 2, 3, 4), pathOf(thousand, 0));
        assertEquals(value(2), thousand.assignment.countOf(0));
        assertEquals(value(4), thousand.assignment.countOf(1));
        assertEquals(value(63), thousand.assignment.countOf(2));
        assertEquals(value(63), thousand.assignment.countOf(3));
        assertEquals(value(250), thousand.assignment.countOf(4));
        assertEquals(value(2), thousand.recovery.deficits.get(0));
    }

    @Test
    public void rejectsOtherBackEdgesWithoutMasking() throws Exception {
        BigInteger[][] a = new BigInteger[5][3];
        for (int row = 0; row < 5; row++) {
            Arrays.fill(a[row], ZERO);
        }
        a[1][0] = ONE;
        a[4][0] = ONE.negate();
        a[2][1] = ONE;
        a[1][1] = ONE.negate();
        a[4][1] = ONE.negate();
        a[0][2] = ONE;
        a[2][2] = ONE.negate();
        a[4][2] = ONE;
        IntegerModel model = matrix(a, new BigInteger[] { ONE, ZERO, ZERO, ZERO, ZERO });
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertNull(result.assignment);
        assertNotNull(result.reason);
        assertTrue(result.reason.contains("环") || result.reason.contains("回边"), result.reason);
        assertEquals(1, result.paths.size());
        assertNotNull(result.paths.get(0).reason);
    }

    @Test
    public void breaksRingWithStockBoundaryAndUsesSourceColumn() throws Exception {
        IntegerModel model = ring(ONE, 1, Collections.singletonMap(1, value(5)));
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertNull(result.reason);
        assertTrue(result.ready());
        assertEquals(Collections.singletonList(0), pathOf(result, 0), "库存边界断环后只剩目标生产者");
        assertEquals(ONE, result.assignment.countOf(0));
        assertEquals(ONE, result.recovery.vector[model.sourceCol()[1]], "环内投入必须由库存来源结算");
        assertTrue(result.recovery.deficits.isEmpty());
        assertTrue(result.recovery.deficitFree);
        assertArrayEquals(model.complete(executions(result.assignment, model)), result.recovery.vector);
    }

    @Test
    public void targetStockNeverTruncatesProduction() throws Exception {
        Map<Integer, BigInteger> stock = new LinkedHashMap<>();
        stock.put(0, value(100));
        stock.put(1, value(5));
        IntegerModel model = ring(ONE, 1, stock);
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertNull(result.reason);
        assertEquals(ONE, result.assignment.countOf(0), "目标行库存不得替代目标生产");
        assertEquals(ZERO, result.recovery.vector[model.sourceCol()[0]],
                "生产已交付时目标库存不得被提取");
        assertTrue(result.recovery.deficits.isEmpty());
    }

    @Test
    public void keepsExactDeficitWhenBreakStockIsShort() throws Exception {
        IntegerModel model = ring(ONE, 2, Collections.singletonMap(1, ONE));
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertNull(result.reason, "候选仍就绪，只是带精确缺料");
        assertTrue(result.ready());
        assertEquals(Collections.singletonList(0), pathOf(result, 0));
        assertEquals(ONE, result.recovery.deficits.get(1), "消耗 2、库存 1，缺料精确为 1");
        assertFalse(result.recovery.deficitFree);
    }

    @Test
    public void expandsCraftableDeficitLeftByAStockBoundary() throws Exception {
        BigInteger[][] a = {
                { ONE, ZERO, ZERO },
                { value(-2), value(2), ONE.negate() },
                { ZERO, ONE.negate(), ONE }
        };
        IntegerModel model = stockMatrix(a, new BigInteger[] { ONE, ZERO, ZERO },
                Collections.singletonMap(1, ONE));
        NetworkPatternIndex index = NetworkPatternIndex.of(new SimulationEnv().craftingGrid());
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, index,
                new SearchBudget(0, 0, 1, Long.MAX_VALUE));

        assertTrue(result.ready(), result.reason);
        assertTrue(result.recovery.deficits.isEmpty());
        assertEquals(ONE, result.assignment.countOf(0));
        assertEquals(ONE, result.assignment.countOf(1));
        assertEquals(ONE, result.assignment.countOf(2));
        assertArrayEquals(model.complete(executions(result.assignment, model)), result.recovery.vector);
    }

    @Test
    public void reversibleExchangeUsesOnlyAvailableStock() throws Exception {
        IntegerModel model = ring(ONE, 5, Collections.singletonMap(2, value(3)));
        NetworkPatternIndex index = NetworkPatternIndex.of(new SimulationEnv().craftingGrid());
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, index,
                new SearchBudget(0, 0, 1, Long.MAX_VALUE));
        assertTrue(result.ready(), result.reason);
        assertEquals(value(3), result.assignment.countOf(1));
        assertEquals(ZERO, result.assignment.countOf(2));
        assertEquals(Collections.singletonMap(1, value(2)), result.recovery.deficits);
    }

    @Test
    public void scaledExchangeUsesIndependentSourceAndPreservesPackingCost() throws Exception {
        BigInteger[][] a = {
                { value(32000), value(-1000), ZERO },
                { value(-32), ONE, ONE }
        };
        IAEItemStack empty = canon(3);
        BigInteger huge = BigInteger.TEN.pow(32);
        BigInteger[] demand = { value(32000).multiply(huge), value(2) };
        NetworkPatternIndex index = NetworkPatternIndex.of(new SimulationEnv().craftingGrid());
        Map<Integer, Map<IAEItemStack, BigInteger>> cost = Collections.singletonMap(1,
                Collections.singletonMap(empty, ONE));
        IntegerModel model = model(Arrays.asList(canon(0), canon(1)), a, demand, cost, null, Collections.emptyMap());
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, index,
                new SearchBudget(0, 0, 1, Long.MAX_VALUE));
        assertTrue(result.ready(), result.reason);
        assertEquals(huge, result.assignment.countOf(0));
        assertEquals(ZERO, result.assignment.countOf(1));
        assertEquals(huge.multiply(value(32)).add(value(2)), result.assignment.countOf(2));
        assertTrue(result.externalBoundary.isEmpty());
        assertTrue(result.recovery.deficitFree);

        // 没有环外路线时，用真实流体库存灌装，并且仍然要支付空容器。
        BigInteger[][] pair = { { value(32000), value(-1000) }, { value(-32), ONE } };
        IntegerModel packed = model(Arrays.asList(canon(0), canon(1)), pair, new BigInteger[] { ZERO, value(2) },
                cost, null, Collections.singletonMap(0, value(2000)));
        result = UnitDemandPathGenerator.generate(packed, index, new SearchBudget(0, 0, 1, Long.MAX_VALUE));
        assertTrue(result.ready(), result.reason);
        assertEquals(value(2), result.externalBoundary.get(empty));
        assertEquals(ZERO, result.assignment.countOf(0));
    }

    @Test
    public void stalledJointInputSwitchesRouteWithoutLosingIndependentDemand() throws Exception {
        // A <- B + C, B <- A；替代 A <- D。撤回失败路线时 C 消耗必须一起归零。
        BigInteger[][] a = {
                { ONE, ONE.negate(), ONE, ZERO },
                { ONE.negate(), ONE, ZERO, ZERO },
                { ONE.negate(), ZERO, ZERO, ZERO },
                { ZERO, ZERO, ONE.negate(), ONE.negate() },
                { ZERO, ZERO, ZERO, ONE }
        };
        IntegerModel model = stockMatrix(a, new BigInteger[] { ONE, ZERO, ZERO, ZERO, ONE },
                Collections.singletonMap(3, value(2)));
        NetworkPatternIndex index = NetworkPatternIndex.of(new SimulationEnv().craftingGrid());
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, index,
                new SearchBudget(0, 0, 1, Long.MAX_VALUE));
        assertTrue(result.ready(), result.reason);
        assertTrue(result.recovery.deficitFree);
        assertEquals(Arrays.asList(2, 3), result.assignment.columns());
        assertEquals(value(2), result.recovery.vector[model.sourceCol()[3]]);
        assertArrayEquals(result.recovery.vector, UnitDemandPathGenerator.generate(model, index).recovery.vector);
    }

    @Test
    public void threeWayExchangeUsesWholeBatchesAcrossTwoEdges() throws Exception {
        BigInteger[][] a = {
                { ONE, ZERO, ZERO, ZERO },
                { value(-5), ONE, ZERO, value(-3) },
                { ZERO, value(-2), value(2), ZERO },
                { ZERO, ZERO, ONE.negate(), value(3) }
        };
        IntegerModel model = stockMatrix(a, new BigInteger[] { ONE, ZERO, ZERO, ZERO },
                Collections.singletonMap(3, value(3)));
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model,
                NetworkPatternIndex.of(new SimulationEnv().craftingGrid()), new SearchBudget(0, 0, 1, Long.MAX_VALUE));
        assertTrue(result.ready(), result.reason);
        assertEquals(value(3), result.assignment.countOf(1));
        assertEquals(value(3), result.assignment.countOf(2));
        assertEquals(ZERO, result.assignment.countOf(3));
        assertEquals(Collections.singletonMap(1, value(2)), result.recovery.deficits);
    }

    @Test
    public void keepsOriginalRingFailureWithoutStock() throws Exception {
        IntegerModel model = ring(ONE, 1, Collections.emptyMap());
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertNull(result.assignment);
        assertNotNull(result.reason);
        assertTrue(result.reason.contains("非首←末环"), result.reason);
        assertEquals(1, result.paths.size());
        assertNotNull(result.paths.get(0).reason);
        assertTrue(result.paths.get(0).reason.contains("非首←末环"), result.paths.get(0).reason);
    }

    @Test
    public void reportsStockBreakFailureWhenProducersStayNeeded() throws Exception {
        // 环内两列都还负责目标行另一项必需产出：把环边行交给库存后生产者仍在路径里，环不消失。
        BigInteger[][] a = new BigInteger[5][3];
        for (int row = 0; row < 5; row++) {
            Arrays.fill(a[row], ZERO);
        }
        a[0][0] = ONE;
        a[1][0] = ONE.negate();
        a[3][0] = ONE.negate();
        a[4][0] = ONE.negate();
        a[1][1] = ONE;
        a[3][1] = ONE;
        a[2][1] = ONE.negate();
        a[2][2] = ONE;
        a[4][2] = ONE;
        a[1][2] = ONE.negate();
        Map<Integer, BigInteger> stock = new LinkedHashMap<>();
        stock.put(1, value(5));
        stock.put(2, value(5));
        IntegerModel model = stockMatrix(a, new BigInteger[] { ONE, ZERO, ZERO, ZERO, ZERO }, stock);
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertNull(result.assignment, "断环不足时不得静默丢路线");
        assertNotNull(result.reason);
        assertTrue(result.reason.contains("库存边界断环失败"), result.reason);
        assertEquals(1, result.paths.size());
        assertNotNull(result.paths.get(0).reason);
        assertTrue(result.paths.get(0).reason.contains("环") || result.paths.get(0).reason.contains("回边"),
                result.paths.get(0).reason);
    }

    @Test
    public void stockBreakIsDeterministic() throws Exception {
        IntegerModel model = ring(ONE, 1, Collections.singletonMap(1, value(5)));
        UnitDemandPathGenerator.Result first = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        UnitDemandPathGenerator.Result second = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertEquals(pathOf(first, 0), pathOf(second, 0));
        assertEquals(first.assignment.columns(), second.assignment.columns());
        assertEquals(first.assignment.counts(), second.assignment.counts());
        assertArrayEquals(first.recovery.vector, second.recovery.vector);
    }

    @Test
    public void keepsExistingDagPathWhenStockIsAvailable() throws Exception {
        Map<Integer, BigInteger> stock = new LinkedHashMap<>();
        stock.put(1, value(100));
        stock.put(3, value(100));
        IntegerModel model = chain(value(5), stock);
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertNull(result.reason);
        assertEquals(Arrays.asList(0, 1, 2), pathOf(result, 0), "无环时不得改用库存断环");
        assertEquals(value(2), result.assignment.countOf(0));
        assertEquals(ZERO, result.recovery.vector[model.sourceCol()[1]], "库存不得抢占已有生产路径");
        assertTrue(result.recovery.deficits.isEmpty());
    }

    @Test
    public void successfulPathCannotHideAnotherBlockedDemand() {
        BigInteger[][] a = new BigInteger[4][4];
        for (BigInteger[] row : a) {
            Arrays.fill(row, ZERO);
        }
        a[0][0] = ONE;
        a[1][1] = ONE;
        a[2][1] = ONE.negate();
        a[2][2] = ONE;
        a[3][2] = ONE.negate();
        a[3][3] = ONE;
        a[2][3] = ONE.negate();
        IntegerModel model = matrix(a, new BigInteger[] { ONE, ONE, ZERO, ZERO });
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertTrue(result.ready(), result.reason);
        assertEquals(2, result.paths.size());
        assertEquals(ONE, result.assignment.countOf(0));
        assertEquals(ONE, result.assignment.countOf(1));
        assertEquals(ZERO, result.assignment.countOf(2), "无结余时不能虚构一圈互转");
        assertEquals(ZERO, result.assignment.countOf(3));
        assertEquals(Collections.singletonMap(2, ONE), result.recovery.deficits);
        assertArrayEquals(model.complete(executions(result.assignment, model)), result.recovery.vector);
    }

    @Test
    public void mergesMultipleDemandsAndSettlesOnce() throws Exception {
        BigInteger[][] a = new BigInteger[3][3];
        for (int row = 0; row < 3; row++) {
            Arrays.fill(a[row], ZERO);
        }
        a[2][0] = ONE;
        a[0][1] = ONE;
        a[2][1] = ONE.negate();
        a[1][2] = ONE;
        a[2][2] = ONE.negate();
        IntegerModel model = matrix(a, new BigInteger[] { value(2), value(3), ZERO });
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertNull(result.reason);
        assertEquals(2, result.paths.size());
        assertEquals(value(5), result.assignment.countOf(0), "共享列次数相加");
        assertEquals(value(2), result.assignment.countOf(1));
        assertEquals(value(3), result.assignment.countOf(2));
        assertArrayEquals(model.complete(executions(result.assignment, model)), result.recovery.vector);
        assertTrue(result.recovery.deficits.isEmpty());
    }

    @Test
    public void recordsExternalAndActivationBoundariesWithEmitterFilter() throws Exception {
        IAEItemStack target = canon(0);
        IAEItemStack raw = canon(6);
        IAEItemStack seed = canon(5);
        BigInteger[][] a = { { ONE } };
        Map<Integer, Map<IAEItemStack, BigInteger>> external = new LinkedHashMap<>();
        external.put(0, Collections.singletonMap(raw, value(2)));
        Map<Integer, Map<IAEItemStack, BigInteger>> activation = new LinkedHashMap<>();
        activation.put(0, Collections.singletonMap(seed, ONE));
        IntegerModel model = model(Collections.singletonList(target), a, new BigInteger[] { ONE }, external,
                activation);

        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertNull(result.reason);
        assertEquals(value(2), result.externalBoundary.get(raw), "外部输入必须 × 执行次数");
        assertEquals(ONE, result.activationBoundary.get(seed), "激活输入只记一次");
        assertEquals(2, result.recovery.vector.length, "外部键不进入模型行");
        assertTrue(result.recovery.deficits.isEmpty());

        UnitDemandPathGenerator.Result filtered = UnitDemandPathGenerator.generate(model,
                key -> key.equals(raw));
        assertNull(filtered.reason);
        assertFalse(filtered.externalBoundary.containsKey(raw), "发射键由 predicate 跳过");
        assertEquals(ONE, filtered.activationBoundary.get(seed));
    }

    @Test
    public void returnsNoCandidateWhenDemandRowHasNoProducer() {
        BigInteger[][] a = { { ONE }, { ZERO } };
        IntegerModel model = matrix(a, new BigInteger[] { ZERO, ONE });
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertNull(result.assignment);
        assertNotNull(result.reason);
        assertTrue(result.reason.contains("没有净生产者"), result.reason);
    }

    @Test
    public void keepsNbtRowsDistinct() throws Exception {
        IAEItemStack first = nbtKey("a");
        IAEItemStack second = nbtKey("b");
        assertFalse(first.equals(second));
        BigInteger[][] a = { { ONE }, { ONE.negate() } };
        IntegerModel model = model(Arrays.asList(first, second), a, new BigInteger[] { ONE, ONE }, null, null);
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertNull(result.reason);
        assertEquals(2, result.paths.size());
        assertNull(result.paths.get(0).reason);
        assertNotNull(result.paths.get(1).reason, "第二个 NBT 行没有生产者");
        assertEquals(value(2), result.recovery.deficits.get(1));
    }

    @Test
    public void keepsArbitraryLargeDemandExact() throws Exception {
        BigInteger huge = BigInteger.TEN.pow(25);
        IntegerModel model = chain(huge);
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertNull(result.reason);
        BigInteger expected = huge.add(value(3)).divide(value(4));
        assertEquals(expected, result.assignment.countOf(2));
        assertEquals(expected, result.assignment.countOf(1));
        assertEquals(expected, result.assignment.countOf(0));
        assertArrayEquals(model.complete(executions(result.assignment, model)), result.recovery.vector);
    }

    @Test
    public void randomChainsMatchManualPropagationAndComplete() throws Exception {
        Random random = new Random(20261129L);
        for (int iteration = 0; iteration < 20; iteration++) {
            int activities = 3 + random.nextInt(4);
            BigInteger[][] a = new BigInteger[activities + 1][activities];
            for (int row = 0; row <= activities; row++) {
                Arrays.fill(a[row], ZERO);
            }
            BigInteger[] production = new BigInteger[activities];
            for (int column = 0; column < activities; column++) {
                production[column] = value(1 + random.nextInt(4));
                a[column][column] = production[column];
                long consumption = 1 + random.nextInt(3);
                if (column == 0) {
                    a[activities][0] = value(-consumption);
                } else {
                    a[column - 1][column] = value(-consumption);
                }
            }
            BigInteger demand = value(1 + random.nextInt(80));
            BigInteger[] b = zeros(activities + 1);
            b[activities - 1] = demand;
            IntegerModel model = matrix(a, b);
            UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
            assertNull(result.reason, "iteration " + iteration + ": " + result.reason);
            List<Integer> expectedPath = new ArrayList<>();
            for (int column = 0; column < activities; column++) {
                expectedPath.add(column);
            }
            assertEquals(expectedPath, pathOf(result, 0), "iteration " + iteration);

            BigInteger count = ceil(demand, production[activities - 1]);
            BigInteger[] expected = new BigInteger[activities];
            expected[activities - 1] = count;
            for (int column = activities - 2; column >= 0; column--) {
                BigInteger required = expected[column + 1].multiply(a[column][column + 1].negate());
                expected[column] = ceil(required, production[column]);
            }
            for (int column = 0; column < activities; column++) {
                assertEquals(expected[column], result.assignment.countOf(column),
                        "iteration " + iteration + " column " + column);
            }
            assertArrayEquals(model.complete(executions(result.assignment, model)), result.recovery.vector);
        }
    }

    @Test
    public void rejectsIllegalInputsAndCrossInstanceMerge() {
        assertNotNull(UnitDemandPathGenerator.generate(null, NO_EMITTER).reason);
        assertNotNull(UnitDemandPathGenerator.generate(chain(ONE), (Predicate<IAEItemStack>) null).reason);
        IntegerModel emptyModel = matrix(new BigInteger[][] { { ONE } }, new BigInteger[] { ZERO });
        assertNotNull(UnitDemandPathGenerator.generate(emptyModel, NO_EMITTER).reason);

        IntegerModel first = chain(ONE);
        IntegerModel second = chain(ONE);
        ExecutionAssignment foreign = ExecutionAssignment.of(second, new int[] { 0 }, new BigInteger[] { ONE });
        assertThrows(IllegalArgumentException.class,
                () -> CircuitComposition.merge(first, Collections.singletonList(foreign)));
    }

    @Test
    public void doesNotModifySourceModel() throws Exception {
        IntegerModel model = chain(value(5));
        BigInteger[] b = model.b();
        BigInteger[] cost = model.cost();
        int columns = model.columns.size();
        Map<Integer, Map<Integer, BigInteger>> before = new LinkedHashMap<>();
        for (int column = 0; column < 3; column++) {
            before.put(column, new TreeMap<>(model.columns.get(column)));
        }
        UnitDemandPathGenerator.Result result = UnitDemandPathGenerator.generate(model, NO_EMITTER);
        assertTrue(result.ready());
        assertArrayEquals(b, model.b());
        assertArrayEquals(cost, model.cost());
        assertEquals(columns, model.columns.size());
        for (Map.Entry<Integer, Map<Integer, BigInteger>> entry : before.entrySet()) {
            assertEquals(entry.getValue(), model.columns.get(entry.getKey()));
        }
    }

    private static BigInteger ceil(BigInteger required, BigInteger production) {
        BigInteger[] quotient = required.divideAndRemainder(production);
        return quotient[1].signum() == 0 ? quotient[0] : quotient[0].add(ONE);
    }
}

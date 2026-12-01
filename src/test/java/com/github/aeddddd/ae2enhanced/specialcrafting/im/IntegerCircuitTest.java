package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/** 通用整数电路：本原性/硬行校验、任意倍率恢复、原模型缺料与界的权威行为。 */
public class IntegerCircuitTest {
    private static final BigInteger ZERO = BigInteger.ZERO;
    private static final BigInteger ONE = BigInteger.ONE;

    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static SearchBudget budget() {
        return new SearchBudget(200000, 2000000, 50000000, System.nanoTime() + 60000000000L);
    }

    private static BigInteger value(long number) {
        return BigInteger.valueOf(number);
    }

    private static BigInteger[] ones(int size) {
        BigInteger[] result = new BigInteger[size];
        Arrays.fill(result, ONE);
        return result;
    }

    private static BigInteger[] zeros(int size) {
        BigInteger[] result = new BigInteger[size];
        Arrays.fill(result, ZERO);
        return result;
    }

    private static int[] range(int size) {
        int[] result = new int[size];
        for (int index = 0; index < size; index++) {
            result[index] = index;
        }
        return result;
    }

    /** 行 i 由列 i 生产 +1、由列 i+1 消费 -1；全 1 向量下每行净流量为 0。 */
    private static BigInteger[][] ring(int activities) {
        BigInteger[][] a = new BigInteger[activities][activities];
        for (int row = 0; row < activities; row++) {
            Arrays.fill(a[row], ZERO);
        }
        for (int column = 0; column < activities; column++) {
            a[column][column] = ONE;
            a[(column + 1) % activities][column] = ONE.negate();
        }
        return a;
    }

    /** 开链：行 i 由列 i 生产 +1，列 i 消费行 i+1；最后一行没有生产者。 */
    private static BigInteger[][] chain(int activities) {
        BigInteger[][] a = new BigInteger[activities + 1][activities];
        for (int row = 0; row <= activities; row++) {
            Arrays.fill(a[row], ZERO);
        }
        for (int column = 0; column < activities; column++) {
            a[column][column] = ONE;
            a[column + 1][column] = ONE.negate();
        }
        return a;
    }

    private static IAEItemStack key(int row) {
        Block[] available = { Blocks.STONE, Blocks.DIRT, Blocks.COBBLESTONE, Blocks.GRAVEL, Blocks.SAND, Blocks.GLASS,
                Blocks.NETHERRACK };
        return SimulationEnv.block(available[row]);
    }

    /** 纯整数矩阵模型：每个缺料列成本 1，无库存来源列。 */
    private static IntegerModel matrix(BigInteger[][] a, BigInteger[] b, BigInteger[] upper) {
        int rows = a.length;
        int activities = a[0].length;
        List<IAEItemStack> keys = new ArrayList<>();
        for (int row = 0; row < rows; row++) {
            keys.add(RecursiveCraftingHelper.canon(key(row)));
        }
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
            variables.add(new IntegerModel.Variable(Mockito.mock(ICraftingPatternDetails.class),
                    Collections.emptyMap(), upper == null ? null : upper[column], Collections.emptyMap(), column));
            lower.add(ZERO);
            uppers.add(upper == null ? null : upper[column]);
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
        IntegerModel.ActivityKind[] kinds = new IntegerModel.ActivityKind[structural];
        Arrays.fill(kinds, IntegerModel.ActivityKind.EXECUTION);
        int[] sources = new int[rows];
        Arrays.fill(sources, -1);
        boolean[] infinite = new boolean[rows];
        return new IntegerModel(IntegerModel.resourceSnapshots(keys), keys, variables, structural, kinds, columns,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), b, cost,
                lower.toArray(new BigInteger[0]), uppers.toArray(new BigInteger[0]), deficitColumns, sources,
                infinite, 0);
    }

    @Test
    public void acceptsLongCircuitAndOpenChainWithoutActivityCap() throws Exception {
        IntegerModel ringModel = matrix(ring(6), zeros(6), null);
        IntegerCircuit ring = IntegerCircuit.of(ringModel, range(6), ones(6), range(6));
        assertEquals(6, ring.activityCountForTest(), "活动数不得被 2..4 上限截断");
        assertEquals(ringModel, ring.source(), "电路必须引用原模型而不是副本");
        assertEquals(Arrays.asList(0, 1, 2, 3, 4, 5), ring.activitiesForTest());
        assertEquals(Arrays.asList(0, 1, 2, 3, 4, 5), ring.hardRowsForTest());
        IntegerCircuit.Result scaled = ring.evaluate(value(2));
        assertNull(scaled.reason);
        assertTrue(scaled.enabled());
        assertEquals(value(2), scaled.multiplier);
        assertTrue(scaled.deficits.isEmpty(), "闭环净流量为 0，不应产生缺料: " + scaled.deficits);
        assertEquals(12, scaled.vector.length, "完整向量 = 6 执行列 + 6 缺料列");
        for (int column = 0; column < 6; column++) {
            assertEquals(value(2), scaled.vector[column]);
        }
        ringModel.verify(scaled.vector);

        // 开链：没有硬行要求，最后一行由唯一消费者产生精确缺料。
        IntegerModel chainModel = matrix(chain(6), zeros(7), null);
        IntegerCircuit open = IntegerCircuit.of(chainModel, range(6), ones(6), new int[0]);
        assertEquals(6, open.activityCountForTest());
        IntegerCircuit.Result recovered = open.evaluate(ONE);
        assertNull(recovered.reason);
        assertFalse(recovered.deficitFree);
        assertEquals(value(1), recovered.deficits.get(6), "开链末端缺料必须精确为 1");
        assertEquals(value(1), recovered.vector[chainModel.deficitCol()[6]], "末端行应在缺料列精确记 1");
        chainModel.verify(recovered.vector);
    }

    @Test
    public void evaluatesZeroAndScaledMultipliers() throws Exception {
        IntegerModel model = matrix(ring(6), zeros(6), null);
        IntegerCircuit circuit = IntegerCircuit.of(model, range(6), ones(6), range(6));

        IntegerCircuit.Result disabled = circuit.evaluate(ZERO);
        assertNull(disabled.reason);
        assertFalse(disabled.enabled(), "N=0 表示候选不启用");
        assertEquals(ZERO, disabled.multiplier);
        assertTrue(disabled.deficitFree);
        for (int column = 0; column < 6; column++) {
            assertEquals(ZERO, disabled.vector[column]);
        }
        model.verify(disabled.vector);

        IntegerCircuit.Result tripled = circuit.evaluate(value(3));
        assertNull(tripled.reason);
        assertTrue(tripled.enabled());
        for (int column = 0; column < 6; column++) {
            assertEquals(value(3), tripled.vector[column]);
        }
        assertTrue(tripled.deficits.isEmpty());
        model.verify(tripled.vector);

        IntegerCircuit.Result negative = circuit.evaluate(ONE.negate());
        assertNull(negative.vector);
        assertTrue(negative.reason.contains("非负"), negative.reason);
    }

    @Test
    public void keepsArbitraryLargeMultiplierExact() throws Exception {
        IntegerModel model = matrix(ring(6), zeros(6), null);
        IntegerCircuit circuit = IntegerCircuit.of(model, range(6), ones(6), range(6));
        BigInteger huge = BigInteger.TEN.pow(40).add(BigInteger.valueOf(3307));
        IntegerCircuit.Result result = circuit.evaluate(huge);
        assertNull(result.reason);
        assertEquals(huge, result.multiplier);
        for (int column = 0; column < 6; column++) {
            assertEquals(huge, result.vector[column], "倍率必须逐位精确，不得经 double");
        }
        assertTrue(result.deficits.isEmpty());
        model.verify(result.vector);
    }

    @Test
    public void rejectsNonPrimitiveAndAllZeroVectors() {
        IntegerModel model = matrix(ring(6), zeros(6), null);
        int[] columns = range(6);
        BigInteger[] nonPrimitive = { value(2), value(4), value(2), value(4), value(2), value(4) };
        IllegalArgumentException gcd = assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, columns, nonPrimitive, range(6)));
        assertTrue(gcd.getMessage().contains("gcd"), gcd.getMessage());

        IllegalArgumentException zero = assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, columns, zeros(6), new int[0]));
        assertTrue(zero.getMessage().contains("全零"), zero.getMessage());

        // 单活动也不能靠放大绕过本原性。
        IllegalArgumentException single = assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, new int[] { 0 }, new BigInteger[] { value(2) }, new int[0]));
        assertTrue(single.getMessage().contains("gcd"), single.getMessage());
    }

    @Test
    public void rejectsUnbalancedHardRows() {
        IntegerModel model = matrix(ring(6), zeros(6), null);
        BigInteger[] broken = { ONE, ONE, ONE, ONE, ONE, value(2) };
        IllegalArgumentException imbalance = assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, range(6), broken, new int[] { 0 }));
        assertTrue(imbalance.getMessage().contains("不平衡"), imbalance.getMessage());
        assertTrue(imbalance.getMessage().contains("行 0"), imbalance.getMessage());

        // 只选部分列时，未选列的生产/消费不得被忽略。
        IllegalArgumentException subset = assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, new int[] { 0, 1 }, new BigInteger[] { ONE, ONE }, new int[] { 0 }));
        assertTrue(subset.getMessage().contains("不平衡"), subset.getMessage());

        // 同一硬行在没有不平衡时是合法的，说明拒绝来自净流量而不是硬行本身。
        IntegerCircuit balanced = IntegerCircuit.of(model, range(6), ones(6), new int[] { 0 });
        assertEquals(1, balanced.hardRowsForTest().size());
    }

    @Test
    public void rejectsUpperBoundThroughOriginalModel() throws Exception {
        BigInteger[][] a = { { ONE, ZERO } };
        IntegerModel model = matrix(a, new BigInteger[] { ZERO }, new BigInteger[] { ONE, null });
        IntegerCircuit circuit = IntegerCircuit.of(model, new int[] { 0, 1 }, new BigInteger[] { ONE, ONE },
                new int[0]);
        IntegerCircuit.Result admitted = circuit.evaluate(ONE);
        assertNull(admitted.reason);
        model.verify(admitted.vector);

        IntegerCircuit.Result rejected = circuit.evaluate(value(2));
        assertNull(rejected.vector);
        assertEquals(value(2), rejected.multiplier);
        assertTrue(rejected.reason.contains("上界"), rejected.reason);
        assertTrue(rejected.deficits.isEmpty());
    }

    @Test
    public void reportsExactDeficitFromRealRecipeCircuit() throws Exception {
        IAEItemStack[] items = new IAEItemStack[6];
        IAEItemStack[] keyItems = new IAEItemStack[6];
        for (int index = 0; index < items.length; index++) {
            items[index] = key(index);
            keyItems[index] = RecursiveCraftingHelper.canon(items[index]);
        }
        SimulationEnv env = new SimulationEnv();
        ICraftingPatternDetails[] patterns = new ICraftingPatternDetails[items.length];
        for (int index = 0; index < items.length; index++) {
            patterns[index] = new ProcessingPatternBuilder(items[index])
                    .addPreciseInput(1, items[(index + 1) % items.length]).build();
            env.addPattern(patterns[index]);
        }
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        List<IAEItemStack> keys = StableOrder.sortedKeys(Arrays.asList(keyItems));
        Map<IAEItemStack, BigInteger> demands = new LinkedHashMap<>();
        demands.put(keyItems[5], ONE);

        IntegerModel starved = IntegerModelBuilder.build(index, keys, Collections.emptyMap(), demands);
        assertEquals(6, starved.variables.size(), "真实配方闭环应生成全部 6 个主活动");
        IdentityHashMap<ICraftingPatternDetails, Integer> columnOf = new IdentityHashMap<>();
        for (int column = 0; column < starved.variables.size(); column++) {
            columnOf.put(starved.variables.get(column).pattern, column);
        }
        int[] activities = new int[patterns.length];
        for (int at = 0; at < patterns.length; at++) {
            Integer column = columnOf.get(patterns[at]);
            assertTrue(column != null, "每个配方都必须出现在原模型中");
            activities[at] = column;
        }
        Arrays.sort(activities);
        IntegerCircuit circuit = IntegerCircuit.of(starved, activities, ones(6), range(6));
        int demandRow = starved.keys.indexOf(keyItems[5]);

        IntegerCircuit.Result shortfall = circuit.evaluate(ONE);
        assertNull(shortfall.reason);
        assertFalse(shortfall.deficitFree);
        assertEquals(ONE, shortfall.deficits.get(demandRow), "闭环结平后只剩需求行缺料 1");
        assertEquals(ONE, shortfall.vector[starved.deficitCol()[demandRow]]);
        starved.verify(shortfall.vector);
        IntegerCircuit.Result scaled = circuit.evaluate(value(4));
        assertEquals(ONE, scaled.deficits.get(demandRow), "闭环净流量为 0 时缺料不随倍率增长");

        IntegerModel stocked = IntegerModelBuilder.build(index, keys,
                Collections.singletonMap(keyItems[5], ONE), demands);
        IntegerCircuit covered = IntegerCircuit.of(stocked, activities, ones(6), range(6));
        IntegerCircuit.Result exact = covered.evaluate(value(2));
        assertNull(exact.reason);
        assertTrue(exact.deficitFree, "库存覆盖需求时不应有缺料: " + exact.deficits);
        assertTrue(exact.deficits.isEmpty());
        stocked.verify(exact.vector);
    }

    @Test
    public void rejectsIllegalDimensionsAndShapes() {
        IntegerModel model = matrix(ring(6), zeros(6), null);
        assertThrows(IllegalArgumentException.class, () -> IntegerCircuit.of(null, range(6), ones(6), new int[0]));
        assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, null, ones(6), new int[0]));
        assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, new int[0], new BigInteger[0], new int[0]));
        assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, range(6), ones(5), new int[0]));
        assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, range(6), null, new int[0]));
        assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, range(6), ones(6), null));
        assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, new int[] { 0, 0 }, new BigInteger[] { ONE, ONE }, new int[0]));
        assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, new int[] { 0, 6 }, new BigInteger[] { ONE, ONE }, new int[0]));
        assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, new int[] { 0, -1 }, new BigInteger[] { ONE, ONE }, new int[0]));
        assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, new int[] { 0, 1 }, new BigInteger[] { ONE, ONE.negate() },
                        new int[0]));
        assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, new int[] { 0, 1 }, new BigInteger[] { ONE, null }, new int[0]));
        assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, new int[] { 0, 1 }, new BigInteger[] { ONE, ONE },
                        new int[] { 0, 0 }));
        assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, new int[] { 0, 1 }, new BigInteger[] { ONE, ONE },
                        new int[] { 6 }));
    }

    @Test
    public void evaluationLeavesSourceModelUnchanged() throws Exception {
        IntegerModel model = matrix(ring(6), zeros(6), null);
        BigInteger[] b = model.b();
        BigInteger[] cost = model.cost();
        int columns = model.columns.size();
        IntegerCircuit circuit = IntegerCircuit.of(model, range(6), ones(6), range(6));
        IntegerCircuit.Result result = circuit.evaluate(value(5));
        assertNull(result.reason);
        assertEquals(columns, model.columns.size());
        assertEquals(6, model.variables.size());
        org.junit.jupiter.api.Assertions.assertArrayEquals(b, model.b());
        org.junit.jupiter.api.Assertions.assertArrayEquals(cost, model.cost());
        model.verify(result.vector);
    }

    @Test
    public void propagatesInterruptionAndBudgetExhaustion() throws Exception {
        IntegerModel model = matrix(ring(6), zeros(6), null);
        IntegerCircuit circuit = IntegerCircuit.of(model, range(6), ones(6), range(6));
        SearchBudget expired = new SearchBudget(1, 1, 1, System.nanoTime() - 1000L);
        assertThrows(SearchBudget.BudgetException.class, () -> circuit.evaluate(ONE, expired));

        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> circuit.evaluate(ONE, budget()));
        } finally {
            Thread.interrupted();
        }
    }
}

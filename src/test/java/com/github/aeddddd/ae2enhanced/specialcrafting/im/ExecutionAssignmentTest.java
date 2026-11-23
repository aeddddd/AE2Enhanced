package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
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

/** 中性执行赋值与同源电路合并：一次 complete、闭合行算术校验、种子/链接与随机对照。 */
public class ExecutionAssignmentTest {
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

    private static IAEItemStack block(int row) {
        Block[] available = { Blocks.STONE, Blocks.DIRT, Blocks.COBBLESTONE, Blocks.GRAVEL, Blocks.SAND, Blocks.GLASS,
                Blocks.NETHERRACK };
        return SimulationEnv.block(available[row]);
    }

    private static IntegerModel matrix(BigInteger[][] a, BigInteger[] b, BigInteger[] upper) {
        int rows = a.length;
        int activities = a[0].length;
        List<IAEItemStack> keys = new ArrayList<>();
        for (int row = 0; row < rows; row++) {
            keys.add(RecursiveCraftingHelper.canon(block(row)));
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
        return new IntegerModel(IntegerModel.resourceSnapshots(keys), keys, variables, structural, kinds, columns,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), b, cost,
                lower.toArray(new BigInteger[0]), uppers.toArray(new BigInteger[0]), deficitColumns, sources,
                new boolean[rows], 0);
    }

    private static List<ExecutionAssignment> assignments(IntegerModel model, int[][] columns, long[][] counts) {
        List<ExecutionAssignment> result = new ArrayList<>();
        for (int index = 0; index < columns.length; index++) {
            BigInteger[] values = new BigInteger[counts[index].length];
            for (int at = 0; at < values.length; at++) {
                values[at] = value(counts[index][at]);
            }
            result.add(ExecutionAssignment.of(model, columns[index], values));
        }
        return result;
    }

    @Test
    public void addsSharedColumnsAndMatchesManualComplete() throws Exception {
        IntegerModel model = matrix(ring(6), new BigInteger[] { ZERO, ZERO, ZERO, ZERO, ZERO, ONE }, null);
        List<ExecutionAssignment> parts = assignments(model,
                new int[][] { { 0, 1 }, { 1, 2 } }, new long[][] { { 2, 3 }, { 4, 5 } });
        ExecutionAssignment merged = CircuitComposition.merge(parts);
        assertEquals(value(2), merged.countOf(0));
        assertEquals(value(7), merged.countOf(1), "共享列必须相加");
        assertEquals(value(5), merged.countOf(2));

        // 独立手工构造同一执行向量，直接 complete 对照。
        BigInteger[] expectedExecutions = zeros(6);
        expectedExecutions[0] = value(2);
        expectedExecutions[1] = value(7);
        expectedExecutions[2] = value(5);
        BigInteger[] expectedVector = model.complete(expectedExecutions);
        ExecutionAssignment.Result composed = CircuitComposition.compose(model, parts, null, budget());
        assertNull(composed.reason);
        assertArrayEquals(expectedVector, composed.vector, "合并结果必须与手工 complete 逐项一致");
        assertEquals(expectedDeficits(model, expectedVector), composed.deficits);
        assertEquals(deficitFree(model, expectedVector), composed.deficitFree);
        model.verify(composed.vector);
    }

    @Test
    public void mergesDeterministicallyRegardlessOfOrder() throws Exception {
        IntegerModel model = matrix(ring(6), zeros(6), null);
        List<ExecutionAssignment> parts = assignments(model,
                new int[][] { { 0, 3 }, { 3, 5 }, { 1 } }, new long[][] { { 1, 2 }, { 4, 1 }, { 7 } });
        ExecutionAssignment forward = CircuitComposition.merge(parts);
        List<ExecutionAssignment> reversed = new ArrayList<>(parts);
        Collections.reverse(reversed);
        ExecutionAssignment backward = CircuitComposition.merge(reversed);
        assertEquals(forward.columns(), backward.columns());
        assertEquals(forward.counts(), backward.counts());
        ExecutionAssignment.Result first = CircuitComposition.compose(parts, budget());
        ExecutionAssignment.Result second = CircuitComposition.compose(reversed, budget());
        assertArrayEquals(first.vector, second.vector);
        assertEquals(first.deficits, second.deficits);
        assertEquals(first.deficitFree, second.deficitFree);
    }

    @Test
    public void emptyAndZeroAssignmentsSettleZeroExecutions() throws Exception {
        IntegerModel model = matrix(ring(6), zeros(6), null);
        ExecutionAssignment empty = ExecutionAssignment.empty(model);
        assertTrue(empty.isEmpty());
        assertTrue(ExecutionAssignment.of(model, new int[] { 0, 1 }, new BigInteger[] { ZERO, ZERO }).isEmpty(),
                "零次数在规范化时移除");

        ExecutionAssignment merged = CircuitComposition.merge(model, Collections.emptyList());
        assertTrue(merged.isEmpty());
        ExecutionAssignment.Result settled = CircuitComposition.compose(model, Collections.emptyList(), budget());
        assertNull(settled.reason);
        assertArrayEquals(model.complete(zeros(6)), settled.vector);
        assertTrue(settled.deficitFree);

        IntegerCircuit circuit = IntegerCircuit.of(model, range(6), ones(6), range(6));
        assertTrue(circuit.assignment(ZERO).isEmpty(), "N=0 电路换算为空赋值");
        assertArrayEquals(model.complete(zeros(6)), circuit.assignment(ZERO).evaluate().vector);

        assertThrows(IllegalArgumentException.class, () -> CircuitComposition.merge(Collections.emptyList()));
    }

    @Test
    public void rejectsCrossInstanceAndIllegalInputs() {
        IntegerModel model = matrix(ring(6), zeros(6), null);
        IntegerModel copy = matrix(ring(6), zeros(6), null);
        ExecutionAssignment first = ExecutionAssignment.of(model, new int[] { 0 }, new BigInteger[] { ONE });
        ExecutionAssignment foreign = ExecutionAssignment.of(copy, new int[] { 0 }, new BigInteger[] { ONE });
        assertThrows(IllegalArgumentException.class, () -> first.plus(foreign));
        assertThrows(IllegalArgumentException.class,
                () -> CircuitComposition.merge(copy, Collections.singletonList(first)));
        assertThrows(IllegalArgumentException.class,
                () -> CircuitComposition.merge(Arrays.asList(first, foreign)));

        assertThrows(IllegalArgumentException.class,
                () -> ExecutionAssignment.of(null, new int[] { 0 }, new BigInteger[] { ONE }));
        assertThrows(IllegalArgumentException.class,
                () -> ExecutionAssignment.of(model, null, new BigInteger[] { ONE }));
        assertThrows(IllegalArgumentException.class,
                () -> ExecutionAssignment.of(model, new int[] { 0 }, null));
        assertThrows(IllegalArgumentException.class,
                () -> ExecutionAssignment.of(model, new int[] { 0, 1 }, new BigInteger[] { ONE }));
        assertThrows(IllegalArgumentException.class,
                () -> ExecutionAssignment.of(model, new int[] { 0, 0 }, new BigInteger[] { ONE, ONE }));
        assertThrows(IllegalArgumentException.class,
                () -> ExecutionAssignment.of(model, new int[] { 0, 6 }, new BigInteger[] { ONE, ONE }));
        assertThrows(IllegalArgumentException.class,
                () -> ExecutionAssignment.of(model, new int[] { 0, -1 }, new BigInteger[] { ONE, ONE }));
        assertThrows(IllegalArgumentException.class,
                () -> ExecutionAssignment.of(model, new int[] { 0, 1 }, new BigInteger[] { ONE, ONE.negate() }));
        assertThrows(IllegalArgumentException.class,
                () -> ExecutionAssignment.of(model, new int[] { 0, 1 }, new BigInteger[] { ONE, null }));
        assertThrows(IllegalArgumentException.class,
                () -> CircuitComposition.merge(null, Collections.emptyList()));
        assertThrows(IllegalArgumentException.class,
                () -> CircuitComposition.merge(model, null));
        assertThrows(IllegalArgumentException.class,
                () -> CircuitComposition.merge(model, Arrays.asList(first, null)));
        assertThrows(IllegalArgumentException.class,
                () -> IntegerCircuit.of(model, range(6), ones(6), range(6)).assignment(ONE.negate()));

        IntegerCircuit circuit = IntegerCircuit.of(model, range(6), ones(6), range(6));
        List<ExecutionAssignment> balanced = Collections.singletonList(circuit.assignment(ONE));
        assertThrows(IllegalArgumentException.class,
                () -> CircuitComposition.compose(model, balanced, new int[] { 6 }, budget()));
        assertThrows(IllegalArgumentException.class,
                () -> CircuitComposition.compose(model, balanced, new int[] { 0, 0 }, budget()));
    }

    @Test
    public void closedRowsArePureArithmeticAndDoNotClaimMore() throws Exception {
        IntegerModel model = matrix(ring(6), zeros(6), null);
        IntegerCircuit circuit = IntegerCircuit.of(model, range(6), ones(6), range(6));
        ExecutionAssignment.Result balanced = CircuitComposition.compose(model,
                Collections.singletonList(circuit.assignment(value(2))), range(6), budget());
        assertNull(balanced.reason);
        model.verify(balanced.vector);

        ExecutionAssignment unbalance = ExecutionAssignment.of(model, new int[] { 0 }, new BigInteger[] { ONE });
        ExecutionAssignment.Result rejected = CircuitComposition.compose(model,
                Collections.singletonList(unbalance), new int[] { 0 }, budget());
        assertNull(rejected.vector);
        assertTrue(rejected.reason.contains("闭合行不平衡"), rejected.reason);

        // 未提供闭合行时只报告原模型结果：不声称闭环，但精确缺料照常给出。
        ExecutionAssignment.Result open = CircuitComposition.compose(model,
                Collections.singletonList(unbalance), budget());
        assertNull(open.reason);
        assertFalse(open.deficitFree);
        assertEquals(ONE, open.deficits.get(1), "未闭合的行必须在原模型上精确报缺料");

        // 闭合行只约束给出的行：行 5 在该赋值下净流量为 0。
        ExecutionAssignment.Result partial = CircuitComposition.compose(model,
                Collections.singletonList(unbalance), new int[] { 5 }, budget());
        assertNull(partial.reason);
    }

    @Test
    public void rejectsWholeMergeWhenSumExceedsUpper() throws Exception {
        BigInteger[][] a = { { ONE, ONE } };
        IntegerModel model = matrix(a, new BigInteger[] { ZERO }, new BigInteger[] { ONE, value(2) });
        ExecutionAssignment first = ExecutionAssignment.of(model, new int[] { 0 }, new BigInteger[] { ONE });
        ExecutionAssignment second = ExecutionAssignment.of(model, new int[] { 0 }, new BigInteger[] { ONE });
        ExecutionAssignment.Result accepted = CircuitComposition.compose(model,
                Collections.singletonList(first), budget());
        assertNull(accepted.reason);
        ExecutionAssignment.Result rejected = CircuitComposition.compose(model,
                Arrays.asList(first, second), budget());
        assertNull(rejected.vector, "越界必须整次拒绝，不能裁剪或保留部分向量");
        assertTrue(rejected.reason.contains("上界"), rejected.reason);
    }

    @Test
    public void seedActivationStaysBinaryAndShortageRejects() throws Exception {
        IAEItemStack raw = block(0);
        IAEItemStack item = RecursiveCraftingHelper.canon(raw);
        SimulationEnv env = new SimulationEnv();
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(raw, 2)).addPreciseInput(1, raw).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> demands = Collections.singletonMap(item, value(2));

        IntegerModel stocked = IntegerModelBuilder.build(index, Collections.singletonList(item),
                Collections.singletonMap(item, ONE), demands);
        assertEquals(1, stocked.variables.size());
        assertEquals(1, stocked.seedActivations.size());
        int activation = stocked.seedActivations.get(0).activationColumn;
        IntegerCircuit circuit = IntegerCircuit.of(stocked, new int[] { 0 }, new BigInteger[] { ONE },
                new int[0]);

        ExecutionAssignment.Result doubled = circuit.assignment(value(2)).evaluate();
        assertNull(doubled.reason);
        assertEquals(value(2), doubled.vector[0]);
        assertEquals(ONE, doubled.vector[activation], "种子激活仍为 1，不随倍率放大");
        stocked.verify(doubled.vector);

        ExecutionAssignment.Result large = circuit.assignment(value(9)).evaluate();
        assertEquals(ONE, large.vector[activation]);

        IntegerModel starved = IntegerModelBuilder.build(index, Collections.singletonList(item),
                Collections.emptyMap(), demands);
        IntegerCircuit starvedCircuit = IntegerCircuit.of(starved, new int[] { 0 }, new BigInteger[] { ONE },
                new int[0]);
        ExecutionAssignment.Result rejected = starvedCircuit.assignment(ONE).evaluate();
        assertNull(rejected.vector, "种子库存不足必须由辅助行拒绝");
        assertTrue(rejected.reason.contains("原模型恢复失败"), rejected.reason);
        ExecutionAssignment.Result disabled = starvedCircuit.assignment(ZERO).evaluate();
        assertNull(disabled.reason);
        assertEquals(ZERO, disabled.vector[starved.seedActivations.get(0).activationColumn]);
    }

    @Test
    public void linkedOutputsAreRecoveredExactlyOnce() throws Exception {
        IAEItemStack rawPrimary = block(0);
        IAEItemStack rawLinked = block(1);
        IAEItemStack raw = block(2);
        IAEItemStack primary = RecursiveCraftingHelper.canon(rawPrimary);
        IAEItemStack linked = RecursiveCraftingHelper.canon(rawLinked);
        SimulationEnv env = new SimulationEnv();
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(rawPrimary, 2), rawLinked)
                .addPreciseInput(1, raw).build());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        IntegerModel model = IntegerModelBuilder.build(index,
                StableOrder.sortedKeys(Arrays.asList(primary, linked, RecursiveCraftingHelper.canon(raw))),
                Collections.emptyMap(), Collections.singletonMap(primary, ONE));
        assertEquals(1, model.variables.size());
        assertEquals(1, model.activityLinks.size());
        int linkedColumn = model.activityLinks.get(0).outputColumn;
        IntegerCircuit circuit = IntegerCircuit.of(model, new int[] { 0 }, new BigInteger[] { ONE },
                new int[0]);

        ExecutionAssignment.Result scaled = circuit.assignment(value(3)).evaluate();
        assertNull(scaled.reason);
        assertEquals(value(3), scaled.vector[0]);
        assertEquals(value(3), scaled.vector[linkedColumn], "共产链接列由 complete 派生，不手工累加");
        model.verify(scaled.vector);

        ExecutionAssignment sum = circuit.assignment(ONE).plus(circuit.assignment(ONE));
        ExecutionAssignment.Result merged = sum.evaluate();
        assertEquals(value(2), merged.vector[0]);
        assertEquals(value(2), merged.vector[linkedColumn], "共享活动列相加后链接列仍等于执行次数");
        model.verify(merged.vector);
    }

    @Test
    public void keepsArbitraryLargeMultiplierExact() throws Exception {
        IntegerModel model = matrix(ring(6), zeros(6), null);
        IntegerCircuit circuit = IntegerCircuit.of(model, range(6), ones(6), range(6));
        BigInteger huge = BigInteger.TEN.pow(35).add(value(97));
        ExecutionAssignment assignment = circuit.assignment(huge);
        assertEquals(huge, assignment.countOf(0));
        ExecutionAssignment.Result result = assignment.evaluate();
        assertNull(result.reason);
        for (int column = 0; column < 6; column++) {
            assertEquals(huge, result.vector[column]);
        }
        assertTrue(result.deficitFree);
        model.verify(result.vector);
    }

    @Test
    public void randomSmallModelsMatchDirectComplete() throws Exception {
        Random random = new Random(20261129L);
        SearchBudget budget = budget();
        for (int iteration = 0; iteration < 30; iteration++) {
            int rows = 3 + random.nextInt(4);
            int columns = 3 + random.nextInt(6);
            BigInteger[][] a = new BigInteger[rows][columns];
            for (int row = 0; row < rows; row++) {
                for (int column = 0; column < columns; column++) {
                    a[row][column] = value(random.nextInt(7) - 3);
                }
            }
            BigInteger[] b = new BigInteger[rows];
            for (int row = 0; row < rows; row++) {
                b[row] = value(random.nextInt(5));
            }
            BigInteger[] upper = new BigInteger[columns];
            for (int column = 0; column < columns; column++) {
                upper[column] = random.nextInt(10) < 7 ? null : value(1 + random.nextInt(3));
            }
            IntegerModel model = matrix(a, b, upper);
            int parts = 1 + random.nextInt(3);
            List<ExecutionAssignment> assignments = new ArrayList<>();
            BigInteger[] expectedExecutions = zeros(columns);
            for (int part = 0; part < parts; part++) {
                int size = 1 + random.nextInt(Math.min(3, columns));
                int[] chosen = new int[size];
                for (int at = 0; at < size; at++) {
                    chosen[at] = random.nextInt(columns);
                }
                // 去重后保持确定性。
                List<Integer> unique = new ArrayList<>();
                for (int column : chosen) {
                    if (!unique.contains(column)) {
                        unique.add(column);
                    }
                }
                int[] uniqueColumns = new int[unique.size()];
                BigInteger[] uniqueCounts = new BigInteger[unique.size()];
                for (int at = 0; at < unique.size(); at++) {
                    uniqueColumns[at] = unique.get(at);
                    long count = random.nextInt(6);
                    uniqueCounts[at] = value(count);
                    expectedExecutions[uniqueColumns[at]] = expectedExecutions[uniqueColumns[at]].add(value(count));
                }
                assignments.add(ExecutionAssignment.of(model, uniqueColumns, uniqueCounts));
            }
            BigInteger[] expectedVector = null;
            String failure = null;
            try {
                expectedVector = model.complete(expectedExecutions);
            } catch (ArithmeticException e) {
                failure = e.getMessage();
            }
            ExecutionAssignment.Result composed = CircuitComposition.compose(model, assignments, null, budget);
            if (failure == null) {
                assertNull(composed.reason, "iteration " + iteration + ": " + composed.reason);
                assertArrayEquals(expectedVector, composed.vector, "iteration " + iteration);
                assertEquals(expectedDeficits(model, expectedVector), composed.deficits, "iteration " + iteration);
                assertEquals(deficitFree(model, expectedVector), composed.deficitFree, "iteration " + iteration);
            } else {
                assertNull(composed.vector, "iteration " + iteration);
                assertTrue(composed.reason.contains(failure), "iteration " + iteration + ": " + composed.reason);
            }
        }
    }

    @Test
    public void propagatesInterruptionAndBudgetExhaustion() throws Exception {
        IntegerModel model = matrix(ring(6), zeros(6), null);
        ExecutionAssignment assignment = ExecutionAssignment.of(model, new int[] { 0 }, new BigInteger[] { ONE });
        List<ExecutionAssignment> parts = Collections.singletonList(assignment);
        SearchBudget expired = new SearchBudget(1, 1, 1, System.nanoTime() - 1000L);
        assertThrows(SearchBudget.BudgetException.class, () -> CircuitComposition.compose(model, parts, expired));

        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> assignment.evaluate(budget()));
            assertThrows(InterruptedException.class, () -> CircuitComposition.compose(model, parts, budget()));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    public void doesNotModifySourceOrInputs() throws Exception {
        IntegerModel model = matrix(ring(6), zeros(6), null);
        BigInteger[] b = model.b();
        BigInteger[] cost = model.cost();
        int columnCount = model.columns.size();
        ExecutionAssignment first = ExecutionAssignment.of(model, new int[] { 0, 1 },
                new BigInteger[] { value(2), value(3) });
        ExecutionAssignment second = ExecutionAssignment.of(model, new int[] { 1, 2 },
                new BigInteger[] { value(4), value(5) });
        ExecutionAssignment merged = first.plus(second);
        assertEquals(Arrays.asList(value(2), value(3)), first.counts());
        assertEquals(Arrays.asList(value(4), value(5)), second.counts());
        CircuitComposition.compose(model, Arrays.asList(first, second), budget());
        assertEquals(value(2), first.countOf(0));
        assertEquals(columnCount, model.columns.size());
        assertArrayEquals(b, model.b());
        assertArrayEquals(cost, model.cost());
        assertEquals(3, merged.columns().size());
    }

    private static Map<Integer, BigInteger> expectedDeficits(IntegerModel model, BigInteger[] vector) {
        Map<Integer, BigInteger> result = new LinkedHashMap<>();
        int[] deficitColumns = model.deficitCol();
        for (int row = 0; row < deficitColumns.length; row++) {
            BigInteger deficit = vector[deficitColumns[row]];
            if (deficit.signum() > 0) {
                result.put(row, deficit);
            }
        }
        return result;
    }

    private static boolean deficitFree(IntegerModel model, BigInteger[] vector) {
        BigInteger[] cost = model.cost();
        int[] deficitColumns = model.deficitCol();
        for (int row = 0; row < deficitColumns.length; row++) {
            if (cost[deficitColumns[row]].signum() > 0 && vector[deficitColumns[row]].signum() > 0) {
                return false;
            }
        }
        return true;
    }
}

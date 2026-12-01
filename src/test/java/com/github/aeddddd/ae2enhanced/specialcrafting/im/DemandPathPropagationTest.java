package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import java.util.Random;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/** 需求受限的部分电路：一次逆向传播、唯一首←末反馈、链接/种子口径与结构公式验证。 */
public class DemandPathPropagationTest {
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

    private static IntegerModel matrix(BigInteger[][] a, BigInteger[] b, BigInteger[] upper) {
        List<IAEItemStack> keys = new ArrayList<>();
        for (int row = 0; row < a.length; row++) {
            keys.add(canon(row));
        }
        return model(keys, a, b, upper, null, null);
    }

    private static IntegerModel model(List<IAEItemStack> keys, BigInteger[][] a, BigInteger[] b, BigInteger[] upper,
            Map<Integer, Map<IAEItemStack, BigInteger>> external,
            Map<Integer, Map<IAEItemStack, BigInteger>> activation) {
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
                            upper == null ? null : upper[column], externalInputs, column)
                    : new IntegerModel.Variable(Mockito.mock(ICraftingPatternDetails.class), Collections.emptyMap(),
                            upper == null ? null : upper[column], externalInputs, column, activationInputs);
            variables.add(variable);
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

    /** 普通 4 行 3 活动开链：T ← B ← A ← RAW，末活动每次 4 个 T。 */
    private static IntegerModel chain(BigInteger demand, BigInteger[] upper) {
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
        return matrix(a, b, upper);
    }

    @Test
    public void propagatesOrdinaryDagWithCeilAndBoundary() throws Exception {
        IntegerModel model = chain(value(5), null);
        DemandPathPropagation.Candidate candidate = DemandPathPropagation.propagateForTest(model, new int[] { 0, 1, 2 },
                canon(0), value(5));
        assertNull(candidate.reason);
        assertNotNull(candidate.assignment);
        assertEquals(value(2), candidate.assignment.countOf(0), "RAW 需求 2 -> 2 次上游");
        assertEquals(value(2), candidate.assignment.countOf(1));
        assertEquals(value(2), candidate.assignment.countOf(2), "ceil(5/4) = 2");
        assertEquals(Collections.singletonMap(3, value(2)), candidate.boundary);

        ExecutionAssignment.Result recovered = candidate.assignment.evaluate(budget());
        assertNull(recovered.reason);
        assertEquals(value(2), recovered.deficits.get(3), "边界 RAW 缺料精确为 2");
        assertNull(recovered.deficits.get(0));
        assertFalse(recovered.deficitFree);
        model.verify(recovered.vector);
    }

    @Test
    public void takesMaxOverMultipleOutputsAndJointInputs() throws Exception {
        BigInteger[][] a = new BigInteger[5][2];
        for (int row = 0; row < 5; row++) {
            Arrays.fill(a[row], ZERO);
        }
        a[1][0] = ONE;
        a[2][0] = value(3);
        a[3][0] = ONE.negate();
        a[0][1] = value(2);
        a[1][1] = ONE.negate();
        a[2][1] = ONE.negate();
        IntegerModel model = matrix(a, new BigInteger[] { value(6), ZERO, ZERO, ZERO, ZERO }, null);
        DemandPathPropagation.Candidate candidate = DemandPathPropagation.propagateForTest(model, new int[] { 0, 1 },
                canon(0), value(6));
        assertNull(candidate.reason);
        assertEquals(value(3), candidate.assignment.countOf(1), "末活动 ceil(6/2) = 3");
        assertEquals(value(3), candidate.assignment.countOf(0),
                "多输出取 max(ceil(3/1), ceil(3/3)) = 3，而不是 1");
        assertEquals(Collections.singletonMap(3, value(3)), candidate.boundary);
        candidate.assignment.evaluate(budget());
    }

    @Test
    public void opensFirstLastFeedbackOnlyOnce() throws Exception {
        BigInteger[][] a = new BigInteger[4][2];
        for (int row = 0; row < 4; row++) {
            Arrays.fill(a[row], ZERO);
        }
        a[1][0] = ONE;
        a[2][0] = ONE.negate();
        a[0][1] = value(4);
        a[1][1] = ONE.negate();
        a[2][1] = ONE;
        IntegerModel model = matrix(a, new BigInteger[] { value(1000), ZERO, ZERO, ZERO }, null);
        DemandPathPropagation.Candidate candidate = DemandPathPropagation.propagateForTest(model, new int[] { 0, 1 },
                canon(0), value(1000));
        assertNull(candidate.reason);
        assertEquals(value(250), candidate.assignment.countOf(1), "末活动 ceil(1000/4) = 250");
        assertEquals(value(250), candidate.assignment.countOf(0));
        assertEquals(Collections.singletonMap(2, value(250)), candidate.boundary,
                "首活动对反馈资源的输入只进入启动边界一次，不得触发再次迭代");
        ExecutionAssignment.Result recovered = candidate.assignment.evaluate(budget());
        assertNull(recovered.reason);
        assertTrue(recovered.deficits.isEmpty(), "首末净流量抵消，反馈不应产生缺料: " + recovered.deficits);
        assertEquals(value(250), recovered.vector[1], "末活动仍只执行 250 次，没有被反馈放大");
        assertTrue(candidate.ready());

        DemandPathPropagation.Candidate unit = DemandPathPropagation.propagateForTest(model, new int[] { 0, 1 }, canon(0),
                ONE);
        assertEquals(value(1), unit.assignment.countOf(1));
        assertEquals(Collections.singletonMap(2, value(1)), unit.boundary);
    }

    /** 5 活动"类三一"：本原 [1,2,32,32,128]、净 511，首活动消耗末活动产出的目标行。 */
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
        return matrix(a, b, null);
    }

    @Test
    public void trinityLikeDemandOneAndThousandDoNotForceWholeBatch() throws Exception {
        BigInteger[] primitive = { ONE, value(2), value(32), value(32), value(128) };
        IntegerModel unitModel = trinity(ONE);
        DemandPathPropagation.Candidate unit = DemandPathPropagation.propagateForTest(unitModel, new int[] { 0, 1, 2, 3, 4 },
                canon(0), ONE);
        assertNull(unit.reason);
        BigInteger[] unitCounts = { unit.assignment.countOf(0), unit.assignment.countOf(1),
                unit.assignment.countOf(2), unit.assignment.countOf(3), unit.assignment.countOf(4) };
        assertArrayEquals(new BigInteger[] { ONE, ONE, ONE, ONE, ONE }, unitCounts,
                "D=1 只需每活动 1 次，而不是退化为整圈本原批次");
        assertEquals(ONE, unit.assignment.countOf(4), "D=1 最后活动 1 次（由矩阵算出）");
        assertEquals(Collections.singletonMap(0, ONE), unit.boundary, "反馈只记 1 次启动需求");
        ExecutionAssignment.Result recoveredUnit = unit.assignment.evaluate(budget());
        assertNull(recoveredUnit.reason);
        assertTrue(recoveredUnit.deficits.isEmpty(), "净产出 4-1=3 ≥ 1");

        IntegerModel thousandModel = trinity(value(1000));
        DemandPathPropagation.Candidate thousand = DemandPathPropagation.propagateForTest(thousandModel,
                new int[] { 0, 1, 2, 3, 4 }, canon(0), value(1000));
        assertNull(thousand.reason);
        BigInteger[] thousandCounts = { thousand.assignment.countOf(0), thousand.assignment.countOf(1),
                thousand.assignment.countOf(2), thousand.assignment.countOf(3), thousand.assignment.countOf(4) };
        assertArrayEquals(new BigInteger[] { value(2), value(4), value(63), value(63), value(250) }, thousandCounts,
                "D=1000 由矩阵逐级 ceil 得到，不是 2 倍本原批次");
        assertEquals(value(250), thousand.assignment.countOf(4), "D=1000 最后活动 250 次");
        BigInteger[] forced = new BigInteger[5];
        for (int index = 0; index < 5; index++) {
            forced[index] = primitive[index].multiply(value(2));
        }
        assertFalse(Arrays.equals(forced, thousandCounts), "不得退化为 ceil(1000/511)×[1,2,32,32,128]");
        assertEquals(Collections.singletonMap(0, value(2)), thousand.boundary);
        ExecutionAssignment.Result recoveredThousand = thousand.assignment.evaluate(budget());
        assertNull(recoveredThousand.reason);
        assertEquals(value(2), recoveredThousand.deficits.get(0),
                "净锭 1000-2=998，启动反馈 2 只能由库存/缺料承担");

        IntegerModel batchModel = trinity(value(511));
        DemandPathPropagation.Candidate batch = DemandPathPropagation.propagateForTest(batchModel,
                new int[] { 0, 1, 2, 3, 4 }, canon(0), value(511));
        assertArrayEquals(primitive, new BigInteger[] { batch.assignment.countOf(0), batch.assignment.countOf(1),
                batch.assignment.countOf(2), batch.assignment.countOf(3), batch.assignment.countOf(4) });
        assertTrue(batch.assignment.evaluate(budget()).deficits.isEmpty());
    }

    @Test
    public void rejectsBackEdgesOtherThanFirstLast() {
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
        IntegerModel model = matrix(a, new BigInteger[] { ONE, ZERO, ZERO, ZERO, ZERO }, null);
        DemandPathPropagation.Candidate candidate = DemandPathPropagation.propagateForTest(model, new int[] { 0, 1, 2 },
                canon(0), ONE);
        assertNull(candidate.assignment);
        assertTrue(candidate.reason.contains("回边"), candidate.reason);
    }

    @Test
    public void rejectsDuplicateActivitiesProducersAndWrongTarget() {
        IntegerModel model = chain(ONE, null);
        DemandPathPropagation.Candidate duplicate = DemandPathPropagation.propagateForTest(model, new int[] { 0, 0 },
                canon(0), ONE);
        assertTrue(duplicate.reason.contains("重复"), duplicate.reason);

        DemandPathPropagation.Candidate unknown = DemandPathPropagation.propagateForTest(model, new int[] { 0, 1, 2 },
                canon(6), ONE);
        assertTrue(unknown.reason.contains("不在模型行"), unknown.reason);

        DemandPathPropagation.Candidate nonLast = DemandPathPropagation.propagateForTest(model, new int[] { 0 }, canon(2),
                ONE);
        assertTrue(nonLast.reason.contains("末活动"), nonLast.reason);

        BigInteger[][] a = new BigInteger[2][2];
        Arrays.fill(a[0], ZERO);
        Arrays.fill(a[1], ZERO);
        a[1][0] = ONE;
        a[0][1] = ONE;
        a[1][1] = ONE;
        IntegerModel shared = matrix(a, new BigInteger[] { ONE, ZERO }, null);
        DemandPathPropagation.Candidate producers = DemandPathPropagation.propagateForTest(shared, new int[] { 0, 1 },
                canon(0), ONE);
        assertTrue(producers.reason.contains("重复生产者"), producers.reason);
    }

    @Test
    public void rejectsSelfInputFromLinkedOutput() throws Exception {
        IAEItemStack target = canon(0);
        IAEItemStack raw = canon(1);
        SimulationEnv env = new SimulationEnv();
        ICraftingPatternDetails pattern = new ProcessingPatternBuilder(block(0), block(1))
                .addPreciseInput(1, block(1)).build();
        env.addPattern(pattern);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        IntegerModel model = IntegerModelBuilder.build(index, StableOrder.sortedKeys(Arrays.asList(target, raw)),
                Collections.emptyMap(), Collections.singletonMap(target, ONE));
        assertEquals(1, model.variables.size());
        assertEquals(1, model.activityLinks.size());
        DemandPathPropagation.Candidate candidate = DemandPathPropagation.propagateForTest(model, new int[] { 0 }, target,
                ONE);
        assertNull(candidate.assignment);
        assertTrue(candidate.reason.contains("自输入"), candidate.reason);
    }

    @Test
    public void rejectsExternalInputsAndActivationInputs() {
        IAEItemStack target = canon(0);
        IAEItemStack raw = canon(6);
        BigInteger[][] a = { { ONE } };
        Map<Integer, Map<IAEItemStack, BigInteger>> external = new LinkedHashMap<>();
        external.put(0, Collections.singletonMap(raw, ONE));
        IntegerModel externalModel = model(Collections.singletonList(target), a, new BigInteger[] { ONE }, null,
                external, null);
        DemandPathPropagation.Candidate externalCandidate = DemandPathPropagation.propagateForTest(externalModel,
                new int[] { 0 }, target, ONE);
        assertTrue(externalCandidate.reason.contains("外部输入"), externalCandidate.reason);

        Map<Integer, Map<IAEItemStack, BigInteger>> activation = new LinkedHashMap<>();
        activation.put(0, Collections.singletonMap(raw, ONE));
        IntegerModel activationModel = model(Collections.singletonList(target), a, new BigInteger[] { ONE }, null,
                null, activation);
        DemandPathPropagation.Candidate activationCandidate = DemandPathPropagation.propagateForTest(activationModel,
                new int[] { 0 }, target, ONE);
        assertTrue(activationCandidate.reason.contains("激活输入"), activationCandidate.reason);
    }

    @Test
    public void keepsNbtIdentity() throws Exception {
        IAEItemStack first = nbtKey("a");
        IAEItemStack second = nbtKey("b");
        assertFalse(first.equals(second), "不同 NBT 必须是不同资源键");
        BigInteger[][] a = { { ONE }, { ONE.negate() } };
        IntegerModel model = model(Arrays.asList(first, second), a, zeros(2), null, null, null);
        assertEquals(2, model.keys.size());

        DemandPathPropagation.Candidate accepted = DemandPathPropagation.propagateForTest(model, new int[] { 0 }, first, ONE);
        assertNull(accepted.reason, accepted.reason);
        assertEquals(Collections.singletonMap(1, ONE), accepted.boundary);

        DemandPathPropagation.Candidate rejected = DemandPathPropagation.propagateForTest(model, new int[] { 0 }, second,
                ONE);
        assertNull(rejected.assignment);
        assertTrue(rejected.reason.contains("末活动"), rejected.reason);
    }

    @Test
    public void seedAndLinkedOutputsAreRecoveredByComplete() throws Exception {
        IAEItemStack item = canon(0);
        SimulationEnv seedEnv = new SimulationEnv();
        seedEnv.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(block(0), 2))
                .addPreciseInput(1, block(0)).build());
        NetworkPatternIndex seedIndex = NetworkPatternIndex.of(seedEnv.craftingGrid());
        IntegerModel seedModel = IntegerModelBuilder.build(seedIndex, Collections.singletonList(item),
                Collections.singletonMap(item, ONE), Collections.singletonMap(item, value(2)));
        DemandPathPropagation.Candidate seed = DemandPathPropagation.propagateForTest(seedModel, new int[] { 0 }, item,
                value(2));
        assertNull(seed.reason);
        assertEquals(value(2), seed.assignment.countOf(0), "净产出 1/次 -> 2 次");
        assertEquals(Collections.singletonMap(0, ONE), seed.boundary, "种子只记一次");
        ExecutionAssignment.Result seedResult = seed.assignment.evaluate(budget());
        assertNull(seedResult.reason);
        assertEquals(ONE, seedResult.vector[seedModel.seedActivations.get(0).activationColumn],
                "种子 z 仍为 1，不随次数放大");
        assertTrue(seedResult.deficits.isEmpty());

        IAEItemStack target = canon(3);
        IAEItemStack first = canon(4);
        IAEItemStack co = canon(5);
        IAEItemStack raw = canon(6);
        SimulationEnv linkEnv = new SimulationEnv();
        ICraftingPatternDetails producer = new ProcessingPatternBuilder(SimulationEnv.mult(block(4), 1),
                SimulationEnv.mult(block(5), 1)).addPreciseInput(1, block(6)).build();
        ICraftingPatternDetails consumer = new ProcessingPatternBuilder(SimulationEnv.mult(block(3), 1))
                .addPreciseInput(1, block(4)).addPreciseInput(1, block(5)).build();
        linkEnv.addPattern(producer);
        linkEnv.addPattern(consumer);
        NetworkPatternIndex linkIndex = NetworkPatternIndex.of(linkEnv.craftingGrid());
        IntegerModel linkModel = IntegerModelBuilder.build(linkIndex,
                StableOrder.sortedKeys(Arrays.asList(target, first, co, raw)), Collections.emptyMap(),
                Collections.singletonMap(target, value(4)));
        assertEquals(2, linkModel.variables.size());
        assertEquals(1, linkModel.activityLinks.size());
        Map<ICraftingPatternDetails, Integer> columnOf = new IdentityHashMap<>();
        for (int column = 0; column < linkModel.variables.size(); column++) {
            columnOf.put(linkModel.variables.get(column).pattern, column);
        }
        DemandPathPropagation.Candidate link = DemandPathPropagation.propagateForTest(linkModel,
                new int[] { columnOf.get(producer), columnOf.get(consumer) }, target, value(4));
        assertNull(link.reason);
        assertEquals(value(4), link.assignment.countOf(columnOf.get(producer)),
                "主产物与链接产出的需求取 max");
        assertEquals(value(4), link.assignment.countOf(columnOf.get(consumer)));
        ExecutionAssignment.Result linkResult = link.assignment.evaluate(budget());
        assertNull(linkResult.reason);
        assertEquals(value(4), linkResult.vector[linkModel.activityLinks.get(0).outputColumn],
                "链接列由 complete 派生为执行次数");
        linkModel.verify(linkResult.vector);
    }

    @Test
    public void largeDemandStaysExactAndUpperIsRejectedByComplete() throws Exception {
        BigInteger huge = BigInteger.TEN.pow(25);
        IntegerModel model = chain(huge, null);
        DemandPathPropagation.Candidate candidate = DemandPathPropagation.propagateForTest(model, new int[] { 0, 1, 2 },
                canon(0), huge);
        assertNull(candidate.reason);
        BigInteger expected = huge.add(value(3)).divide(value(4));
        assertEquals(expected, candidate.assignment.countOf(2));
        assertEquals(expected, candidate.assignment.countOf(1));
        assertEquals(expected, candidate.assignment.countOf(0));
        ExecutionAssignment.Result recovered = candidate.assignment.evaluate(budget());
        assertNull(recovered.reason);
        model.verify(recovered.vector);

        IntegerModel bounded = chain(value(10), new BigInteger[] { null, null, ONE });
        DemandPathPropagation.Candidate over = DemandPathPropagation.propagateForTest(bounded, new int[] { 0, 1, 2 },
                canon(0), value(10));
        assertNull(over.reason);
        assertEquals(value(3), over.assignment.countOf(2));
        ExecutionAssignment.Result rejected = over.assignment.evaluate(budget());
        assertNull(rejected.vector);
        assertTrue(rejected.reason.contains("上界"), rejected.reason);
    }

    @Test
    public void randomChainsMatchManualPropagation() throws Exception {
        Random random = new Random(20261129L);
        for (int iteration = 0; iteration < 25; iteration++) {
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
            IntegerModel model = matrix(a, zeros(activities + 1), null);
            DemandPathPropagation.Candidate candidate = DemandPathPropagation.propagateForTest(model, range(activities),
                    canon(activities - 1), demand);
            assertNull(candidate.reason, "iteration " + iteration + ": " + candidate.reason);

            BigInteger count = ceil(demand, production[activities - 1]);
            BigInteger[] expected = new BigInteger[activities];
            expected[activities - 1] = count;
            for (int column = activities - 2; column >= 0; column--) {
                BigInteger required = expected[column + 1].multiply(a[column][column + 1].negate());
                expected[column] = ceil(required, production[column]);
            }
            for (int column = 0; column < activities; column++) {
                assertEquals(expected[column], candidate.assignment.countOf(column),
                        "iteration " + iteration + " column " + column);
            }
            BigInteger raw = expected[0].multiply(a[activities][0].negate());
            assertEquals(Collections.singletonMap(activities, raw), candidate.boundary,
                    "iteration " + iteration);

            BigInteger[] executions = zeros(activities);
            for (int column = 0; column < activities; column++) {
                executions[column] = expected[column];
            }
            BigInteger[] direct = model.complete(executions);
            ExecutionAssignment.Result recovered = candidate.assignment.evaluate(budget());
            assertNull(recovered.reason);
            assertArrayEquals(direct, recovered.vector, "iteration " + iteration);
        }
    }

    @Test
    public void rejectsIllegalInputs() {
        IntegerModel model = chain(ONE, null);
        assertTrue(DemandPathPropagation.propagateForTest(null, new int[] { 0 }, canon(0), ONE).reason.contains("源模型"));
        assertTrue(DemandPathPropagation.propagateForTest(model, null, canon(0), ONE).reason.contains("路径"));
        assertTrue(DemandPathPropagation.propagateForTest(model, new int[0], canon(0), ONE).reason.contains("路径"));
        assertTrue(DemandPathPropagation.propagateForTest(model, new int[] { 0 }, null, ONE).reason.contains("目标键"));
        assertTrue(DemandPathPropagation.propagateForTest(model, new int[] { 0 }, canon(0), null).reason.contains("需求"));
        assertTrue(DemandPathPropagation.propagateForTest(model, new int[] { 0 }, canon(0), ZERO).reason.contains("需求"));
        assertTrue(DemandPathPropagation.propagateForTest(model, new int[] { 0 }, canon(0), ONE.negate()).reason.contains("需求"));
        assertTrue(DemandPathPropagation.propagateForTest(model, new int[] { -1 }, canon(0), ONE).reason.contains("越界"));
        assertTrue(DemandPathPropagation.propagateForTest(model, new int[] { 3 }, canon(0), ONE).reason.contains("越界"));
        DemandPathPropagation.Candidate valid = DemandPathPropagation.propagateForTest(model, new int[] { 0, 1, 2 },
                canon(0), ONE);
        assertNotNull(valid.assignment);
        assertThrows(NullPointerException.class, () -> valid.assignment.evaluate(null));
    }

    @Test
    public void doesNotModifySourceModel() throws Exception {
        IntegerModel model = chain(value(5), null);
        BigInteger[] b = model.b();
        BigInteger[] cost = model.cost();
        int columns = model.columns.size();
        Map<Integer, Map<Integer, BigInteger>> before = new LinkedHashMap<>();
        for (int column = 0; column < 3; column++) {
            before.put(column, new TreeMap<>(model.columns.get(column)));
        }
        DemandPathPropagation.Candidate candidate = DemandPathPropagation.propagateForTest(model, new int[] { 0, 1, 2 },
                canon(0), value(5));
        candidate.assignment.evaluate(budget());
        assertArrayEquals(b, model.b());
        assertArrayEquals(cost, model.cost());
        assertEquals(columns, model.columns.size());
        for (Map.Entry<Integer, Map<Integer, BigInteger>> entry : before.entrySet()) {
            assertEquals(entry.getValue(), model.columns.get(entry.getKey()));
        }
    }

    private static int[] range(int size) {
        int[] result = new int[size];
        for (int index = 0; index < size; index++) {
            result[index] = index;
        }
        return result;
    }

    private static BigInteger ceil(BigInteger required, BigInteger production) {
        BigInteger[] quotient = required.divideAndRemainder(production);
        return quotient[1].signum() == 0 ? quotient[0] : quotient[0].add(ONE);
    }
}

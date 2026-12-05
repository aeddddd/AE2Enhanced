package com.github.aeddddd.ae2enhanced.verification.scenario;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridStorage;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingCallback;
import appeng.api.networking.crafting.ICraftingGrid;
import appeng.api.networking.crafting.ICraftingJob;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingMedium;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.google.common.collect.ImmutableCollection;
import com.google.common.collect.ImmutableSet;
import com.github.aeddddd.ae2enhanced.craftingapi.CraftingGridAccess;
import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.im.IntegerCraftingPlanner;
import com.github.aeddddd.ae2enhanced.specialcrafting.im.IntegerPlan;
import com.github.aeddddd.ae2enhanced.specialcrafting.im.SearchBudget;
import net.minecraft.init.Items;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.math.BigInteger;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * T5 core.crafting 规划热路径基准：在合成快照上反复运行生产全整数规划器。
 *
 * <p><b>测量入口</b>：{@link IntegerCraftingPlanner#solve(NetworkPatternIndex, IAEItemStack, BigInteger,
 * Map, SearchBudget)}，即 {@code ImCraftingJob.computeImPlan} 在拿到
 * {@code NetworkPatternIndex} 之后调用的同一规划函数。索引本身由生产入口
 * {@link NetworkPatternIndex#build(ICraftingGrid)} 从固定快照构建，每次采样重建一次；索引重建也在
 * {@code recalculateCraftingPatterns} 热路径上，单独计时。{@link HugeCpuPlanBuilder} 只是不可变
 * 计划工厂，{@code HugeCpuPlans}/{@code ResolvedPlan.of} 是 {@code specialcrafting} 包内的适配层
 * （{@code ResolvedPlan.of} 为包级私有），因此本 verifier 不把它们纳入计时，直接校验
 * {@link IntegerPlan} 的 root/target/executions/initialExtractions。</p>
 *
 * <p>默认工作负载是固定的多级依赖格：{@code levels × width} 个单产出样板，每层节点消耗下一层两个相邻
 * 键，叶层原料由库存满足；manifest 也可通过 SHA-256 固定真实快照。合成结果必须与独立的需求传播 DP
 * 完全一致；真实快照按完整见证或近似缺料部分见证的现行契约校验，失败立即 fail-closed。</p>
 */
public final class CraftingPerfVerifier extends AbstractPerfVerifier {
    public static final String VERIFIER_ID = "crafting-perf";

    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedperf");
    private static final int LEVELS = 5;
    private static final int WIDTH = 6;
    private static final long TARGET = 8L;
    private static final long STOCK_PER_LEAF = 4096L;
    private static final int SEARCH_NODES = 20_000;
    private static final int SEARCH_PIVOTS = 200_000;
    private static final long SEARCH_TABLEAU_CELLS = 1_000_000L;
    private static final long SEARCH_WALL_NANOS = TimeUnit.SECONDS.toNanos(10L);

    private final List<ICraftingPatternDetails> patterns = new ArrayList<>();
    private final Map<IAEItemStack, List<ICraftingPatternDetails>> snapshot = new LinkedHashMap<>();
    private final IAEItemStack[][] keys = new IAEItemStack[LEVELS + 1][WIDTH];
    private final BigInteger[][] expectedDemand = new BigInteger[LEVELS + 1][WIDTH];
    private IAEItemStack root;
    private BigInteger target;
    private Map<IAEItemStack, BigInteger> stock;
    private int expectedSteps;
    private BigInteger expectedCrafts = BigInteger.ZERO;
    private int expectedKeys;

    private final NanoSamples indexNanos = new NanoSamples();
    private final NanoSamples solveNanos = new NanoSamples();
    private IntegerPlan lastPlan;
    private NetworkPatternIndex lastIndex;
    private boolean snapshotMode;
    private String snapshotSha256 = "";
    private String snapshotFailure = "";

    public CraftingPerfVerifier(String mode, WorldServer world, Path workspace) {
        super(VERIFIER_ID, "core.crafting", world, workspace, mode);
    }

    @Override
    protected String logTag() {
        return "CRAFTING_PERF";
    }

    @Override
    protected String resultPrefix() {
        return "crafting";
    }

    @Override
    protected void onStart() {
        String snapshotPath = System.getProperty("ae2e.perf.crafting.snapshot", "").trim();
        snapshotMode = !snapshotPath.isEmpty();
        if (!snapshotMode) {
            buildFixture();
            return;
        }
        try {
            SnapshotPerfFixture fixture = SnapshotPerfFixture.load(new File(snapshotPath),
                    System.getProperty("ae2e.perf.crafting.snapshotSha256", ""));
            patterns.clear();
            patterns.addAll(fixture.patterns);
            snapshot.clear();
            snapshot.putAll(fixture.patternsByOutput);
            root = fixture.root;
            target = fixture.target;
            stock = new LinkedHashMap<>(fixture.stock);
            snapshotSha256 = fixture.sha256;
        } catch (Exception exception) {
            throw new IllegalStateException("could not initialize planner snapshot fixture", exception);
        }
    }

    @Override
    protected void warmupOnce() {
        NetworkPatternIndex index = NetworkPatternIndex.build(new SnapshotGrid(snapshot));
        validateIndex(index);
        IntegerPlan plan = solve(index, new LinkedHashMap<>(stock));
        validatePlan(plan, index);
        lastPlan = plan;
        lastIndex = index;
    }

    @Override
    protected void measureSample(int index) {
        checkDeadline();
        long indexStart = System.nanoTime();
        NetworkPatternIndex built = NetworkPatternIndex.build(new SnapshotGrid(snapshot));
        indexNanos.add(System.nanoTime() - indexStart);
        validateIndex(built);
        for (int i = 0; i < iterations; i++) {
            checkDeadline();
            Map<IAEItemStack, BigInteger> solveStock = new LinkedHashMap<>(stock);
            long start = System.nanoTime();
            IntegerPlan plan = solve(built, solveStock);
            solveNanos.add(System.nanoTime() - start);
            validatePlan(plan, built);
            lastPlan = plan;
            lastIndex = built;
            if (snapshotMode && !snapshotFailure.isEmpty()) {
                break;
            }
        }
    }

    @Override
    protected void finishMeasurements() {
        if (lastPlan == null || lastIndex == null) {
            fail("perf.crafting.integrity: no completed plan was produced");
            return;
        }
        double planP50 = solveNanos.percentileUs(0.50);
        double planP95 = solveNanos.percentileUs(0.95);
        double planP99 = solveNanos.percentileUs(0.99);
        double planMax = solveNanos.percentileUs(1.0);
        double indexP50 = indexNanos.percentileUs(0.50);
        double indexP95 = indexNanos.percentileUs(0.95);
        double indexP99 = indexNanos.percentileUs(0.99);
        double indexMax = indexNanos.percentileUs(1.0);

        List<Map<String, Object>> perfAssertions = new ArrayList<>();
        addBudgetedAssertion(perfAssertions, "perf.crafting.plan.p95Us", planP95);
        addBudgetedAssertion(perfAssertions, "perf.crafting.index.p95Us", indexP95);
        addRecordedAssertion(perfAssertions, "perf.crafting.plan.p99Us", planP99);
        addRecordedAssertion(perfAssertions, "perf.crafting.index.p99Us", indexP99);
        addAllocAssertion(perfAssertions);
        addIntegrityAssertion(perfAssertions);

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("p50Ms", planP50 / 1000.0);
        metrics.put("p95Ms", planP95 / 1000.0);
        metrics.put("p99Ms", planP99 / 1000.0);
        metrics.put("maxMs", planMax / 1000.0);
        metrics.put("allocBytes", allocBytes);
        metrics.put("plan.p50Us", planP50);
        metrics.put("plan.p95Us", planP95);
        metrics.put("plan.p99Us", planP99);
        metrics.put("plan.maxUs", planMax);
        metrics.put("plan.count", solveNanos.count());
        metrics.put("index.p50Us", indexP50);
        metrics.put("index.p95Us", indexP95);
        metrics.put("index.p99Us", indexP99);
        metrics.put("index.maxUs", indexMax);
        metrics.put("index.count", indexNanos.count());
        metrics.put("throughputPerSec", solveNanos.throughputPerSec());
        metrics.put("patterns", patterns.size());
        if (snapshotMode) {
            metrics.put("target", target.toString());
        } else {
            metrics.put("levels", LEVELS);
            metrics.put("width", WIDTH);
            metrics.put("keys", expectedKeys);
            metrics.put("target", TARGET);
            metrics.put("steps", expectedSteps);
            metrics.put("crafts", expectedCrafts.toString());
            metrics.put("leafTypes", expectedDemand[0].length);
            metrics.put("stockPerLeaf", STOCK_PER_LEAF);
        }
        metrics.put("units", lastPlan.units);
        metrics.put("nodes", lastPlan.nodes);
        metrics.put("pivots", lastPlan.pivots);
        metrics.put("inputMode", snapshotMode ? "real-snapshot" : "synthetic-grid");
        metrics.put("snapshotSha256", snapshotSha256);
        metrics.put("resourceKeys", lastIndex.keyGraphKeys().size());
        metrics.put("stockKeys", stock.size());
        metrics.put("planStatus", lastPlan.status.name());
        metrics.put("approximate", lastPlan.approximate);
        metrics.put("materializable", lastPlan.materializable());
        metrics.put("missingKeys", lastPlan.missing.size());
        metrics.put("partialSteps", lastPlan.partialStepsForTest());
        metrics.put("partialRemaining", lastPlan.partialRemainingForTest());

        Map<String, Object> operations = new LinkedHashMap<>();
        operations.put("plan", solveNanos.operation());
        operations.put("index", indexNanos.operation());

        Map<String, Object> budget = new LinkedHashMap<>();
        if (budgetP95Us > 0.0) {
            budget.put("p95Ms", budgetP95Us / 1000.0);
        }

        Map<String, Object> perf = basePerf();
        perf.put("metrics", metrics);
        perf.put("operations", operations);
        perf.put("budget", budget);
        perf.put("assertions", perfAssertions);
        publishPerf(perf);

        LOGGER.info("CRAFTING_PERF_DONE planP95Us={} indexP95Us={} allocBytes={} passed={}",
                planP95, indexP95, allocBytes, isPassed());
    }

    private IntegerPlan solve(NetworkPatternIndex index, Map<IAEItemStack, BigInteger> solveStock) {
        try {
            return IntegerCraftingPlanner.solve(index, root, target, solveStock,
                    new SearchBudget(SEARCH_NODES, SEARCH_PIVOTS, SEARCH_TABLEAU_CELLS,
                            System.nanoTime() + (snapshotMode
                                    ? TimeUnit.SECONDS.toNanos(1L) : SEARCH_WALL_NANOS)));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("crafting planner was interrupted", exception);
        }
    }

    private void validateIndex(NetworkPatternIndex index) {
        if (snapshotMode) {
            if (index.keyGraphKeys().isEmpty() || index.patternsFor(root).isEmpty()) {
                throw new IllegalStateException("planner snapshot index has no root production path");
            }
            return;
        }
        if (index.keyGraphKeys().size() != expectedKeys) {
            throw new IllegalStateException("pattern index key graph has " + index.keyGraphKeys().size()
                    + " keys, expected " + expectedKeys);
        }
        if (index.patternsFor(root).size() != 1) {
            throw new IllegalStateException("pattern index lost the root pattern");
        }
    }

    private void validatePlan(IntegerPlan plan, NetworkPatternIndex index) {
        if (snapshotMode) {
            snapshotFailure = snapshotPlanFailure(plan, index, false);
            if (!snapshotFailure.isEmpty()) {
                requestFinish();
            }
            return;
        }
        if (plan.status != IntegerPlan.Status.OPTIMAL) {
            throw new IllegalStateException("planner did not reach OPTIMAL: " + plan.status + "/" + plan.reason);
        }
        if (!plan.root.equals(root)) {
            throw new IllegalStateException("plan root diverged: " + plan.root);
        }
        if (!plan.target.equals(target)) {
            throw new IllegalStateException("plan target diverged: " + plan.target);
        }
        if (!plan.missing.isEmpty() || !plan.materializable()) {
            throw new IllegalStateException("plan is not materializable; missing=" + plan.missing);
        }
        if (plan.executions.size() != expectedSteps) {
            throw new IllegalStateException("plan executed " + plan.executions.size()
                    + " patterns, expected " + expectedSteps);
        }
        BigInteger crafts = BigInteger.ZERO;
        for (IntegerPlan.Execution execution : plan.executions) {
            crafts = crafts.add(execution.count);
        }
        if (!crafts.equals(expectedCrafts)) {
            throw new IllegalStateException("plan craft total " + crafts + " != expected " + expectedCrafts);
        }
    }

    private String snapshotPlanFailure(IntegerPlan plan, NetworkPatternIndex index, boolean replayWitness) {
        String detail = "status=" + plan.status + " approximate=" + plan.approximate
                + " materializable=" + plan.materializable() + " missingKeys=" + plan.missing.size()
                + " partialSteps=" + plan.partialStepsForTest();
        if (!plan.root.equals(root) || !plan.target.equals(target)) {
            return "root/target diverged; " + detail;
        }
        if (plan.approximate && plan.status == IntegerPlan.Status.OPTIMAL) {
            return "approximate plan reported OPTIMAL; " + detail;
        }
        if (plan.status == IntegerPlan.Status.OPTIMAL || plan.status == IntegerPlan.Status.FEASIBLE) {
            if (!plan.materializable() || plan.witness == null || !plan.missing.isEmpty()
                    || plan.partialStepsForTest() != 0) {
                return "complete plan lacks a complete witness or has shortfall; " + detail;
            }
            return "";
        }
        if (plan.status == IntegerPlan.Status.UNRESOLVED) {
            return "UNRESOLVED is not a legal completed plan; " + detail;
        }
        if (plan.materializable() || plan.missing.isEmpty()) {
            return "INFEASIBLE must be non-materializable with exact shortfall; " + detail;
        }
        if (plan.approximate) {
            if (plan.witness != null || plan.partialStepsForTest() <= 0) {
                return "approximate shortfall lacks a distinct non-empty partial witness; " + detail;
            }
            if (replayWitness) {
                try {
                    String replayFailure = plan.verifyPartialWitnessForTest(index, stock);
                    if (replayFailure != null) {
                        return "partial witness replay failed: " + replayFailure + "; " + detail;
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    return "partial witness replay was interrupted; " + detail;
                }
            }
        }
        return "";
    }

    private void addIntegrityAssertion(List<Map<String, Object>> perfAssertions) {
        if (snapshotMode) {
            String failure = snapshotFailure.isEmpty()
                    ? snapshotPlanFailure(lastPlan, lastIndex, true) : snapshotFailure;
            boolean ok = failure.isEmpty();
            String actualText = "status=" + lastPlan.status + " approximate=" + lastPlan.approximate
                    + " materializable=" + lastPlan.materializable() + " missingKeys=" + lastPlan.missing.size()
                    + " partialSteps=" + lastPlan.partialStepsForTest() + " snapshot=" + snapshotSha256
                    + (ok ? "" : " failure=" + failure);
            String expectedText = "legal complete plan or replayable approximate shortfall";
            assertions.add(ok
                    ? AssertionResult.pass(OP, "perf.crafting.integrity: real snapshot plan satisfies its contract",
                            expectedText, actualText)
                    : AssertionResult.fail(OP, "perf.crafting.integrity: real snapshot plan diverged",
                            expectedText, actualText));
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", "perf.crafting.integrity");
            entry.put("status", ok ? ScenarioStatus.PASS.name() : ScenarioStatus.FAIL.name());
            entry.put("value", actualText);
            entry.put("expected", expectedText);
            perfAssertions.add(entry);
            return;
        }
        int rawMismatch = 0;
        BigInteger rawTotal = BigInteger.ZERO;
        for (int j = 0; j < WIDTH; j++) {
            Map<IAEItemStack, BigInteger> extracted = lastPlan.initialExtractions;
            BigInteger actual = extracted.getOrDefault(keys[0][j], BigInteger.ZERO);
            BigInteger expected = expectedDemand[0][j];
            rawTotal = rawTotal.add(actual);
            if (!actual.equals(expected)) {
                rawMismatch++;
            }
        }
        if (lastPlan.initialExtractions.size() != countPositive(expectedDemand[0])) {
            rawMismatch++;
        }
        boolean ok = rawMismatch == 0 && lastPlan.executions.size() == expectedSteps;
        String expectedText = "steps=" + expectedSteps + " crafts=" + expectedCrafts + " raw=" + rawTotal;
        String actualText = "steps=" + lastPlan.executions.size()
                + " crafts=" + sumExecutions(lastPlan) + " raw=" + rawTotal
                + " rawEntries=" + lastPlan.initialExtractions.size();
        assertions.add(ok
                ? AssertionResult.pass(OP,
                        "perf.crafting.integrity: plan matches synthetic demand propagation",
                        expectedText, actualText)
                : AssertionResult.fail(OP,
                        "perf.crafting.integrity: plan diverged from synthetic demand propagation",
                        expectedText, actualText));
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", "perf.crafting.integrity");
        entry.put("status", ok ? ScenarioStatus.PASS.name() : ScenarioStatus.FAIL.name());
        entry.put("value", actualText);
        entry.put("expected", expectedText);
        perfAssertions.add(entry);
    }

    private static String sumExecutions(IntegerPlan plan) {
        BigInteger total = BigInteger.ZERO;
        for (IntegerPlan.Execution execution : plan.executions) {
            total = total.add(execution.count);
        }
        return total.toString();
    }

    private static int countPositive(BigInteger[] values) {
        int count = 0;
        for (BigInteger value : values) {
            if (value.signum() > 0) {
                count++;
            }
        }
        return count;
    }

    private void buildFixture() {
        for (int level = 0; level <= LEVELS; level++) {
            for (int index = 0; index < WIDTH; index++) {
                keys[level][index] = syntheticKey("L" + level + "K" + index);
            }
        }
        root = keys[LEVELS][0];
        target = BigInteger.valueOf(TARGET);
        for (int level = 0; level <= LEVELS; level++) {
            Arrays.fill(expectedDemand[level], BigInteger.ZERO);
        }
        expectedDemand[LEVELS][0] = target;

        for (int level = 1; level <= LEVELS; level++) {
            for (int index = 0; index < WIDTH; index++) {
                IAEItemStack first = keys[level - 1][index];
                IAEItemStack second = keys[level - 1][(index + 1) % WIDTH];
                SyntheticPattern pattern = new SyntheticPattern(keys[level][index], first, second);
                patterns.add(pattern);
                snapshot.computeIfAbsent(keys[level][index], ignored -> new ArrayList<>()).add(pattern);
            }
        }
        for (int level = LEVELS; level >= 1; level--) {
            for (int index = 0; index < WIDTH; index++) {
                BigInteger demand = expectedDemand[level][index];
                if (demand.signum() == 0) {
                    continue;
                }
                expectedDemand[level - 1][index] = expectedDemand[level - 1][index].add(demand);
                expectedDemand[level - 1][(index + 1) % WIDTH] =
                        expectedDemand[level - 1][(index + 1) % WIDTH].add(demand);
            }
        }
        for (int level = 1; level <= LEVELS; level++) {
            for (int index = 0; index < WIDTH; index++) {
                if (expectedDemand[level][index].signum() > 0) {
                    expectedSteps++;
                }
                expectedCrafts = expectedCrafts.add(expectedDemand[level][index]);
            }
        }
        stock = new LinkedHashMap<>();
        for (int index = 0; index < WIDTH; index++) {
            stock.put(keys[0][index], BigInteger.valueOf(STOCK_PER_LEAF));
        }
        expectedKeys = (LEVELS + 1) * WIDTH;
        LOGGER.info("CRAFTING_PERF_FIXTURE patterns={} levels={} width={} target={} steps={} crafts={}",
                patterns.size(), LEVELS, WIDTH, target, expectedSteps, expectedCrafts);
    }

    private static IAEItemStack syntheticKey(String name) {
        ItemStack stack = new ItemStack(Items.PAPER);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("ae2ePerfKey", name);
        stack.setTagCompound(tag);
        IAEItemStack aeStack = AEItemStack.fromItemStack(stack);
        if (aeStack == null) {
            throw new IllegalStateException("could not build synthetic key " + name);
        }
        aeStack.setStackSize(1L);
        return RecursiveCraftingHelper.canon(aeStack);
    }

    private static IAEItemStack[] mergedInputs(IAEItemStack... slots) {
        Map<IAEItemStack, Long> merged = new LinkedHashMap<>();
        for (IAEItemStack slot : slots) {
            merged.merge(slot, 1L, Long::sum);
        }
        IAEItemStack[] result = new IAEItemStack[merged.size()];
        int slot = 0;
        for (Map.Entry<IAEItemStack, Long> entry : merged.entrySet()) {
            IAEItemStack copy = entry.getKey().copy();
            copy.setStackSize(entry.getValue());
            result[slot++] = copy;
        }
        return result;
    }

    private static final class SyntheticPattern implements ICraftingPatternDetails {
        private final ItemStack patternItem;
        private final IAEItemStack primary;
        private final IAEItemStack[] inputs;
        private final IAEItemStack[] condensedInputs;
        private final IAEItemStack[] outputs;
        private int priority;

        private SyntheticPattern(IAEItemStack primary, IAEItemStack... slots) {
            this.primary = primary.copy();
            this.primary.setStackSize(1L);
            this.inputs = new IAEItemStack[slots.length];
            for (int i = 0; i < slots.length; i++) {
                this.inputs[i] = slots[i].copy();
                this.inputs[i].setStackSize(1L);
            }
            this.condensedInputs = mergedInputs(slots);
            this.outputs = new IAEItemStack[] {this.primary.copy()};
            this.patternItem = new ItemStack(Items.PAPER);
            NBTTagCompound tag = new NBTTagCompound();
            tag.setString("ae2ePerfPattern", RecursiveCraftingHelper.canon(primary).toString());
            this.patternItem.setTagCompound(tag);
        }

        @Override
        public ItemStack getPattern() {
            return this.patternItem;
        }

        @Override
        public boolean isValidItemForSlot(int slot, ItemStack stack, World world) {
            return false;
        }

        @Override
        public boolean isCraftable() {
            return true;
        }

        @Override
        public IAEItemStack[] getInputs() {
            return this.inputs;
        }

        @Override
        public IAEItemStack[] getCondensedInputs() {
            return this.condensedInputs;
        }

        @Override
        public IAEItemStack[] getCondensedOutputs() {
            return this.outputs;
        }

        @Override
        public IAEItemStack getPrimaryOutput() {
            return this.primary;
        }

        @Override
        public IAEItemStack[] getOutputs() {
            return this.outputs;
        }

        @Override
        public boolean canSubstitute() {
            return false;
        }

        @Override
        public List<IAEItemStack> getSubstituteInputs(int slot) {
            return Collections.emptyList();
        }

        @Override
        public ItemStack getOutput(InventoryCrafting crafting, World world) {
            return this.primary.createItemStack();
        }

        @Override
        public int getPriority() {
            return this.priority;
        }

        @Override
        public void setPriority(int priority) {
            this.priority = priority;
        }
    }

    /**
     * 只承载生产入口所需能力的网格视图：索引与规划器只读取
     * {@link CraftingGridAccess#ae2enhanced$craftableSnapshot()} 和发射台判定。
     * 网格缓存的生命周期方法在此场景中不会被调用，显式抛出不支持而不是伪造行为。
     */
    private static final class SnapshotGrid implements ICraftingGrid, CraftingGridAccess {
        private final Map<IAEItemStack, List<ICraftingPatternDetails>> snapshot;

        private SnapshotGrid(Map<IAEItemStack, List<ICraftingPatternDetails>> snapshot) {
            this.snapshot = snapshot;
        }

        @Override
        public Set<IAEItemStack> ae2enhanced$craftableKeys() {
            return Collections.unmodifiableSet(this.snapshot.keySet());
        }

        @Override
        public Map<IAEItemStack, List<ICraftingPatternDetails>> ae2enhanced$craftableSnapshot() {
            return this.snapshot;
        }

        @Override
        public boolean ae2enhanced$canEmit(IAEItemStack canonKey) {
            return false;
        }

        @Override
        public Object ae2enhanced$patternIndex() {
            return null;
        }

        @Override
        public boolean ae2enhanced$hasAssemblyHub() {
            return false;
        }

        @Override
        public List<ICraftingMedium> ae2enhanced$getMediumsMemo(ICraftingPatternDetails details) {
            return Collections.emptyList();
        }

        @Override
        public void onUpdateTick() {
            throw unusedGridCall("onUpdateTick");
        }

        @Override
        public void removeNode(IGridNode node, IGridHost host) {
            throw unusedGridCall("removeNode");
        }

        @Override
        public void addNode(IGridNode node, IGridHost host) {
            throw unusedGridCall("addNode");
        }

        @Override
        public void onSplit(IGridStorage storage) {
            throw unusedGridCall("onSplit");
        }

        @Override
        public void onJoin(IGridStorage storage) {
            throw unusedGridCall("onJoin");
        }

        @Override
        public void populateGridStorage(IGridStorage storage) {
            throw unusedGridCall("populateGridStorage");
        }

        @Override
        public ImmutableCollection<ICraftingPatternDetails> getCraftingFor(
                IAEItemStack what, ICraftingPatternDetails details, int crafting, World world) {
            throw unusedGridCall("getCraftingFor");
        }

        @Override
        public Future<ICraftingJob> beginCraftingJob(World world, IGrid grid, IActionSource source,
                IAEItemStack output, ICraftingCallback callback) {
            throw unusedGridCall("beginCraftingJob");
        }

        @Override
        public ICraftingLink submitJob(ICraftingJob job, ICraftingRequester requester, ICraftingCPU cpu,
                boolean noCpu, IActionSource source) {
            throw unusedGridCall("submitJob");
        }

        @Override
        public ImmutableSet<ICraftingCPU> getCpus() {
            throw unusedGridCall("getCpus");
        }

        @Override
        public boolean canEmitFor(IAEItemStack stack) {
            return false;
        }

        @Override
        public boolean isRequesting(IAEItemStack stack) {
            return false;
        }

        @Override
        public long requesting(IAEItemStack stack) {
            return 0L;
        }

        private static UnsupportedOperationException unusedGridCall(String method) {
            return new UnsupportedOperationException(
                    "crafting-perf snapshot grid does not implement " + method);
        }
    }
}

package com.github.aeddddd.ae2enhanced.im;

import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob;
import com.github.aeddddd.ae2enhanced.specialcrafting.RequestConfigSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialCraftingPortImpl;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanExactInfo;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanInfo;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStock;
import com.github.aeddddd.ae2enhanced.storage.HugeStockView;
import com.github.aeddddd.ae2enhanced.storage.HugeStockViews;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import com.github.aeddddd.ae2enhanced.test.lp.SnapshotPlanSupport;
import com.github.aeddddd.ae2enhanced.test.lp.SnapshotPlanSupport.RankedRequest;
import com.github.aeddddd.ae2enhanced.test.lp.SnapshotPlanSupport.StockMode;
import com.github.aeddddd.ae2enhanced.test.support.PlanView;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import com.sun.management.ThreadMXBean;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("benchmark")
public class PlannerCostTest {
    @Test
    public void treeOfLifeJointSearchRetainsAReplayablePlanWithinTheBranchBudget() throws Exception {
        AE2TestBootstrap.boot();
        PlanSnapshot snapshot = PlanSnapshot.load(new File("research/plansnapshot/plansnapshot-20260915-211027.json"));
        Map<String, Item> items = new HashMap<>();
        SimulationEnv env = SnapshotPlanSupport.envOf(snapshot, items);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        PlanSnapshot.StackRef target = snapshot.patterns.stream().map(p -> p.outputs.get(0))
                .filter(o -> "mmceaddition:machine_data".equals(o.id) && o.nbt != null
                        && o.nbt.contains("\"modularmachinery:tree_of_life\""))
                .findFirst().orElseThrow(AssertionError::new);
        IAEItemStack root = SnapshotPlanSupport.toAe(target, items);
        for (int n : new int[]{64, 1000}) {
            Map<IAEItemStack, BigInteger> stock = new HashMap<>(SnapshotPlanSupport.stockFor(StockMode.SNAPSHOT,
                    snapshot, env, index, null, items, root).stock);
            IntegerPlan plan = IntegerCraftingPlanner.solve(index, root, BigInteger.valueOf(n), stock,
                    RequestConfigSnapshot.capture().newSearchBudget());
            assertEquals(IntegerPlan.Status.INFEASIBLE, plan.status, plan.reason);
            assertFalse(plan.materializable());
            assertEquals(n == 64 ? 1 : 2, plan.missing.size());
            assertNotNull(plan.partialWitness);
            assertTrue(plan.partialStepsForTest() > 0);
            assertNull(plan.verifyPartialWitnessForTest(index, stock));
            plan.missing.forEach((k, v) -> stock.merge(k, v, BigInteger::add));
            IntegerPlan supplied = IntegerCraftingPlanner.solve(index, root, BigInteger.valueOf(n), stock,
                    RequestConfigSnapshot.capture().newSearchBudget());
            assertTrue(supplied.materializable(), supplied.reason);
            assertTrue(supplied.witness.finalStock.get(root).compareTo(BigInteger.valueOf(n)) >= 0);
        }
    }

    @Test
    public void bewitchmentCapturedOrdersAndJarStartup() throws Exception {
        AE2TestBootstrap.boot();
        PlanSnapshot snapshot = PlanSnapshot.load(new File("research/plansnapshot/plansnapshot-20260915-211027.json"));
        Map<String, Item> items = new HashMap<>();
        SimulationEnv env = SnapshotPlanSupport.envOf(snapshot, items);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        IAEItemStack jar = capturedKey(snapshot, items, "bewitchment:empty_jar", 0);
        IAEItemStack filled = capturedKey(snapshot, items, "bewitchment:liquid_witchcraft", 0);
        Map<IAEItemStack, BigInteger> stock = SnapshotPlanSupport.stockFor(StockMode.SNAPSHOT, snapshot,
                env, index, null, items, jar).stock;
        RequestConfigSnapshot config = RequestConfigSnapshot.capture();
        Set<String> ids = new HashSet<>();
        int feasible = 0, missing = 0;
        for (PlanSnapshot.PatternEntry pattern : snapshot.patterns) {
            PlanSnapshot.StackRef out = pattern.outputs.get(0);
            if (!out.id.startsWith("bewitchment:") || !ids.add(out.id)) continue;
            IAEItemStack root = SnapshotPlanSupport.toAe(out, items);
            boolean returns = pattern.returns != null && !pattern.returns.isEmpty();
            for (int n : returns ? new int[]{1, 64, 1000000} : new int[]{1}) {
                IntegerPlan plan = IntegerCraftingPlanner.solve(index, root, BigInteger.valueOf(n), stock, config.newSearchBudget());
                String order = out.id + " x" + n;
                IAEItemStack request = root.copy();
                request.setStackSize(n);
                ImCraftingJob job = (ImCraftingJob) env.runIm(request);
                assertNotNull(job.integerPlanForTest(), order + " " + job.unresolvedReasonForTest());
                assertEquals(digest(plan), digest(job.integerPlanForTest()), order);
                if (plan.materializable()) {
                    feasible++;
                    assertTrue(plan.witness.finalStock.get(root).compareTo(BigInteger.valueOf(n)) >= 0, order);
                } else {
                    missing++;
                    assertEquals(IntegerPlan.Status.INFEASIBLE, plan.status, order + " " + plan.reason);
                    assertFalse(plan.missing.isEmpty(), order);
                }
                if (n == 64 && out.id.endsWith("_chalk")) {
                    assertEquals(1, plan.missing.size());
                    assertEquals("bewitchment:birch_soul@0#", StableOrder.keyOf(plan.missing.keySet().iterator().next()));
                    assertEquals(BigInteger.valueOf(64), plan.missing.values().iterator().next());
                }
            }
        }
        assertEquals(67, ids.size());
        assertEquals(70, feasible);
        assertEquals(23, missing);
        Map<IAEItemStack, BigInteger> controlled = new HashMap<>(stock);
        controlled.remove(filled);
        IAEItemStack pentacle = capturedKey(snapshot, items, "bewitchment:pentacle", 0);
        for (int jars : new int[]{0, 1, 4}) {
            controlled.put(jar, BigInteger.valueOf(jars));
            IntegerPlan plan = IntegerCraftingPlanner.solve(index, pentacle, BigInteger.valueOf(1000001),
                    controlled, config.newSearchBudget());
            assertTrue(plan.materializable(), plan.reason);
            assertEquals(BigInteger.valueOf(jars == 0 ? 4 : jars), plan.witness.finalStock.get(jar));
            assertTrue(plan.witness.steps.size() < 100);
            Map<IAEItemStack, BigInteger> projected = new HashMap<>(controlled);
            projected.keySet().retainAll(index.requestKeys(pentacle, config.newSearchBudget()));
            IntegerPlan filtered = IntegerCraftingPlanner.solve(index, pentacle, BigInteger.valueOf(1000001),
                    projected, config.newSearchBudget());
            assertEquals(digest(plan), digest(filtered));
            assertEquals(plan.witness.finalStock.get(jar), filtered.witness.finalStock.get(jar));
        }
    }

    @Test
    public void mixedStockOrdersUseCapturedUpgradeAndCapacitorPatterns() throws Exception {
        AE2TestBootstrap.boot();
        PlanSnapshot snapshot = PlanSnapshot.load(new File("research/plansnapshot/plansnapshot-20260915-211027.json"));
        // 固定截图中的粉末与中间电容余量。旧快照另有殷钢精华路线，分别覆盖两种样板集。
        snapshot.stock.removeIf(s -> "nuclearcraft:gem_dust".equals(s.id) && s.meta == 2
                || "thermalfoundation:material".equals(s.id) && s.meta == 161);
        for (PlanSnapshot.StackRef ref : snapshot.stock) {
            if ("thermalfoundation:material".equals(ref.id) && ref.meta == 2049) ref.count = 1052;
            if ("thermalfoundation:material".equals(ref.id) && ref.meta == 129) ref.count = 183;
            if ("minecraft:light_weighted_pressure_plate".equals(ref.id)) ref.count = 100;
        }
        checkMixedOrders(snapshot, 8);
        assertTrue(snapshot.patterns.removeIf(pattern -> pattern.inputs.stream()
                .anyMatch(input -> "mysticalagriculture:invar_essence".equals(input.id))
                && pattern.outputs.stream().anyMatch(out -> "thermalfoundation:material".equals(out.id) && out.meta == 162)));
        checkMixedOrders(snapshot, 7);
    }

    private static void checkMixedOrders(PlanSnapshot snapshot, int expectedPatterns) throws Exception {
        Map<String, Item> items = new HashMap<>();
        SimulationEnv env = SnapshotPlanSupport.envOf(snapshot, items);
        IAEItemStack upgrade = capturedKey(snapshot, items, "nuclearcraft:upgrade", 1);
        IAEItemStack capacitor = capturedKey(snapshot, items, "thermalexpansion:capacitor", 3);
        IAEItemStack reinforced = capturedKey(snapshot, items, "thermalexpansion:capacitor", 2);
        IAEItemStack basic = capturedKey(snapshot, items, "thermalexpansion:capacitor", 0);
        IAEItemStack hardened = capturedKey(snapshot, items, "thermalexpansion:capacitor", 1);
        env.addStoredItem(SimulationEnv.mult(basic, 39));
        env.addStoredItem(hardened);
        env.addStoredItem(SimulationEnv.mult(reinforced, 816));
        IAEItemStack tin = capturedKey(snapshot, items, "thermalfoundation:material", 129);
        IAEItemStack plate = capturedKey(snapshot, items, "minecraft:light_weighted_pressure_plate", 0);
        HugeStockView view = mock(HugeStockView.class);
        when(view.snapshot(any())).thenReturn(HugeStock.builder().add(ResourceKey.from(tin), HugeCount.of(39))
                .add(ResourceKey.from(plate), HugeCount.of(10)).build());
        HugeStockViews.register(env.grid(), view);
        try {
            ImCraftingJob energy = (ImCraftingJob) env.runIm(SimulationEnv.mult(upgrade, 100));
            assertTrue(new SpecialCraftingPortImpl().validateSubmission(energy), energy.unresolvedReasonForTest());
            assertEquals(BigInteger.valueOf(100), energy.integerPlanForTest().initialExtractions.get(plate));
            assertEquals(HugeCount.of(500), SpecialPlanExactInfo.compute(energy).pendingTotal);
            ImCraftingJob flux = (ImCraftingJob) env.runIm(SimulationEnv.mult(capacitor, 1000));
            assertTrue(new SpecialCraftingPortImpl().validateSubmission(flux), flux.unresolvedReasonForTest());
            assertEquals(BigInteger.valueOf(183), flux.integerPlanForTest().initialExtractions.get(tin));
            SpecialPlanInfo calls = SpecialPlanInfo.compute(flux);
            assertEquals(184, calls.callCountOf(reinforced));
            assertEquals(183, calls.callCountOf(hardened));
            assertEquals(144, calls.callCountOf(basic));
            assertEquals(expectedPatterns, SpecialPlanInfo.patternTypeCount(flux));
            SpecialPlanExactInfo exact = SpecialPlanExactInfo.compute(flux);
            assertEquals(HugeCount.of(3245), exact.pendingTotal);
            assertEquals(HugeCount.of(366), exact.pending.get(capturedKey(snapshot, items, "thermalfoundation:material", 162)));
            assertOneShort(env, upgrade, 101, plate);
            assertOneShort(env, capacitor, 1001, tin);
        } finally {
            HugeStockViews.unregister(env.grid(), view);
        }
    }

    private static void assertOneShort(SimulationEnv env, IAEItemStack output, long amount, IAEItemStack missing) {
        ImCraftingJob job = (ImCraftingJob) env.runIm(SimulationEnv.mult(output, amount));
        assertEquals(Collections.singletonMap(missing, BigInteger.ONE), job.integerPlanForTest().missing);
        assertTrue(job.isSimulation());
        assertFalse(new SpecialCraftingPortImpl().validateSubmission(job));
    }

    private static IAEItemStack capturedKey(PlanSnapshot snapshot, Map<String, Item> items, String id, int meta) {
        PlanSnapshot.StackRef ref = snapshot.patterns.stream().flatMap(p -> p.outputs.stream())
                .filter(s -> id.equals(s.id) && meta == s.meta).findFirst().orElseGet(() -> snapshot.stock.stream()
                        .filter(s -> id.equals(s.id) && meta == s.meta).findFirst().get());
        IAEItemStack stack = SnapshotPlanSupport.toAe(ref, items);
        stack.setStackSize(1);
        return stack;
    }

    @Test
    public void tardisPreviewIncludingMaterializationAndDisplay() throws Exception {
        AE2TestBootstrap.boot();
        PlanSnapshot snapshot = PlanSnapshot.load(new File("research/plansnapshot/plansnapshot-20260915-211027.json"));
        Map<String, Item> items = new HashMap<>();
        SimulationEnv env = SnapshotPlanSupport.envOf(snapshot, items);
        IAEItemStack root = SnapshotPlanSupport.toAe(snapshot.root, items);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> stock = SnapshotPlanSupport.stockFor(StockMode.SNAPSHOT, snapshot,
                env, index, null, items, root).stock;
        Map<IAEItemStack, BigInteger> requestStock = new HashMap<>(stock);
        RequestConfigSnapshot config = RequestConfigSnapshot.capture();
        requestStock.keySet().retainAll(index.requestKeys(root, config.newSearchBudget()));
        assertTrue(requestStock.size() < stock.size());
        IAEItemStack bucket = capturedKey(snapshot, items, "minecraft:bucket", 0);
        Map<IAEItemStack, BigInteger> seeds = GrowthSeeds.reserves(index,
                index.requestClosure(RecursiveCraftingHelper.canon(root), config.newSearchBudget()), requestStock,
                config.newSearchBudget());
        assertEquals(BigInteger.valueOf(6), seeds.get(bucket));
        assertFalse(seeds.keySet().stream().anyMatch(k -> StableOrder.keyOf(k).startsWith("forge:bucketfilled@")));
        for (long amount : new long[] { 1L, 1_000_000_000L, Long.MAX_VALUE }) {
            long[] wall = new long[11];
            String expected = null;
            for (int i = -5; i < wall.length; i++) {
                long start = System.nanoTime();
                ImCraftingJob job = (ImCraftingJob) env.runIm(SimulationEnv.mult(root, amount));
                SpecialPlanInfo info = SpecialPlanInfo.compute(job);
                SpecialPlanExactInfo exact = SpecialPlanExactInfo.compute(job);
                if (i >= 0) wall[i] = System.nanoTime() - start;
                IntegerPlan plan = job.integerPlanForTest();
                assertNotNull(plan, job.unresolvedReasonForTest());
                assertEquals(IntegerPlan.Status.INFEASIBLE, plan.status, plan.reason);
                assertTrue(job.isSimulation() && !plan.materializable() && !plan.missing.isEmpty());
                assertEquals(amount, info.callCountOf(root));
                assertEquals(BigInteger.valueOf(amount), exact.pending.get(root).toBigInteger());
                String actual = digest(plan);
                if (expected == null) {
                    expected = actual;
                    assertNull(plan.verifyPartialWitnessForTest(index, requestStock));
                    // 原网库存重算也必须得到相同的可见结果，并独立按全量快照重放。
                    IntegerPlan full = IntegerCraftingPlanner.solve(index, root, BigInteger.valueOf(amount), stock,
                            config.newSearchBudget());
                    assertEquals(expected, digest(full));
                    assertNull(full.verifyPartialWitnessForTest(index, stock));
                }
                assertEquals(expected, actual);
            }
            Arrays.sort(wall);
            System.out.printf(Locale.ROOT, "IM-PREVIEW x%d medianMs=%.2f p90Ms=%.2f %s%n",
                    amount, wall[5] / 1e6, wall[9] / 1e6, expected);
        }
    }

    @Test
    public void blockedRecipesAlongsideLongRunningFeedback() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = SimulationEnv.block(Blocks.STONE);
        IAEItemStack b = SimulationEnv.block(Blocks.DIRT);
        IAEItemStack goal = SimulationEnv.block(Blocks.GLASS);
        List<IntegerPlan.Execution> jobs = new ArrayList<>();
        BigInteger count = BigInteger.valueOf(Long.MAX_VALUE);
        for (int i = 0; i < 1000; i++) {
            jobs.add(new IntegerPlan.Execution(new ProcessingPatternBuilder(goal)
                    .addPreciseInput(1, SimulationEnv.block(Blocks.SAND)).build(), Collections.emptyMap(), count));
        }
        jobs.add(new IntegerPlan.Execution(new ProcessingPatternBuilder(a).addPreciseInput(1, b).build(),
                Collections.emptyMap(), count));
        jobs.add(new IntegerPlan.Execution(new ProcessingPatternBuilder(b).addPreciseInput(1, a).build(),
                Collections.emptyMap(), count));
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> stock = Collections.singletonMap(a, BigInteger.ONE);
        long start = System.nanoTime();
        IntegerScheduler.Result result = IntegerScheduler.schedulePrefix(index, jobs, stock, goal, count,
                RequestConfigSnapshot.capture().newSearchBudget());
        System.out.printf(Locale.ROOT, "IM-BLOCKED wallMs=%.2f%n", (System.nanoTime() - start) / 1e6);
        assertNull(result.witness);
        assertEquals(100001, result.partial.steps.size());
        assertEquals(count, result.partial.missing.get(goal));
        assertNull(IntegerScheduler.verifyPartial(index, jobs, stock, Collections.singletonMap(goal, count), result.partial));
    }

    private static void replayTardis(BigInteger... amounts) throws Exception {
        AE2TestBootstrap.boot();
        PlanSnapshot snapshot = PlanSnapshot.load(
                new File("research/plansnapshot/plansnapshot-20260915-211027.json"));
        Map<String, Item> items = new HashMap<>();
        SimulationEnv env = SnapshotPlanSupport.envOf(snapshot, items);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        IAEItemStack root = SnapshotPlanSupport.toAe(snapshot.root, items);
        Map<IAEItemStack, BigInteger> stock = SnapshotPlanSupport.stockFor(StockMode.SNAPSHOT, snapshot,
                env, index, null, items, root).stock;
        RequestConfigSnapshot config = RequestConfigSnapshot.capture();
        for (BigInteger amount : amounts) {
            assertTrue(amount.signum() > 0, "回放数量必须为正数");
            // AE 栈只提供有界投影，两个相邻边界请求使用相同的原生栈数量。
            IAEItemStack request = root.copy();
            request.setStackSize(amount.min(BigInteger.valueOf(Long.MAX_VALUE)).longValueExact());
            checkTardis(index, request, stock, amount, config);
        }
    }

    private static void checkTardis(NetworkPatternIndex index, IAEItemStack root,
            Map<IAEItemStack, BigInteger> stock, BigInteger amount, RequestConfigSnapshot config) throws Exception {
        SearchBudget budget = config.newSearchBudget();
        long started = System.nanoTime();
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, root, amount, new LinkedHashMap<>(stock), budget);
        long measured = System.nanoTime() - started;

        BigInteger rootCalls = BigInteger.ZERO;
        Map<IAEItemStack, BigInteger> pending = new LinkedHashMap<>(plan.simulatedEmissions);
        for (IntegerPlan.Execution execution : plan.executions) {
            assertTrue(execution.count.signum() > 0);
            if (root.equals(execution.pattern.getPrimaryOutput())) {
                rootCalls = rootCalls.add(execution.count);
            }
            for (IAEItemStack output : execution.pattern.getOutputs()) {
                if (output != null && output.getStackSize() > 0) {
                    pending.merge(output, execution.count.multiply(BigInteger.valueOf(output.getStackSize())),
                            BigInteger::add);
                }
            }
        }
        long storedOverLong = report("stored", plan.simulatedExtractions);
        long pendingOverLong = report("pending", pending);
        long missingOverLong = report("missing", plan.missing);
        long craftable = plan.missing.keySet().stream().filter(key -> !index.patternsFor(key).isEmpty()).count();
        System.out.printf(Locale.ROOT,
                "IM-SCALE target=%s rootCalls=%s status=%s approx=%s wallMs=%d measuredMs=%.3f exec=%d "
                        + "missing=%d craftable=%d overLong=%d/%d/%d steps=%d %s%n",
                amount, rootCalls, plan.status, plan.approximate, plan.wallMs, measured / 1e6,
                plan.executions.size(), plan.missing.size(), craftable, storedOverLong, pendingOverLong,
                missingOverLong, plan.partialStepsForTest(), budget.phaseMillis());

        assertEquals(IntegerPlan.Status.INFEASIBLE, plan.status, plan.reason);
        assertTrue(plan.approximate, "该快照的缺料候选没有全局不可行证明");
        assertFalse(plan.missing.isEmpty());
        assertEquals(amount, plan.target, "请求量不得截断或改写");
        // 该快照只有一个成书配方，单批产出一份，没有其他配方消耗成书。
        assertEquals(amount, rootCalls, "根样板实际执行次数必须与请求量相同");
        assertEquals(amount, pending.get(root), "计划产量必须精确到最后一份");
        assertEquals(BigInteger.ZERO, plan.rootDeficit);
        plan.simulatedExtractions.forEach((key, used) -> assertTrue(used.signum() > 0
                && used.compareTo(stock.getOrDefault(key, BigInteger.ZERO)) <= 0, () -> StableOrder.keyOf(key)));
        if (amount.compareTo(BigInteger.valueOf(1_000_000_000L)) >= 0) {
            assertTrue(pendingOverLong > 0 && missingOverLong > 0, "合成与缺料均应保留超 long 数量");
        }
        assertNotNull(plan.partialWitness, plan.reason);
        assertTrue(plan.partialStepsForTest() > 0, "缺料必须带可复核的部分见证");
        assertFalse(plan.materializable(), "缺料计划不得声称可物化");
        assertNull(plan.verifyPartialWitnessForTest(index, stock), "部分见证必须可重放");
        for (Map.Entry<IAEItemStack, BigInteger> entry : StableOrder.sortedEntries(plan.missing)) {
            if (!index.patternsFor(entry.getKey()).isEmpty()) {
                System.out.printf(Locale.ROOT, "IM-BILLION residual key=%s missing=%s%n",
                        StableOrder.keyOf(entry.getKey()), entry.getValue());
            }
        }
        assertTrue(craftable <= 3L, amount + " 的带样板缺料数超出已知基线，实际=" + craftable);
    }

    private static void measure(NetworkPatternIndex index, IAEItemStack root, RankedRequest request,
            StockMode mode, Map<IAEItemStack, BigInteger> stock) throws Exception {
        ThreadMXBean bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        assertTrue(bean.isThreadAllocatedMemoryEnabled() && bean.isThreadCpuTimeEnabled());
        long thread = Thread.currentThread().getId();
        RequestConfigSnapshot config = RequestConfigSnapshot.capture();
        BigInteger amount = request.root ? BigInteger.valueOf(request.ref.count) : BigInteger.ONE;
        long[] wall = new long[11];
        long[] cpu = new long[wall.length];
        long[] bytes = new long[wall.length];
        String expected = null;
        long first = 0L;
        for (int i = -5; i < wall.length; i++) {
            SearchBudget budget = new SearchBudget(config.imNodeBudget, config.imPivotBudget,
                    config.imTableauCellBudget, Long.MAX_VALUE);
            Map<IAEItemStack, BigInteger> copy = new LinkedHashMap<>(stock);
            long allocated = bean.getThreadAllocatedBytes(thread);
            long startCpu = bean.getCurrentThreadCpuTime();
            long start = System.nanoTime();
            IntegerPlan plan = IntegerCraftingPlanner.solve(index, root, amount, copy, budget);
            long elapsed = System.nanoTime() - start;
            if (i >= 0) {
                wall[i] = elapsed;
                cpu[i] = bean.getCurrentThreadCpuTime() - startCpu;
                bytes[i] = bean.getThreadAllocatedBytes(thread) - allocated;
            }
            assertTrue(plan.wallMs >= 0 && plan.wallMs <= elapsed / 1_000_000L);
            String actual = digest(plan);
            if (expected == null) {
                first = elapsed;
                expected = actual;
                long craftable = plan.missing.keySet().stream().filter(key -> !index.patternsFor(key).isEmpty()).count();
                System.out.printf(Locale.ROOT, "IM-SHORTAGE %s %s craftable=%d missing=%d%n",
                        request.key, mode, craftable, plan.missing.size());
                if (request.root && (mode == StockMode.SNAPSHOT || mode == StockMode.LEAVES)) {
                    assertEquals(0L, craftable, "该库存场景不应保留有主产出样板的缺料");
                }
                assertTrue(allocated >= 0 && startCpu >= 0);
                assertTrue(plan.status != IntegerPlan.Status.UNRESOLVED, mode + " " + actual + " " + plan.reason);
                if (plan.status == IntegerPlan.Status.INFEASIBLE) {
                    assertTrue(!plan.materializable() && !plan.executions.isEmpty());
                    assertTrue(!plan.missing.isEmpty() && plan.partialStepsForTest() > 0,
                            mode + " " + actual + " " + plan.reason);
                    assertNull(plan.verifyPartialWitnessForTest(index, stock));
                } else {
                    assertTrue(plan.materializable() && plan.witness != null && plan.missing.isEmpty());
                }
            }
            assertEquals(expected, actual);
        }
        Arrays.sort(wall);
        Arrays.sort(cpu);
        Arrays.sort(bytes);
        System.out.printf(Locale.ROOT, "IM-COST %s x%s %s %s %s wallMs=%.3f cpuMs=%.3f MiB=%.2f "
                        + "p90Ms=%.3f maxMs=%.3f meanCpuMs=%.3f firstMs=%.3f%n",
                request.key, amount, mode, request.complexityText(), expected,
                wall[wall.length / 2] / 1e6, cpu[cpu.length / 2] / 1e6, bytes[bytes.length / 2] / 1048576.0,
                wall[(wall.length * 9 - 1) / 10] / 1e6, wall[wall.length - 1] / 1e6,
                Arrays.stream(cpu).average().getAsDouble() / 1e6, first / 1e6);
    }

    private static long report(String label, Map<IAEItemStack, BigInteger> amounts) {
        BigInteger sum = BigInteger.ZERO;
        long overLong = 0;
        for (BigInteger amount : amounts.values()) {
            sum = sum.add(amount);
            if (amount.bitLength() > 63) {
                overLong++;
            }
        }
        System.out.printf(Locale.ROOT, "IM-BILLION %s sum=%s rows=%d overLong=%d%n",
                label, sum, amounts.size(), overLong);
        StableOrder.sortedEntries(amounts).stream()
                .sorted((left, right) -> right.getValue().compareTo(left.getValue()))
                .limit(2)
                .forEach(entry -> System.out.printf(Locale.ROOT, "IM-BILLION top %s key=%s amount=%s%n",
                        label, StableOrder.keyOf(entry.getKey()), entry.getValue()));
        return overLong;
    }

    @Test
    public void compareRequests() throws Exception {
        AE2TestBootstrap.boot();
        PlanSnapshot snapshot = PlanSnapshot.load(new File("research/plansnapshot/plansnapshot-20260915-211027.json"));
        Map<String, Item> items = new HashMap<>();
        SimulationEnv env = SnapshotPlanSupport.envOf(snapshot, items);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        for (RankedRequest request : SnapshotPlanSupport.sampleRequests(snapshot, env, items, 5)) {
            IAEItemStack root = SnapshotPlanSupport.toAe(request.ref, items);
            for (StockMode mode : request.root ? new StockMode[] { StockMode.LEAVES, StockMode.RANDOM, StockMode.FULL, StockMode.SNAPSHOT }
                    : new StockMode[] { StockMode.LEAVES }) {
                SnapshotPlanSupport.StockSet stock = SnapshotPlanSupport.stockFor(mode, snapshot, env, index,
                        null, items, root);
                assertTrue(stock.available);
                measure(index, root, request, mode, stock.stock);
            }
        }
    }

    @Test
    public void replayMachineFrameAndBook() throws Exception {
        AE2TestBootstrap.boot();
        PlanSnapshot snapshot = PlanSnapshot.load(new File("research/plansnapshot/plansnapshot-20260915-211027.json"));
        Map<String, Item> items = new HashMap<>();
        SimulationEnv env = SnapshotPlanSupport.envOf(snapshot, items);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        PlanSnapshot.StackRef frame = snapshot.patterns.stream().map(p -> p.outputs.get(0))
                .filter(out -> "contenttweaker:draconic_machine_frame".equals(out.id)).findFirst().get();
        RequestConfigSnapshot config = RequestConfigSnapshot.capture();
        for (PlanSnapshot.StackRef ref : Arrays.asList(snapshot.root, frame)) {
            IAEItemStack root = SnapshotPlanSupport.toAe(ref, items);
            root.setStackSize(1);
            Map<IAEItemStack, BigInteger> stock = SnapshotPlanSupport.stockFor(StockMode.SNAPSHOT, snapshot,
                    env, index, null, items, root).stock;
            IntegerPlan plan = IntegerCraftingPlanner.solve(index, root, BigInteger.ONE, new LinkedHashMap<>(stock),
                    new SearchBudget(config.imNodeBudget, config.imPivotBudget, config.imTableauCellBudget, Long.MAX_VALUE));
            long craftable = plan.missing.keySet().stream().filter(k -> !index.patternsFor(k).isEmpty()).count();
            System.out.printf("IM-REPLAY %s status=%s exec=%d missing=%d craftable=%d steps=%d reason=%s%n",
                    ref.id, plan.status, plan.executions.size(), plan.missing.size(), craftable,
                    plan.partialStepsForTest(), plan.reason);
            assertEquals(0L, craftable, "该快照的缺料应全部展开至无主产出样板的资源");
            assertTrue(plan.status != IntegerPlan.Status.UNRESOLVED, plan.reason);
            assertTrue(plan.executions.stream().anyMatch(e -> root.equals(e.pattern.getPrimaryOutput())));
            if (ref == frame) {
                assertTrue(plan.materializable(), plan.reason);
                assertEquals(1, plan.executions.size());
                assertEquals(BigInteger.ONE, plan.executions.get(0).count);
                assertEquals(10, plan.initialExtractions.size());
                ImCraftingJob job = (ImCraftingJob) env.runIm(root.copy());
                assertTrue(new SpecialCraftingPortImpl().validateSubmission(job), job.unresolvedReasonForTest());
                assertEquals(1, SpecialPlanInfo.patternTypeCount(job));
                assertEquals(1L, SpecialPlanInfo.compute(job).callCountOf(root));
                Map<IAEItemStack, Long> shown = PlanView.of(job).usedItems();
                assertEquals(10, shown.size());
                for (PlanSnapshot.StackRef input : snapshot.patterns.stream()
                        .filter(p -> p.outputs.get(0) == frame).findFirst().get().inputs) {
                    IAEItemStack key = SnapshotPlanSupport.toAe(input, items);
                    assertEquals(BigInteger.valueOf(input.count), plan.initialExtractions.get(key));
                    assertEquals(input.count, shown.get(key).longValue());
                }
            } else {
                assertEquals(IntegerPlan.Status.INFEASIBLE, plan.status);
                assertTrue(plan.partialStepsForTest() > 0);
            }
            if (plan.status == IntegerPlan.Status.INFEASIBLE) {
                assertTrue(!plan.materializable() && !plan.missing.isEmpty());
                assertNull(plan.verifyPartialWitnessForTest(index, stock));
            } else {
                assertTrue(plan.materializable());
            }
        }
    }

    @Test
    public void replayBillionTardisSnapshotShortageConverges() throws Exception {
        replayTardis(new BigInteger(System.getProperty("ae2e.replayAmount", "1000000000")));
    }

    @Test
    public void replayTerascaleAndLongBoundaryTardisRequestsStayExact() throws Exception {
        BigInteger longMax = BigInteger.valueOf(Long.MAX_VALUE);
        replayTardis(BigInteger.TEN.pow(12), BigInteger.TEN.pow(15), longMax, longMax.add(BigInteger.ONE));
    }

    private static String digest(IntegerPlan plan) throws Exception {
        StringBuilder text = new StringBuilder();
        text.append(plan.rootDeficit).append('/').append(plan.upperBound).append('/').append(plan.lowerBound);
        for (IntegerPlan.Execution execution : plan.executions) {
            append(text, execution);
        }
        for (Map<IAEItemStack, BigInteger> amounts : Arrays.asList(plan.missing, plan.initialExtractions,
                plan.emissions, plan.simulatedExtractions, plan.simulatedEmissions)) {
            amounts(text, amounts);
        }
        if (plan.witness != null || plan.partialWitness != null) {
            text.append(plan.witness == null ? "partial" : "full");
            for (ScheduleWitness.Step step : plan.witness == null ? plan.partialWitness.steps : plan.witness.steps) {
                append(text, step.execution);
                text.append(':').append(step.count).append('/').append(step.roundSize).append('/').append(step.repetitions);
            }
        }
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
        return plan.status + " approx=" + plan.approximate + " units=" + plan.units + " nodes=" + plan.nodes
                + " pivots=" + plan.pivots + " exec=" + plan.executions.size() + " missing=" + plan.missing.size()
                + " steps=" + (plan.witness == null ? plan.partialStepsForTest() : plan.witness.steps.size())
                + " sha256=" + Base64.getEncoder().encodeToString(hash);
    }

    private static void append(StringBuilder text, IntegerPlan.Execution execution) {
        text.append('|').append(StableOrder.signatureOf(execution.pattern)).append(':').append(execution.count);
        amounts(text, execution.variantInputs);
    }

    private static void amounts(StringBuilder text, Map<IAEItemStack, ?> amounts) {
        text.append(';');
        for (IAEItemStack key : StableOrder.sortedKeys(amounts.keySet())) {
            text.append(StableOrder.keyOf(key)).append('=').append(amounts.get(key)).append(',');
        }
    }
}

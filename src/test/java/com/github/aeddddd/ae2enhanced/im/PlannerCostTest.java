package com.github.aeddddd.ae2enhanced.im;

import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob;
import com.github.aeddddd.ae2enhanced.specialcrafting.RequestConfigSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialCraftingPortImpl;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanInfo;
import com.github.aeddddd.ae2enhanced.test.lp.SnapshotPlanSupport;
import com.github.aeddddd.ae2enhanced.test.lp.SnapshotPlanSupport.RankedRequest;
import com.github.aeddddd.ae2enhanced.test.lp.SnapshotPlanSupport.StockMode;
import com.github.aeddddd.ae2enhanced.test.support.PlanView;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import com.sun.management.ThreadMXBean;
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

@Tag("benchmark")
public class PlannerCostTest {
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
                text.append(':').append(step.count);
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

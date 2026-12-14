package com.github.aeddddd.ae2enhanced.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.sun.management.ThreadMXBean;
import net.minecraft.item.Item;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.RequestConfigSnapshot;
import com.github.aeddddd.ae2enhanced.test.lp.SnapshotPlanSupport;
import com.github.aeddddd.ae2enhanced.test.lp.SnapshotPlanSupport.RankedRequest;
import com.github.aeddddd.ae2enhanced.test.lp.SnapshotPlanSupport.StockMode;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;

@Tag("benchmark")
public class PlannerCostTest {
    @Test
    public void compareRequests() throws Exception {
        AE2TestBootstrap.boot();
        PlanSnapshot snapshot = PlanSnapshot.load(new File("research/plansnapshot/plansnapshot-20260915-211027.json"));
        Map<String, Item> items = new HashMap<>();
        SimulationEnv env = SnapshotPlanSupport.envOf(snapshot, items);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        for (RankedRequest request : SnapshotPlanSupport.sampleRequests(snapshot, env, items, 5)) {
            IAEItemStack root = SnapshotPlanSupport.toAe(request.ref, items);
            for (StockMode mode : request.root ? new StockMode[] { StockMode.LEAVES, StockMode.RANDOM, StockMode.FULL }
                    : new StockMode[] { StockMode.LEAVES }) {
                SnapshotPlanSupport.StockSet stock = SnapshotPlanSupport.stockFor(mode, snapshot, env, index,
                        null, items, root);
                assertTrue(stock.available);
                measure(index, root, request, mode, stock.stock);
            }
        }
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

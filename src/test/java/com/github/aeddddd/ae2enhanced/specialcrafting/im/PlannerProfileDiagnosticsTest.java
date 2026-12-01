package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import net.minecraft.init.Blocks;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/** 规划器诊断：gcd 追踪只在启用时归属单元键，调度耗时覆盖缺料前缀分支且不重复累计。 */
public class PlannerProfileDiagnosticsTest {
    private static final Pattern SCHEDULER = Pattern.compile("scheduler=([0-9.]+)ms");
    private static final Pattern SCHEDULER_PREFIX = Pattern.compile("schedulerPrefix=([0-9.]+)ms");
    private static final Pattern GCD_CALLS = Pattern.compile("\\[GCD-TRACE] calls=(\\d+)");
    private static final Pattern GCD_UNIT = Pattern.compile("\\[GCD-UNIT] count=(\\d+) key=(.*)");

    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static SearchBudget budget() {
        return new SearchBudget(200000, 2000000, 50000000, System.nanoTime() + 60000000000L);
    }

    private static SearchBudget tightBudget() {
        return new SearchBudget(0, 2000000, 50000000, System.nanoTime() + 60000000000L);
    }

    private static IAEItemStack block(int row) {
        net.minecraft.block.Block[] available = { Blocks.STONE, Blocks.DIRT, Blocks.COBBLESTONE, Blocks.GRAVEL,
                Blocks.SAND };
        return SimulationEnv.block(available[row]);
    }

    private static IAEItemStack canon(int row) {
        return RecursiveCraftingHelper.canon(block(row));
    }

    private static ICraftingPatternDetails production(int outputRow, int inputRow) {
        return new ProcessingPatternBuilder(block(outputRow)).addPreciseInput(1, block(inputRow)).build();
    }

    private static NetworkPatternIndex index(SimulationEnv env, ICraftingPatternDetails... patterns) {
        for (ICraftingPatternDetails pattern : patterns) {
            env.addPattern(pattern);
        }
        return NetworkPatternIndex.of(env.craftingGrid());
    }

    private static Map<IAEItemStack, BigInteger> amounts(Object... pairs) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            IAEItemStack key = RecursiveCraftingHelper.canon((IAEItemStack) pairs[index]);
            Object value = pairs[index + 1];
            BigInteger amount = value instanceof BigInteger ? (BigInteger) value
                    : BigInteger.valueOf(((Number) value).longValue());
            if (amount.signum() > 0) {
                result.put(key, amount);
            }
        }
        return result;
    }

    /** 两单元精确链：单元循环遍历全部单元，用于核对诊断不改变规划结果。 */
    private static NetworkPatternIndex chainIndex() {
        SimulationEnv env = new SimulationEnv();
        return index(env, production(0, 1), production(1, 2));
    }

    private static Double millis(String report, Pattern pattern) {
        Matcher matcher = pattern.matcher(report);
        assertTrue(matcher.find(), () -> "报告缺少 " + pattern.pattern() + ": " + report);
        return Double.valueOf(matcher.group(1));
    }

    @Test
    public void gcdTraceStillAttributesUnitsWhenEnabled() throws Exception {
        Map<IAEItemStack, BigInteger> stock = amounts(block(2), 3);
        ImProfile traced = new ImProfile(true);
        IntegerPlan plan = IntegerCraftingPlanner.solve(chainIndex(), canon(0), BigInteger.valueOf(2), stock, budget(),
                traced);
        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason);
        assertTrue(traced.units.size() >= 2, "必须至少遍历两个单元: " + traced.report(4));

        // 追踪启用时单元循环仍要把当前单元键交给 GcdTrace；否则所有 gcd 记录都会落到空键上。
        assertEquals(traced.units.get(traced.units.size() - 1).representativeKey, tracedUnit(traced),
                "追踪启用时最后一个单元必须完成 GcdTrace.unit 归属");

        String report = traced.report(4);
        assertTrue(report.contains("[GCD-TRACE] calls="), report);
        Matcher callsMatcher = GCD_CALLS.matcher(report);
        assertTrue(callsMatcher.find(), report);
        long calls = Long.parseLong(callsMatcher.group(1));
        long attributed = 0L;
        Matcher unitMatcher = GCD_UNIT.matcher(report);
        while (unitMatcher.find()) {
            attributed += Long.parseLong(unitMatcher.group(1));
        }
        assertTrue(attributed <= calls, "归属计数不得超过总调用数: " + report);

        // 诊断开关不得改变规划结果。
        ImProfile untraced = new ImProfile();
        IntegerPlan again = IntegerCraftingPlanner.solve(chainIndex(), canon(0), BigInteger.valueOf(2),
                amounts(block(2), 3), budget(), untraced);
        assertEquals(plan.status, again.status);
        assertEquals(plan.approximate, again.approximate);
        assertEquals(plan.executions.size(), again.executions.size());
        for (int indexInPlan = 0; indexInPlan < plan.executions.size(); indexInPlan++) {
            assertEquals(plan.executions.get(indexInPlan).count, again.executions.get(indexInPlan).count);
        }
        assertEquals(plan.missing, again.missing);
        assertFalse(untraced.report(1).contains("[GCD-TRACE]"), "关闭追踪时不得输出 gcd 段");
    }

    /**
     * 读取追踪器当前归属的单元键。GcdTrace 状态私有，且小模型不产生 gcd 记录（calls=0），
     * 归属只能从追踪器结束状态核对；测试只读不写。
     */
    private static String tracedUnit(ImProfile profile) throws Exception {
        java.lang.reflect.Field trace = ImProfile.class.getDeclaredField("gcdTrace");
        trace.setAccessible(true);
        Object gcdTrace = trace.get(profile);
        assertNotNull(gcdTrace, "启用追踪时必须有 GcdTrace 实例");
        java.lang.reflect.Field unit = gcdTrace.getClass().getDeclaredField("unit");
        unit.setAccessible(true);
        return (String) unit.get(gcdTrace);
    }

    /** 目标有简单生产者与自增种子生产者：节点预算为 0 时先走候选，缺料时落前缀分支。 */
    private static NetworkPatternIndex seededIndex() {
        SimulationEnv env = new SimulationEnv();
        return index(env, production(0, 1), new ProcessingPatternBuilder(SimulationEnv.mult(block(0), 2))
                .addPreciseInput(1, block(0)).build());
    }

    @Test
    public void shortageBranchChargesSchedulerTimeOnce() throws Exception {
        IAEItemStack target = canon(0);
        IAEItemStack raw = canon(1);
        BigInteger huge = BigInteger.TEN.pow(1000);

        ImProfile profile = new ImProfile();
        IntegerPlan shortfall = IntegerCraftingPlanner.solve(seededIndex(), target, huge, amounts(raw, 1),
                tightBudget(), profile);
        assertEquals(IntegerPlan.Status.INFEASIBLE, shortfall.status, shortfall.reason);
        assertTrue(shortfall.approximate);
        assertNotNull(shortfall.partialWitness);
        assertNull(shortfall.witness);

        assertTrue(profile.schedulerNanos > 0L, "缺料分支的 schedulePrefix/schedulePartial 必须计入调度耗时");
        assertEquals(profile.schedulerNanos, profile.prefixSchedulerNanos,
                "只有缺料分支执行时，两处计时必须一致（既已计入，也未重复累计）");
        String report = profile.report(1);
        assertTrue(millis(report, SCHEDULER) > 0.0D, report);
        assertEquals(millis(report, SCHEDULER), millis(report, SCHEDULER_PREFIX), report);

        // 同场景关闭诊断：结果一致。
        IntegerPlan plain = IntegerCraftingPlanner.solve(seededIndex(), target, huge, amounts(raw, 1), tightBudget());
        assertEquals(shortfall.status, plain.status);
        assertEquals(shortfall.approximate, plain.approximate);
        assertEquals(shortfall.missing, plain.missing);
        assertEquals(shortfall.partialStepsForTest(), plain.partialStepsForTest());
    }

    @Test
    public void fullScheduleBranchDoesNotChargePrefixTime() throws Exception {
        IAEItemStack target = canon(0);
        IAEItemStack raw = canon(1);
        BigInteger huge = BigInteger.TEN.pow(1000);

        ImProfile profile = new ImProfile();
        IntegerPlan full = IntegerCraftingPlanner.solve(seededIndex(), target, huge, amounts(raw, huge), tightBudget(),
                profile);
        assertEquals(IntegerPlan.Status.FEASIBLE, full.status, full.reason);
        assertTrue(full.missing.isEmpty(), String.valueOf(full.missing));
        assertNotNull(full.witness);
        assertTrue(profile.schedulerNanos > 0L, "完整调度分支必须计入调度耗时");
        assertEquals(0L, profile.prefixSchedulerNanos, "无缺料时不得累计前缀调度耗时");
        assertEquals(0.0D, millis(profile.report(1), SCHEDULER_PREFIX));
    }

    @Test
    public void exactPathLeavesPrefixTimingEmpty() throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack output = canon(0);
        IAEItemStack raw = canon(1);
        NetworkPatternIndex index = index(env, production(0, 1));
        ImProfile profile = new ImProfile();
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, output, BigInteger.valueOf(2), amounts(raw, 2),
                budget(), profile);
        assertEquals(IntegerPlan.Status.OPTIMAL, plan.status, plan.reason);
        assertFalse(plan.approximate);
        assertTrue(profile.schedulerNanos > 0L, "精确调度同样计入调度耗时");
        assertEquals(0L, profile.prefixSchedulerNanos);
        assertTrue(profile.report(1).contains("scheduler="));
    }
}

package com.github.aeddddd.ae2enhanced.test.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.RoundQuotaScheduler;
import com.github.aeddddd.ae2enhanced.crafting.CraftingCpuExecutionContext;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.ReusePatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import org.junit.jupiter.api.BeforeAll;

/**
 * 超轮配额调度器纯函数测试(1.12.2 移植版):闭包推导、GCD 轮次恢复、配额过滤.
 */
public class RoundQuotaSchedulerTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    public void bothPushPathsWaitForLargerReturnsAndReleaseOnLastCall() {
        IAEItemStack a = SimulationEnv.block(Blocks.STONE);
        IAEItemStack t = SimulationEnv.block(Blocks.GLASS);
        ICraftingPatternDetails borrow = new ReusePatternBuilder(t).addPreciseInput(1, a).reused(a).build();
        ICraftingPatternDetails larger = new ProcessingPatternBuilder(t, SimulationEnv.mult(a, 3))
                .addPreciseInput(4, a).build();
        ICraftingPatternDetails smaller = new ProcessingPatternBuilder(t, a).addPreciseInput(2, a).build();
        Map<ICraftingPatternDetails, Long> totals = new LinkedHashMap<>();
        totals.put(smaller, 3L);
        totals.put(larger, 3L);
        totals.put(borrow, 3L);
        RoundQuotaScheduler.Quota quota = RoundQuotaScheduler.deriveQuota(totals, t);
        Map<ICraftingPatternDetails, Long> remaining = new LinkedHashMap<>(totals);
        assertThat(RoundQuotaScheduler.vetoedSet(quota, totals, remaining)).containsExactlyInAnyOrder(larger, smaller);
        assertThat(RoundQuotaScheduler.allowance(quota, totals, remaining, borrow)).isEqualTo(3L);
        assertPassMatchesReference(totals, remaining, t);
        remaining.remove(borrow);
        remaining.put(larger, 1L);
        assertThat(RoundQuotaScheduler.vetoedSet(quota, totals, remaining)).contains(smaller).doesNotContain(larger);
        assertThat(RoundQuotaScheduler.allowance(quota, totals, remaining, smaller)).isZero();
        assertThat(RoundQuotaScheduler.allowance(quota, totals, remaining, larger)).isOne();
        assertPassMatchesReference(totals, remaining, t);
        remaining.put(larger, 0L);
        assertThat(RoundQuotaScheduler.vetoedSet(quota, totals, remaining)).doesNotContain(smaller);
        assertThat(RoundQuotaScheduler.allowance(quota, totals, remaining, smaller)).isEqualTo(3L);
    }

    @Test
    public void distinctKeysInTheSameCycleMustKeepTheirRoundQuotas() {
        IAEItemStack a = SimulationEnv.block(Blocks.STONE);
        IAEItemStack b = SimulationEnv.block(Blocks.DIRT);
        ICraftingPatternDetails ab = new ProcessingPatternBuilder(b, SimulationEnv.mult(a, 3))
                .addPreciseInput(4, a).build();
        ICraftingPatternDetails ba = new ProcessingPatternBuilder(a, b).addPreciseInput(2, b).build();
        Map<ICraftingPatternDetails, Long> totals = new LinkedHashMap<>();
        totals.put(ab, 3L);
        totals.put(ba, 3L);
        RoundQuotaScheduler.Quota quota = RoundQuotaScheduler.deriveQuota(totals, a);
        assertThat(quota.rounds).isEqualTo(3L);
        assertThat(RoundQuotaScheduler.vetoedSet(quota, totals, totals)).isEmpty();
        assertThat(RoundQuotaScheduler.allowance(quota, totals, totals, ba)).isOne();
    }

    @Test
    public void extraInputDisablesReturnOrderingForTheEntireComponent() {
        IAEItemStack a = SimulationEnv.block(Blocks.STONE);
        IAEItemStack b = SimulationEnv.block(Blocks.DIRT);
        IAEItemStack t = SimulationEnv.block(Blocks.GLASS);
        ICraftingPatternDetails larger = new ProcessingPatternBuilder(t, SimulationEnv.mult(a, 3))
                .addPreciseInput(4, a).build();
        ICraftingPatternDetails smaller = new ProcessingPatternBuilder(t, a).addPreciseInput(2, a).build();
        ICraftingPatternDetails mixed = new ProcessingPatternBuilder(t, a)
                .addPreciseInput(2, a).addPreciseInput(1, b).build();
        Map<ICraftingPatternDetails, Long> totals = new LinkedHashMap<>();
        totals.put(larger, 3L);
        totals.put(smaller, 3L);
        totals.put(mixed, 3L);
        RoundQuotaScheduler.Quota quota = RoundQuotaScheduler.deriveQuota(totals, t);
        assertThat(quota.rounds).isEqualTo(3L);
        assertThat(RoundQuotaScheduler.vetoedSet(quota, totals, totals)).isEmpty();
        assertThat(RoundQuotaScheduler.allowance(quota, totals, totals, smaller)).isOne();
    }

    @Test
    public void downstreamLoopWaitsForUpstreamCatalystWithoutHoldingItsRound() {
        IAEItemStack a = SimulationEnv.block(Blocks.STONE);
        IAEItemStack b = SimulationEnv.block(Blocks.DIRT);
        IAEItemStack t = SimulationEnv.block(Blocks.GLASS);
        ICraftingPatternDetails upstream = new ReusePatternBuilder(t).addPreciseInput(1, a).reused(a).build();
        ICraftingPatternDetails bridge = new ProcessingPatternBuilder(b, t).addPreciseInput(1, a)
                .addPreciseInput(1, b).build();
        ICraftingPatternDetails drain = new ProcessingPatternBuilder(t).addPreciseInput(1, b).build();
        Map<ICraftingPatternDetails, Long> totals = new LinkedHashMap<>();
        totals.put(upstream, 3L);
        totals.put(bridge, 2L);
        totals.put(drain, 1L);
        RoundQuotaScheduler.Quota quota = RoundQuotaScheduler.deriveQuota(totals, t);
        Map<ICraftingPatternDetails, Long> remaining = new LinkedHashMap<>(totals);
        remaining.put(upstream, 1L);
        assertThat(RoundQuotaScheduler.vetoedSet(quota, totals, remaining)).containsExactlyInAnyOrder(bridge, drain);
        assertThat(RoundQuotaScheduler.allowance(quota, totals, remaining, upstream)).isEqualTo(1L);
        assertThat(RoundQuotaScheduler.allowance(quota, totals, remaining, bridge)).isZero();
        assertPassMatchesReference(totals, remaining, t);
        remaining.remove(upstream);
        assertThat(RoundQuotaScheduler.vetoedSet(quota, totals, remaining)).containsExactly(drain);
        assertThat(RoundQuotaScheduler.isPushAllowed(quota, totals, remaining, bridge)).isTrue();
        assertPassMatchesReference(totals, remaining, t);
        remaining.remove(bridge);
        assertThat(RoundQuotaScheduler.allowance(quota, totals, remaining, drain)).isEqualTo(Long.MAX_VALUE);
        assertPassMatchesReference(totals, remaining, t);
    }

    private static void assertPassMatchesReference(Map<ICraftingPatternDetails, Long> totals,
            Map<ICraftingPatternDetails, Long> remaining, IAEItemStack output) {
        CraftingCpuExecutionContext cpu = new CraftingCpuExecutionContext();
        cpu.specialTotals(totals);
        cpu.remainingSnapshot(remaining);
        RoundQuotaScheduler.Quota quota = RoundQuotaScheduler.deriveQuota(totals, output);
        RoundQuotaScheduler.vetoedSetForTick(cpu, remaining, output);
        for (ICraftingPatternDetails pattern : totals.keySet()) {
            assertThat(RoundQuotaScheduler.pushAllowance(cpu, pattern, output, remaining))
                    .isEqualTo(RoundQuotaScheduler.allowance(quota, totals, remaining, pattern));
        }
        cpu.clearSpecialPlan();
        assertThat(cpu.passAllowances()).isNull();
    }

    /** θ 结构样板集:A→B、A→C、B+C→4A + 无关外部 pattern(dirt→stick). */
    private static final class ThetaPatterns {
        final ICraftingPatternDetails crush;
        final ICraftingPatternDetails charge;
        final ICraftingPatternDetails back;
        final ICraftingPatternDetails external;
        final IAEItemStack stone;

        ThetaPatterns() {
            this.stone = SimulationEnv.block(Blocks.STONE);
            IAEItemStack cobble = SimulationEnv.block(Blocks.COBBLESTONE);
            IAEItemStack sand = SimulationEnv.block(Blocks.SAND);
            IAEItemStack dirt = SimulationEnv.block(Blocks.DIRT);
            IAEItemStack stick = SimulationEnv.item(Items.STICK);
            this.crush = new ProcessingPatternBuilder(cobble).addPreciseInput(1, this.stone).build();
            this.charge = new ProcessingPatternBuilder(sand).addPreciseInput(1, this.stone).build();
            this.back = new ProcessingPatternBuilder(SimulationEnv.mult(this.stone, 4))
                    .addPreciseInput(1, cobble)
                    .addPreciseInput(1, sand)
                    .build();
            this.external = new ProcessingPatternBuilder(stick).addPreciseInput(1, dirt).build();
        }
    }

    /** T1:闭包推导——外部 pattern 豁免,GCD 恢复超轮比. */
    @Test
    public void testDeriveQuotaThetaClosureAndGcd() {
        ThetaPatterns p = new ThetaPatterns();
        Map<ICraftingPatternDetails, Long> totals = new LinkedHashMap<>();
        totals.put(p.crush, 4L);
        totals.put(p.charge, 4L);
        totals.put(p.back, 4L);
        totals.put(p.external, 7L); // 外部子合成:不触及闭包键

        RoundQuotaScheduler.Quota quota = RoundQuotaScheduler.deriveQuota(totals, p.stone);
        assertThat(quota).isNotNull();
        assertThat(quota.perRound).containsOnlyKeys(p.crush, p.charge, p.back);
        assertThat(quota.perRound.values()).containsExactlyInAnyOrder(1L, 1L, 1L);
    }

    /** T2:非自消耗 job(普通链)→ 不调度. */
    @Test
    public void testDeriveQuotaRejectsNormalPlan() {
        IAEItemStack stone = SimulationEnv.block(Blocks.STONE);
        IAEItemStack cobble = SimulationEnv.block(Blocks.COBBLESTONE);
        IAEItemStack dirt = SimulationEnv.block(Blocks.DIRT);
        ICraftingPatternDetails p0 = new ProcessingPatternBuilder(cobble).addPreciseInput(1, stone).build();
        ICraftingPatternDetails p1 = new ProcessingPatternBuilder(dirt).addPreciseInput(1, cobble).build();

        Map<ICraftingPatternDetails, Long> totals = new LinkedHashMap<>();
        totals.put(p0, 1L);
        totals.put(p1, 1L);
        RoundQuotaScheduler.Quota quota = RoundQuotaScheduler.deriveQuota(totals, dirt);
        assertThat(quota).isNull();
    }

    @Test
    public void selfLoopAndCoproductCycleDoNotPullInTheWholeTail() {
        IAEItemStack a = SimulationEnv.block(Blocks.STONE);
        IAEItemStack b = SimulationEnv.block(Blocks.DIRT);
        IAEItemStack seed = SimulationEnv.block(Blocks.SAND);
        IAEItemStack intermediate = SimulationEnv.block(Blocks.GLASS);
        IAEItemStack goal = SimulationEnv.item(Items.STICK);
        ICraftingPatternDetails self = new ProcessingPatternBuilder(SimulationEnv.mult(seed, 2))
                .addPreciseInput(1, seed).build();
        ICraftingPatternDetails forward = new ProcessingPatternBuilder(intermediate, b).addPreciseInput(1, a).build();
        ICraftingPatternDetails back = new ProcessingPatternBuilder(a).addPreciseInput(1, b).build();
        ICraftingPatternDetails tail = new ProcessingPatternBuilder(goal).addPreciseInput(1, intermediate).build();
        Map<ICraftingPatternDetails, Long> totals = new LinkedHashMap<>();
        totals.put(self, 6L);
        totals.put(forward, 12L);
        totals.put(tail, 7L);
        assertThat(RoundQuotaScheduler.deriveQuota(totals, goal).perRound).containsOnlyKeys(self);
        totals.put(back, 18L);
        RoundQuotaScheduler.Quota quota = RoundQuotaScheduler.deriveQuota(totals, goal);
        assertThat(quota.rounds).isEqualTo(6L);
        assertThat(quota.perRound).containsOnlyKeys(self, forward, back).containsEntry(back, 3L);
    }

    /** T3:大尺度 GCD 恢复:totals {512,8,512} → 超轮比 {64,1,64}. */
    @Test
    public void testGcdRecoversRounds() {
        ThetaPatterns p = new ThetaPatterns();
        Map<ICraftingPatternDetails, Long> totals = new LinkedHashMap<>();
        totals.put(p.crush, 512L);
        totals.put(p.back, 8L);
        totals.put(p.charge, 512L);

        RoundQuotaScheduler.Quota quota = RoundQuotaScheduler.deriveQuota(totals, p.stone);
        assertThat(quota).isNotNull();
        assertThat(quota.perRound.get(p.crush)).isEqualTo(64L);
        assertThat(quota.perRound.get(p.back)).isEqualTo(1L);
        assertThat(quota.perRound.get(p.charge)).isEqualTo(64L);
    }

    /** T4:配额推进——先行推满的 pattern 被闸,其余放行;最慢进度前进后配额放宽. */
    @Test
    public void testFilterPushableRoundBarrier() {
        ThetaPatterns p = new ThetaPatterns();
        Map<ICraftingPatternDetails, Long> totals = new LinkedHashMap<>();
        totals.put(p.crush, 4L);
        totals.put(p.charge, 4L);
        totals.put(p.back, 4L);
        RoundQuotaScheduler.Quota quota = RoundQuotaScheduler.deriveQuota(totals, p.stone);
        assertThat(quota).isNotNull();

        // 初始:全部剩余 4 → round 0 → 全部允许
        Map<ICraftingPatternDetails, Long> remaining = new LinkedHashMap<>(totals);
        assertThat(RoundQuotaScheduler.filterPushableForTest(quota, totals, remaining))
                .containsExactlyInAnyOrder(p.crush, p.charge, p.back);

        // crush 推满(剩余 0)→ round 仍 0(back/charge 未动)→ crush 超配额被闸
        remaining.put(p.crush, 0L);
        assertThat(RoundQuotaScheduler.filterPushableForTest(quota, totals, remaining))
                .containsExactlyInAnyOrder(p.charge, p.back);

        // back 也推 1 轮(剩余 3)→ round 仍 0(charge 未动)→ back 配额用尽
        remaining.put(p.back, 3L);
        assertThat(RoundQuotaScheduler.filterPushableForTest(quota, totals, remaining))
                .containsExactly(p.charge);

        // charge 推 1 轮 → 最慢进度 round=1 → 配额放宽到 2 轮
        remaining.put(p.charge, 3L);
        assertThat(RoundQuotaScheduler.filterPushableForTest(quota, totals, remaining))
                .containsExactlyInAnyOrder(p.charge, p.back);
    }

    /** T5:闭包外 pattern 不受配额限制. */
    @Test
    public void testExternalPatternNeverThrottled() {
        ThetaPatterns p = new ThetaPatterns();
        Map<ICraftingPatternDetails, Long> totals = new LinkedHashMap<>();
        totals.put(p.crush, 4L);
        totals.put(p.charge, 4L);
        totals.put(p.back, 4L);
        totals.put(p.external, 7L);
        RoundQuotaScheduler.Quota quota = RoundQuotaScheduler.deriveQuota(totals, p.stone);
        assertThat(quota).isNotNull();

        Map<ICraftingPatternDetails, Long> remaining = new LinkedHashMap<>(totals);
        remaining.put(p.crush, 0L); // 先行推满,触发闸门
        List<ICraftingPatternDetails> allowed = RoundQuotaScheduler.filterPushableForTest(quota, totals, remaining);
        assertThat(allowed).contains(p.external);
        assertThat(allowed).doesNotContain(p.crush);
    }

    @Test
    void firstAcyclicLookupSkipsQuotaAndAllowsPush() {
        ThetaPatterns p = new ThetaPatterns();
        CraftingCpuExecutionContext cpu = new CraftingCpuExecutionContext();
        Map<ICraftingPatternDetails, Long> totals = new LinkedHashMap<>();
        totals.put(p.external, 7L);
        cpu.specialTotals(totals);
        assertThat(RoundQuotaScheduler.hasQuota(cpu, p.stone)).isFalse();
        Object marker = cpu.specialQuota();
        assertThat(marker).isNotNull();
        assertThat(RoundQuotaScheduler.hasQuota(cpu, p.stone)).isFalse();
        assertThat(cpu.specialQuota()).isSameAs(marker);
        cpu.specialTotals(totals);
        assertThat(cpu.specialQuota()).isNull();
        assertThat(RoundQuotaScheduler.pushAllowance(cpu, p.external, p.stone, totals)).isEqualTo(Long.MAX_VALUE);
        cpu.specialTotals(totals);
        assertThat(RoundQuotaScheduler.vetoedSetForTick(cpu, totals, p.stone)).isEmpty();
    }

    @Test
    void repeatedPushesDoNotReadRemainingAfterPassPreparation() {
        ThetaPatterns p = new ThetaPatterns();
        CraftingCpuExecutionContext cpu = new CraftingCpuExecutionContext();
        Map<ICraftingPatternDetails, Long> totals = new LinkedHashMap<>();
        totals.put(p.crush, 4L);
        totals.put(p.charge, 4L);
        totals.put(p.back, 4L);
        cpu.specialTotals(totals);
        Map<ICraftingPatternDetails, Long> remaining = spy(new LinkedHashMap<>(totals));
        cpu.remainingSnapshot(remaining);
        cpu.vetoedThisTick(RoundQuotaScheduler.vetoedSetForTick(cpu, remaining, p.stone));
        clearInvocations(remaining);
        for (int i = 0; i < 1000; i++) {
            assertThat(RoundQuotaScheduler.pushAllowance(cpu, p.crush, p.stone, remaining)).isOne();
        }
        verifyNoMoreInteractions(remaining);
        Map<ICraftingPatternDetails, Long> other = new LinkedHashMap<>(totals);
        other.put(p.crush, 3L);
        assertThat(RoundQuotaScheduler.pushAllowance(cpu, p.crush, p.stone, other)).isZero();
        cpu.remainingSnapshot(other);
        assertThat(cpu.vetoedThisTick()).isNull();
        assertThat(RoundQuotaScheduler.pushAllowance(cpu, p.crush, p.stone, other)).isZero();
        RoundQuotaScheduler.vetoedSetForTick(cpu, other, p.stone);
        cpu.endExecute();
        assertThat(cpu.passAllowances()).isNull();
    }

    /** T6+T7:API 一致性——单趟否决集 ≡ 逐次 isPushAllowed;allowance 符号 ≡ isPushAllowed,
     * 闭包外恒不受限(MAX);数值精确性(round 配额余量).GCD 大超轮比恢复断言见 T3. */
    @Test
    public void testApiConsistencyVetoAllowanceIsPushAllowed() {
        ThetaPatterns p = new ThetaPatterns();
        Map<ICraftingPatternDetails, Long> totals = new LinkedHashMap<>();
        totals.put(p.crush, 4L);
        totals.put(p.charge, 4L);
        totals.put(p.back, 4L);
        totals.put(p.external, 7L);
        RoundQuotaScheduler.Quota quota = RoundQuotaScheduler.deriveQuota(totals, p.stone);
        assertThat(quota).isNotNull();

        // 五种推进状态下:vetoedSet ≡ !isPushAllowed,allowance 符号 ≡ isPushAllowed
        long[][] progresses = { { 4, 4, 4, 7 }, { 3, 4, 4, 7 }, { 4, 3, 2, 5 }, { 0, 3, 4, 0 }, { 0, 0, 0, 0 } };
        ICraftingPatternDetails[] all = { p.crush, p.charge, p.back, p.external };
        CraftingCpuExecutionContext cpu = new CraftingCpuExecutionContext();
        cpu.specialTotals(totals);
        for (long[] prog : progresses) {
            Map<ICraftingPatternDetails, Long> remaining = new LinkedHashMap<>();
            for (int i = 0; i < all.length; i++) {
                remaining.put(all[i], prog[i]);
            }
            java.util.Set<ICraftingPatternDetails> vetoed =
                    RoundQuotaScheduler.vetoedSet(quota, totals, remaining);
            cpu.beginExecute();
            cpu.remainingSnapshot(remaining);
            assertThat(RoundQuotaScheduler.vetoedSetForTick(cpu, remaining, p.stone)).isEqualTo(vetoed);
            for (ICraftingPatternDetails pattern : all) {
                boolean allowed = RoundQuotaScheduler.isPushAllowed(quota, totals, remaining, pattern);
                assertThat(vetoed.contains(pattern))
                        .as("remaining=%s pattern=%s", remaining, pattern)
                        .isEqualTo(!allowed);
                long allowance = RoundQuotaScheduler.allowance(quota, totals, remaining, pattern);
                assertThat(RoundQuotaScheduler.pushAllowance(cpu, pattern, p.stone, remaining)).isEqualTo(allowance);
                assertThat(allowance > 0)
                        .as("remaining=%s pattern=%s allowance=%s", remaining, pattern, allowance)
                        .isEqualTo(allowed);
            }
            assertThat(RoundQuotaScheduler.allowance(quota, totals, remaining, p.external))
                    .as("闭包外恒不受限 remaining=%s", remaining)
                    .isEqualTo(Long.MAX_VALUE);
        }

        // 数值精确性:totals {4,4,4},perRound {1,1,1}
        Map<ICraftingPatternDetails, Long> remaining = new LinkedHashMap<>(totals);
        assertThat(RoundQuotaScheduler.allowance(quota, totals, remaining, p.crush)).isEqualTo(1L); // round 0
        remaining.put(p.crush, 3L); // crush 推 1 轮 → 用尽 round 0 配额
        assertThat(RoundQuotaScheduler.allowance(quota, totals, remaining, p.crush)).isEqualTo(0L);
        assertThat(RoundQuotaScheduler.allowance(quota, totals, remaining, p.charge)).isEqualTo(1L);
        remaining.put(p.charge, 3L);
        remaining.put(p.back, 3L); // 全体进 1 轮 → round=1 → 配额放宽到 2 轮
        assertThat(RoundQuotaScheduler.allowance(quota, totals, remaining, p.crush)).isEqualTo(1L);
    }
}

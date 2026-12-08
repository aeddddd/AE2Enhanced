package com.github.aeddddd.ae2enhanced.specialcrafting;

import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import com.github.aeddddd.ae2enhanced.craftingapi.CraftingCpuPort;
import com.github.aeddddd.ae2enhanced.craftingapi.CraftingCpuState;

import javax.annotation.Nullable;
import java.util.*;

/**
 * 执行层配额调度器:限制环计划中各 pattern 的推送量,防止先行消费者一次性
 * 耗尽共享库存、其余消费者饿死.
 * <p>配额 = 闭包内各 pattern 每个超轮的可执行份额:闭包为任务集中"既消耗又产出
 * 且成环"的键所触及的 pattern;轮次由闭包总次数的 GCD 恢复(GCD=1 时退化为
 * 闭包最小总次数,锁步推进). 先行消费者最多领先最慢 pattern 一个超轮.</p>
 * <p>配额与提交时的 tasks 次数快照保存在 CPU 的 CraftingCpuState;快照随
 * 集群 NBT 持久化(见 SpecialCraftingCpuService),重启后按 pattern ItemStack
 * 匹配重建;快照缺失时退化为原生推送.</p>
 */
public final class RoundQuotaScheduler {

    /**
     * 配额:闭包内各 pattern 每个超轮（相对 GCD）的执行次数.
     */
    public static final class Quota {
        public final Map<ICraftingPatternDetails, Long> perRound;
        /** 闭包总轮次(GCD 约分;GCD=1 时退化为闭包最小总次数);无配额恒 0. */
        public final long rounds;

        Quota(Map<ICraftingPatternDetails, Long> perRound, long rounds) {
            this.perRound = perRound;
            this.rounds = rounds;
        }
    }

    /** 无配额标记（非自消耗 job:所有 pattern 自由推送）. */
    private static final Quota NO_QUOTA = new Quota(Collections.emptyMap(), 0L);

    private RoundQuotaScheduler() {
    }

    /** 任务提交成功时快照 tasks 次数（供后续配额推导）. */
    public static void snapshot(CraftingCpuState context,
            Map<ICraftingPatternDetails, Long> totals) {
        if (totals == null || totals.isEmpty()) {
            return;
        }
        Map<ICraftingPatternDetails, Long> cleaned = new LinkedHashMap<>();
        for (Map.Entry<ICraftingPatternDetails, Long> entry : totals.entrySet()) {
            if (entry.getValue() != null && entry.getValue() > 0) {
                cleaned.put(entry.getKey(), entry.getValue());
            }
        }
        if (!cleaned.isEmpty()) {
            context.specialTotals(Collections.unmodifiableMap(cleaned));
        }
    }

    public static void snapshot(CraftingCPUCluster cluster, Map<ICraftingPatternDetails, Long> totals) {
        snapshot(CraftingCpuPort.of(cluster).context(), totals);
    }

    /** 提交时的 tasks 总次数快照（NBT 持久化用;无快照返回 null）. */
    @Nullable
    public static Map<ICraftingPatternDetails, Long> totalsOf(CraftingCpuState context) {
        return context.specialTotals();
    }

    @Nullable
    public static Map<ICraftingPatternDetails, Long> totalsOf(CraftingCPUCluster cluster) {
        return totalsOf(CraftingCpuPort.of(cluster).context());
    }

    /** job 完成/取消时清理快照与配额. */
    public static void clear(CraftingCpuState context) {
        context.clearSpecialPlan();
    }

    public static void clear(CraftingCPUCluster cluster) {
        clear(CraftingCpuPort.of(cluster).context());
    }

    /**
     * 推导配额（纯函数）:任务集中"既消耗又产出"的键为候选闭包键;
     * 候选键必须真的成环(沿闭包内样板能从自身回到自身)才纳入——
     * 线性副产物复用(产出也被消耗但不成环)不调度,避免误伤死锁.
     * 最终产出不必在闭包内:深层循环(DAG 边界)计划的环在中间层,同样需要限推.
     *
     * @return 配额;无真环/无法推导时返回 null（调用方退化原生推送）.
     */
    @Nullable
    public static Quota deriveQuota(Map<ICraftingPatternDetails, Long> totals, IAEItemStack finalOutputWhat) {
        Set<IAEItemStack> produced = new HashSet<>();
        Set<IAEItemStack> consumed = new HashSet<>();
        for (ICraftingPatternDetails pattern : totals.keySet()) {
            for (IAEItemStack output : pattern.getCondensedOutputs()) {
                if (output != null) {
                    produced.add(RecursiveCraftingHelper.canon(output));
                }
            }
            for (IAEItemStack input : pattern.getCondensedInputs()) {
                if (input != null) {
                    consumed.add(RecursiveCraftingHelper.canon(input));
                }
            }
        }
        produced.retainAll(consumed);
        if (produced.isEmpty()) {
            return null; // 非自消耗 job
        }
        // 真环判定:候选键 K 成环 ⟺ 从消费 K 的样板出发,沿"样板→产出候选键→
        // 消费该键的样板"能回到产出 K 的样板(自增殖 = 单样板自环)
        Map<IAEItemStack, java.util.List<ICraftingPatternDetails>> consumersOf = new LinkedHashMap<>();
        Map<IAEItemStack, java.util.List<ICraftingPatternDetails>> producersOf = new LinkedHashMap<>();
        for (ICraftingPatternDetails pattern : totals.keySet()) {
            for (IAEItemStack output : pattern.getCondensedOutputs()) {
                if (output != null && produced.contains(RecursiveCraftingHelper.canon(output))) {
                    producersOf.computeIfAbsent(RecursiveCraftingHelper.canon(output),
                            k -> new java.util.ArrayList<>()).add(pattern);
                }
            }
            for (IAEItemStack input : pattern.getCondensedInputs()) {
                if (input != null && produced.contains(RecursiveCraftingHelper.canon(input))) {
                    consumersOf.computeIfAbsent(RecursiveCraftingHelper.canon(input),
                            k -> new java.util.ArrayList<>()).add(pattern);
                }
            }
        }
        Set<IAEItemStack> cyclicKeys = new HashSet<>();
        for (IAEItemStack key : produced) {
            if (isCyclicKey(key, produced, consumersOf, producersOf)) {
                cyclicKeys.add(key);
            }
        }
        if (cyclicKeys.isEmpty()) {
            return null; // 线性副产物复用,不成环,不调度
        }
        Map<ICraftingPatternDetails, Long> closureTotals = new LinkedHashMap<>();
        long gcd = 0;
        for (Map.Entry<ICraftingPatternDetails, Long> entry : totals.entrySet()) {
            if (touchesAny(entry.getKey(), cyclicKeys)) {
                closureTotals.put(entry.getKey(), entry.getValue());
                gcd = gcd(gcd, entry.getValue());
            }
        }
        if (closureTotals.isEmpty() || gcd <= 0) {
            return null;
        }
        // 轮数恢复:GCD>1 时按 GCD 约分;GCD=1(IM 最小执行计数常互质)时
        // 退化为闭包最小总次数——否则超轮等于整个任务,闸门形同虚设
        long rounds = gcd;
        if (rounds == 1) {
            rounds = Long.MAX_VALUE;
            for (long total : closureTotals.values()) {
                rounds = Math.min(rounds, total);
            }
        }
        Map<ICraftingPatternDetails, Long> perRound = new LinkedHashMap<>();
        for (Map.Entry<ICraftingPatternDetails, Long> entry : closureTotals.entrySet()) {
            perRound.put(entry.getKey(), Math.max(1L, entry.getValue() / rounds));
        }
        return new Quota(perRound, rounds);
    }

    /**
     * 键 K 是否成环:从消费 K 的样板出发,沿"样板产出候选键 → 消费该键的样板"
     * 可达产出 K 的样板(自增殖样板一步即成环).
     */
    private static boolean isCyclicKey(IAEItemStack key, Set<IAEItemStack> candidates,
            Map<IAEItemStack, java.util.List<ICraftingPatternDetails>> consumersOf,
            Map<IAEItemStack, java.util.List<ICraftingPatternDetails>> producersOf) {
        java.util.List<ICraftingPatternDetails> producers = producersOf.getOrDefault(key,
                java.util.Collections.emptyList());
        Set<ICraftingPatternDetails> visited = new HashSet<>();
        java.util.ArrayDeque<ICraftingPatternDetails> stack = new java.util.ArrayDeque<>(
                consumersOf.getOrDefault(key, java.util.Collections.emptyList()));
        while (!stack.isEmpty()) {
            ICraftingPatternDetails pattern = stack.pop();
            if (!visited.add(pattern)) {
                continue;
            }
            if (producers.contains(pattern)) {
                return true;
            }
            for (IAEItemStack output : pattern.getCondensedOutputs()) {
                if (output != null && candidates.contains(RecursiveCraftingHelper.canon(output))) {
                    stack.addAll(consumersOf.getOrDefault(RecursiveCraftingHelper.canon(output),
                            java.util.Collections.emptyList()));
                }
            }
        }
        return false;
    }

    /**
     * 该集群当前是否有生效的配额门控（推导结果 memo;执行层据此跳过无谓的
     * remaining 快照构建——特殊但非自消耗 job 占多数）.
     */
    public static boolean hasQuota(CraftingCpuState context, IAEItemStack finalOutput) {
        if (finalOutput == null || context.specialTotals() == null) {
            return false;
        }
        Quota quota = (Quota) context.specialQuota();
        if (quota == null) {
            quota = deriveQuota(context.specialTotals(), finalOutput);
            context.specialQuota(quota == null ? NO_QUOTA : quota);
        }
        return quota != NO_QUOTA;
    }

    public static boolean hasQuota(CraftingCPUCluster cluster, IAEItemStack finalOutput) {
        return hasQuota(CraftingCpuPort.of(cluster).context(), finalOutput);
    }

    /**
     * 单趟否决集合（执行层每 tick 一次性计算,O(闭包大小) 一次,趟内逐次查询 O(1)).
     * <p>趟内 totals/remaining 快照/quota 均不变,"最慢闭包进度"对全 pattern 共享,
     * 逐次判定结果趟内稳定——与逐次调用 {@link #isPushAllowed} 的取反逐字节等价.</p>
     * 仅闭包内 pattern 可能被否决;totals 之外的 pattern(NBT 恢复任务)恒不否决.
     *
     * @return 本趟应否决的 pattern 集;无快照/非自消耗 job/无配额时返回空集.
     */
    public static Set<ICraftingPatternDetails> vetoedSetForTick(CraftingCpuState context,
            Map<ICraftingPatternDetails, Long> remaining, IAEItemStack finalOutput) {
        if (finalOutput == null || context.specialTotals() == null) {
            return Collections.emptySet();
        }
        Quota quota = (Quota) context.specialQuota();
        if (quota == null) {
            quota = deriveQuota(context.specialTotals(), finalOutput);
            context.specialQuota(quota == null ? NO_QUOTA : quota);
        }
        if (quota == NO_QUOTA) {
            return Collections.emptySet();
        }
        return vetoedSet(quota, context.specialTotals(), remaining);
    }

    public static Set<ICraftingPatternDetails> vetoedSetForTick(CraftingCPUCluster cluster,
            Map<ICraftingPatternDetails, Long> remaining, IAEItemStack finalOutput) {
        return vetoedSetForTick(CraftingCpuPort.of(cluster).context(), remaining, finalOutput);
    }

    /**
     * 否决集合纯函数（趟内 totals/remaining 固定）:最慢闭包进度 round 全 pattern
     * 共享,逐 pattern 的否决判定与 {@link #isPushAllowed} 逐字节等价.
     */
    public static Set<ICraftingPatternDetails> vetoedSet(Quota quota,
            Map<ICraftingPatternDetails, Long> totals, Map<ICraftingPatternDetails, Long> remaining) {
        // 最慢闭包进度(趟内恒定):round = min(pushed / perRound)
        long round = Long.MAX_VALUE;
        for (Map.Entry<ICraftingPatternDetails, Long> entry : quota.perRound.entrySet()) {
            long pushed = totals.getOrDefault(entry.getKey(), 0L) - remaining.getOrDefault(entry.getKey(), 0L);
            round = Math.min(round, pushed / entry.getValue());
        }
        if (round == Long.MAX_VALUE) {
            round = 0; // 闭包已全部完成,剩余任务自由推送
        }
        Set<ICraftingPatternDetails> vetoed = new HashSet<>();
        for (Map.Entry<ICraftingPatternDetails, Long> entry : quota.perRound.entrySet()) {
            ICraftingPatternDetails pattern = entry.getKey();
            if (!totals.containsKey(pattern)) {
                continue; // 幽灵条目防御
            }
            long pushed = totals.get(pattern) - remaining.getOrDefault(pattern, 0L);
            long t = entry.getValue();
            long cap = t > Long.MAX_VALUE / (round + 1) ? Long.MAX_VALUE : t * (round + 1);
            if (pushed >= cap) {
                vetoed.add(pattern);
            }
        }
        return vetoed;
    }

    /**
     * 单 pattern 本拍推送余量（配额语义内聚合用）:cap − pushed,与
     * {@link #vetoedSet} 同一快照口径;趟内已批量推送量由调用方另行扣减.
     *
     * @param remaining 本趟 remaining 快照（ veto 判定的同一份）
     * @return 余量（执行次数）;{@code Long.MAX_VALUE} = 不受限（无快照/无配额/
     *         闭包外 pattern/NBT 恢复任务/闭包已全部完成）
     */
    public static long pushAllowance(CraftingCpuState context, ICraftingPatternDetails details,
            IAEItemStack finalOutput, Map<ICraftingPatternDetails, Long> remaining) {
        Map<ICraftingPatternDetails, Long> totals = context.specialTotals();
        if (finalOutput == null || totals == null || !totals.containsKey(details)) {
            return Long.MAX_VALUE;
        }
        Quota quota = (Quota) context.specialQuota();
        if (quota == null) {
            quota = deriveQuota(totals, finalOutput);
            context.specialQuota(quota == null ? NO_QUOTA : quota);
        }
        if (quota == NO_QUOTA) {
            return Long.MAX_VALUE;
        }
        return allowance(quota, totals, remaining, details);
    }

    public static long pushAllowance(CraftingCPUCluster cluster, ICraftingPatternDetails details,
            IAEItemStack finalOutput, Map<ICraftingPatternDetails, Long> remaining) {
        return pushAllowance(CraftingCpuPort.of(cluster).context(), details, finalOutput, remaining);
    }

    /** 余量纯函数（测试入口）:cap − pushed;闭包外/已完成 = {@code Long.MAX_VALUE}. */
    public static long allowance(Quota quota, Map<ICraftingPatternDetails, Long> totals,
            Map<ICraftingPatternDetails, Long> remaining, ICraftingPatternDetails details) {
        Long t = quota.perRound.get(details);
        if (t == null) {
            return Long.MAX_VALUE; // 闭包外:不限推
        }
        long round = Long.MAX_VALUE;
        for (Map.Entry<ICraftingPatternDetails, Long> entry : quota.perRound.entrySet()) {
            long pushed = totals.getOrDefault(entry.getKey(), 0L) - remaining.getOrDefault(entry.getKey(), 0L);
            round = Math.min(round, pushed / entry.getValue());
        }
        if (round == Long.MAX_VALUE) {
            return Long.MAX_VALUE; // 闭包已全部完成,剩余任务自由推送
        }
        long pushed = totals.getOrDefault(details, 0L) - remaining.getOrDefault(details, 0L);
        long cap = t > Long.MAX_VALUE / (round + 1) ? Long.MAX_VALUE : t * (round + 1);
        return Math.max(0L, cap - pushed);
    }

    /**
     * 单次推送配额判定（纯函数）:闭包 pattern 的已推送量不得超过
     * （最慢闭包进度 + 1 超轮）;闭包外 pattern 不受限.
     */
    public static boolean isPushAllowed(Quota quota, Map<ICraftingPatternDetails, Long> totals,
            Map<ICraftingPatternDetails, Long> remaining, ICraftingPatternDetails pattern) {
        Long t = quota.perRound.get(pattern);
        if (t == null) {
            return true; // 闭包外:不限推
        }
        long round = Long.MAX_VALUE;
        for (Map.Entry<ICraftingPatternDetails, Long> entry : quota.perRound.entrySet()) {
            long pushed = totals.getOrDefault(entry.getKey(), 0L) - remaining.getOrDefault(entry.getKey(), 0L);
            round = Math.min(round, pushed / entry.getValue());
        }
        if (round == Long.MAX_VALUE) {
            round = 0; // 闭包已全部完成,剩余任务自由推送
        }
        long pushed = totals.getOrDefault(pattern, 0L) - remaining.getOrDefault(pattern, 0L);
        long cap = t > Long.MAX_VALUE / (round + 1) ? Long.MAX_VALUE : t * (round + 1);
        return pushed < cap;
    }

    /**
     * 配额过滤(测试与诊断用):从 totals 键集中筛出当前允许推送的 pattern.
     */
    public static java.util.List<ICraftingPatternDetails> filterPushableForTest(Quota quota,
            Map<ICraftingPatternDetails, Long> totals, Map<ICraftingPatternDetails, Long> remaining) {
        java.util.List<ICraftingPatternDetails> allowed = new java.util.ArrayList<>();
        for (ICraftingPatternDetails pattern : totals.keySet()) {
            if (isPushAllowed(quota, totals, remaining, pattern)) {
                allowed.add(pattern);
            }
        }
        return allowed;
    }

    private static boolean touchesAny(ICraftingPatternDetails pattern, Set<IAEItemStack> loopKeys) {
        for (IAEItemStack output : pattern.getCondensedOutputs()) {
            if (output != null && loopKeys.contains(RecursiveCraftingHelper.canon(output))) {
                return true;
            }
        }
        for (IAEItemStack input : pattern.getCondensedInputs()) {
            if (input != null && loopKeys.contains(RecursiveCraftingHelper.canon(input))) {
                return true;
            }
        }
        return false;
    }

    private static long gcd(long a, long b) {
        a = Math.abs(a);
        b = Math.abs(b);
        while (b != 0) {
            long t = a % b;
            a = b;
            b = t;
        }
        return a;
    }
}

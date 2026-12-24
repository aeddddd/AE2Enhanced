package com.github.aeddddd.ae2enhanced.specialcrafting;

import com.github.aeddddd.ae2enhanced.im.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.im.RecipeMathematics;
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
 * 且成环"的键所触及的 pattern，纯消耗端在回流结束后放行。轮次由闭包总次数的 GCD 恢复(GCD=1 时退化为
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
        /** 各独立环的最小轮数。具体样板的轮数由所属分量决定。 */
        public final long rounds;
        private final Map<Integer, Long> roundsByComponent;
        private final Map<ICraftingPatternDetails, Integer> component = new LinkedHashMap<>();
        private final Map<ICraftingPatternDetails, Set<IAEItemStack>> circulating = new LinkedHashMap<>();
        private final Map<ICraftingPatternDetails, Set<IAEItemStack>> drains = new LinkedHashMap<>();
        private final Map<ICraftingPatternDetails, Long> returnPriority = new LinkedHashMap<>();

        Quota(Map<ICraftingPatternDetails, Long> perRound, Map<Integer, Long> roundsByComponent) {
            this.perRound = perRound;
            this.roundsByComponent = roundsByComponent;
            this.rounds = roundsByComponent.isEmpty() ? 0L : Collections.min(roundsByComponent.values());
        }

        long roundsFor(ICraftingPatternDetails pattern) {
            return roundsByComponent.get(component.get(pattern));
        }

        private Set<IAEItemStack> reserved(Map<ICraftingPatternDetails, Long> remaining) {
            if (drains.isEmpty()) return Collections.emptySet();
            Set<IAEItemStack> keys = new HashSet<>();
            circulating.forEach((pattern, inputs) -> {
                if (remaining.getOrDefault(pattern, 0L) > 0) keys.addAll(inputs);
            });
            return keys;
        }

        private Map<Integer, Long> leadingReturns(Map<ICraftingPatternDetails, Long> remaining) {
            if (returnPriority.isEmpty()) return Collections.emptyMap();
            Map<Integer, Long> leading = new HashMap<>();
            returnPriority.forEach((pattern, priority) -> {
                if (remaining.getOrDefault(pattern, 0L) > 0) leading.merge(component.get(pattern), priority, Math::max);
            });
            return leading;
        }

        private boolean waitsForReturn(ICraftingPatternDetails pattern, Map<Integer, Long> leading) {
            Long priority = returnPriority.get(pattern);
            return priority != null && priority < leading.getOrDefault(component.get(pattern), 0L);
        }
    }

    /** 无配额标记（非自消耗 job:所有 pattern 自由推送）. */
    private static final Quota NO_QUOTA = new Quota(Collections.emptyMap(), Collections.emptyMap());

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
        Map<ICraftingPatternDetails, List<IAEItemStack>> products = new LinkedHashMap<>();
        Set<IAEItemStack> consumed = new HashSet<>();
        for (ICraftingPatternDetails pattern : totals.keySet()) {
            products.put(pattern, NetworkPatternIndex.graphOutputs(pattern));
            for (IAEItemStack input : pattern.getCondensedInputs()) {
                if (input != null) {
                    consumed.add(RecursiveCraftingHelper.canon(input));
                }
            }
        }
        // 只取本单样板。等量返还和显式副产物都能使输入键成环。
        Map<IAEItemStack, Set<IAEItemStack>> edges = new LinkedHashMap<>();
        for (ICraftingPatternDetails pattern : totals.keySet()) {
            List<IAEItemStack> outputs = new ArrayList<>();
            for (IAEItemStack output : products.get(pattern)) {
                if (consumed.contains(output)) outputs.add(output);
            }
            if (outputs.isEmpty()) continue;
            for (IAEItemStack input : pattern.getCondensedInputs()) {
                if (input == null) continue;
                IAEItemStack key = RecursiveCraftingHelper.canon(input);
                edges.computeIfAbsent(key, k -> new LinkedHashSet<>()).addAll(outputs);
            }
        }
        Map<IAEItemStack, Integer> cycles = NetworkPatternIndex.cyclicComponents(edges);
        if (cycles.isEmpty()) {
            return null; // 线性副产物复用,不成环,不调度
        }
        Map<ICraftingPatternDetails, Integer> component = new LinkedHashMap<>();
        Map<ICraftingPatternDetails, Set<IAEItemStack>> circulating = new LinkedHashMap<>();
        Map<ICraftingPatternDetails, Set<IAEItemStack>> drains = new LinkedHashMap<>();
        Map<Integer, Long> divisors = new HashMap<>();
        Map<Integer, Long> minimum = new HashMap<>();
        for (ICraftingPatternDetails pattern : totals.keySet()) {
            Set<Integer> outputs = new HashSet<>();
            for (IAEItemStack product : products.get(pattern)) {
                if (cycles.containsKey(product)) outputs.add(cycles.get(product));
            }
            for (IAEItemStack input : pattern.getCondensedInputs()) {
                if (input == null) continue;
                IAEItemStack key = RecursiveCraftingHelper.canon(input);
                Integer id = cycles.get(key);
                if (id == null) continue;
                // 每个投入都向每个产出连边，因此单个样板至多在一个分量内形成回流。
                if (outputs.contains(id)) {
                    circulating.computeIfAbsent(pattern, ignored -> new HashSet<>()).add(key);
                    component.put(pattern, id);
                } else {
                    drains.computeIfAbsent(pattern, ignored -> new HashSet<>()).add(key);
                }
            }
            Integer id = component.get(pattern);
            if (id != null) {
                divisors.merge(id, totals.get(pattern), RoundQuotaScheduler::gcd);
                minimum.merge(id, totals.get(pattern), Math::min);
            }
        }
        // 不同环可以单向供料。跨环锁步时下游等上游释放种子，上游又会等下游推进轮次。
        if (component.isEmpty() || Collections.min(minimum.values()) <= 0) return null;
        divisors.replaceAll((id, divisor) -> divisor == 1L ? minimum.get(id) : divisor);
        Map<ICraftingPatternDetails, Long> priority = independentReturns(component);
        // 一组返还较多的样板必须可以全部投完，不能被尚未放行的样板锁在第一轮。
        priority.keySet().forEach(pattern -> divisors.put(component.get(pattern), 1L));
        Map<ICraftingPatternDetails, Long> perRound = new LinkedHashMap<>();
        component.forEach((pattern, id) -> perRound.put(pattern, totals.get(pattern) / divisors.get(id)));
        Quota quota = new Quota(perRound, divisors);
        quota.component.putAll(component);
        quota.circulating.putAll(circulating);
        quota.drains.putAll(drains);
        quota.returnPriority.putAll(priority);
        return quota;
    }

    /** 仅对整个分量都只消耗同一固定键并返还该键的样板排序。多键环仍按原配额推进。 */
    private static Map<ICraftingPatternDetails, Long> independentReturns(Map<ICraftingPatternDetails, Integer> component) {
        Map<ICraftingPatternDetails, Long> priority = new LinkedHashMap<>();
        Set<Integer> excluded = new HashSet<>();
        Map<Integer, IAEItemStack> sharedKey = new HashMap<>();
        Map<Integer, Long> first = new HashMap<>();
        Set<Integer> unequal = new HashSet<>();
        component.forEach((pattern, id) -> {
            IAEItemStack[] inputs = pattern.getCondensedInputs();
            if (excluded.contains(id) || pattern.canSubstitute() || inputs.length != 1 || inputs[0] == null) {
                excluded.add(id);
                return;
            }
            IAEItemStack key = RecursiveCraftingHelper.canon(inputs[0]);
            IAEItemStack previous = sharedKey.putIfAbsent(id, key);
            if (previous != null && !previous.equals(key)) {
                excluded.add(id);
                return;
            }
            long input = inputs[0].getStackSize();
            long returned = RecipeMathematics.returnsPerCraft(pattern).getOrDefault(key, 0L);
            for (IAEItemStack product : pattern.getCondensedOutputs()) {
                if (product == null || !key.equals(product)) continue;
                if (product.getStackSize() > input - returned) {
                    excluded.add(id);
                    return;
                }
                returned += product.getStackSize();
            }
            if (returned <= 0 || returned > input) {
                excluded.add(id);
                return;
            }
            // 完整返还的工具先借用，净消耗样板按每次返还量从大到小推进。
            long rank = returned == input ? Long.MAX_VALUE : returned;
            Long prior = first.putIfAbsent(id, rank);
            if (prior != null && prior != rank) unequal.add(id);
            priority.put(pattern, rank);
        });
        unequal.removeAll(excluded);
        priority.keySet().removeIf(pattern -> !unequal.contains(component.get(pattern)));
        return priority;
    }

    /**
     * 该集群当前是否有生效的配额门控（推导结果 memo;执行层据此跳过无谓的
     * remaining 快照构建——特殊但非自消耗 job 占多数）.
     */
    public static boolean hasQuota(CraftingCpuState context, IAEItemStack finalOutput) {
        if (finalOutput == null || context.specialTotals() == null) {
            return false;
        }
        return resolveQuota(context, finalOutput) != NO_QUOTA;
    }

    private static Quota resolveQuota(CraftingCpuState context, IAEItemStack finalOutput) {
        Quota quota = (Quota) context.specialQuota();
        if (quota == null) {
            quota = deriveQuota(context.specialTotals(), finalOutput);
            if (quota == null) quota = NO_QUOTA;
            context.specialQuota(quota);
        }
        return quota;
    }

    public static boolean hasQuota(CraftingCPUCluster cluster, IAEItemStack finalOutput) {
        return hasQuota(CraftingCpuPort.of(cluster).context(), finalOutput);
    }

    /**
     * 单趟否决集合（执行层每 tick 一次性计算,O(闭包大小) 一次,趟内逐次查询 O(1)).
     * <p>趟内 totals/remaining 快照/quota 均不变，同一环共享最慢进度，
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
        Quota quota = resolveQuota(context, finalOutput);
        if (quota == NO_QUOTA) {
            return Collections.emptySet();
        }
        if (remaining != context.remainingSnapshot()) {
            return vetoedSet(quota, context.specialTotals(), remaining);
        }
        Map<ICraftingPatternDetails, Long> allowances = new HashMap<>();
        Set<ICraftingPatternDetails> vetoed = vetoedSet(quota, context.specialTotals(), remaining, allowances);
        context.passAllowances(allowances);
        return vetoed;
    }

    public static Set<ICraftingPatternDetails> vetoedSetForTick(CraftingCPUCluster cluster,
            Map<ICraftingPatternDetails, Long> remaining, IAEItemStack finalOutput) {
        return vetoedSetForTick(CraftingCpuPort.of(cluster).context(), remaining, finalOutput);
    }

    /**
     * 否决集合纯函数：分量内按最慢进度限推，环外消耗端等待同键回流任务投完。
     */
    public static Set<ICraftingPatternDetails> vetoedSet(Quota quota,
            Map<ICraftingPatternDetails, Long> totals, Map<ICraftingPatternDetails, Long> remaining) {
        return vetoedSet(quota, totals, remaining, null);
    }

    private static Set<ICraftingPatternDetails> vetoedSet(Quota quota,
            Map<ICraftingPatternDetails, Long> totals, Map<ICraftingPatternDetails, Long> remaining,
            Map<ICraftingPatternDetails, Long> allowances) {
        Map<Integer, Long> rounds = new HashMap<>();
        for (Map.Entry<ICraftingPatternDetails, Long> entry : quota.perRound.entrySet()) {
            long pushed = totals.getOrDefault(entry.getKey(), 0L) - remaining.getOrDefault(entry.getKey(), 0L);
            rounds.merge(quota.component.get(entry.getKey()), pushed / entry.getValue(), Math::min);
        }
        Set<ICraftingPatternDetails> vetoed = new HashSet<>();
        Map<Integer, Long> leading = quota.leadingReturns(remaining);
        Set<IAEItemStack> reserved = quota.reserved(remaining);
        quota.drains.forEach((pattern, inputs) -> {
            if (totals.containsKey(pattern) && !Collections.disjoint(inputs, reserved)) vetoed.add(pattern);
        });
        for (Map.Entry<ICraftingPatternDetails, Long> entry : quota.perRound.entrySet()) {
            ICraftingPatternDetails pattern = entry.getKey();
            if (!totals.containsKey(pattern)) {
                continue; // 幽灵条目防御
            }
            long pushed = totals.get(pattern) - remaining.getOrDefault(pattern, 0L);
            long round = rounds.get(quota.component.get(pattern));
            long cap = roundCap(entry.getValue(), round);
            if (quota.waitsForReturn(pattern, leading) || pushed >= cap) {
                vetoed.add(pattern);
            } else if (allowances != null) {
                allowances.put(pattern, Math.max(0L, cap - pushed));
            }
        }
        // 跨环样板可能同时受轮次和回流保护约束，否决优先。
        if (allowances != null) vetoed.forEach(pattern -> allowances.put(pattern, 0L));
        return vetoed;
    }

    private static long roundCap(long perRound, long round) {
        return round == Long.MAX_VALUE || perRound > Long.MAX_VALUE / (round + 1)
                ? Long.MAX_VALUE : perRound * (round + 1);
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
        Quota quota = resolveQuota(context, finalOutput);
        if (quota == NO_QUOTA) {
            return Long.MAX_VALUE;
        }
        if (remaining == context.remainingSnapshot() && context.passAllowances() != null) {
            return context.passAllowances().getOrDefault(details, Long.MAX_VALUE);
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
        if (!totals.containsKey(details)) return Long.MAX_VALUE;
        if (quota.returnPriority.containsKey(details) && quota.waitsForReturn(details, quota.leadingReturns(remaining))) {
            return 0L;
        }
        Set<IAEItemStack> inputs = quota.drains.get(details);
        if (inputs != null && !Collections.disjoint(inputs, quota.reserved(remaining))) return 0L;
        Long t = quota.perRound.get(details);
        if (t == null) return Long.MAX_VALUE;
        Integer id = quota.component.get(details);
        long round = Long.MAX_VALUE;
        for (Map.Entry<ICraftingPatternDetails, Long> entry : quota.perRound.entrySet()) {
            if (!id.equals(quota.component.get(entry.getKey()))) continue;
            long pushed = totals.getOrDefault(entry.getKey(), 0L) - remaining.getOrDefault(entry.getKey(), 0L);
            round = Math.min(round, pushed / entry.getValue());
        }
        long pushed = totals.getOrDefault(details, 0L) - remaining.getOrDefault(details, 0L);
        return Math.max(0L, roundCap(t, round) - pushed);
    }

    /**
     * 单次推送配额判定（纯函数）:闭包 pattern 的已推送量不得超过
     * （最慢闭包进度 + 1 超轮）;闭包外 pattern 不受限.
     */
    public static boolean isPushAllowed(Quota quota, Map<ICraftingPatternDetails, Long> totals,
            Map<ICraftingPatternDetails, Long> remaining, ICraftingPatternDetails pattern) {
        return allowance(quota, totals, remaining, pattern) > 0;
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

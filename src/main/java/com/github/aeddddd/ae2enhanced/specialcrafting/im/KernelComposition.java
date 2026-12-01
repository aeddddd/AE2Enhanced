package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.RecipeMathematics;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;

/**
 * 独立循环核的精确合并。
 *
 * <p>只有两个核的资源域（含完整 NBT 的规范键，覆盖资源行、主活动输入/输出与返还）完全不相交时
 * 才允许合并：执行、缺料、五段目标按分量相加，阶段 3 的样板秩按合并后的稳定样板序重新计算。
 * 共享库存、共享种子或任何资源交集都明确拒绝，不把边界当成独立。合并成立时
 * {@code lowerBound == upperBound}、{@code gap = 0}；被拒绝时三者均为 null，绝不伪造零间隙。</p>
 */
public final class KernelComposition {
    /** {@link Status#BOUNDED_APPROXIMATE} 表示精确下界与可行上界之间的绝对 gap，绝不代表全局最优。 */
    public enum Status { EXACT, REJECTED, BOUNDED_APPROXIMATE }

    /** 拒绝原因分类：不可行（交付不足/缺见证）可与"未闭合/结构不符"区分，便于链式枚举识别。 */
    public enum Failure { NONE, INFEASIBLE, UNRESOLVED, STRUCTURE }

    public final Status status;
    public final String reason;
    public final List<BigInteger> objectives;
    public final List<IntegerPlan.Execution> executions;
    public final Map<IAEItemStack, BigInteger> deficits;
    public final Map<IAEItemStack, BigInteger> initialStock;
    public final Map<IAEItemStack, BigInteger> finalStock;
    public final ScheduleWitness witness;
    public final String witnessFailure;
    public final BigInteger lowerBound;
    public final BigInteger upperBound;
    public final BigInteger gap;
    public final List<IAEItemStack> domain;
    public final List<KernelValue.PatternCount> patternCounts;
    public final int parts;
    /** 共享资源合并时被分配的资源键；独立合并为 null。 */
    public final IAEItemStack sharedKey;
    /** 共享资源合并时左侧分到的库存；独立合并为 null。 */
    public final BigInteger leftShare;
    /** 共享资源合并时右侧分到的库存；独立合并为 null。 */
    public final BigInteger rightShare;
    /** 链接合并选定的交付量；链式合并为第二段（middle→last）交付量。 */
    public final BigInteger delivery;
    /** 链式合并第一段（first→middle）交付量；非链式合并为 null。 */
    public final BigInteger upstreamDelivery;
    /** 拒绝原因分类；成功时为 {@link Failure#NONE}。 */
    public final Failure failure;

    private KernelComposition(Status status, String reason, List<BigInteger> objectives,
            List<IntegerPlan.Execution> executions, Map<IAEItemStack, BigInteger> deficits,
            Map<IAEItemStack, BigInteger> initialStock, Map<IAEItemStack, BigInteger> finalStock,
            ScheduleWitness witness, String witnessFailure, BigInteger lowerBound, BigInteger upperBound,
            BigInteger gap, List<IAEItemStack> domain, List<KernelValue.PatternCount> patternCounts, int parts,
            IAEItemStack sharedKey, BigInteger leftShare, BigInteger rightShare, BigInteger delivery,
            BigInteger upstreamDelivery, Failure failure) {
        this.status = status;
        this.reason = reason;
        this.objectives = Collections.unmodifiableList(new ArrayList<>(objectives));
        this.executions = Collections.unmodifiableList(new ArrayList<>(executions));
        this.deficits = immutable(deficits);
        this.initialStock = immutable(initialStock);
        this.finalStock = finalStock == null ? null : immutable(finalStock);
        this.witness = witness;
        this.witnessFailure = witnessFailure;
        this.lowerBound = lowerBound;
        this.upperBound = upperBound;
        this.gap = gap;
        this.domain = immutableKeys(domain);
        this.patternCounts = Collections.unmodifiableList(new ArrayList<>(patternCounts));
        this.parts = parts;
        this.sharedKey = sharedKey == null ? null : RecursiveCraftingHelper.canon(sharedKey);
        this.leftShare = leftShare;
        this.rightShare = rightShare;
        this.delivery = delivery;
        this.upstreamDelivery = upstreamDelivery;
        this.failure = failure;
    }

    private KernelComposition withShared(IAEItemStack key, BigInteger leftShare, BigInteger rightShare) {
        return new KernelComposition(this.status, this.reason, this.objectives, this.executions, this.deficits,
                this.initialStock, this.finalStock, this.witness, this.witnessFailure, this.lowerBound,
                this.upperBound, this.gap, this.domain, this.patternCounts, this.parts, key, leftShare, rightShare,
                this.delivery, this.upstreamDelivery, this.failure);
    }

    private KernelComposition withDelivery(BigInteger delivery) {
        return withDeliveries(delivery, this.upstreamDelivery);
    }

    private KernelComposition withDeliveries(BigInteger delivery, BigInteger upstreamDelivery) {
        return new KernelComposition(this.status, this.reason, this.objectives, this.executions, this.deficits,
                this.initialStock, this.finalStock, this.witness, this.witnessFailure, this.lowerBound,
                this.upperBound, this.gap, this.domain, this.patternCounts, this.parts, this.sharedKey,
                this.leftShare, this.rightShare, delivery, upstreamDelivery, this.failure);
    }

    private KernelComposition withBounds(Status status, BigInteger lowerBound, BigInteger upperBound, BigInteger gap) {
        return new KernelComposition(status, this.reason, this.objectives, this.executions, this.deficits,
                this.initialStock, this.finalStock, this.witness, this.witnessFailure, lowerBound, upperBound, gap,
                this.domain, this.patternCounts, this.parts, this.sharedKey, this.leftShare, this.rightShare,
                this.delivery, this.upstreamDelivery, this.failure);
    }

    private KernelComposition withStocks(Map<IAEItemStack, BigInteger> initialStock,
            Map<IAEItemStack, BigInteger> finalStock, ScheduleWitness witness) {
        return new KernelComposition(this.status, this.reason, this.objectives, this.executions, this.deficits,
                initialStock, finalStock, witness, this.witnessFailure, this.lowerBound, this.upperBound, this.gap,
                this.domain, this.patternCounts, this.parts, this.sharedKey, this.leftShare, this.rightShare,
                this.delivery, this.upstreamDelivery, this.failure);
    }

    private static KernelComposition rejected(String reason) {
        return rejected(Failure.UNRESOLVED, reason);
    }

    private static KernelComposition rejectedInfeasible(String reason) {
        return rejected(Failure.INFEASIBLE, reason);
    }

    private static KernelComposition rejectedStructure(String reason) {
        return rejected(Failure.STRUCTURE, reason);
    }

    private static KernelComposition rejected(Failure failure, String reason) {
        return new KernelComposition(Status.REJECTED, reason, Collections.emptyList(), Collections.emptyList(),
                Collections.emptyMap(), Collections.emptyMap(), null, null, null, null, null, null,
                Collections.emptyList(), Collections.emptyList(), 0, null, null, null, null, null, failure);
    }

    /** 两核精确合并；不满足隔离或任一侧非精确局部值时明确拒绝。 */
    public static KernelComposition compose(KernelValue left, KernelValue right) {
        if (left == null || right == null) {
            return rejected("合并需要两个非空核值");
        }
        if (left.status != KernelValue.Status.EXACT_LOCAL || right.status != KernelValue.Status.EXACT_LOCAL) {
            return rejected("合并需要两个精确局部结果");
        }
        return merge(Part.of(left), Part.of(right));
    }

    /** 多核确定性合并：先按资源域签名稳定排序，再从左到右两两合并。 */
    public static KernelComposition composeAllForTest(List<KernelValue> values) {
        if (values == null || values.size() < 2) {
            return rejected("至少需要两个核才能合并");
        }
        List<KernelValue> ordered = new ArrayList<>(values);
        ordered.sort((first, second) -> signatureOf(first).compareTo(signatureOf(second)));
        KernelComposition accumulated = null;
        for (KernelValue value : ordered) {
            if (value == null || value.status != KernelValue.Status.EXACT_LOCAL) {
                return rejected("合并需要全部核为精确局部结果");
            }
            if (accumulated == null) {
                accumulated = new KernelComposition(Status.EXACT, null, value.objectives, value.executions,
                        value.deficits, value.initialStock, value.finalStock, value.witness, value.witnessFailure,
                        value.lowerBound, value.upperBound, value.gap, value.domain, value.patternCounts, 1, null,
                        null, null, null, null, Failure.NONE);
                continue;
            }
            KernelComposition merged = merge(Part.of(accumulated), Part.of(value));
            if (merged.status != Status.EXACT) {
                return merged;
            }
            accumulated = merged;
        }
        return accumulated;
    }

    /**
     * 单一共享资源的完整分配合并。
     *
     * <p>前置：两核 READY、共享键同时在两侧资源域内、两侧当前初始库存之和恰为 {@code totalStock}，
     * 且两核资源域交集恰好只有共享键（完整 NBT 规范键），共享主活动拒绝。随后对
     * {@code leftShare = 0..totalStock} 的全部整数分配重建两侧核并各自精确求值；预算共享，
     * 任一分配未闭合或被拒绝即整体拒绝，绝不跳过差方案。五段目标按字典序取最优，
     * 同目标取 leftShare 较小者；只有精确成立才令 {@code lowerBound == upperBound} 且 gap 为 0。</p>
     */
    public static KernelComposition composeSharedForTest(CycleKernel left, CycleKernel right, IAEItemStack sharedKey,
            BigInteger totalStock, SearchBudget budget, ImProfile.Solve profile) throws InterruptedException {
        Objects.requireNonNull(left, "左侧循环核");
        Objects.requireNonNull(right, "右侧循环核");
        Objects.requireNonNull(sharedKey, "共享资源键");
        Objects.requireNonNull(budget, "搜索预算");
        IAEItemStack key = RecursiveCraftingHelper.canon(sharedKey);
        String encoded = StableOrder.keyOf(key);
        KernelComposition invalid = validateSharedShape(left, right, key, encoded, totalStock);
        if (invalid != null) {
            return invalid;
        }
        KernelComposition best = null;
        BigInteger share = BigInteger.ZERO;
        while (share.compareTo(totalStock) <= 0) {
            budget.check();
            CycleKernel leftAllocated = left.withInitialStock(stockWith(left, key, share));
            CycleKernel rightAllocated = right.withInitialStock(stockWith(right, key, totalStock.subtract(share)));
            if (!sameStructure(left, leftAllocated) || !sameStructure(right, rightAllocated)) {
                return rejectedStructure("分配 " + share + " 后循环核结构发生变化").withShared(key, null, null);
            }
            KernelValue leftValue = leftAllocated.evaluate(budget, profile);
            KernelValue rightValue = rightAllocated.evaluate(budget, profile);
            if (leftValue.status != KernelValue.Status.EXACT_LOCAL
                    || rightValue.status != KernelValue.Status.EXACT_LOCAL) {
                return rejected("分配 " + share + " 未闭合: " + unresolvedDetail(leftValue, rightValue))
                        .withShared(key, null, null);
            }
            KernelComposition merged = merge(Part.of(leftValue), Part.of(rightValue), encoded);
            if (merged.status != Status.EXACT) {
                return merged.withShared(key, null, null);
            }
            if (merged.initialStock.getOrDefault(key, BigInteger.ZERO).compareTo(totalStock) != 0) {
                return rejected("合并后共享库存不等于总量 " + totalStock + "（分配 " + share + "）")
                        .withShared(key, null, null);
            }
            if (best == null || compare(merged.objectives, best.objectives) < 0) {
                best = merged.withShared(key, share, totalStock.subtract(share));
            }
            share = share.add(BigInteger.ONE);
        }
        return best;
    }

    /**
     * 单一"上游生产中间物 → 下游消费"的链接合并。
     *
     * <p>前置：两核 READY、中间物是上游根键且同时在两侧资源域、两核资源域交集只有中间物、
     * 不共享主活动、交付上限为正。对 {@code delivery = 1..maxDelivery} 全枚举：上游用
     * {@link CycleKernel#withTarget} 重新求值，下游用 {@link CycleKernel#withInitialBoundary}
     * 把中间物建成带真实库存上限的资源行再求值；预算共享，任一交付未闭合/结构变化/边界未建模
     * 即整体拒绝。上游必须 {@code rootDeficit == 0} 且见证终态中间物 ≥ delivery，下游实际使用
     * 的边界量必须落在 {@code [0, delivery]}，否则不接受"已交付"的说法。</p>
     *
     * <p>库存口径：链接的中间物不能重复计入——合并初始库存只取上游自身的中间物库存（下游的
     * 边界库存是上游产出派生出来的虚拟量），最终中间物 = 上游终态 + 下游终态 − delivery，
     * 且不得为负；其它键沿用共享合并规则。缺见证或终态不可信一律拒绝，不伪造。</p>
     */
    public static KernelComposition composeLinked(CycleKernel upstream, CycleKernel downstream, IAEItemStack product,
            BigInteger maxDelivery, SearchBudget budget, ImProfile.Solve profile) throws InterruptedException {
        Objects.requireNonNull(upstream, "上游循环核");
        Objects.requireNonNull(downstream, "下游循环核");
        Objects.requireNonNull(product, "中间物键");
        Objects.requireNonNull(budget, "搜索预算");
        IAEItemStack key = RecursiveCraftingHelper.canon(product);
        String encoded = StableOrder.keyOf(key);
        if (upstream.status != CycleKernel.Status.READY || downstream.status != CycleKernel.Status.READY) {
            return rejected("链接合并要求两侧循环核 READY").withShared(key, null, null);
        }
        if (maxDelivery == null || maxDelivery.signum() <= 0) {
            return rejected("交付上限必须为正整数").withShared(key, null, null);
        }
        if (!upstream.root.equals(key)) {
            return rejected("中间物必须是上游核的根键: " + encoded).withShared(key, null, null);
        }
        if (!containsKey(upstream.domain, encoded) || !containsKey(downstream.domain, encoded)) {
            return rejected("中间物不在两侧资源域内: " + encoded).withShared(key, null, null);
        }
        Set<String> intersection = new LinkedHashSet<>(domainKeys(upstream.domain));
        intersection.retainAll(domainKeys(downstream.domain));
        if (intersection.size() != 1 || !intersection.contains(encoded)) {
            return rejected("资源域交集必须只有中间物，实际 " + intersection).withShared(key, null, null);
        }
        if (intersects(upstream.patterns, downstream.patterns)) {
            return rejected("两个核共享同一个主活动").withShared(key, null, null);
        }
        KernelComposition best = null;
        BigInteger delivery = BigInteger.ONE;
        while (delivery.compareTo(maxDelivery) <= 0) {
            budget.check();
            CycleKernel source = upstream.withTarget(delivery);
            CycleKernel sink = downstream.withInitialBoundary(key, stockWith(downstream, key, delivery));
            if (!sameStructure(upstream, source)
                    || !sameStructure(downstream, sink, Collections.singletonList(key))) {
                return rejectedStructure("交付 " + delivery + " 后循环核结构发生变化").withShared(key, null, null);
            }
            int row = sink.keys.indexOf(key);
            if (row < 0) {
                return rejectedStructure("下游没有把中间物建成资源行（会退化成免费输入）").withShared(key, null, null);
            }
            if (!sink.model().stockLimit(row).equals(delivery)) {
                return rejectedStructure("下游边界库存上限与交付量不一致（" + delivery + "）").withShared(key, null, null);
            }
            KernelValue sourceValue = source.evaluate(budget, profile);
            KernelValue sinkValue = sink.evaluate(budget, profile);
            if (sourceValue.status != KernelValue.Status.EXACT_LOCAL
                    || sinkValue.status != KernelValue.Status.EXACT_LOCAL) {
                return rejected("交付 " + delivery + " 未闭合: " + unresolvedDetail(sourceValue, sinkValue))
                        .withShared(key, null, null);
            }
            if (sourceValue.rootDeficit == null || sourceValue.rootDeficit.signum() != 0) {
                return rejectedInfeasible("上游仍有根缺料，中间物未真实交付（" + delivery + "）")
                        .withShared(key, null, null);
            }
            if (sourceValue.witness == null || sourceValue.finalStock == null || sinkValue.witness == null
                    || sinkValue.finalStock == null) {
                return rejectedInfeasible("缺见证或终态库存不可信，拒绝链接（" + delivery + "）")
                        .withShared(key, null, null);
            }
            BigInteger produced = sourceValue.finalStock.getOrDefault(key, BigInteger.ZERO);
            if (produced.compareTo(delivery) < 0) {
                return rejectedInfeasible("上游终态中间物 " + produced + " 少于交付量 " + delivery)
                        .withShared(key, null, null);
            }
            BigInteger downstreamFinal = sinkValue.finalStock.getOrDefault(key, BigInteger.ZERO);
            BigInteger used = delivery.subtract(downstreamFinal);
            if (used.signum() < 0 || used.compareTo(delivery) > 0) {
                return rejectedInfeasible("下游边界使用量越界（" + delivery + "）").withShared(key, null, null);
            }
            KernelComposition merged = merge(Part.of(sourceValue), Part.of(sinkValue), encoded);
            if (merged.status != Status.EXACT) {
                return merged.withShared(key, null, null);
            }
            BigInteger mergedFinal = produced.add(downstreamFinal).subtract(delivery);
            if (mergedFinal.signum() < 0) {
                return rejectedInfeasible("链接后中间物终态为负（" + delivery + "）").withShared(key, null, null);
            }
            Map<IAEItemStack, BigInteger> initialStock = new LinkedHashMap<>(merged.initialStock);
            initialStock.remove(key);
            BigInteger sourceInitial = sourceValue.initialStock.getOrDefault(key, BigInteger.ZERO);
            if (sourceInitial.signum() > 0) {
                initialStock.put(key, sourceInitial);
            }
            Map<IAEItemStack, BigInteger> finalStock = new LinkedHashMap<>(merged.finalStock);
            finalStock.remove(key);
            if (mergedFinal.signum() > 0) {
                finalStock.put(key, mergedFinal);
            }
            ScheduleWitness witness = new ScheduleWitness(merged.witness.steps, initialStock, finalStock);
            KernelComposition linked = merged.withShared(key, null, null)
                    .withStocks(initialStock, finalStock, witness).withDelivery(delivery);
            if (best == null || compare(linked.objectives, best.objectives) < 0) {
                best = linked;
            }
            delivery = delivery.add(BigInteger.ONE);
        }
        return best;
    }

    /**
     * 受限三核链 first → middle → last：只允许两个链接、两个中间物。
     *
     * <p>隔离要求：first∩middle 的资源域只能是 firstProduct、middle∩last 只能是 secondProduct、
     * first∩last 必须为空，三段之间不共享主活动。外层对 {@code secondDelivery = 1..maxSecond}
     * 枚举 {@link CycleKernel#withTarget}，内层由 {@link #composeLinked} 完成
     * {@code firstDelivery = 1..maxFirst} 的完整枚举并把 first/middle 合成为"组合上游节点"
     * （带真实 witness 与 finalStock）。随后把该组合节点当作上游，与
     * {@code last.withInitialBoundary(secondProduct, secondDelivery)} 的精确值做链接合并。</p>
     *
     * <p>复核不看目标值：要求组合上游 {@code finalStock[secondProduct] ≥ secondDelivery}，
     * 并且第三段真实使用的边界量落在 {@code [0, secondDelivery]}；任一环节缺见证或终态不可信
     * 即视为该第二段交付不可行并排除（每个候选仍然被完整求值），未闭合/结构不符则整体拒绝，
     * 全部候选不可行时拒绝。库存：firstProduct = first终态 + middle终态 − firstDelivery、
     * secondProduct = middle终态 + last终态 − secondDelivery，均不得为负；两段派生库存都不计入
     * initialStock。见证顺序必须是 first→middle→last。</p>
     */
    public static KernelComposition composeChainForTest(CycleKernel first, CycleKernel middle, CycleKernel last,
            IAEItemStack firstProduct, IAEItemStack secondProduct, BigInteger maxFirst, BigInteger maxSecond,
            SearchBudget budget, ImProfile.Solve profile) throws InterruptedException {
        Objects.requireNonNull(first, "第一段循环核");
        Objects.requireNonNull(middle, "第二段循环核");
        Objects.requireNonNull(last, "第三段循环核");
        Objects.requireNonNull(firstProduct, "第一段中间物");
        Objects.requireNonNull(secondProduct, "第二段中间物");
        Objects.requireNonNull(budget, "搜索预算");
        IAEItemStack firstKey = RecursiveCraftingHelper.canon(firstProduct);
        IAEItemStack secondKey = RecursiveCraftingHelper.canon(secondProduct);
        String firstEncoded = StableOrder.keyOf(firstKey);
        String secondEncoded = StableOrder.keyOf(secondKey);
        if (first.status != CycleKernel.Status.READY || middle.status != CycleKernel.Status.READY
                || last.status != CycleKernel.Status.READY) {
            return rejected("链式合并要求三个循环核 READY");
        }
        if (maxFirst == null || maxFirst.signum() <= 0 || maxSecond == null || maxSecond.signum() <= 0) {
            return rejected("两段交付上限都必须为正整数");
        }
        if (!first.root.equals(firstKey)) {
            return rejected("firstProduct 必须是第一段核的根键: " + firstEncoded);
        }
        if (!middle.root.equals(secondKey)) {
            return rejected("secondProduct 必须是第二段核的根键: " + secondEncoded);
        }
        Set<String> firstMiddle = intersection(domainKeys(first.domain), domainKeys(middle.domain));
        if (firstMiddle.size() != 1 || !firstMiddle.contains(firstEncoded)) {
            return rejectedStructure("第一段与第二段资源域交集必须只有 firstProduct，实际 " + firstMiddle);
        }
        Set<String> middleLast = intersection(domainKeys(middle.domain), domainKeys(last.domain));
        if (middleLast.size() != 1 || !middleLast.contains(secondEncoded)) {
            return rejectedStructure("第二段与第三段资源域交集必须只有 secondProduct，实际 " + middleLast);
        }
        Set<String> firstLast = intersection(domainKeys(first.domain), domainKeys(last.domain));
        if (!firstLast.isEmpty()) {
            return rejectedStructure("第一段与第三段不得共享资源，实际 " + firstLast);
        }
        if (intersects(first.patterns, middle.patterns) || intersects(middle.patterns, last.patterns)
                || intersects(first.patterns, last.patterns)) {
            return rejectedStructure("链上存在共享主活动");
        }
        KernelComposition best = null;
        String firstFailure = null;
        BigInteger second = BigInteger.ONE;
        while (second.compareTo(maxSecond) <= 0) {
            budget.check();
            CycleKernel middleAtSecond = middle.withTarget(second);
            if (!sameStructure(middle, middleAtSecond)) {
                return rejectedStructure("第二段重建后结构发生变化（" + second + "）");
            }
            KernelComposition inner = composeLinked(first, middleAtSecond, firstKey, maxFirst, budget, profile);
            if (inner.status != Status.EXACT) {
                if (inner.failure != Failure.INFEASIBLE) {
                    return inner;
                }
                if (firstFailure == null) {
                    firstFailure = inner.reason;
                }
                second = second.add(BigInteger.ONE);
                continue;
            }
            BigInteger firstDelivery = inner.delivery;
            if (firstDelivery == null || inner.witness == null || inner.finalStock == null) {
                return rejected("内层组合缺少可信见证或交付量记录（" + second + "）");
            }
            BigInteger middleProduced = inner.finalStock.getOrDefault(secondKey, BigInteger.ZERO);
            if (middleProduced.compareTo(second) < 0) {
                if (firstFailure == null) {
                    firstFailure = "第二段中间物终态 " + middleProduced + " 少于交付量 " + second;
                }
                second = second.add(BigInteger.ONE);
                continue;
            }
            CycleKernel sink = last.withInitialBoundary(secondKey, stockWith(last, secondKey, second));
            if (!sameStructure(last, sink, Collections.singletonList(secondKey))) {
                return rejectedStructure("第三段重建后结构发生变化（" + second + "）");
            }
            int row = sink.keys.indexOf(secondKey);
            if (row < 0) {
                return rejectedStructure("第三段没有把中间物建成资源行（" + second + "）");
            }
            if (!sink.model().stockLimit(row).equals(second)) {
                return rejectedStructure("第三段边界库存上限与交付量不一致（" + second + "）");
            }
            KernelValue sinkValue = sink.evaluate(budget, profile);
            if (sinkValue.status != KernelValue.Status.EXACT_LOCAL) {
                return rejected("第三段在交付 " + second + " 下未闭合: " + sinkValue.reason);
            }
            if (sinkValue.witness == null || sinkValue.finalStock == null) {
                if (firstFailure == null) {
                    firstFailure = "第三段缺少可信见证（" + second + "）";
                }
                second = second.add(BigInteger.ONE);
                continue;
            }
            BigInteger sinkFinal = sinkValue.finalStock.getOrDefault(secondKey, BigInteger.ZERO);
            BigInteger used = second.subtract(sinkFinal);
            if (used.signum() < 0 || used.compareTo(second) > 0) {
                if (firstFailure == null) {
                    firstFailure = "第三段边界使用量越界（" + second + "）";
                }
                second = second.add(BigInteger.ONE);
                continue;
            }
            KernelComposition merged = merge(Part.of(inner), Part.of(sinkValue), secondEncoded);
            if (merged.status != Status.EXACT) {
                return merged;
            }
            BigInteger mergedFinal = middleProduced.add(sinkFinal).subtract(second);
            if (mergedFinal.signum() < 0) {
                if (firstFailure == null) {
                    firstFailure = "链接后第二段中间物终态为负（" + second + "）";
                }
                second = second.add(BigInteger.ONE);
                continue;
            }
            Map<IAEItemStack, BigInteger> initialStock = new LinkedHashMap<>(merged.initialStock);
            initialStock.remove(secondKey);
            BigInteger innerInitial = inner.initialStock.getOrDefault(secondKey, BigInteger.ZERO);
            if (innerInitial.signum() > 0) {
                initialStock.put(secondKey, innerInitial);
            }
            Map<IAEItemStack, BigInteger> finalStock = new LinkedHashMap<>(merged.finalStock);
            finalStock.remove(secondKey);
            if (mergedFinal.signum() > 0) {
                finalStock.put(secondKey, mergedFinal);
            }
            ScheduleWitness witness = new ScheduleWitness(merged.witness.steps, initialStock, finalStock);
            KernelComposition chain = merged.withShared(secondKey, null, null)
                    .withStocks(initialStock, finalStock, witness).withDeliveries(second, firstDelivery);
            if (best == null || compare(chain.objectives, best.objectives) < 0) {
                best = chain;
            }
            second = second.add(BigInteger.ONE);
        }
        if (best == null) {
            return rejectedInfeasible("没有可行的第二段交付: "
                    + (firstFailure == null ? "无候选" : firstFailure));
        }
        return best;
    }

    private static Set<String> intersection(Set<String> left, Set<String> right) {
        Set<String> result = new LinkedHashSet<>(left);
        result.retainAll(right);
        return result;
    }

    /** {@code composeShared} / {@code composeSharedBounded} 共用的形状校验；null 表示通过。 */
    private static KernelComposition validateSharedShape(CycleKernel left, CycleKernel right, IAEItemStack key,
            String encoded, BigInteger totalStock) {
        if (left.status != CycleKernel.Status.READY || right.status != CycleKernel.Status.READY) {
            return rejected("共享分配合并要求两侧循环核 READY").withShared(key, null, null);
        }
        if (totalStock == null || totalStock.signum() <= 0) {
            return rejected("共享库存总量必须为正整数").withShared(key, null, null);
        }
        if (!containsKey(left.domain, encoded) || !containsKey(right.domain, encoded)) {
            return rejected("共享键不在两侧资源域内: " + encoded).withShared(key, null, null);
        }
        BigInteger leftInitial = left.initialStock.getOrDefault(key, BigInteger.ZERO);
        BigInteger rightInitial = right.initialStock.getOrDefault(key, BigInteger.ZERO);
        if (leftInitial.add(rightInitial).compareTo(totalStock) != 0) {
            return rejected("两侧初始共享库存之和必须等于共享总量 " + totalStock + "，实际 "
                    + leftInitial.add(rightInitial)).withShared(key, null, null);
        }
        Set<String> intersection = new LinkedHashSet<>(domainKeys(left.domain));
        intersection.retainAll(domainKeys(right.domain));
        if (intersection.size() != 1 || !intersection.contains(encoded)) {
            return rejected("资源域交集必须恰好是共享键，实际 " + intersection).withShared(key, null, null);
        }
        if (intersects(left.patterns, right.patterns)) {
            return rejected("两个核共享同一个主活动").withShared(key, null, null);
        }
        return null;
    }

    /**
     * 带绝对误差界的单一共享资源近似分配（不再按库存总量全枚举）。
     *
     * <p>下界 L：两侧各给 totalStock（每侧都能用全部库存）求精确局部最优，取两侧阶段 0 目标之和。
     * 库存增加只会放宽来源供给（根键时需求与供给同步上移，缺料表达式与库存无关），任何真实分配
     * 都是该松弛的限制，所以 L 是两核组合阶段 0 目标的下界；它来自精确整数求解，不是 LP 值。</p>
     *
     * <p>上界 U：只在少量确定性候选分配上做 {@code composeShared} 同款 merge（0、totalStock、
     * totalStock/2，以及由两侧满库存真实 stockUse 推出的 split 及 ±1），取五段目标最优者作为可行值。
     * 任一候选未闭合即整体拒绝。{@code U == L} 时以精确证书标 EXACT、gap=0；否则标
     * {@link Status#BOUNDED_APPROXIMATE}，lowerBound=L、upperBound=U、gap=U−L，绝不当成全局最优。</p>
     */
    public static KernelComposition composeSharedBoundedForTest(CycleKernel left, CycleKernel right,
            IAEItemStack sharedKey, BigInteger totalStock, SearchBudget budget, ImProfile.Solve profile)
            throws InterruptedException {
        Objects.requireNonNull(left, "左侧循环核");
        Objects.requireNonNull(right, "右侧循环核");
        Objects.requireNonNull(sharedKey, "共享资源键");
        Objects.requireNonNull(budget, "搜索预算");
        IAEItemStack key = RecursiveCraftingHelper.canon(sharedKey);
        String encoded = StableOrder.keyOf(key);
        KernelComposition invalid = validateSharedShape(left, right, key, encoded, totalStock);
        if (invalid != null) {
            return invalid;
        }
        CycleKernel leftFull = left.withInitialStock(stockWith(left, key, totalStock));
        CycleKernel rightFull = right.withInitialStock(stockWith(right, key, totalStock));
        if (!sameStructure(left, leftFull) || !sameStructure(right, rightFull)) {
            return rejectedStructure("下界松弛重建后循环核结构发生变化").withShared(key, null, null);
        }
        KernelValue leftFullValue = leftFull.evaluate(budget, profile);
        KernelValue rightFullValue = rightFull.evaluate(budget, profile);
        if (leftFullValue.status != KernelValue.Status.EXACT_LOCAL
                || rightFullValue.status != KernelValue.Status.EXACT_LOCAL) {
            return rejected("下界松弛未闭合: " + unresolvedDetail(leftFullValue, rightFullValue))
                    .withShared(key, null, null);
        }
        BigInteger lower = leftFullValue.objectives.get(0).add(rightFullValue.objectives.get(0));
        List<BigInteger> splits = candidateSplits(leftFullValue, rightFullValue, key, totalStock);
        KernelComposition best = null;
        for (BigInteger share : splits) {
            budget.check();
            CycleKernel leftAllocated = left.withInitialStock(stockWith(left, key, share));
            CycleKernel rightAllocated = right.withInitialStock(stockWith(right, key, totalStock.subtract(share)));
            if (!sameStructure(left, leftAllocated) || !sameStructure(right, rightAllocated)) {
                return rejectedStructure("候选分配 " + share + " 后循环核结构发生变化")
                        .withShared(key, null, null);
            }
            KernelValue leftValue = leftAllocated.evaluate(budget, profile);
            KernelValue rightValue = rightAllocated.evaluate(budget, profile);
            if (leftValue.status != KernelValue.Status.EXACT_LOCAL
                    || rightValue.status != KernelValue.Status.EXACT_LOCAL) {
                return rejected("候选分配 " + share + " 未闭合: " + unresolvedDetail(leftValue, rightValue))
                        .withShared(key, null, null);
            }
            KernelComposition merged = merge(Part.of(leftValue), Part.of(rightValue), encoded);
            if (merged.status != Status.EXACT) {
                return merged.withShared(key, null, null);
            }
            if (merged.initialStock.getOrDefault(key, BigInteger.ZERO).compareTo(totalStock) != 0) {
                return rejected("合并后共享库存不等于总量 " + totalStock + "（分配 " + share + "）")
                        .withShared(key, null, null);
            }
            KernelComposition candidate = merged.withShared(key, share, totalStock.subtract(share));
            if (best == null || compare(candidate.objectives, best.objectives) < 0) {
                best = candidate;
            }
        }
        if (best == null) {
            return rejected("没有可用候选分配").withShared(key, null, null);
        }
        BigInteger upper = best.objectives.get(0);
        BigInteger gap = upper.subtract(lower);
        if (gap.signum() < 0) {
            return rejected("下界 " + lower + " 超过可行上界 " + upper + "，拒绝近似结果")
                    .withShared(key, null, null);
        }
        if (gap.signum() == 0) {
            return best.withBounds(Status.EXACT, upper, upper, BigInteger.ZERO);
        }
        return best.withBounds(Status.BOUNDED_APPROXIMATE, lower, upper, gap);
    }

    /** 确定性候选分配：两端点、中点、两侧满库存真实 stockUse 推出的 split 及 ±1，数量与库存总量无关。 */
    private static List<BigInteger> candidateSplits(KernelValue leftFull, KernelValue rightFull, IAEItemStack key,
            BigInteger totalStock) {
        Set<BigInteger> splits = new java.util.TreeSet<>();
        splits.add(BigInteger.ZERO);
        splits.add(totalStock);
        splits.add(totalStock.shiftRight(1));
        BigInteger leftUse = leftFull.stockUse(key);
        BigInteger rightUse = rightFull.stockUse(key);
        addSplit(splits, leftUse, totalStock);
        addSplit(splits, totalStock.subtract(rightUse), totalStock);
        addSplit(splits, leftUse.subtract(BigInteger.ONE), totalStock);
        addSplit(splits, leftUse.add(BigInteger.ONE), totalStock);
        addSplit(splits, totalStock.subtract(rightUse).subtract(BigInteger.ONE), totalStock);
        addSplit(splits, totalStock.subtract(rightUse).add(BigInteger.ONE), totalStock);
        return new ArrayList<>(splits);
    }

    private static void addSplit(Set<BigInteger> splits, BigInteger value, BigInteger totalStock) {
        if (value.signum() >= 0 && value.compareTo(totalStock) <= 0) {
            splits.add(value);
        }
    }

    private static Map<IAEItemStack, BigInteger> stockWith(CycleKernel kernel, IAEItemStack key,
            BigInteger amount) {
        Map<IAEItemStack, BigInteger> stock = new LinkedHashMap<>();
        for (IAEItemStack existing : kernel.domain) {
            BigInteger value = existing.equals(key) ? amount
                    : kernel.initialStock.getOrDefault(existing, BigInteger.ZERO);
            if (value.signum() > 0) {
                stock.put(existing, value);
            }
        }
        return stock;
    }

    private static boolean sameStructure(CycleKernel original, CycleKernel allocated) {
        return sameStructure(original, allocated, Collections.emptyList());
    }

    /** 重建后结构与原核一致（显式边界允许新增资源行，但主活动必须同一）。 */
    private static boolean sameStructure(CycleKernel original, CycleKernel allocated,
            List<IAEItemStack> extraKeys) {
        if (allocated.status != CycleKernel.Status.READY) {
            return false;
        }
        if (original.patterns.size() != allocated.patterns.size()) {
            return false;
        }
        for (int index = 0; index < original.patterns.size(); index++) {
            if (original.patterns.get(index) != allocated.patterns.get(index)) {
                return false;
            }
        }
        // 行序由构建器决定（用户键在前、内部原料在后），结构比较只看行集合与主活动同一性。
        Set<IAEItemStack> expected = new LinkedHashSet<>(original.keys);
        expected.addAll(extraKeys);
        return expected.equals(new LinkedHashSet<>(allocated.keys));
    }

    private static boolean containsKey(List<IAEItemStack> domain, String encoded) {
        for (IAEItemStack key : domain) {
            if (encoded.equals(StableOrder.keyOf(key))) {
                return true;
            }
        }
        return false;
    }

    private static String unresolvedDetail(KernelValue left, KernelValue right) {
        StringBuilder detail = new StringBuilder();
        if (left.status != KernelValue.Status.EXACT_LOCAL) {
            detail.append("左: ").append(left.reason);
        }
        if (right.status != KernelValue.Status.EXACT_LOCAL) {
            if (detail.length() > 0) {
                detail.append("；");
            }
            detail.append("右: ").append(right.reason);
        }
        return detail.toString();
    }

    private static int compare(List<BigInteger> first, List<BigInteger> second) {
        int shared = Math.min(first.size(), second.size());
        for (int index = 0; index < shared; index++) {
            int comparison = first.get(index).compareTo(second.get(index));
            if (comparison != 0) {
                return comparison;
            }
        }
        return Integer.compare(first.size(), second.size());
    }

    private static String signatureOf(KernelValue value) {
        StringBuilder signature = new StringBuilder();
        for (IAEItemStack key : value.domain) {
            signature.append(StableOrder.keyOf(key)).append('|');
        }
        return signature.toString();
    }

    private static KernelComposition merge(Part left, Part right) {
        return merge(left, right, null);
    }

    /**
     * 合并核心：{@code sharedKey == null} 时要求资源域完全不相交（独立合并，行为与旧版逐字一致）；
     * 非空时允许且仅允许该键重叠，其缺料与库存两侧相加，其余键仍按独立规则拼接。
     */
    private static KernelComposition merge(Part left, Part right, String sharedKey) {
        if (sharedKey == null) {
            String overlap = firstOverlap(left.domain, right.domain);
            if (overlap != null) {
                return rejected("两个核的资源域存在交集: " + overlap);
            }
        } else {
            Set<String> intersection = new LinkedHashSet<>(domainKeys(left.domain));
            intersection.retainAll(domainKeys(right.domain));
            if (intersection.size() != 1 || !intersection.contains(sharedKey)) {
                return rejected("资源域交集必须恰好是共享键 " + sharedKey + "，实际 " + intersection);
            }
        }
        Set<String> leftDomain = domainKeys(left.domain);
        Set<String> rightDomain = domainKeys(right.domain);
        String escape = witnessEscape(left.witness, leftDomain);
        if (escape == null) {
            escape = witnessEscape(right.witness, rightDomain);
        }
        if (escape != null) {
            return rejected("调度见证越出本核资源域: " + escape);
        }
        if (intersects(left.patterns(), right.patterns())) {
            return rejected("两个核共享同一个主活动");
        }
        if (left.objectives.size() != 5 || right.objectives.size() != 5) {
            return rejected("五段目标缺失，不能合并");
        }
        List<BigInteger> objectives = new ArrayList<>(5);
        objectives.add(left.objectives.get(0).add(right.objectives.get(0)));
        objectives.add(left.objectives.get(1).add(right.objectives.get(1)));
        objectives.add(left.objectives.get(2).add(right.objectives.get(2)));
        objectives.add(rankObjective(left, right));
        objectives.add(left.objectives.get(4).add(right.objectives.get(4)));

        List<IntegerPlan.Execution> executions = new ArrayList<>(left.executions);
        executions.addAll(right.executions);
        List<KernelValue.PatternCount> patternCounts = new ArrayList<>(left.patternCounts);
        patternCounts.addAll(right.patternCounts);

        Map<IAEItemStack, BigInteger> deficits = mergeAmounts(left.deficits, right.deficits, sharedKey);
        Map<IAEItemStack, BigInteger> initialStock = mergeAmounts(left.initialStock, right.initialStock, sharedKey);

        List<IAEItemStack> domain = new ArrayList<>(left.domain);
        domain.addAll(right.domain);
        domain = StableOrder.sortedKeys(new LinkedHashSet<>(domain));

        ScheduleWitness witness = null;
        String witnessFailure = null;
        Map<IAEItemStack, BigInteger> finalStock = null;
        if (left.witness != null && right.witness != null && left.finalStock != null && right.finalStock != null) {
            List<ScheduleWitness.Step> steps = new ArrayList<>(left.witness.steps);
            steps.addAll(right.witness.steps);
            finalStock = mergeAmounts(left.finalStock, right.finalStock, sharedKey);
            witness = new ScheduleWitness(steps, initialStock, finalStock);
        } else {
            witnessFailure = left.witnessFailure != null ? left.witnessFailure : right.witnessFailure;
            if (witnessFailure == null) {
                witnessFailure = "至少一侧缺少调度见证，合并见证缺失";
            }
        }
        BigInteger total = objectives.get(0);
        return new KernelComposition(Status.EXACT, null, objectives, executions, deficits, initialStock, finalStock,
                witness, witnessFailure, total, total, BigInteger.ZERO, domain, patternCounts,
                left.parts + right.parts, null, null, null, null, null, Failure.NONE);
    }

    /**
     * 阶段 3（样板秩）在全序下重新计算：合并后的样板集合先按 {@link StableOrder#sortedPatterns} 排序，
     * 再对每个主活动的执行次数加权。这样合并值与"四个活动放进同一原模型"的秩口径一致。
     */
    private static BigInteger rankObjective(Part left, Part right) {
        Map<ICraftingPatternDetails, BigInteger> counts = new LinkedHashMap<>();
        for (KernelValue.PatternCount count : left.patternCounts) {
            counts.merge(count.pattern, count.count, BigInteger::add);
        }
        for (KernelValue.PatternCount count : right.patternCounts) {
            counts.merge(count.pattern, count.count, BigInteger::add);
        }
        List<ICraftingPatternDetails> ordered = StableOrder.sortedPatterns(counts.keySet());
        BigInteger total = BigInteger.ZERO;
        for (int rank = 0; rank < ordered.size(); rank++) {
            BigInteger count = counts.get(ordered.get(rank));
            if (count != null && count.signum() != 0) {
                total = total.add(BigInteger.valueOf(rank).multiply(count));
            }
        }
        return total;
    }

    private static Map<IAEItemStack, BigInteger> mergeAmounts(Map<IAEItemStack, BigInteger> left,
            Map<IAEItemStack, BigInteger> right, String sharedKey) {
        Map<IAEItemStack, BigInteger> merged = new LinkedHashMap<>(left);
        for (Map.Entry<IAEItemStack, BigInteger> entry : right.entrySet()) {
            if (sharedKey != null && sharedKey.equals(StableOrder.keyOf(entry.getKey()))) {
                merged.merge(entry.getKey(), entry.getValue(), BigInteger::add);
            } else {
                merged.put(entry.getKey(), entry.getValue());
            }
        }
        return merged;
    }

    private static String firstOverlap(List<IAEItemStack> left, List<IAEItemStack> right) {
        Set<String> keys = domainKeys(left);
        for (IAEItemStack key : right) {
            String encoded = StableOrder.keyOf(key);
            if (keys.contains(encoded)) {
                return encoded;
            }
        }
        return null;
    }

    private static Set<String> domainKeys(List<IAEItemStack> domain) {
        Set<String> keys = new LinkedHashSet<>();
        for (IAEItemStack key : domain) {
            keys.add(StableOrder.keyOf(key));
        }
        return keys;
    }

    private static boolean intersects(List<ICraftingPatternDetails> left, List<ICraftingPatternDetails> right) {
        Set<ICraftingPatternDetails> seen = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        seen.addAll(left);
        for (ICraftingPatternDetails pattern : right) {
            if (seen.contains(pattern)) {
                return true;
            }
        }
        return false;
    }

    private static String witnessEscape(ScheduleWitness witness, Set<String> domain) {
        if (witness == null) {
            return null;
        }
        for (ScheduleWitness.Step step : witness.steps) {
            for (String key : stepKeys(step.execution)) {
                if (!domain.contains(key)) {
                    return key;
                }
            }
        }
        return null;
    }

    private static Set<String> stepKeys(IntegerPlan.Execution execution) {
        Set<String> keys = new LinkedHashSet<>();
        for (IAEItemStack input : RecipeMathematics.condensedInputs(execution.pattern, execution.variantInputs)
                .keySet()) {
            keys.add(StableOrder.keyOf(input));
        }
        for (IAEItemStack output : execution.pattern.getCondensedOutputs()) {
            if (output != null) {
                keys.add(StableOrder.keyOf(output));
            }
        }
        for (IAEItemStack returned : RecipeMathematics.returnsPerCraft(execution.pattern).keySet()) {
            keys.add(StableOrder.keyOf(returned));
        }
        return keys;
    }

    private static Map<IAEItemStack, BigInteger> immutable(Map<IAEItemStack, BigInteger> source) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        if (source == null) {
            return Collections.unmodifiableMap(result);
        }
        for (Map.Entry<IAEItemStack, BigInteger> entry : StableOrder.sortedEntries(source)) {
            if (entry.getValue() == null || entry.getValue().signum() == 0) {
                continue;
            }
            result.put(RecursiveCraftingHelper.canon(entry.getKey()), entry.getValue());
        }
        return Collections.unmodifiableMap(result);
    }

    private static List<IAEItemStack> immutableKeys(List<IAEItemStack> keys) {
        List<IAEItemStack> result = new ArrayList<>(keys.size());
        for (IAEItemStack key : keys) {
            result.add(RecursiveCraftingHelper.canon(key));
        }
        return Collections.unmodifiableList(result);
    }

    /** 合并工作的中性视图，便于两值合并与多值折叠复用同一逻辑。 */
    private static final class Part {
        final List<BigInteger> objectives;
        final List<IntegerPlan.Execution> executions;
        final Map<IAEItemStack, BigInteger> deficits;
        final Map<IAEItemStack, BigInteger> initialStock;
        final Map<IAEItemStack, BigInteger> finalStock;
        final ScheduleWitness witness;
        final String witnessFailure;
        final List<IAEItemStack> domain;
        final List<KernelValue.PatternCount> patternCounts;
        final int parts;

        private Part(List<BigInteger> objectives, List<IntegerPlan.Execution> executions,
                Map<IAEItemStack, BigInteger> deficits, Map<IAEItemStack, BigInteger> initialStock,
                Map<IAEItemStack, BigInteger> finalStock, ScheduleWitness witness, String witnessFailure,
                List<IAEItemStack> domain, List<KernelValue.PatternCount> patternCounts, int parts) {
            this.objectives = objectives;
            this.executions = executions;
            this.deficits = deficits;
            this.initialStock = initialStock;
            this.finalStock = finalStock;
            this.witness = witness;
            this.witnessFailure = witnessFailure;
            this.domain = domain;
            this.patternCounts = patternCounts;
            this.parts = parts;
        }

        static Part of(KernelValue value) {
            return new Part(value.objectives, value.executions, value.deficits, value.initialStock, value.finalStock,
                    value.witness, value.witnessFailure, value.domain, value.patternCounts, 1);
        }

        static Part of(KernelComposition composition) {
            return new Part(composition.objectives, composition.executions, composition.deficits,
                    composition.initialStock, composition.finalStock, composition.witness,
                    composition.witnessFailure, composition.domain, composition.patternCounts, composition.parts);
        }

        List<ICraftingPatternDetails> patterns() {
            List<ICraftingPatternDetails> patterns = new ArrayList<>(this.patternCounts.size());
            for (KernelValue.PatternCount count : this.patternCounts) {
                patterns.add(count.pattern);
            }
            return patterns;
        }
    }
}

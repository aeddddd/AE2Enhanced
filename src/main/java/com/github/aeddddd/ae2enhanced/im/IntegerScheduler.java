package com.github.aeddddd.ae2enhanced.im;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import appeng.api.storage.data.IAEItemStack;


/**
 * 从整数执行计数构造可启动见证，不把净流量平衡当作调度证明。
 * <p>fair 模式的 reserve（给其他净生产者留一份启动投入）在尝试开始时一次性聚合，执行完成时增量扣减，
 * 单步只做常数次键查找；每步成本不再随执行数线性增长。</p>
 */
final class IntegerScheduler {
    /** 单次尝试的最大步数；超出只保留已真实应用的前缀，不延长预算。 */
    private static final int STEP_LIMIT = 100000;
    private static final String STALLED = "IM 净流量计划缺少可启动调度";

    private IntegerScheduler() {
    }

    static Result schedule(NetworkPatternIndex patternIndex, List<IntegerPlan.Execution> executions,
            Map<IAEItemStack, BigInteger> stock, IAEItemStack rootKey, BigInteger target, SearchBudget budget)
            throws InterruptedException {
        return schedule(patternIndex, executions, stock, Collections.singletonMap(rootKey, target), budget);
    }

    /** 多需求根版本：每个目标键都必须按数量真实交付，任一未交付即整体失败。 */
    static Result schedule(NetworkPatternIndex patternIndex, List<IntegerPlan.Execution> executions,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> targets, SearchBudget budget)
            throws InterruptedException {
        return scheduleComplete(patternIndex, executions, stock, targets, budget, false);
    }

    /**
     * 部分见证版本：与 {@link #schedule} 使用相同的完整调度，失败时保留已真实应用的前缀。
     * 完整成功仍返回 {@code witness}（{@code partial=null}）；不支持完整证明时返回 {@code partial}
     * （{@code witness=null}）。预算取消/中断照常传播；前缀状态不安全时只返回普通失败，不伪造部分见证。
     */
    static Result schedulePartial(NetworkPatternIndex patternIndex, List<IntegerPlan.Execution> executions,
            Map<IAEItemStack, BigInteger> stock, IAEItemStack rootKey, BigInteger target, SearchBudget budget)
            throws InterruptedException {
        return schedulePartial(patternIndex, executions, stock, Collections.singletonMap(rootKey, target), budget);
    }

    static Result schedulePrefix(NetworkPatternIndex patternIndex, List<IntegerPlan.Execution> executions,
            Map<IAEItemStack, BigInteger> stock, IAEItemStack rootKey, BigInteger target, SearchBudget budget)
            throws InterruptedException {
        Model model = Model.of(executions);
        Map<IAEItemStack, BigInteger> targets = Collections.singletonMap(rootKey, target);
        Result bulk = attempt(patternIndex, model, stock, targets, budget, false, true);
        if (bulk.witness != null || bulk.partial != null && !bulk.partial.steps.isEmpty()) {
            return bulk;
        }
        Result fair = attempt(patternIndex, model, stock, targets, budget, true, true);
        if (fair.witness != null || fair.partial != null && !fair.partial.steps.isEmpty()) {
            return fair;
        }
        return betterPartial(bulk, fair);
    }

    /** 多需求根的部分见证版本；选择规则见 {@link #betterPartial}。 */
    static Result schedulePartial(NetworkPatternIndex patternIndex, List<IntegerPlan.Execution> executions,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> targets, SearchBudget budget)
            throws InterruptedException {
        return scheduleComplete(patternIndex, executions, stock, targets, budget, true);
    }

    private static Result scheduleComplete(NetworkPatternIndex index, List<IntegerPlan.Execution> executions,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> targets, SearchBudget budget,
            boolean capturePartial) throws InterruptedException {
        Model model = Model.of(executions);
        Result bulk = attempt(index, model, stock, targets, budget, false, capturePartial);
        if (bulk.witness != null) {
            return bulk;
        }
        if (executions.stream().anyMatch(x -> x.count.compareTo(BigInteger.valueOf(10000)) >= 0)) {
            Result turns = TurnoverScheduler.tryOrder(index, executions, model.inputs, model.netChanges,
                    stock, targets, budget);
            if (turns != null) return turns;
        }
        Result fair = attempt(index, model, stock, targets, budget, true, capturePartial);
        if (fair.witness != null) {
            return fair;
        }
        if (bulk.blocked != null && budget.canEnterNode()
                && model.inputConsumers.values().stream().anyMatch(count -> count > 1)) {
            Result repaired = new Repair(index, model, stock, targets, budget).search();
            if (repaired != null && repaired.witness != null) return repaired;
        }
        return capturePartial ? betterPartial(bulk, fair) : fair;
    }

    private static Result attempt(NetworkPatternIndex patternIndex, Model model, Map<IAEItemStack, BigInteger> stock,
            Map<IAEItemStack, BigInteger> targets, SearchBudget budget, boolean fair, boolean capturePartial)
            throws InterruptedException {
        List<IntegerPlan.Execution> executions = model.executions;
        Map<IAEItemStack, BigInteger> network = positiveCopy(stock);
        Map<IAEItemStack, BigInteger> crafted = new LinkedHashMap<>();
        Map<IAEItemStack, BigInteger> used = new LinkedHashMap<>();
        Map<IAEItemStack, BigInteger> emissions = new LinkedHashMap<>();
        BigInteger[] remaining = new BigInteger[executions.size()];
        for (int executionIndex = 0; executionIndex < executions.size(); executionIndex++) {
            remaining[executionIndex] = executions.get(executionIndex).count;
        }
        Map<IAEItemStack, BigInteger> reserve = fair ? reserveTotals(model) : null;
        List<ScheduleWitness.Step> steps = new ArrayList<>();
        // 只等第一个不足的输入。该键的可用量增加前，重复检查其他输入不会让样板可执行。
        BitSet ready = new BitSet(executions.size());
        ready.set(0, executions.size());
        Map<IAEItemStack, List<Integer>> waiting = new HashMap<>();
        int unfinished = executions.size();
        int nextRepeatCheck = 64;
        BigInteger fairBatch = BigInteger.ONE;
        boolean progress = true;
        while (progress) {
            budget.check();
            progress = false;
            int active = unfinished;
            int progressed = 0;
            // 保持原来的倒序扫描。唤醒已扫过的高下标只会在下一轮生效。
            for (int executionIndex = ready.length() - 1; executionIndex >= 0;
                    executionIndex = ready.previousSetBit(executionIndex - 1)) {
                IntegerPlan.Execution execution = executions.get(executionIndex);
                BigInteger cap = remaining[executionIndex];
                for (Map.Entry<IAEItemStack, Long> input : model.inputs.get(executionIndex).entrySet()) {
                    IAEItemStack key = input.getKey();
                    if (patternIndex.canEmit(key)) {
                        continue;
                    }
                    if (fair && model.inputConsumers.getOrDefault(key, 0) > 1) {
                        cap = cap.min(fairBatch);
                    }
                    BigInteger available = available(network, crafted, key);
                    if (fair && model.netChanges.get(executionIndex).getOrDefault(key, BigInteger.ZERO).signum() <= 0) {
                        // 自身净产<=0 时不可能进入聚合，取预聚合值即等价于旧实现的“排除自身”。
                        available = available.subtract(reserve.getOrDefault(key, BigInteger.ZERO))
                                .max(BigInteger.ZERO);
                    }
                    cap = batchLimit(cap, available, input.getValue(), model.netChanges.get(executionIndex)
                            .getOrDefault(key, BigInteger.ZERO));
                    if (cap.signum() == 0) {
                        ready.clear(executionIndex);
                        waiting.computeIfAbsent(key, ignored -> new ArrayList<>()).add(executionIndex);
                        break;
                    }
                }
                if (cap.signum() == 0) {
                    continue;
                }
                try {
                    apply(patternIndex, execution, cap, model.inputs.get(executionIndex),
                            model.returns.get(executionIndex), model.netChanges.get(executionIndex), network, crafted,
                            used, emissions);
                } catch (ArithmeticException e) {
                    if (capturePartial) {
                        return failure("IM 调度前缀状态不可恢复: " + e.getMessage());
                    }
                    throw e;
                }
                remaining[executionIndex] = remaining[executionIndex].subtract(cap);
                if (remaining[executionIndex].signum() == 0) {
                    ready.clear(executionIndex);
                    unfinished--;
                    if (fair) {
                        retireReserve(model, reserve, executionIndex);
                    }
                }
                // 净增键包含共产、返还和全部 reserve 释放键。被唤醒者仍按实时前缀库存复核。
                if (!waiting.isEmpty()) {
                    for (Map.Entry<IAEItemStack, BigInteger> change : model.netChanges.get(executionIndex).entrySet()) {
                        if (change.getValue().signum() <= 0) continue;
                        List<Integer> blocked = waiting.remove(change.getKey());
                        if (blocked != null) {
                            for (int consumer : blocked) ready.set(consumer);
                        }
                    }
                }
                steps.add(new ScheduleWitness.Step(execution, cap));
                progress = true;
                progressed++;
                if (unfinished > 1 && steps.size() >= nextRepeatCheck && steps.size() >= unfinished) {
                    // 检查成本与后缀长度成正比。交错采样，避免只在同一轮的中间检查。
                    nextRepeatCheck = steps.size() + unfinished + 1;
                    if (repeatTail(patternIndex, model, steps, unfinished, remaining, network, crafted, used,
                            targets, budget)) {
                        return finish(patternIndex, stock, targets, steps, remaining, executions, network, crafted,
                                used, emissions, capturePartial);
                    }
                }
                if (steps.size() > STEP_LIMIT) {
                    return failure("IM 调度步数预算耗尽",
                            capturePartial ? partial(steps, remaining, executions, network, crafted, used, emissions,
                                    targets, "IM 调度步数预算耗尽") : null);
                }
                if ((steps.size() & 15) == 0) {
                    budget.check();
                }
            }
            if (fair && !progress && fairBatch.compareTo(BigInteger.ONE) > 0) {
                fairBatch = BigInteger.ONE;
                progress = true;
            } else if (fair && active > 0 && progressed == active) {
                fairBatch = fairBatch.shiftLeft(1);
            } else if (fair && progressed < active) {
                fairBatch = BigInteger.ONE;
            }
        }
        for (BigInteger count : remaining) {
            if (count.signum() != 0) {
                String blocked = blockedInputs(patternIndex, model, remaining, network, crafted, reserve);
                return new Result(null, capturePartial ? partial(steps, remaining, executions, network, crafted,
                        used, emissions, targets, STALLED) : null, Collections.emptyMap(), Collections.emptyMap(),
                        STALLED, blocked);
            }
        }
        return finish(patternIndex, stock, targets, steps, remaining, executions, network, crafted, used, emissions,
                capturePartial);
    }

    private static BigInteger batchLimit(BigInteger cap, BigInteger available, long amount, BigInteger net) {
        BigInteger gross = BigInteger.valueOf(amount);
        if (available.compareTo(gross) < 0) return BigInteger.ZERO;
        if (net.signum() >= 0) return cap;
        // 第一批需要全部投入，其后每批只需补足净消耗。
        BigInteger loss = net.negate();
        return cap.min(loss.equals(gross) ? available.divide(gross)
                : available.subtract(gross).divide(loss).add(BigInteger.ONE));
    }

    /** 只压缩能直接完成全部剩余执行的整轮；证明失败不改变库存和部分见证。 */
    private static boolean repeatTail(NetworkPatternIndex index, Model model, List<ScheduleWitness.Step> steps,
            int width, BigInteger[] remaining, Map<IAEItemStack, BigInteger> network,
            Map<IAEItemStack, BigInteger> crafted, Map<IAEItemStack, BigInteger> used,
            Map<IAEItemStack, BigInteger> targets, SearchBudget budget) throws InterruptedException {
        int start = steps.size() - width;
        BitSet seen = new BitSet();
        BigInteger rounds = BigInteger.ZERO;
        for (int j = start; j < steps.size(); j++) {
            if ((j & 63) == 0) budget.check();
            int slot = model.slotOf(steps.get(j).execution);
            if (seen.get(slot) || remaining[slot].signum() == 0) return false;
            seen.set(slot);
            rounds = rounds.gcd(remaining[slot]);
            if (rounds.equals(BigInteger.ONE)) return false;
        }
        // 末轮不满批时，按剩余次数的公约数重新取整轮，而不是要求能整除上一次投料量。
        if (steps.size() + width > STEP_LIMIT) return false;
        List<ScheduleWitness.Step> tail = new ArrayList<>(width);
        Map<IAEItemStack, BigInteger> delta = new HashMap<>();
        Map<IAEItemStack, BigInteger> minimum = new HashMap<>();
        Map<IAEItemStack, BigInteger> draws = new HashMap<>();
        for (int j = start; j < steps.size(); j++) {
            if ((j & 63) == 0) budget.check();
            ScheduleWitness.Step step = steps.get(j);
            int slot = model.slotOf(step.execution);
            BigInteger count = remaining[slot].divide(rounds);
            tail.add(j == start ? new ScheduleWitness.Step(step.execution, count, width, rounds)
                    : new ScheduleWitness.Step(step.execution, count));
            Map<IAEItemStack, BigInteger> changes = model.netChanges.get(slot);
            for (Map.Entry<IAEItemStack, Long> input : model.inputs.get(slot).entrySet()) {
                IAEItemStack key = input.getKey();
                // 与 apply 一致：自返还只需首套毛投入和其后的净损耗。
                BigInteger loss = changes.get(key).negate().max(BigInteger.ZERO);
                BigInteger draw = BigInteger.valueOf(input.getValue()).add(loss.multiply(count.subtract(BigInteger.ONE)));
                draws.merge(key, draw, BigInteger::add);
                minimum.merge(key, draw.subtract(delta.getOrDefault(key, BigInteger.ZERO)), BigInteger::max);
            }
            for (Map.Entry<IAEItemStack, BigInteger> change : changes.entrySet()) {
                if (index.canEmit(change.getKey())) return false;
                delta.merge(change.getKey(), change.getValue().multiply(count), BigInteger::add);
            }
        }
        // 每个前缀库存是轮号的仿射函数；净耗键在末轮最紧，其余键在首轮最紧。
        for (Map.Entry<IAEItemStack, BigInteger> need : minimum.entrySet()) {
            IAEItemStack key = need.getKey();
            BigInteger shift = delta.get(key).min(BigInteger.ZERO).multiply(rounds.subtract(BigInteger.ONE));
            if (available(network, crafted, key).add(shift).compareTo(need.getValue()) < 0) return false;
        }
        Map<IAEItemStack, BigInteger> extracted = new HashMap<>();
        Map<IAEItemStack, BigInteger> produced = new HashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> change : delta.entrySet()) {
            IAEItemStack key = change.getKey();
            BigInteger take = network.getOrDefault(key, BigInteger.ZERO)
                    .min(draws.getOrDefault(key, BigInteger.ZERO).multiply(rounds));
            if (take.signum() > 0) extracted.put(key, take);
            produced.put(key, crafted.getOrDefault(key, BigInteger.ZERO).add(take).add(change.getValue().multiply(rounds)));
        }
        for (Map.Entry<IAEItemStack, BigInteger> target : targets.entrySet()) {
            if (produced.getOrDefault(target.getKey(), crafted.getOrDefault(target.getKey(), BigInteger.ZERO))
                    .compareTo(target.getValue()) < 0) return false;
        }
        extracted.forEach((key, amount) -> {
            network.merge(key, amount.negate(), BigInteger::add);
            used.merge(key, amount, BigInteger::add);
        });
        crafted.putAll(produced);
        for (int i = seen.nextSetBit(0); i >= 0; i = seen.nextSetBit(i + 1)) remaining[i] = BigInteger.ZERO;
        steps.addAll(tail);
        return true;
    }

    /** 只保留前几个受阻样板。库存、预留分别报告，不把临时等待当作整单缺料。 */
    private static String blockedInputs(NetworkPatternIndex index, Model model, BigInteger[] remaining,
            Map<IAEItemStack, BigInteger> network, Map<IAEItemStack, BigInteger> crafted,
            Map<IAEItemStack, BigInteger> reserve) {
        StringBuilder detail = new StringBuilder();
        int reported = 0;
        for (int i = 0; i < remaining.length && reported < 4; i++) {
            if (remaining[i].signum() == 0) continue;
            for (Map.Entry<IAEItemStack, Long> input : model.inputs.get(i).entrySet()) {
                IAEItemStack key = input.getKey();
                if (index.canEmit(key)) continue;
                BigInteger have = available(network, crafted, key);
                BigInteger held = reserve == null || model.netChanges.get(i).get(key).signum() > 0
                        ? BigInteger.ZERO : reserve.getOrDefault(key, BigInteger.ZERO);
                if (have.subtract(held).compareTo(BigInteger.valueOf(input.getValue())) >= 0) continue;
                detail.append(" [#").append(i).append(' ')
                        .append(StableOrder.keyOf(model.executions.get(i).pattern.getPrimaryOutput()))
                        .append(" 剩余=").append(remaining[i]).append(" 输入=").append(StableOrder.keyOf(key))
                        .append(" 需要=").append(input.getValue()).append(" 可用=").append(have)
                        .append(" 预留=").append(held).append(']');
                reported++;
                break;
            }
        }
        return detail.toString();
    }

    /**
     * 只在两个贪心顺序都未完成时搜索。搜索用净变化做可逆增量，完整路径必须用原始库存和
     * apply 重新核算实际提取/发射并验证所有根。失败分支不写入见证和前缀。
     */
    private static final class Repair {
        private final NetworkPatternIndex index;
        private final Model model;
        private final Map<IAEItemStack, BigInteger> stock;
        private final Map<IAEItemStack, BigInteger> targets;
        private final SearchBudget budget;
        private final Map<IAEItemStack, BigInteger> available;
        private final BigInteger[] remaining;
        private final boolean[] contested;
        private final ArrayDeque<Choice> path = new ArrayDeque<>();
        private int unfinished;
        private int probes;

        Repair(NetworkPatternIndex index, Model model, Map<IAEItemStack, BigInteger> stock,
                Map<IAEItemStack, BigInteger> targets, SearchBudget budget) {
            this.index = index;
            this.model = model;
            this.stock = stock;
            this.targets = targets;
            this.budget = budget;
            this.available = positiveCopy(stock);
            unfinished = model.executions.size();
            remaining = new BigInteger[unfinished];
            contested = new boolean[unfinished];
        }

        Result search() throws InterruptedException {
            // 任意顺序的终态净量相同。明显缺料时不把节点预算耗在无解排列上。
            Map<IAEItemStack, BigInteger> balance = new HashMap<>();
            for (int i = 0; i < remaining.length; i++) {
                if ((i & 63) == 0) budget.check();
                remaining[i] = model.executions.get(i).count;
                for (Map.Entry<IAEItemStack, BigInteger> change : model.netChanges.get(i).entrySet()) {
                    IAEItemStack key = change.getKey();
                    if (index.canEmit(key)) continue;
                    balance.merge(key, change.getValue().multiply(remaining[i]), BigInteger::add);
                    if (change.getValue().signum() < 0 && model.inputConsumers.getOrDefault(key, 0) > 1) {
                        contested[i] = true;
                    }
                }
            }
            for (Map.Entry<IAEItemStack, BigInteger> entry : balance.entrySet()) {
                if (entry.getValue().add(available.getOrDefault(entry.getKey(), BigInteger.ZERO)).signum() < 0) {
                    return null;
                }
            }
            // 忽略其他活动的消耗，算出给定向量中每列可执行次数的上界。仅在收敛后排除。
            Map<IAEItemStack, BigInteger> optimistic = new HashMap<>(available);
            BigInteger[] credit = new BigInteger[remaining.length];
            Arrays.fill(credit, BigInteger.ZERO);
            for (int round = 0; round < 16; round++) {
                budget.check();
                boolean increased = false, complete = true;
                for (int i = 0; i < credit.length; i++) {
                    if ((i & 31) == 0) budget.check();
                    BigInteger limit = remaining[i];
                    if (credit[i].equals(limit)) continue;
                    for (Map.Entry<IAEItemStack, Long> input : model.inputs.get(i).entrySet()) {
                        IAEItemStack key = input.getKey();
                        if (index.canEmit(key)) continue;
                        limit = batchLimit(limit, optimistic.getOrDefault(key, BigInteger.ZERO), input.getValue(),
                                model.netChanges.get(i).getOrDefault(key, BigInteger.ZERO));
                        if (limit.signum() == 0) break;
                    }
                    if (!limit.equals(remaining[i])) complete = false;
                    BigInteger delta = limit.subtract(credit[i]);
                    if (delta.signum() <= 0) continue;
                    increased = true;
                    credit[i] = limit;
                    for (Map.Entry<IAEItemStack, BigInteger> e : model.netChanges.get(i).entrySet())
                        if (e.getValue().signum() > 0)
                            optimistic.merge(e.getKey(), e.getValue().multiply(delta), BigInteger::add);
                }
                if (complete) break;
                if (!increased) return null;
            }
            Choice previous = null;
            while (true) {
                budget.check();
                if (unfinished == 0) {
                    Result result = replay();
                    if (result.witness != null) return result;
                }
                if (!budget.canEnterNode()) return null;
                Choice next = unfinished == 0 || path.size() >= STEP_LIMIT ? null : nextChoice(previous);
                if (next == null) {
                    if (path.isEmpty() || probes >= MAX_PROBES) return null;
                    previous = path.removeLast();
                    if (remaining[previous.slot].signum() == 0) unfinished++;
                    move(previous.slot, previous.count.negate());
                } else {
                    budget.enterNode();
                    path.addLast(next);
                    move(next.slot, next.count);
                    if (remaining[next.slot].signum() == 0) unfinished--;
                    previous = null;
                }
            }
        }

        // 节点以外另限广图上的扫描工作量。栈上每层只存一个选择，不复制库存、执行表或候选集。
        private static final int MAX_PROBES = 2000000;

        private Choice nextChoice(Choice previous) throws InterruptedException {
            if (previous != null && !contested[previous.slot]) return null;
            int start = previous == null ? 0 : previous.slot + 1;
            boolean single = previous != null && previous.single;
            Choice choice = scan(start, single);
            if (choice != null || previous == null || single || probes >= MAX_PROBES) return choice;
            // 尝试过所有大批量选择后允许逐件交错，跳过与大批量相同的选择。
            return scan(0, true);
        }

        private Choice scan(int start, boolean single) throws InterruptedException {
            Choice first = null;
            for (int i = start; i < remaining.length; i++) {
                if (++probes >= MAX_PROBES) return null;
                if ((probes & 255) == 0) budget.check();
                if (remaining[i].signum() == 0 || first != null && contested[i]) continue;
                BigInteger cap = remaining[i];
                for (Map.Entry<IAEItemStack, Long> input : model.inputs.get(i).entrySet()) {
                    IAEItemStack key = input.getKey();
                    if (index.canEmit(key)) continue;
                    cap = batchLimit(cap, available.getOrDefault(key, BigInteger.ZERO), input.getValue(),
                            model.netChanges.get(i).get(key));
                    if (cap.signum() == 0) break;
                }
                if (cap.signum() == 0 || single && cap.equals(BigInteger.ONE)) continue;
                // 不净耗共享投入的批次不会妨碍其他执行，优先推进自产、等量返还和上游补给。
                if (!contested[i]) return new Choice(i, cap);
                if (single) return new Choice(i, BigInteger.ONE, true);
                first = new Choice(i, cap);
            }
            return first;
        }

        private void move(int slot, BigInteger count) {
            remaining[slot] = remaining[slot].subtract(count);
            for (Map.Entry<IAEItemStack, BigInteger> change : model.netChanges.get(slot).entrySet()) {
                if (!index.canEmit(change.getKey())) {
                    available.merge(change.getKey(), change.getValue().multiply(count), BigInteger::add);
                }
            }
        }

        private Result replay() throws InterruptedException {
            Map<IAEItemStack, BigInteger> network = positiveCopy(stock);
            Map<IAEItemStack, BigInteger> crafted = new LinkedHashMap<>();
            Map<IAEItemStack, BigInteger> used = new LinkedHashMap<>();
            Map<IAEItemStack, BigInteger> emissions = new LinkedHashMap<>();
            List<ScheduleWitness.Step> steps = new ArrayList<>(path.size());
            for (Choice choice : path) {
                if ((steps.size() & 15) == 0) budget.check();
                int i = choice.slot;
                IntegerPlan.Execution execution = model.executions.get(i);
                apply(index, execution, choice.count, model.inputs.get(i), model.returns.get(i),
                        model.netChanges.get(i), network, crafted, used, emissions);
                steps.add(new ScheduleWitness.Step(execution, choice.count));
            }
            return finish(index, stock, targets, steps, remaining, model.executions, network, crafted, used,
                    emissions, false);
        }

        private static final class Choice {
            final int slot;
            final BigInteger count;
            final boolean single;

            Choice(int slot, BigInteger count) {
                this(slot, count, false);
            }

            Choice(int slot, BigInteger count, boolean single) {
                this.slot = slot;
                this.count = count;
                this.single = single;
            }
        }
    }

    private static Result finish(NetworkPatternIndex patternIndex, Map<IAEItemStack, BigInteger> stock,
            Map<IAEItemStack, BigInteger> targets, List<ScheduleWitness.Step> steps, BigInteger[] remaining,
            List<IntegerPlan.Execution> executions, Map<IAEItemStack, BigInteger> network,
            Map<IAEItemStack, BigInteger> crafted, Map<IAEItemStack, BigInteger> used,
            Map<IAEItemStack, BigInteger> emissions, boolean capturePartial) {
        for (Map.Entry<IAEItemStack, BigInteger> entry : targets.entrySet()) {
            IAEItemStack rootKey = RecursiveCraftingHelper.canon(entry.getKey());
            BigInteger target = entry.getValue();
            if (crafted.getOrDefault(rootKey, BigInteger.ZERO).compareTo(target) >= 0) {
                continue;
            }
            if (patternIndex.canEmit(rootKey)) {
                emissions.merge(rootKey, target, BigInteger::add);
            } else {
                String reason = "IM 调度终态未交付完整根义务: " + rootKey;
                return failure(reason,
                        capturePartial ? partial(steps, remaining, executions, network, crafted, used, emissions,
                                targets, reason) : null);
            }
        }
        Map<IAEItemStack, BigInteger> finalStock = finalStock(network, crafted);
        return new Result(new ScheduleWitness(steps, stock, finalStock), used, emissions, null);
    }

    /** 为已取得受阻前缀的固定候选独立尝试周转调度，不修改前缀。 */
    static Result turns(NetworkPatternIndex ix, List<IntegerPlan.Execution> jobs, Map<IAEItemStack, BigInteger> stock,
            IAEItemStack key, BigInteger target, SearchBudget budget) throws InterruptedException {
        Model model = Model.of(jobs);
        return TurnoverScheduler.tryOrder(
                ix, jobs, model.inputs, model.netChanges, stock, Collections.singletonMap(key, target), budget);
    }
    // 诊断用：全部操作能跑完但会耗掉留种，只记录从原库存重放通过的安全前缀。
    static Partial beforeLoss(NetworkPatternIndex index, List<IntegerPlan.Execution> jobs,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> targets,
            Map<IAEItemStack, BigInteger> keep, ScheduleWitness trace, SearchBudget budget)
            throws InterruptedException {
        Model m = Model.of(jobs);
        Map<IAEItemStack, BigInteger> network = positiveCopy(stock), crafted = new LinkedHashMap<>(),
                                      used = new LinkedHashMap<>(), emitted = new LinkedHashMap<>();
        List<ScheduleWitness.Step> steps = new ArrayList<>();
        BigInteger[] left = new BigInteger[jobs.size()];
        for (int i = 0; i < left.length; i++) left[i] = jobs.get(i).count;
        for (ScheduleWitness.Step step : trace.steps) {
            budget.check();
            if (step.roundSize != 1 || !step.repetitions.equals(BigInteger.ONE)) break;
            int j = m.slotOf(step.execution);
            BigInteger count = step.count;
            for (IAEItemStack k : keep.keySet()) {
                BigInteger loss = m.netChanges.get(j).getOrDefault(k, BigInteger.ZERO).negate();
                if (loss.signum() <= 0) continue;
                BigInteger spare = available(network, crafted, k).subtract(keep.get(k));
                count = count.min(spare.divide(loss));
            }
            if (count.signum() <= 0) break;
            apply(index, step.execution, count, m.inputs.get(j), m.returns.get(j), m.netChanges.get(j), network,
                    crafted, used, emitted);
            left[j] = left[j].subtract(count);
            steps.add(new ScheduleWitness.Step(step.execution, count));
            if (count.compareTo(step.count) < 0) break;
        }
        Partial p = partial(steps, left, jobs, network, crafted, used, emitted, targets, "期末留种不足");
        return verifyPartial(index, jobs, stock, targets, p, budget) == null ? p : null;
    }

    /**
     * 与本次调度无关的只读预计算：输入/返还/净变化、共享输入计数和 reserve 份额。
     * 只在一次调度入口构造一次，供 bulk 与 fair 两次尝试以及部分见证重放共用。
     */
    private static final class Model {
        final List<IntegerPlan.Execution> executions;
        private Map<IntegerPlan.Execution, Integer> slots;

        int slotOf(IntegerPlan.Execution execution) {
            if (slots == null) {
                slots = new IdentityHashMap<>();
                for (int i = 0; i < executions.size(); i++) slots.put(executions.get(i), i);
            }
            return slots.get(execution);
        }
        final List<Map<IAEItemStack, Long>> inputs;
        final List<Map<IAEItemStack, Long>> returns;
        final List<Map<IAEItemStack, BigInteger>> netChanges;
        /** 每个执行对 reserve 聚合的贡献：自身净产该键>0 且自身也消耗该键时，贡献一份启动投入。 */
        final List<Map<IAEItemStack, BigInteger>> reserveShares;
        final Map<IAEItemStack, Integer> inputConsumers;

        private Model(List<IntegerPlan.Execution> executions, List<Map<IAEItemStack, Long>> inputs,
                List<Map<IAEItemStack, Long>> returns, List<Map<IAEItemStack, BigInteger>> netChanges,
                List<Map<IAEItemStack, BigInteger>> reserveShares, Map<IAEItemStack, Integer> inputConsumers) {
            this.executions = executions;
            this.inputs = inputs;
            this.returns = returns;
            this.netChanges = netChanges;
            this.reserveShares = reserveShares;
            this.inputConsumers = inputConsumers;
        }

        static Model of(List<IntegerPlan.Execution> executions) {
            List<Map<IAEItemStack, Long>> inputs = new ArrayList<>();
            List<Map<IAEItemStack, Long>> returns = new ArrayList<>();
            List<Map<IAEItemStack, BigInteger>> netChanges = new ArrayList<>();
            List<Map<IAEItemStack, BigInteger>> reserveShares = new ArrayList<>();
            Map<IAEItemStack, Integer> inputConsumers = new LinkedHashMap<>();
            for (IntegerPlan.Execution execution : executions) {
                Map<IAEItemStack, Long> executionInputs = RecipeMathematics.condensedInputs(execution.pattern,
                        execution.variantInputs);
                Map<IAEItemStack, Long> executionReturns = RecipeMathematics.returnsPerCraft(execution.pattern);
                Map<IAEItemStack, BigInteger> net = netChange(execution, executionInputs, executionReturns);
                Map<IAEItemStack, BigInteger> shares = new LinkedHashMap<>();
                for (Map.Entry<IAEItemStack, Long> input : executionInputs.entrySet()) {
                    inputConsumers.merge(input.getKey(), 1, Integer::sum);
                    if (net.getOrDefault(input.getKey(), BigInteger.ZERO).signum() > 0) {
                        shares.put(input.getKey(), BigInteger.valueOf(input.getValue()));
                    }
                }
                inputs.add(executionInputs);
                returns.add(executionReturns);
                netChanges.add(net);
                reserveShares.add(shares);
            }
            return new Model(executions, inputs, returns, netChanges, reserveShares, inputConsumers);
        }
    }

    /** 起始 reserve：所有执行都未完成时的聚合份额；每次执行完成时按 {@link #retireReserve} 增量扣减。 */
    private static Map<IAEItemStack, BigInteger> reserveTotals(Model model) {
        Map<IAEItemStack, BigInteger> totals = new LinkedHashMap<>();
        for (Map<IAEItemStack, BigInteger> shares : model.reserveShares) {
            for (Map.Entry<IAEItemStack, BigInteger> share : shares.entrySet()) {
                totals.merge(share.getKey(), share.getValue(), BigInteger::add);
            }
        }
        return totals;
    }

    /** 执行刚完成：从聚合 reserve 中扣掉它自己的那份启动投入，保持“给其他净生产者留一份”的语义。 */
    private static void retireReserve(Model model, Map<IAEItemStack, BigInteger> reserve, int index) {
        for (Map.Entry<IAEItemStack, BigInteger> share : model.reserveShares.get(index).entrySet()) {
            BigInteger next = reserve.getOrDefault(share.getKey(), BigInteger.ZERO).subtract(share.getValue());
            if (next.signum() == 0) {
                reserve.remove(share.getKey());
            } else {
                reserve.put(share.getKey(), next);
            }
        }
    }

    private static void apply(NetworkPatternIndex patternIndex, IntegerPlan.Execution execution, BigInteger cap,
            Map<IAEItemStack, Long> inputs, Map<IAEItemStack, Long> returns,
            Map<IAEItemStack, BigInteger> netChanges, Map<IAEItemStack, BigInteger> network,
            Map<IAEItemStack, BigInteger> crafted, Map<IAEItemStack, BigInteger> used,
            Map<IAEItemStack, BigInteger> emissions) {
        for (Map.Entry<IAEItemStack, Long> input : inputs.entrySet()) {
            IAEItemStack key = input.getKey();
            BigInteger gross = BigInteger.valueOf(input.getValue()).multiply(cap);
            if (patternIndex.canEmit(key)) {
                BigInteger fromStock = network.getOrDefault(key, BigInteger.ZERO).min(gross);
                if (fromStock.signum() > 0) {
                    network.merge(key, fromStock.negate(), BigInteger::add);
                    used.merge(key, fromStock, BigInteger::add);
                }
                emissions.merge(key, gross.subtract(fromStock), BigInteger::add);
                continue;
            }
            BigInteger perCraft = BigInteger.valueOf(input.getValue());
            BigInteger selfProduced = perCraft.add(netChanges.getOrDefault(key, BigInteger.ZERO));
            if (selfProduced.signum() > 0) {
                BigInteger consume;
                BigInteger credit;
                if (selfProduced.compareTo(perCraft) >= 0) {
                    consume = perCraft;
                    credit = perCraft.add(selfProduced.subtract(perCraft).multiply(cap));
                } else {
                    BigInteger rate = perCraft.subtract(selfProduced);
                    consume = perCraft.add(rate.multiply(cap.subtract(BigInteger.ONE)));
                    credit = selfProduced;
                }
                consume(key, consume, network, crafted, used);
                crafted.merge(key, credit, BigInteger::add);
            } else {
                consume(key, gross, network, crafted, used);
            }
        }
        for (IAEItemStack output : execution.pattern.getCondensedOutputs()) {
            if (output != null) {
                IAEItemStack key = RecursiveCraftingHelper.canon(output);
                if (!inputs.containsKey(key)) {
                    crafted.merge(key, BigInteger.valueOf(output.getStackSize()).multiply(cap), BigInteger::add);
                }
            }
        }
        for (Map.Entry<IAEItemStack, Long> returned : returns.entrySet()) {
            if (!inputs.containsKey(returned.getKey()) && !patternIndex.canEmit(returned.getKey())) {
                crafted.merge(returned.getKey(), BigInteger.valueOf(returned.getValue()).multiply(cap),
                        BigInteger::add);
            }
        }
    }

    private static void consume(IAEItemStack key, BigInteger amount, Map<IAEItemStack, BigInteger> network,
            Map<IAEItemStack, BigInteger> crafted, Map<IAEItemStack, BigInteger> used) {
        BigInteger fromStock = network.getOrDefault(key, BigInteger.ZERO).min(amount);
        if (fromStock.signum() > 0) {
            network.merge(key, fromStock.negate(), BigInteger::add);
            used.merge(key, fromStock, BigInteger::add);
        }
        BigInteger fromCrafted = amount.subtract(fromStock);
        if (crafted.getOrDefault(key, BigInteger.ZERO).compareTo(fromCrafted) < 0) {
            throw new ArithmeticException("IM 调度前缀库存为负: " + key);
        }
        if (fromCrafted.signum() > 0) {
            crafted.merge(key, fromCrafted.negate(), BigInteger::add);
        }
    }

    private static Map<IAEItemStack, BigInteger> positiveCopy(Map<IAEItemStack, BigInteger> source) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : source.entrySet()) {
            if (entry.getValue().signum() > 0) {
                result.put(RecursiveCraftingHelper.canon(entry.getKey()), entry.getValue());
            }
        }
        return result;
    }

    private static BigInteger available(Map<IAEItemStack, BigInteger> network,
            Map<IAEItemStack, BigInteger> crafted, IAEItemStack key) {
        return network.getOrDefault(key, BigInteger.ZERO).add(crafted.getOrDefault(key, BigInteger.ZERO));
    }

    private static Result failure(String reason) {
        return new Result(null, Collections.emptyMap(), Collections.emptyMap(), reason);
    }

    private static Result failure(String reason, Partial partial) {
        return new Result(null, partial, Collections.emptyMap(), Collections.emptyMap(), reason);
    }

    /**
     * 从当前已应用状态冻结部分见证；所有映射都是副本，{@code used/emissions} 只覆盖已应用前缀，
     * 不得当作整单用量。调用点必须是状态一致的（未在 apply 中途抛出）。
     */
    private static Partial partial(List<ScheduleWitness.Step> steps, BigInteger[] remaining,
            List<IntegerPlan.Execution> executions, Map<IAEItemStack, BigInteger> network,
            Map<IAEItemStack, BigInteger> crafted, Map<IAEItemStack, BigInteger> used,
            Map<IAEItemStack, BigInteger> emissions, Map<IAEItemStack, BigInteger> targets, String failure) {
        List<IntegerPlan.Execution> remainingExecutions = new ArrayList<>();
        for (int index = 0; index < remaining.length; index++) {
            if (remaining[index].signum() > 0) {
                IntegerPlan.Execution execution = executions.get(index);
                remainingExecutions.add(new IntegerPlan.Execution(execution.pattern, execution.variantInputs,
                        remaining[index]));
            }
        }
        Map<IAEItemStack, BigInteger> missing = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : targets.entrySet()) {
            IAEItemStack key = RecursiveCraftingHelper.canon(entry.getKey());
            BigInteger deficit = entry.getValue().subtract(crafted.getOrDefault(key, BigInteger.ZERO));
            if (deficit.signum() > 0) {
                missing.put(key, deficit);
            }
        }
        return new Partial(steps, remainingExecutions, missing, used, emissions,
                finalStock(network, crafted), failure);
    }

    private static Map<IAEItemStack, BigInteger> finalStock(Map<IAEItemStack, BigInteger> network,
            Map<IAEItemStack, BigInteger> crafted) {
        // 仅在尝试结束时合并；network 是本次调度或重放独占的库存副本。
        crafted.forEach((key, amount) -> network.merge(key, amount, BigInteger::add));
        return network;
    }

    /** 两种尝试都无完整见证时的确定性选择：前缀步数多者优先，其次剩余总量小者，最后 bulk 优先。 */
    private static Result betterPartial(Result bulk, Result fair) {
        Partial left = bulk.partial;
        Partial right = fair.partial;
        if (left == null) {
            return right == null ? bulk : fair;
        }
        if (right == null) {
            return bulk;
        }
        if (left.steps.size() != right.steps.size()) {
            return right.steps.size() > left.steps.size() ? fair : bulk;
        }
        BigInteger leftRemaining = remainingTotal(left.remaining);
        BigInteger rightRemaining = remainingTotal(right.remaining);
        if (leftRemaining.compareTo(rightRemaining) != 0) {
            return rightRemaining.compareTo(leftRemaining) < 0 ? fair : bulk;
        }
        return bulk;
    }

    private static BigInteger remainingTotal(List<IntegerPlan.Execution> remaining) {
        BigInteger total = BigInteger.ZERO;
        for (IntegerPlan.Execution execution : remaining) {
            total = total.add(execution.count);
        }
        return total;
    }

    /**
     * 按步骤顺序重放部分见证：复用 {@link #apply} 的消耗/共产/返还语义，复核前缀库存、剩余执行、
     * used/emissions/finalStock 与目标缺料。返回 null 表示一致，否则返回具体原因；不调用完整
     * {@link #schedule}，也不声称整单可执行。
     */
    static String verifyPartial(NetworkPatternIndex patternIndex, List<IntegerPlan.Execution> executions,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> targets, Partial partial)
            throws InterruptedException {
        return verifyPartial(patternIndex, executions, stock, targets, partial, null);
    }

    /** 带预算的重放版本：定期检查取消/墙钟，异常照常传播。 */
    static String verifyPartial(NetworkPatternIndex patternIndex, List<IntegerPlan.Execution> executions,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> targets, Partial partial,
            SearchBudget budget) throws InterruptedException {
        if (partial == null) {
            return "缺少部分见证";
        }
        Map<IAEItemStack, BigInteger> network = positiveCopy(stock);
        Map<IAEItemStack, BigInteger> crafted = new LinkedHashMap<>();
        Map<IAEItemStack, BigInteger> used = new LinkedHashMap<>();
        Map<IAEItemStack, BigInteger> emissions = new LinkedHashMap<>();
        Model model = Model.of(executions);
        BigInteger[] remaining = new BigInteger[executions.size()];
        for (int index = 0; index < executions.size(); index++) {
            remaining[index] = executions.get(index).count;
        }
        Map<IntegerPlan.Execution, Integer> indexByExecution = new IdentityHashMap<>();
        for (int index = 0; index < executions.size(); index++) {
            indexByExecution.putIfAbsent(executions.get(index), index);
        }
        int replayed = 0;
        for (ScheduleWitness.Step step : partial.steps) {
            if (budget != null && (replayed++ & 63) == 0) {
                budget.check();
            }
            Integer index = indexByExecution.get(step.execution);
            if (index == null) {
                return "步骤执行不在原执行列表";
            }
            if (remaining[index].compareTo(step.count) < 0) {
                return "步骤次数超过剩余执行";
            }
            remaining[index] = remaining[index].subtract(step.count);
            try {
                apply(patternIndex, step.execution, step.count, model.inputs.get(index), model.returns.get(index),
                        model.netChanges.get(index), network, crafted, used, emissions);
            } catch (ArithmeticException e) {
                return "重放失败: " + e.getMessage();
            }
        }
        List<IntegerPlan.Execution> expectedRemaining = new ArrayList<>();
        for (int index = 0; index < remaining.length; index++) {
            if (remaining[index].signum() > 0) {
                IntegerPlan.Execution execution = executions.get(index);
                expectedRemaining.add(new IntegerPlan.Execution(execution.pattern, execution.variantInputs,
                        remaining[index]));
            }
        }
        if (!sameRemaining(expectedRemaining, partial.remaining)) {
            return "剩余执行不一致";
        }
        if (!used.equals(partial.used)) {
            return "used 与前缀重放不一致";
        }
        if (!emissions.equals(partial.emissions)) {
            return "emissions 与前缀重放不一致";
        }
        if (!finalStock(network, crafted).equals(partial.finalStock)) {
            return "finalStock 与前缀重放不一致";
        }
        Map<IAEItemStack, BigInteger> missing = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : targets.entrySet()) {
            IAEItemStack key = RecursiveCraftingHelper.canon(entry.getKey());
            BigInteger deficit = entry.getValue().subtract(crafted.getOrDefault(key, BigInteger.ZERO));
            if (deficit.signum() > 0) {
                missing.put(key, deficit);
            }
        }
        if (!missing.equals(partial.missing)) {
            return "目标缺料与前缀重放不一致";
        }
        return null;
    }

    private static boolean sameRemaining(List<IntegerPlan.Execution> expected,
            List<IntegerPlan.Execution> actual) {
        if (expected.size() != actual.size()) {
            return false;
        }
        for (int index = 0; index < expected.size(); index++) {
            IntegerPlan.Execution left = expected.get(index);
            IntegerPlan.Execution right = actual.get(index);
            if (left.pattern != right.pattern || !left.variantInputs.equals(right.variantInputs)
                    || !left.count.equals(right.count)) {
                return false;
            }
        }
        return true;
    }

    private static Map<IAEItemStack, BigInteger> netChange(IntegerPlan.Execution execution,
            Map<IAEItemStack, Long> inputs, Map<IAEItemStack, Long> returns) {
        Map<IAEItemStack, BigInteger> net = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, Long> input : inputs.entrySet()) {
            net.merge(input.getKey(), BigInteger.valueOf(input.getValue()).negate(), BigInteger::add);
        }
        for (Map.Entry<IAEItemStack, Long> returned : returns.entrySet()) {
            net.merge(returned.getKey(), BigInteger.valueOf(returned.getValue()), BigInteger::add);
        }
        for (IAEItemStack output : execution.pattern.getCondensedOutputs()) {
            if (output != null) {
                net.merge(RecursiveCraftingHelper.canon(output), BigInteger.valueOf(output.getStackSize()),
                        BigInteger::add);
            }
        }
        return net;
    }

    /**
     * 部分见证：真实可重放的前缀 + 未执行部分 + 目标缺料 + 前缀用量。与完整 {@link ScheduleWitness}
     * 互斥；{@code used}/{@code emissions} 只覆盖已应用前缀，不能当作整单用量或提交依据。
     */
    static final class Partial {
        final List<ScheduleWitness.Step> steps;
        final List<IntegerPlan.Execution> remaining;
        final Map<IAEItemStack, BigInteger> missing;
        final Map<IAEItemStack, BigInteger> used;
        final Map<IAEItemStack, BigInteger> emissions;
        final Map<IAEItemStack, BigInteger> finalStock;
        final String failure;

        private Partial(List<ScheduleWitness.Step> steps, List<IntegerPlan.Execution> remaining,
                Map<IAEItemStack, BigInteger> missing, Map<IAEItemStack, BigInteger> used,
                Map<IAEItemStack, BigInteger> emissions, Map<IAEItemStack, BigInteger> finalStock,
                String failure) {
            this.steps = Collections.unmodifiableList(new ArrayList<>(steps));
            this.remaining = Collections.unmodifiableList(new ArrayList<>(remaining));
            this.missing = Collections.unmodifiableMap(new LinkedHashMap<>(missing));
            this.used = Collections.unmodifiableMap(new LinkedHashMap<>(used));
            this.emissions = Collections.unmodifiableMap(new LinkedHashMap<>(emissions));
            this.finalStock = Collections.unmodifiableMap(finalStock);
            this.failure = failure;
        }
    }

    static final class Result {
        final ScheduleWitness witness;
        /** 前缀证据；完整成功为 null，与 {@link #witness} 互斥。 */
        final Partial partial;
        final Map<IAEItemStack, BigInteger> used;
        final Map<IAEItemStack, BigInteger> emissions;
        final String failure;
        final String blocked;

        Result(ScheduleWitness witness, Map<IAEItemStack, BigInteger> used,
                Map<IAEItemStack, BigInteger> emissions, String failure) {
            this(witness, null, used, emissions, failure);
        }

        Result(ScheduleWitness witness, Partial partial, Map<IAEItemStack, BigInteger> used,
                Map<IAEItemStack, BigInteger> emissions, String failure) {
            this(witness, partial, used, emissions, failure, null);
        }

        Result(ScheduleWitness witness, Partial partial, Map<IAEItemStack, BigInteger> used,
                Map<IAEItemStack, BigInteger> emissions, String failure, String blocked) {
            if (witness != null && partial != null) {
                throw new IllegalArgumentException("完整见证与部分见证互斥");
            }
            this.witness = witness;
            this.partial = partial;
            this.used = used;
            this.emissions = emissions;
            this.failure = failure;
            this.blocked = blocked;
        }

        String diagnostic() {
            return blocked == null ? failure : failure + blocked;
        }
    }
}

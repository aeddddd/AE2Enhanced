package com.github.aeddddd.ae2enhanced.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import appeng.api.storage.data.IAEItemStack;


/**
 * 需求受限的部分电路：沿一条有序、不重复的活动路径做一次逆向整数需求传播。
 *
 * <p>路径按"上游 → 下游"给出原模型执行列；从末活动开始，对每个活动已确定的全部有效输出
 * 取 {@code max(ceil(需求/每合成产量))}，再把负系数输入继续向上游累加。有效产出包含执行列
 * 自身正系数与同一执行列的 {@link IntegerModel.ActivityLink} 链接列正系数；种子激活仍是一次量，
 * 不随次数放大。唯一允许的回边是"首活动消费末活动生产的资源"：这条反馈只进入启动边界一次，
 * 不参与迭代闭合。其余回边、重复活动/列、重复生产者、含混自输入、无法归属的共产、未入模型行的
 * 外部输入或外部激活输入一律拒绝。</p>
 *
 * <p>结果只是一次需求传播的候选：不扣库存、不裁剪上下界、不声称最优、闭合或调度见证。
 * 计数交给 {@link ExecutionAssignment}，由原模型 {@code complete} 精确恢复库存与缺料；
 * {@link Candidate#boundary} 只是起点诊断，不是权威。</p>
 */
final class DemandPathPropagation {
    private static final BigInteger ZERO = BigInteger.ZERO;

    /** 传播结果；成功时 {@code assignment} 非空，失败时只有 {@code reason}。 */
    static final class Candidate {
        final ExecutionAssignment assignment;
        /** 起点/未由路径内生产的输入需求（行 -> 数量），仅诊断；权威缺料见 complete。 */
        final Map<Integer, BigInteger> boundary;
        final String reason;

        private Candidate(ExecutionAssignment assignment, Map<Integer, BigInteger> boundary, String reason) {
            this.assignment = assignment;
            this.boundary = Collections.unmodifiableMap(new LinkedHashMap<>(boundary));
            this.reason = reason;
        }

        static Candidate ready(ExecutionAssignment assignment, Map<Integer, BigInteger> boundary) {
            return new Candidate(assignment, boundary, null);
        }

        static Candidate rejected(String reason) {
            return new Candidate(null, Collections.emptyMap(), reason);
        }

        boolean ready() {
            return this.assignment != null;
        }
    }

    private DemandPathPropagation() {
    }

    /**
     * 对 {@code path}（上游→下游执行列）做一次逆向传播，目标 {@code demandKey} 必须由路径末活动净生产。
     * 默认严格模式：含 {@code externalInputs}/{@code activationInputs} 的活动直接拒绝。
     */
    static Candidate propagateForTest(IntegerModel source, int[] path, IAEItemStack demandKey, BigInteger demand) {
        return propagateInternal(source, path, demandKey, demand, false);
    }

    /**
     * 显式候选模式：仅放宽外部输入/外部激活输入的拒绝，让调用方在合并后自行记录边界并转发到上游单元。
     * 外部键仍不会成为模型行，也不会由本地 {@code complete} 结算为缺料；其余校验与严格模式完全一致。
     */
    static Candidate propagateAllowingExternal(IntegerModel source, int[] path, IAEItemStack demandKey,
            BigInteger demand) {
        return propagateInternal(source, path, demandKey, demand, true);
    }

    private static Candidate propagateInternal(IntegerModel source, int[] path, IAEItemStack demandKey,
            BigInteger demand, boolean allowExternal) {
        if (source == null) {
            return Candidate.rejected("源模型为空");
        }
        if (path == null || path.length == 0) {
            return Candidate.rejected("路径为空");
        }
        if (demandKey == null) {
            return Candidate.rejected("目标键为空");
        }
        if (demand == null || demand.signum() <= 0) {
            return Candidate.rejected("需求必须为正整数: " + demand);
        }
        int activities = path.length;
        boolean[] used = new boolean[source.variables.size()];
        for (int index = 0; index < activities; index++) {
            int column = path[index];
            if (column < 0 || column >= source.variables.size()) {
                return Candidate.rejected("路径列越界: " + column);
            }
            if (used[column]) {
                return Candidate.rejected("路径活动重复: " + column);
            }
            used[column] = true;
        }
        IAEItemStack target = RecursiveCraftingHelper.canon(demandKey);
        int targetRow = source.keys.indexOf(target);
        if (targetRow < 0) {
            return Candidate.rejected("目标键不在模型行: " + StableOrder.keyOf(target));
        }
        List<Map<Integer, BigInteger>> outputs = new ArrayList<>(activities);
        List<Map<Integer, BigInteger>> inputs = new ArrayList<>(activities);
        for (int index = 0; index < activities; index++) {
            int column = path[index];
            IntegerModel.Variable variable = source.variables.get(column);
            if (!allowExternal && !variable.externalInputs.isEmpty()) {
                return Candidate.rejected("路径活动含未入模型行的外部输入: 列 " + column);
            }
            if (!allowExternal && !variable.activationInputs.isEmpty()) {
                return Candidate.rejected("路径活动含外部激活输入: 列 " + column);
            }
            Map<Integer, BigInteger> positive = new TreeMap<>();
            Map<Integer, BigInteger> signed = new TreeMap<>();
            for (Map.Entry<Integer, BigInteger> entry : source.columns.get(column).entrySet()) {
                signed.merge(entry.getKey(), entry.getValue(), BigInteger::add);
                if (entry.getValue().signum() > 0) {
                    positive.merge(entry.getKey(), entry.getValue(), BigInteger::add);
                }
            }
            for (IntegerModel.ActivityLink link : source.activityLinks) {
                if (link.executionColumn != column) {
                    continue;
                }
                for (Map.Entry<Integer, BigInteger> entry : source.columns.get(link.outputColumn).entrySet()) {
                    signed.merge(entry.getKey(), entry.getValue(), BigInteger::add);
                    if (entry.getValue().signum() > 0) {
                        positive.merge(entry.getKey(), entry.getValue(), BigInteger::add);
                    }
                }
            }
            Map<Integer, BigInteger> effective = new TreeMap<>();
            for (Map.Entry<Integer, BigInteger> entry : signed.entrySet()) {
                if (entry.getValue().signum() > 0) {
                    effective.put(entry.getKey(), entry.getValue());
                }
            }
            Map<Integer, BigInteger> consumed = new TreeMap<>();
            for (Map.Entry<Integer, BigInteger> entry : source.columns.get(column).entrySet()) {
                if (entry.getValue().signum() < 0) {
                    consumed.merge(entry.getKey(), entry.getValue().negate(), BigInteger::add);
                }
            }
            for (IntegerModel.ActivityLink link : source.activityLinks) {
                if (link.executionColumn != column) {
                    continue;
                }
                for (Map.Entry<Integer, BigInteger> entry : source.columns.get(link.outputColumn).entrySet()) {
                    if (entry.getValue().signum() < 0) {
                        consumed.merge(entry.getKey(), entry.getValue().negate(), BigInteger::add);
                    }
                }
            }
            for (int row : consumed.keySet()) {
                if (positive.containsKey(row)) {
                    return Candidate.rejected("路径活动含混自输入: 列 " + column + " 行 "
                            + StableOrder.keyOf(source.keys.get(row)));
                }
            }
            outputs.add(effective);
            inputs.add(consumed);
        }
        boolean[] needed = new boolean[source.keys.size()];
        needed[targetRow] = true;
        for (Map<Integer, BigInteger> consumed : inputs) {
            for (int row : consumed.keySet()) {
                needed[row] = true;
            }
        }
        Map<Integer, Integer> producer = new TreeMap<>();
        for (int index = 0; index < activities; index++) {
            for (int row : outputs.get(index).keySet()) {
                // 不参与路径投入的链接副产物只在原模型结算，不构成生产者冲突。
                if (!needed[row] && !source.columns.get(path[index]).containsKey(row)) {
                    continue;
                }
                Integer previous = producer.put(row, index);
                if (previous != null) {
                    return Candidate.rejected("路径存在重复生产者: 行 " + StableOrder.keyOf(source.keys.get(row)));
                }
            }
        }
        if (!outputs.get(activities - 1).containsKey(targetRow)) {
            return Candidate.rejected("目标必须由路径末活动净生产: " + StableOrder.keyOf(target));
        }
        for (int index = 0; index < activities; index++) {
            for (int row : inputs.get(index).keySet()) {
                Integer owner = producer.get(row);
                if (owner == null) {
                    continue;
                }
                if (owner == index) {
                    return Candidate.rejected("路径活动含混自输入: 列 " + path[index] + " 行 "
                            + StableOrder.keyOf(source.keys.get(row)));
                }
                if (owner > index && !(index == 0 && owner == activities - 1)) {
                    return Candidate.rejected("路径存在未允许的回边: 行 " + StableOrder.keyOf(source.keys.get(row))
                            + " 由下游活动 " + path[owner] + " 生产");
                }
            }
        }
        BigInteger[] requirement = new BigInteger[source.keys.size()];
        java.util.Arrays.fill(requirement, ZERO);
        requirement[targetRow] = demand;
        BigInteger[] counts = new BigInteger[activities];
        java.util.Arrays.fill(counts, ZERO);
        boolean[] infinite = source.infiniteSupply();
        TreeMap<Integer, BigInteger> boundary = new TreeMap<>();
        for (int index = activities - 1; index >= 0; index--) {
            int column = path[index];
            BigInteger count = ZERO;
            for (Map.Entry<Integer, BigInteger> output : outputs.get(index).entrySet()) {
                BigInteger required = requirement[output.getKey()];
                if (required.signum() <= 0) {
                    continue;
                }
                count = count.max(ceilDivide(required, output.getValue()));
            }
            counts[index] = count;
            if (count.signum() == 0) {
                continue;
            }
            for (Map.Entry<Integer, BigInteger> output : outputs.get(index).entrySet()) {
                BigInteger produced = count.multiply(output.getValue());
                requirement[output.getKey()] = requirement[output.getKey()].subtract(produced).max(ZERO);
            }
            for (Map.Entry<Integer, BigInteger> input : inputs.get(index).entrySet()) {
                int row = input.getKey();
                if (infinite[row]) {
                    continue;
                }
                BigInteger amount = count.multiply(input.getValue());
                Integer owner = producer.get(row);
                if (owner == null) {
                    boundary.merge(row, amount, BigInteger::add);
                    continue;
                }
                if (owner > index) {
                    // 唯一允许的首 ← 末反馈：只进入启动边界一次，不参与迭代。
                    boundary.merge(row, amount, BigInteger::add);
                    continue;
                }
                requirement[row] = requirement[row].add(amount);
            }
            for (IntegerModel.SeedActivation seed : source.seedActivations) {
                if (seed.executionColumn == column) {
                    boundary.merge(seed.resourceRow, seed.amount, BigInteger::add);
                }
            }
        }
        ExecutionAssignment assignment = ExecutionAssignment.of(source, path, counts);
        return Candidate.ready(assignment, boundary);
    }

    private static BigInteger ceilDivide(BigInteger required, BigInteger production) {
        BigInteger[] quotient = required.divideAndRemainder(production);
        return quotient[1].signum() == 0 ? quotient[0] : quotient[0].add(BigInteger.ONE);
    }
}

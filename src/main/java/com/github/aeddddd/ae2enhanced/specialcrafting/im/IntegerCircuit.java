package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 通用整数电路：一组原主活动列 + 本原非负执行向量 + 需要内部精确结平的硬资源行。
 *
 * <p>与 {@link ModelCycleKernel} 的 2..4 活动小核不同，本类不限制活动数、不切片、不删除任何路线：
 * 它只记录"原模型中的哪些主活动以什么比例整体执行"，其余主活动一律为 0。求值按非负整数倍率 N
 * 把这些执行列放大后交给 {@link IntegerModel#complete} 做权威恢复（库存、缺料、共产、种子、界），
 * 因此每个候选都落在原模型上，缺料也按原模型精确给出。</p>
 *
 * <p>语义边界：本类不是求解器，不声称最优，不产生调度见证；硬行平衡只约束"选中列之间的净流量为 0"，
 * 不替代模型自身的守恒与界检查。{@code complete} 的异常（越界、种子库存不足、辅助链接不可行等）
 * 一律显式拒绝；缺料不是异常，按完整向量精确报告，由调用方决定是否接受。预算取消/超时异常照常传播。</p>
 */
final class IntegerCircuit {
    private static final BigInteger ZERO = BigInteger.ZERO;
    private static final BigInteger ONE = BigInteger.ONE;

    /** 一次求值结果；成功时 vector 与 multiplier 非空，失败时 vector 为 null 且 reason 非空。 */
    static final class Result {
        /** {@code model.complete} 的完整向量（结构列 + 缺料列）；失败为 null。 */
        final BigInteger[] vector;
        /** 本次求值使用的倍率；失败时保留请求值，便于定位。 */
        final BigInteger multiplier;
        /** 失败原因；成功为 null。 */
        final String reason;
        /** 行下标 -> 精确缺料量，只含正值，按行序排列。 */
        final Map<Integer, BigInteger> deficits;
        /** 所有成本为正的缺料列都为 0（零目标意义下"无缺料"）。 */
        final boolean deficitFree;

        private Result(BigInteger[] vector, BigInteger multiplier, String reason,
                Map<Integer, BigInteger> deficits, boolean deficitFree) {
            this.vector = vector;
            this.multiplier = multiplier;
            this.reason = reason;
            this.deficits = Collections.unmodifiableMap(new LinkedHashMap<>(deficits));
            this.deficitFree = deficitFree;
        }

        static Result ready(BigInteger[] vector, BigInteger multiplier, Map<Integer, BigInteger> deficits,
                boolean deficitFree) {
            return new Result(vector, multiplier, null, deficits, deficitFree);
        }

        static Result rejected(String reason, BigInteger multiplier) {
            return new Result(null, multiplier, reason, Collections.emptyMap(), false);
        }

        /** N=0 表示该候选不启用（不执行任何选中活动）。 */
        boolean enabled() {
            return this.multiplier != null && this.multiplier.signum() > 0;
        }
    }

    private final IntegerModel source;
    private final List<Integer> activities;
    private final List<BigInteger> executions;
    private final List<Integer> hardRows;

    private IntegerCircuit(IntegerModel source, List<Integer> activities, List<BigInteger> executions,
            List<Integer> hardRows) {
        this.source = source;
        this.activities = Collections.unmodifiableList(new ArrayList<>(activities));
        this.executions = Collections.unmodifiableList(new ArrayList<>(executions));
        this.hardRows = Collections.unmodifiableList(new ArrayList<>(hardRows));
    }

    /**
     * 构造电路并做本原性/平衡性校验；不合法时抛出 {@link IllegalArgumentException} 并给出具体原因。
     *
     * @param activities 原模型中主活动执行列的下标（不要求连续，不限制个数）
     * @param executions 与 {@code activities} 等长的非负整数执行向量；全零或 gcd != 1 拒绝
     * @param hardRows   需要"选中列合计净流量为 0"的资源行（可为空数组，不允许重复）
     */
    static IntegerCircuit of(IntegerModel source, int[] activities, BigInteger[] executions, int[] hardRows) {
        if (source == null) {
            throw new IllegalArgumentException("源模型为空");
        }
        if (activities == null || activities.length == 0) {
            throw new IllegalArgumentException("主活动列为空");
        }
        if (executions == null || executions.length != activities.length) {
            throw new IllegalArgumentException("主活动列与执行向量维度不一致: " + activities.length + " vs "
                    + (executions == null ? "null" : String.valueOf(executions.length)));
        }
        if (hardRows == null) {
            throw new IllegalArgumentException("硬资源行数组为空（没有硬行请传空数组）");
        }
        boolean[] seenColumns = new boolean[source.variables.size()];
        for (int index = 0; index < activities.length; index++) {
            int column = activities[index];
            if (column < 0 || column >= source.variables.size()) {
                throw new IllegalArgumentException("主活动列越界: " + column);
            }
            if (seenColumns[column]) {
                throw new IllegalArgumentException("主活动列重复: " + column);
            }
            seenColumns[column] = true;
        }
        BigInteger gcd = ZERO;
        for (int index = 0; index < executions.length; index++) {
            BigInteger count = executions[index];
            if (count == null) {
                throw new IllegalArgumentException("执行次数为空: 位置 " + index);
            }
            if (count.signum() < 0) {
                throw new IllegalArgumentException("执行次数为负: 位置 " + index + " = " + count);
            }
            gcd = gcd.gcd(count);
        }
        if (gcd.signum() == 0) {
            throw new IllegalArgumentException("执行向量全零，不构成本原电路");
        }
        if (!ONE.equals(gcd)) {
            throw new IllegalArgumentException("执行向量不本原: gcd = " + gcd);
        }
        boolean[] seenRows = new boolean[source.keys.size()];
        for (int row : hardRows) {
            if (row < 0 || row >= source.keys.size()) {
                throw new IllegalArgumentException("硬资源行越界: " + row);
            }
            if (seenRows[row]) {
                throw new IllegalArgumentException("硬资源行重复: " + row);
            }
            seenRows[row] = true;
            BigInteger net = ZERO;
            for (int index = 0; index < activities.length; index++) {
                BigInteger coefficient = source.columns.get(activities[index]).get(row);
                if (coefficient != null) {
                    net = net.add(coefficient.multiply(executions[index]));
                }
            }
            if (net.signum() != 0) {
                throw new IllegalArgumentException("硬资源行不平衡: 行 " + row + " 净流量 = " + net);
            }
        }
        List<Integer> columns = new ArrayList<>(activities.length);
        List<BigInteger> counts = new ArrayList<>(executions.length);
        for (int index = 0; index < activities.length; index++) {
            columns.add(activities[index]);
            counts.add(executions[index]);
        }
        List<Integer> rows = new ArrayList<>(hardRows.length);
        for (int row : hardRows) {
            rows.add(row);
        }
        return new IntegerCircuit(source, columns, counts, rows);
    }

    /** 源模型；本类从不修改它，也不删除任何路线。 */
    IntegerModel source() {
        return this.source;
    }

    List<Integer> activitiesForTest() {
        return this.activities;
    }

    List<BigInteger> executions() {
        return this.executions;
    }

    List<Integer> hardRowsForTest() {
        return this.hardRows;
    }

    int activityCountForTest() {
        return this.activities.size();
    }

    /** 按非负倍率转成中性执行赋值；N=0 得到空赋值（不执行任何选中活动）。 */
    ExecutionAssignment assignment(BigInteger multiplier) {
        if (multiplier == null || multiplier.signum() < 0) {
            throw new IllegalArgumentException("倍率必须为非负整数: " + multiplier);
        }
        int[] columns = new int[this.activities.size()];
        BigInteger[] counts = new BigInteger[this.activities.size()];
        for (int index = 0; index < this.activities.size(); index++) {
            columns[index] = this.activities.get(index);
            counts[index] = this.executions.get(index).multiply(multiplier);
        }
        return ExecutionAssignment.of(this.source, columns, counts);
    }

    /** 无预算求值：N=0 返回不启用的零执行完整向量。 */
    Result evaluate(BigInteger multiplier) {
        if (multiplier == null || multiplier.signum() < 0) {
            return Result.rejected("倍率必须为非负整数: " + multiplier, multiplier);
        }
        return neutral(assignment(multiplier).evaluate(), multiplier);
    }

    /** 带预算求值：取消与超时异常照常传播，不被转成拒绝。 */
    Result evaluate(BigInteger multiplier, SearchBudget budget) throws InterruptedException {
        Objects.requireNonNull(budget, "搜索预算");
        if (multiplier == null || multiplier.signum() < 0) {
            return Result.rejected("倍率必须为非负整数: " + multiplier, multiplier);
        }
        budget.check();
        Result result = neutral(assignment(multiplier).evaluate(), multiplier);
        budget.check();
        return result;
    }

    /** 复用中性恢复结果；倍率与本类的失败/成功语义保持不变。 */
    private static Result neutral(ExecutionAssignment.Result value, BigInteger multiplier) {
        if (value.vector == null) {
            return Result.rejected(value.reason, multiplier);
        }
        return Result.ready(value.vector, multiplier, value.deficits, value.deficitFree);
    }
}

package com.github.aeddddd.ae2enhanced.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * 同一源模型上的中性执行赋值：不重复的合法主活动列 + 非负整数次数。
 *
 * <p>它只表示"哪些主活动各执行多少次"，不声称本原、不要求任何硬行结平、不声称闭环、
 * 最优或见证。求值时只把这些执行列写进完整向量，其余列为 0，再调用一次
 * {@link IntegerModel#complete} 由原模型恢复库存、缺料、共产链接与种子激活；缺料不是异常，
 * 按完整向量精确报告。零次数在规范化时移除，因此 {@link #isEmpty()} 表示"不执行任何活动"。</p>
 */
final class ExecutionAssignment {
    private static final BigInteger ZERO = BigInteger.ZERO;

    /** 中性恢复结果：不含倍率、目标或见证，只描述这一次原模型结算。 */
    static final class Result {
        /** {@code model.complete} 的完整向量；失败为 null。 */
        final BigInteger[] vector;
        /** 行下标 -> 精确缺料量，只含正值，按行序排列。 */
        final Map<Integer, BigInteger> deficits;
        /** 所有成本为正的缺料列都为 0。 */
        final boolean deficitFree;
        /** 失败原因；成功为 null。 */
        final String reason;

        private Result(BigInteger[] vector, Map<Integer, BigInteger> deficits, boolean deficitFree,
                String reason) {
            this.vector = vector == null ? null : vector.clone();
            this.deficits = Collections.unmodifiableMap(new LinkedHashMap<>(deficits));
            this.deficitFree = deficitFree;
            this.reason = reason;
        }

        static Result ready(BigInteger[] vector, Map<Integer, BigInteger> deficits, boolean deficitFree) {
            return new Result(vector, deficits, deficitFree, null);
        }

        static Result rejected(String reason) {
            return new Result(null, Collections.emptyMap(), false, reason);
        }
    }

    private final IntegerModel source;
    private final List<Integer> columns;
    private final List<BigInteger> counts;

    private ExecutionAssignment(IntegerModel source, TreeMap<Integer, BigInteger> counts) {
        this.source = source;
        List<Integer> columns = new ArrayList<>(counts.size());
        List<BigInteger> values = new ArrayList<>(counts.size());
        for (Map.Entry<Integer, BigInteger> entry : counts.entrySet()) {
            if (entry.getValue().signum() == 0) {
                continue;
            }
            columns.add(entry.getKey());
            values.add(entry.getValue());
        }
        this.columns = Collections.unmodifiableList(columns);
        this.counts = Collections.unmodifiableList(values);
    }

    /**
     * 构造赋值：列必须互不重复且落在 {@code [0, variables)}，次数非空且非负。
     * 零次数视为未选中并在规范化时移除；允许空数组（零执行）。
     */
    static ExecutionAssignment of(IntegerModel source, int[] columns, BigInteger[] counts) {
        if (source == null) {
            throw new IllegalArgumentException("源模型为空");
        }
        if (columns == null || counts == null) {
            throw new IllegalArgumentException("列或次数数组为空");
        }
        if (columns.length != counts.length) {
            throw new IllegalArgumentException("列与次数维度不一致: " + columns.length + " vs " + counts.length);
        }
        TreeMap<Integer, BigInteger> merged = new TreeMap<>();
        for (int index = 0; index < columns.length; index++) {
            int column = columns[index];
            if (column < 0 || column >= source.variables.size()) {
                throw new IllegalArgumentException("主活动列越界: " + column);
            }
            if (merged.containsKey(column)) {
                throw new IllegalArgumentException("主活动列重复: " + column);
            }
            BigInteger count = counts[index];
            if (count == null) {
                throw new IllegalArgumentException("执行次数为空: 位置 " + index);
            }
            if (count.signum() < 0) {
                throw new IllegalArgumentException("执行次数为负: 位置 " + index + " = " + count);
            }
            merged.put(column, count);
        }
        return new ExecutionAssignment(source, merged);
    }

    /** 零执行赋值；不执行任何主活动。 */
    static ExecutionAssignment empty(IntegerModel source) {
        if (source == null) {
            throw new IllegalArgumentException("源模型为空");
        }
        return new ExecutionAssignment(source, new TreeMap<>());
    }

    IntegerModel source() {
        return this.source;
    }

    List<Integer> columns() {
        return this.columns;
    }

    List<BigInteger> counts() {
        return this.counts;
    }

    boolean isEmpty() {
        return this.columns.isEmpty();
    }

    /** 指定列的执行次数；未选中为 0。 */
    BigInteger countOf(int column) {
        int index = Collections.binarySearch(this.columns, column);
        return index < 0 ? ZERO : this.counts.get(index);
    }

    /**
     * 同源相加：重复列次数相加，零和列移除。源模型必须是同一实例；任一输入不被修改。
     */
    ExecutionAssignment plus(ExecutionAssignment other) {
        if (other == null) {
            throw new IllegalArgumentException("合并的赋值为空");
        }
        if (other.source != this.source) {
            throw new IllegalArgumentException("合并要求同一源模型实例");
        }
        TreeMap<Integer, BigInteger> merged = new TreeMap<>();
        for (int index = 0; index < this.columns.size(); index++) {
            merged.put(this.columns.get(index), this.counts.get(index));
        }
        for (int index = 0; index < other.columns.size(); index++) {
            int column = other.columns.get(index);
            BigInteger existing = merged.get(column);
            merged.put(column, existing == null ? other.counts.get(index) : existing.add(other.counts.get(index)));
        }
        return new ExecutionAssignment(this.source, merged);
    }

    /** 无预算求值：只结算一次原模型。 */
    Result evaluate() {
        return recover();
    }

    /** 带预算求值：取消与超时异常照常传播，不被转成拒绝。 */
    Result evaluate(SearchBudget budget) throws InterruptedException {
        Objects.requireNonNull(budget, "搜索预算");
        budget.check();
        Result result = recover();
        budget.check();
        return result;
    }

    Result evaluatePreview() {
        return recover(true);
    }

    private Result recover() {
        return recover(false);
    }

    private Result recover(boolean preview) {
        BigInteger[] executions = new BigInteger[this.source.variables.size()];
        Arrays.fill(executions, ZERO);
        for (int index = 0; index < this.columns.size(); index++) {
            executions[this.columns.get(index)] = this.counts.get(index);
        }
        BigInteger[] vector;
        try {
            vector = preview ? this.source.previewDemand(executions) : this.source.complete(executions);
        } catch (ArithmeticException e) {
            return Result.rejected("原模型恢复失败: " + e.getMessage());
        }
        BigInteger[] cost = this.source.cost();
        int[] deficitColumns = this.source.deficitCol();
        Map<Integer, BigInteger> deficits = new LinkedHashMap<>();
        boolean deficitFree = true;
        for (int row = 0; row < deficitColumns.length; row++) {
            BigInteger deficit = vector[deficitColumns[row]];
            if (deficit.signum() > 0) {
                deficits.put(row, deficit);
                if (cost[deficitColumns[row]].signum() > 0) {
                    deficitFree = false;
                }
            }
        }
        return Result.ready(vector, deficits, deficitFree);
    }
}

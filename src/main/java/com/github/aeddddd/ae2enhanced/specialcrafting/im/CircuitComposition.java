package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.List;
import java.util.Objects;

/**
 * 同源执行赋值的合并与一次性结算。
 *
 * <p>合并只做"列次数相加"：同一源模型实例、重复活动列相加、零和移除；合并结果不再要求本原、
 * 不要求任何硬行平衡，也不声称闭环。结算只调用一次 {@link IntegerModel#complete}，库存与缺料
 * 由原模型统一给出；不得把各电路单独求值的结果相加。可选 {@code closedRows} 只对合并后的
 * 执行列做纯算术 {@code Σ coefficient×count == 0} 校验，失败整次拒绝；未提供时只报告原模型结果。</p>
 */
final class CircuitComposition {
    private static final BigInteger ZERO = BigInteger.ZERO;

    private CircuitComposition() {
    }

    /** 合并非空列表；列表为空必须用 {@link #merge(IntegerModel, List)} 显式给出源模型。 */
    static ExecutionAssignment merge(List<ExecutionAssignment> assignments) {
        if (assignments == null || assignments.isEmpty()) {
            throw new IllegalArgumentException("空列表必须显式给出源模型");
        }
        ExecutionAssignment first = null;
        for (ExecutionAssignment assignment : assignments) {
            if (assignment == null) {
                throw new IllegalArgumentException("赋值列表含空值");
            }
            if (first == null) {
                first = assignment;
            }
        }
        return merge(first.source(), assignments);
    }

    /** 显式源合并；空列表得到零执行赋值。所有赋值必须是同一源模型实例。 */
    static ExecutionAssignment merge(IntegerModel source, List<ExecutionAssignment> assignments) {
        if (source == null) {
            throw new IllegalArgumentException("源模型为空");
        }
        if (assignments == null) {
            throw new IllegalArgumentException("赋值列表为空");
        }
        ExecutionAssignment merged = ExecutionAssignment.empty(source);
        for (ExecutionAssignment assignment : assignments) {
            if (assignment == null) {
                throw new IllegalArgumentException("赋值列表含空值");
            }
            if (assignment.source() != source) {
                throw new IllegalArgumentException("合并要求同一源模型实例");
            }
            merged = merged.plus(assignment);
        }
        return merged;
    }

    /** 合并后按闭合行校验并结算一次；{@code closedRows} 为 null 表示不做闭合声明。 */
    static ExecutionAssignment.Result compose(List<ExecutionAssignment> assignments, int[] closedRows,
            SearchBudget budget) throws InterruptedException {
        return compose(merge(assignments), closedRows, budget);
    }

    /** 显式源版本；空列表得到零执行并按闭合行校验。 */
    static ExecutionAssignment.Result compose(IntegerModel source, List<ExecutionAssignment> assignments,
            int[] closedRows, SearchBudget budget) throws InterruptedException {
        return compose(merge(source, assignments), closedRows, budget);
    }

    static ExecutionAssignment.Result compose(List<ExecutionAssignment> assignments, SearchBudget budget)
            throws InterruptedException {
        return compose(merge(assignments), null, budget);
    }

    static ExecutionAssignment.Result compose(IntegerModel source, List<ExecutionAssignment> assignments,
            SearchBudget budget) throws InterruptedException {
        return compose(merge(source, assignments), null, budget);
    }

    private static ExecutionAssignment.Result compose(ExecutionAssignment merged, int[] closedRows,
            SearchBudget budget) throws InterruptedException {
        Objects.requireNonNull(budget, "搜索预算");
        budget.check();
        String problem = closureProblem(merged, closedRows, budget);
        if (problem != null) {
            return ExecutionAssignment.Result.rejected(problem);
        }
        return merged.evaluate(budget);
    }

    /** 只检查合并后执行列的净流量；库存、种子与共产链接仍由原模型结算，不在此处声明闭合。 */
    private static String closureProblem(ExecutionAssignment merged, int[] closedRows, SearchBudget budget)
            throws InterruptedException {
        if (closedRows == null) {
            return null;
        }
        IntegerModel source = merged.source();
        boolean[] seen = new boolean[source.keys.size()];
        int checked = 0;
        for (int row : closedRows) {
            if (row < 0 || row >= source.keys.size()) {
                throw new IllegalArgumentException("闭合行越界: " + row);
            }
            if (seen[row]) {
                throw new IllegalArgumentException("闭合行重复: " + row);
            }
            seen[row] = true;
            if ((checked++ & 63) == 0) {
                budget.check();
            }
            BigInteger net = ZERO;
            List<Integer> columns = merged.columns();
            List<BigInteger> counts = merged.counts();
            for (int index = 0; index < columns.size(); index++) {
                BigInteger coefficient = source.columns.get(columns.get(index)).get(row);
                if (coefficient != null) {
                    net = net.add(coefficient.multiply(counts.get(index)));
                }
            }
            if (net.signum() != 0) {
                return "合并后闭合行不平衡: 行 " + row + " 净流量 = " + net;
            }
        }
        return null;
    }
}

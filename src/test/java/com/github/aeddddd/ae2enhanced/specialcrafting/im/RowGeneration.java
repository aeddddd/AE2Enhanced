package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class RowGeneration {
    private RowGeneration() {
    }

    static Outcome solve(IntegerModel model, SearchBudget budget) throws InterruptedException {
        List<Row> rows = rows(model);
        boolean[] active = new boolean[rows.size()];
        int activeCount = 0;
        for (int index = 0; index < rows.size(); index++) {
            Row row = rows.get(index);
            if (row.resourceRow < 0 || row.right.signum() > 0) {
                active[index] = true;
                activeCount++;
            }
        }
        Rational[] cost = new Rational[model.columns.size()];
        BigInteger[] integerCost = model.cost();
        for (int col = 0; col < cost.length; col++) {
            cost[col] = Rational.of(integerCost[col]);
        }
        List<Round> rounds = new ArrayList<>();
        Rational previousObjective = null;
        while (true) {
            int beforePivots = budget.pivots();
            long started = System.nanoTime();
            ImProfile.Phase phase = new ImProfile.Phase(0, 0, beforePivots, 0);
            try {
                budget.check();
                int[] selected = selected(rows, active);
                Rational[][] matrix = new Rational[selected.length][];
                Rational[] right = new Rational[selected.length];
                for (int index = 0; index < selected.length; index++) {
                    matrix[index] = rows.get(selected[index]).coefficients;
                    right[index] = rows.get(selected[index]).right;
                }
                ExactRelaxation.Result relaxation = ExactRelaxation.minimize(matrix, right, cost,
                        model.variables.size(), budget, phase);
                if (relaxation.status != ExactRelaxation.Status.OPTIMAL) {
                    rounds.add(new Round(activeCount, -1, budget.pivots() - beforePivots,
                            System.nanoTime() - started, null, phase));
                    return new Outcome(relaxation.status, relaxation.reason, rounds, activeCount, rows.size(), null,
                            null, null);
                }
                if (previousObjective != null && relaxation.objective.compareTo(previousObjective) < 0) {
                    throw new ArithmeticException("行生成下界倒退");
                }
                previousObjective = relaxation.objective;
                int violations = 0;
                for (int index = 0; index < rows.size(); index++) {
                    Row row = rows.get(index);
                    if (!active[index] && row.resourceRow >= 0
                            && activity(row, relaxation.vector).compareTo(row.right) < 0) {
                        active[index] = true;
                        activeCount++;
                        violations++;
                    }
                }
                rounds.add(new Round(activeCount - violations, violations, budget.pivots() - beforePivots,
                        System.nanoTime() - started, relaxation.objective, phase));
                if (violations == 0) {
                    Rational[] dual = new Rational[rows.size()];
                    Arrays.fill(dual, Rational.ZERO);
                    for (int index = 0; index < selected.length; index++) {
                        dual[selected[index]] = relaxation.dual[index];
                    }
                    certify(rows, cost, relaxation.vector, dual, relaxation.objective);
                    return new Outcome(ExactRelaxation.Status.OPTIMAL, null, rounds, activeCount, rows.size(),
                            relaxation.vector, dual, relaxation.objective);
                }
            } catch (SearchBudget.BudgetException e) {
                rounds.add(new Round(activeCount, -1, budget.pivots() - beforePivots,
                        System.nanoTime() - started, null, phase));
                return new Outcome(ExactRelaxation.Status.UNRESOLVED, e.getMessage(), rounds, activeCount, rows.size(),
                        null, null, null);
            }
        }
    }

    private static List<Row> rows(IntegerModel model) {
        List<Row> rows = new ArrayList<>();
        int structural = model.variables.size();
        boolean[] infinite = model.infiniteSupply();
        for (int row = 0; row < model.keys.size(); row++) {
            if (infinite[row]) {
                continue;
            }
            Rational[] coefficients = zeroes(model.columns.size());
            for (int col = 0; col < structural; col++) {
                BigInteger value = model.columns.get(col).get(row);
                if (value != null) {
                    coefficients[col] = Rational.of(value);
                }
            }
            coefficients[structural + row] = Rational.ONE;
            rows.add(new Row(coefficients, Rational.of(model.rhs(row)), row));
        }
        BigInteger[] upper = model.upper();
        for (int col = 0; col < upper.length; col++) {
            if (upper[col] != null) {
                Rational[] coefficients = zeroes(model.columns.size());
                coefficients[col] = Rational.ONE.negate();
                rows.add(new Row(coefficients, Rational.of(upper[col].negate()), -1));
            }
        }
        return rows;
    }

    private static int[] selected(List<Row> rows, boolean[] active) {
        int[] selected = new int[active.length];
        int count = 0;
        for (int index = 0; index < active.length; index++) {
            if (active[index]) {
                selected[count++] = index;
            }
        }
        return Arrays.copyOf(selected, count);
    }

    private static Rational[] zeroes(int size) {
        Rational[] result = new Rational[size];
        Arrays.fill(result, Rational.ZERO);
        return result;
    }

    private static Rational activity(Row row, Rational[] vector) {
        Rational result = Rational.ZERO;
        for (int col = 0; col < vector.length; col++) {
            if (vector[col].signum() != 0 && row.coefficients[col].signum() != 0) {
                result = result.add(row.coefficients[col].multiply(vector[col]));
            }
        }
        return result;
    }

    private static void certify(List<Row> rows, Rational[] cost, Rational[] vector, Rational[] dual,
            Rational objective) {
        Rational dualObjective = Rational.ZERO;
        for (int row = 0; row < rows.size(); row++) {
            Row constraint = rows.get(row);
            if (dual[row].signum() < 0) {
                throw new ArithmeticException("行生成全模型对偶变量为负");
            }
            Rational activity = activity(constraint, vector);
            if (activity.compareTo(constraint.right) < 0) {
                throw new ArithmeticException("行生成全模型原始行不可行: " + row);
            }
            if (dual[row].signum() != 0 && activity.compareTo(constraint.right) != 0) {
                throw new ArithmeticException("行生成全模型行互补松弛失败: " + row);
            }
            dualObjective = dualObjective.add(constraint.right.multiply(dual[row]));
        }
        for (int col = 0; col < vector.length; col++) {
            if (vector[col].signum() < 0) {
                throw new ArithmeticException("行生成全模型原始变量为负");
            }
            Rational reduced = cost[col];
            for (int row = 0; row < rows.size(); row++) {
                Row constraint = rows.get(row);
                if (dual[row].signum() != 0 && constraint.coefficients[col].signum() != 0) {
                    reduced = reduced.subtract(constraint.coefficients[col].multiply(dual[row]));
                }
            }
            if (reduced.signum() < 0) {
                throw new ArithmeticException("行生成全模型对偶列不可行: " + col);
            }
            if (vector[col].signum() != 0 && reduced.signum() != 0) {
                throw new ArithmeticException("行生成全模型列互补松弛失败: " + col);
            }
        }
        if (objective.compareTo(dualObjective) != 0) {
            throw new ArithmeticException("行生成全模型强对偶不相等");
        }
    }

    static final class Outcome {
        final ExactRelaxation.Status status;
        final String reason;
        final List<Round> rounds;
        final int finalRows;
        final int totalRows;
        final Rational[] vector;
        final Rational[] dual;
        final Rational objective;

        Outcome(ExactRelaxation.Status status, String reason, List<Round> rounds, int finalRows, int totalRows,
                Rational[] vector, Rational[] dual, Rational objective) {
            this.status = status;
            this.reason = reason;
            this.rounds = rounds;
            this.finalRows = finalRows;
            this.totalRows = totalRows;
            this.vector = vector;
            this.dual = dual;
            this.objective = objective;
        }
    }

    static final class Round {
        final int rows;
        final int violations;
        final int pivots;
        final long nanos;
        final Rational lowerBound;
        final ImProfile.Phase profile;

        Round(int rows, int violations, int pivots, long nanos, Rational lowerBound, ImProfile.Phase profile) {
            this.rows = rows;
            this.violations = violations;
            this.pivots = pivots;
            this.nanos = nanos;
            this.lowerBound = lowerBound;
            this.profile = profile;
        }
    }

    private static final class Row {
        final Rational[] coefficients;
        final Rational right;
        final int resourceRow;

        Row(Rational[] coefficients, Rational right, int resourceRow) {
            this.coefficients = coefficients;
            this.right = right;
            this.resourceRow = resourceRow;
        }
    }
}

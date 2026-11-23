package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/** 逐坐标枚举资源断点以改进整数候选；局部改进只作为 incumbent，不提供全局最优证明。 */
final class IntegerCandidateRepair {
    private final IntegerModel model;
    private final IntegerSolver.Bounds bounds;
    private final SearchBudget budget;
    private final ImProfile.Phase profile;
    private final BigInteger[] objective;
    private final BigInteger[][] fixedCosts;
    private final BigInteger[] fixedValues;
    private final Map<Integer, List<IntegerModel.SeedActivation>> seeds = new TreeMap<>();
    private final int[] deficitColumns;
    private final int[] sourceColumns;
    private final List<Map<Integer, BigInteger>> activityColumns = new ArrayList<>();
    private final BigInteger[] residual;
    private final BigInteger[] executions;
    private BigInteger[] vector;
    private BigInteger value;

    private IntegerCandidateRepair(IntegerModel model, BigInteger[] vector, BigInteger[] objective,
            BigInteger[][] fixedCosts, BigInteger[] fixedValues, IntegerSolver.Bounds bounds, SearchBudget budget,
            ImProfile.Phase profile) {
        this.model = model;
        this.bounds = bounds;
        this.budget = budget;
        this.profile = profile;
        this.objective = objective;
        this.fixedCosts = fixedCosts;
        this.fixedValues = fixedValues;
        this.deficitColumns = model.deficitCol();
        this.sourceColumns = model.sourceCol();
        this.vector = vector;
        this.executions = Arrays.copyOf(vector, model.variables.size());
        this.value = dot(objective, vector);
        this.residual = model.b();
        for (int col = 0; col < model.structuralColumns; col++) {
            if (model.kind(col) == IntegerModel.ActivityKind.INVENTORY_SOURCE) {
                continue;
            }
            for (Map.Entry<Integer, BigInteger> entry : model.columns.get(col).entrySet()) {
                this.residual[entry.getKey()] = this.residual[entry.getKey()]
                        .subtract(entry.getValue().multiply(vector[col]));
            }
        }
        for (IntegerModel.SeedActivation seed : model.seedActivations) {
            this.seeds.computeIfAbsent(seed.resourceRow, ignored -> new ArrayList<>()).add(seed);
        }
        for (int col = 0; col < model.variables.size(); col++) {
            this.activityColumns.add(new TreeMap<>(model.columns.get(col)));
        }
        for (IntegerModel.ActivityLink link : model.activityLinks) {
            for (Map.Entry<Integer, BigInteger> entry : model.columns.get(link.outputColumn).entrySet()) {
                this.activityColumns.get(link.executionColumn).merge(entry.getKey(), entry.getValue(), BigInteger::add);
            }
        }
    }

    static BigInteger[] improve(IntegerModel model, BigInteger[] vector, BigInteger[] objective,
            BigInteger[][] fixedCosts, BigInteger[] fixedValues, IntegerSolver.Bounds bounds, SearchBudget budget)
            throws InterruptedException {
        return improve(model, vector, objective, fixedCosts, fixedValues, bounds, budget, null);
    }

    static BigInteger[] improve(IntegerModel model, BigInteger[] vector, BigInteger[] objective,
            BigInteger[][] fixedCosts, BigInteger[] fixedValues, IntegerSolver.Bounds bounds, SearchBudget budget,
            ImProfile.Phase profile) throws InterruptedException {
        if (fixedCosts.length != fixedValues.length) {
            throw new IllegalArgumentException("整数候选固定目标维度不一致");
        }
        IntegerCandidateRepair repair = new IntegerCandidateRepair(model, vector, objective, fixedCosts, fixedValues,
                bounds, budget, profile);
        return repair.improve();
    }

    private static BigInteger divideFloor(BigInteger numerator, BigInteger denominator) {
        if (denominator.signum() < 0) {
            numerator = numerator.negate();
            denominator = denominator.negate();
        }
        BigInteger[] qr = numerator.divideAndRemainder(denominator);
        return qr[1].signum() < 0 ? qr[0].subtract(BigInteger.ONE) : qr[0];
    }

    private static BigInteger divideCeil(BigInteger numerator, BigInteger denominator) {
        if (denominator.signum() < 0) {
            numerator = numerator.negate();
            denominator = denominator.negate();
        }
        BigInteger[] qr = numerator.divideAndRemainder(denominator);
        return qr[1].signum() > 0 ? qr[0].add(BigInteger.ONE) : qr[0];
    }

    private static BigInteger dot(BigInteger[] cost, BigInteger[] vector) {
        BigInteger result = BigInteger.ZERO;
        for (int col = 0; col < cost.length; col++) {
            if (cost[col].signum() != 0 && vector[col].signum() != 0) {
                result = result.add(cost[col].multiply(vector[col]));
            }
        }
        return result;
    }

    private BigInteger[] improve() throws InterruptedException {
        verifyFixedTargets("入口");
        boolean changed = true;
        while (changed) {
            if (this.profile != null) {
                this.profile.repairPasses++;
            }
            changed = false;
            for (int col = 0; col < this.executions.length; col++) {
                this.budget.check();
                BigInteger[] candidate = bestAt(col);
                if (candidate != null) {
                    accept(col, candidate[0], candidate[1]);
                    changed = true;
                }
            }
        }
        this.vector = this.model.complete(this.executions);
        BigInteger verified = dot(this.objective, this.vector);
        if (!verified.equals(this.value)) {
            throw new ArithmeticException("整数候选最终目标不一致: incremental=" + this.value + ",verified=" + verified);
        }
        verifyFixedTargets("最终");
        return this.vector;
    }

    private void verifyFixedTargets(String phase) {
        for (int index = 0; index < this.fixedCosts.length; index++) {
            BigInteger actual = dot(this.fixedCosts[index], this.vector);
            if (!actual.equals(this.fixedValues[index])) {
                throw new ArithmeticException("整数候选" + phase + "固定目标不一致: index=" + index + ",actual="
                        + actual + ",expected=" + this.fixedValues[index] + ",cost="
                        + Arrays.toString(this.fixedCosts[index]) + ",executions=" + Arrays.toString(this.executions));
            }
        }
    }

    /** 返回次数与目标值；只接受严格改进，杜绝平局循环。 */
    private BigInteger[] bestAt(int col) throws InterruptedException {
        BigInteger current = this.executions[col];
        TreeSet<BigInteger> candidates = new TreeSet<>();
        candidates.add(current);
        candidates.add(BigInteger.ZERO);
        candidates.add(BigInteger.ONE);
        candidates.add(this.bounds.lower[col]);
        if (this.bounds.upper[col] != null) {
            candidates.add(this.bounds.upper[col]);
        }
        TreeSet<Integer> affected = affectedRows(col);
        for (int row : affected) {
            BigInteger coefficient = this.activityColumns.get(col).getOrDefault(row, BigInteger.ZERO);
            if (coefficient.signum() == 0) {
                continue;
            }
            BigInteger constant = this.residual[row].add(coefficient.multiply(current));
            BigInteger stock = this.model.stockLimit(row);
            BigInteger inactiveSeed = seedRequirement(row, col, BigInteger.ZERO);
            BigInteger activeSeed = seedRequirement(row, col, BigInteger.ONE);
            for (BigInteger threshold : new BigInteger[] { BigInteger.ZERO, stock, inactiveSeed, activeSeed }) {
                BigInteger numerator = constant.subtract(threshold);
                candidates.add(divideFloor(numerator, coefficient));
                candidates.add(divideCeil(numerator, coefficient));
            }
        }
        BigInteger bestCount = null;
        BigInteger bestValue = null;
        for (BigInteger count : candidates) {
            if (count.signum() < 0 || count.compareTo(this.bounds.lower[col]) < 0
                    || this.bounds.upper[col] != null && count.compareTo(this.bounds.upper[col]) > 0) {
                continue;
            }
            this.budget.check();
            if (this.profile != null) {
                this.profile.repairEvaluations++;
            }
            BigInteger candidate = valueAt(col, count, current, affected, this.objective, this.value);
            if (candidate == null || bestValue != null && candidate.compareTo(bestValue) >= 0
                    || bestValue == null && candidate.compareTo(this.value) >= 0 || !fixedAt(col, count, current, affected)) {
                continue;
            }
            bestCount = count;
            bestValue = candidate;
        }
        return bestCount == null ? null : new BigInteger[] { bestCount, bestValue };
    }

    private boolean fixedAt(int col, BigInteger count, BigInteger current, TreeSet<Integer> affected) {
        for (int index = 0; index < this.fixedCosts.length; index++) {
            BigInteger[] cost = this.fixedCosts[index];
            BigInteger before = dot(cost, this.vector);
            BigInteger candidate = valueAt(col, count, current, affected, cost, before);
            if (candidate == null || candidate.compareTo(this.fixedValues[index]) != 0) {
                return false;
            }
        }
        return true;
    }

    private BigInteger valueAt(int col, BigInteger count, BigInteger current, TreeSet<Integer> affected,
            BigInteger[] cost, BigInteger before) {
        BigInteger result = before.add(cost[col].multiply(count.subtract(current)));
        for (int row : affected) {
            BigInteger coefficient = this.activityColumns.get(col).getOrDefault(row, BigInteger.ZERO);
            BigInteger required = this.residual[row].subtract(coefficient.multiply(count.subtract(current)));
            BigInteger seed = seedRequirement(row, col, count);
            if (this.model.stockLimit(row).compareTo(seed) < 0) {
                return null;
            }
            BigInteger available = required.max(seed).max(BigInteger.ZERO).min(this.model.stockLimit(row));
            BigInteger deficit = required.subtract(available).max(BigInteger.ZERO);
            int deficitColumn = this.deficitColumns[row];
            if (count.equals(current) && !deficit.equals(this.vector[deficitColumn])) {
                throw new ArithmeticException("整数候选未变坐标却改变缺料: col=" + col + ",row=" + row + ",required="
                        + required + ",available=" + available + ",expected=" + this.vector[deficitColumn]
                        + ",actual=" + deficit + ",seed=" + seed + ",coefficient=" + coefficient);
            }
            result = result.add(cost[deficitColumn].multiply(deficit.subtract(this.vector[deficitColumn])));
        }
        return result;
    }

    private void accept(int col, BigInteger count, BigInteger value) {
        BigInteger difference = count.subtract(this.executions[col]);
        for (Map.Entry<Integer, BigInteger> entry : this.activityColumns.get(col).entrySet()) {
            this.residual[entry.getKey()] = this.residual[entry.getKey()].subtract(entry.getValue().multiply(difference));
        }
        if (this.profile != null) {
            this.profile.repairAccepted++;
        }
        BigInteger previous = this.executions[col];
        this.executions[col] = count;
        this.vector[col] = count;
        for (IntegerModel.ActivityLink link : this.model.activityLinks) {
            if (link.executionColumn == col) {
                this.vector[link.outputColumn] = count;
            }
        }
        for (IntegerModel.SeedActivation seed : this.model.seedActivations) {
            if (seed.executionColumn == col) {
                this.vector[seed.activationColumn] = count.signum() > 0 ? BigInteger.ONE : BigInteger.ZERO;
            }
        }
        for (int row : affectedRows(col)) {
            BigInteger required = this.residual[row];
            BigInteger seed = seedRequirement(row, col, count);
            BigInteger available = required.max(seed).max(BigInteger.ZERO).min(this.model.stockLimit(row));
            if (this.sourceColumns[row] >= 0) {
                this.vector[this.sourceColumns[row]] = available;
            }
            this.vector[this.deficitColumns[row]] = required.subtract(available).max(BigInteger.ZERO);
        }
        if (this.fixedCosts.length > 0) {
            this.vector = this.model.complete(this.executions);
        }
        verifyFixedTargets("接受");
        BigInteger verified = dot(this.objective, this.vector);
        if (!verified.equals(value)) {
            throw new ArithmeticException("整数候选增量目标与完整模型不一致: col=" + col + ",from=" + previous
                    + ",to=" + count + ",incremental=" + value + ",stateValue=" + this.value + ",verified="
                    + verified + ",executions=" + Arrays.toString(this.executions) + ",residual="
                    + Arrays.toString(this.residual) + ",cost=" + Arrays.toString(this.objective) + ",vector="
                    + Arrays.toString(this.vector));
        }
        this.value = value;
    }

    private TreeSet<Integer> affectedRows(int col) {
        TreeSet<Integer> result = new TreeSet<>(this.activityColumns.get(col).keySet());
        for (IntegerModel.SeedActivation seed : this.model.seedActivations) {
            if (seed.executionColumn == col) {
                result.add(seed.resourceRow);
            }
        }
        return result;
    }

    private BigInteger seedRequirement(int row, int changedColumn, BigInteger count) {
        BigInteger result = BigInteger.ZERO;
        for (IntegerModel.SeedActivation seed : this.seeds.getOrDefault(row, java.util.Collections.emptyList())) {
            BigInteger execution = seed.executionColumn == changedColumn ? count : this.executions[seed.executionColumn];
            if (execution.signum() > 0) {
                result = result.add(seed.amount);
            }
        }
        return result;
    }
}

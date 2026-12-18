package com.github.aeddddd.ae2enhanced.im;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 多输出撕裂 DAG 求值器；返回原模型完整向量及精确缺料，不提供最优证明。 */
final class TornDagEvaluator {
    enum Reason {
        NONE, DIMENSION, FIXED_BOUNDS, RESIDUAL_SEED, OUTPUT_CONFLICT, RESIDUAL_CYCLE, UPPER_BOUND
    }

    static final class Result {
        final BigInteger[] vector;
        final Reason reason;
        final int detail;
        final int visitedActivities;
        final int residualActivities;

        Result(BigInteger[] vector, Reason reason, int detail, int visitedActivities, int residualActivities) {
            this.vector = vector;
            this.reason = reason;
            this.detail = detail;
            this.visitedActivities = visitedActivities;
            this.residualActivities = residualActivities;
        }

        boolean accepted() {
            return this.vector != null;
        }
    }

    private TornDagEvaluator() {
    }

    static Result evaluate(IntegerModel model, boolean[] fixed, BigInteger[] fixedValues, SearchBudget budget)
            throws InterruptedException {
        int variables = model.variables.size();
        int rows = model.keys.size();
        if (fixed.length != variables || fixedValues.length != variables) {
            return new Result(null, Reason.DIMENSION, variables, 0, 0);
        }
        BigInteger[] executions = new BigInteger[variables];
        Arrays.fill(executions, BigInteger.ZERO);
        BigInteger[] demand = model.b();
        Map<Integer, List<Integer>> linkedByExecution = new TreeMap<>();
        for (IntegerModel.ActivityLink link : model.activityLinks) {
            linkedByExecution.computeIfAbsent(link.executionColumn, ignored -> new ArrayList<>()).add(link.outputColumn);
        }
        int fixedCount = 0;
        for (int col = 0; col < variables; col++) {
            if (!fixed[col]) {
                continue;
            }
            fixedCount++;
            BigInteger count = fixedValues[col];
            if (count == null || count.signum() < 0
                    || model.variables.get(col).upper != null && count.compareTo(model.variables.get(col).upper) > 0) {
                return new Result(null, Reason.FIXED_BOUNDS, col, 0, variables - fixedCount);
            }
            executions[col] = count;
            for (Map.Entry<Integer, BigInteger> entry : model.columns.get(col).entrySet()) {
                demand[entry.getKey()] = demand[entry.getKey()].subtract(entry.getValue().multiply(count));
            }
            for (int linked : linkedByExecution.getOrDefault(col, Collections.emptyList())) {
                for (Map.Entry<Integer, BigInteger> entry : model.columns.get(linked).entrySet()) {
                    demand[entry.getKey()] = demand[entry.getKey()].subtract(entry.getValue().multiply(count));
                }
            }
        }
        BigInteger[] seedRequirements = new BigInteger[rows];
        Arrays.fill(seedRequirements, BigInteger.ZERO);
        BigInteger[] catalysts = new BigInteger[rows];
        Arrays.fill(catalysts, BigInteger.ZERO);
        for (IntegerModel.SeedActivation seed : model.seedActivations) {
            if (!fixed[seed.executionColumn]) {
                return new Result(null, Reason.RESIDUAL_SEED, seed.executionColumn, 0, variables - fixedCount);
            }
            if (executions[seed.executionColumn].signum() > 0) {
                if (model.isReturnedCatalyst(seed)) {
                    catalysts[seed.resourceRow] = catalysts[seed.resourceRow].max(seed.amount);
                } else {
                    seedRequirements[seed.resourceRow] = seedRequirements[seed.resourceRow].add(seed.amount);
                }
            }
        }
        for (int row = 0; row < rows; row++) {
            seedRequirements[row] = seedRequirements[row].max(catalysts[row]);
            if (model.stockLimit(row).compareTo(seedRequirements[row]) < 0) {
                return new Result(null, Reason.FIXED_BOUNDS, row, 0, variables - fixedCount);
            }
            BigInteger freeStock = model.stockLimit(row).subtract(seedRequirements[row]);
            demand[row] = demand[row].subtract(freeStock).max(BigInteger.ZERO);
        }
        Map<Integer, Map<Integer, BigInteger>> outputs = new TreeMap<>();
        int[] producer = new int[rows];
        int[] consumers = new int[rows];
        int[] remainingOutputs = new int[variables];
        Arrays.fill(producer, -1);
        for (int col = 0; col < variables; col++) {
            if (fixed[col]) {
                continue;
            }
            Map<Integer, BigInteger> activityOutputs = new TreeMap<>();
            for (Map.Entry<Integer, BigInteger> entry : model.columns.get(col).entrySet()) {
                if (entry.getValue().signum() > 0) {
                    activityOutputs.merge(entry.getKey(), entry.getValue(), BigInteger::add);
                } else if (entry.getValue().signum() < 0) {
                    consumers[entry.getKey()]++;
                }
            }
            for (int linked : linkedByExecution.getOrDefault(col, Collections.emptyList())) {
                for (Map.Entry<Integer, BigInteger> entry : model.columns.get(linked).entrySet()) {
                    if (entry.getValue().signum() > 0) {
                        activityOutputs.merge(entry.getKey(), entry.getValue(), BigInteger::add);
                    }
                }
            }
            for (int row : activityOutputs.keySet()) {
                if (producer[row] >= 0) {
                    return new Result(null, Reason.OUTPUT_CONFLICT, row, 0, variables - fixedCount);
                }
                producer[row] = col;
            }
            outputs.put(col, activityOutputs);
            remainingOutputs[col] = activityOutputs.size();
        }
        ArrayDeque<Integer> pending = new ArrayDeque<>();
        for (int row = 0; row < rows; row++) {
            if (consumers[row] == 0 && producer[row] >= 0) {
                int col = producer[row];
                if (--remainingOutputs[col] == 0) {
                    pending.addLast(col);
                }
            }
        }
        int visited = 0;
        while (!pending.isEmpty()) {
            int col = pending.removeFirst();
            visited++;
            if ((visited & 63) == 0) {
                budget.check();
            }
            BigInteger count = BigInteger.ZERO;
            for (Map.Entry<Integer, BigInteger> entry : outputs.get(col).entrySet()) {
                int row = entry.getKey();
                BigInteger coefficient = entry.getValue();
                if (demand[row].signum() > 0) {
                    BigInteger[] qr = demand[row].divideAndRemainder(coefficient);
                    BigInteger required = qr[1].signum() == 0 ? qr[0] : qr[0].add(BigInteger.ONE);
                    count = count.max(required);
                }
            }
            if (model.variables.get(col).upper != null && count.compareTo(model.variables.get(col).upper) > 0) {
                return new Result(null, Reason.UPPER_BOUND, col, visited, variables - fixedCount);
            }
            executions[col] = count;
            for (Map.Entry<Integer, BigInteger> entry : model.columns.get(col).entrySet()) {
                demand[entry.getKey()] = demand[entry.getKey()].subtract(entry.getValue().multiply(count));
            }
            for (int linked : linkedByExecution.getOrDefault(col, Collections.emptyList())) {
                for (Map.Entry<Integer, BigInteger> entry : model.columns.get(linked).entrySet()) {
                    demand[entry.getKey()] = demand[entry.getKey()].subtract(entry.getValue().multiply(count));
                }
            }
            for (Map.Entry<Integer, BigInteger> entry : model.columns.get(col).entrySet()) {
                if (entry.getValue().signum() >= 0) {
                    continue;
                }
                int row = entry.getKey();
                if (--consumers[row] == 0 && producer[row] >= 0) {
                    int owner = producer[row];
                    if (--remainingOutputs[owner] == 0) {
                        pending.addLast(owner);
                    }
                }
            }
        }
        if (visited != outputs.size()) {
            return new Result(null, Reason.RESIDUAL_CYCLE, visited, visited, outputs.size());
        }
        return new Result(model.complete(executions), Reason.NONE, 0, visited, outputs.size());
    }
}

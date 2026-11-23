package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

/** 枢纽主问题：有限定义域穷举证明，较大定义域只做精确求值的候选修复。 */
final class HubCandidateMaster {
    private static final int MAX_EXACT_STATES = 100000;
    private static final int MAX_REPAIR_PASSES = 8;

    static final class Result {
        final BigInteger[] vector;
        final List<BigInteger> objectives;
        final boolean exhausted;
        final List<Integer> branchOrder;

        Result(BigInteger[] vector, List<BigInteger> objectives, boolean exhausted, List<Integer> branchOrder) {
            this.vector = vector;
            this.objectives = objectives;
            this.exhausted = exhausted;
            this.branchOrder = java.util.Collections.unmodifiableList(new ArrayList<>(branchOrder));
        }
    }

    private HubCandidateMaster() {
    }

    static Result solve(IntegerModel model, List<Integer> demandRows, SearchBudget budget, ImProfile.Phase profile)
            throws InterruptedException {
        BigInteger[] values = new BigInteger[model.variables.size()];
        Arrays.fill(values, BigInteger.ZERO);
        List<Integer> allColumns = new ArrayList<>();
        boolean[] allFixed = new boolean[model.variables.size()];
        Arrays.fill(allFixed, true);
        for (int col = 0; col < model.variables.size(); col++) {
            allColumns.add(col);
        }
        Search exact = new Search(model, demandRows, allColumns, allFixed, values, budget, profile);
        if (exact.finiteStates()) {
            if (profile != null) {
                profile.hubColumns = allColumns.size();
            }
            return exact.enumerate();
        }
        HubStructure structure = HubStructure.analyze(model, budget);
        if (!structure.usable()) {
            if (profile != null) {
                profile.hubColumns = structure.hubs.size();
                profile.hubRejection = "STRUCTURE cycle=" + structure.residualCycle + ",conflicts="
                        + structure.outputConflicts + ",seeds=" + structure.residualSeeds;
            }
            return new Result(null, null, false, structure.hubs);
        }
        List<Integer> hubs = new ArrayList<>(structure.hubs);
        boolean[] fixed = structure.fixedColumns(model.variables.size());
        for (int col = 0; col < model.variables.size(); col++) {
            if (fixed[col]) {
                continue;
            }
            boolean producesDemand = false;
            for (int row : demandRows) {
                BigInteger coefficient = model.columns.get(col).get(row);
                if (coefficient != null && coefficient.signum() > 0) {
                    producesDemand = true;
                    break;
                }
            }
            if (producesDemand) {
                fixed[col] = true;
                hubs.add(col);
            }
        }
        if (profile != null) {
            profile.hubColumns = hubs.size();
        }
        if (hubs.size() > 96) {
            if (profile != null) {
                profile.hubRejection = "HUB_DOMAIN:" + hubs.size();
            }
            return new Result(null, null, false, hubs);
        }
        Search search = new Search(model, demandRows, hubs, fixed, values, budget, profile);
        return search.repair();
    }

    private static final class Search {
        final IntegerModel model;
        final boolean[] demand;
        final List<Integer> hubs;
        final boolean[] fixed;
        final BigInteger[] values;
        final SearchBudget budget;
        final ImProfile.Phase profile;
        BigInteger[] bestVector;
        List<BigInteger> bestObjectives;
        boolean structuralFailure;

        Search(IntegerModel model, List<Integer> demandRows, List<Integer> hubs, boolean[] fixed,
                BigInteger[] values, SearchBudget budget, ImProfile.Phase profile) {
            this.model = model;
            this.hubs = hubs;
            this.fixed = fixed;
            this.values = values;
            this.budget = budget;
            this.profile = profile;
            this.demand = new boolean[model.keys.size()];
            for (int row : demandRows) {
                this.demand[row] = true;
            }
        }

        boolean finiteStates() {
            long states = 1L;
            for (int col : this.hubs) {
                BigInteger upper = this.model.variables.get(col).upper;
                if (upper == null) {
                    return false;
                }
                BigInteger domain = upper.add(BigInteger.ONE);
                if (domain.signum() <= 0 || domain.compareTo(BigInteger.valueOf(MAX_EXACT_STATES)) > 0
                        || states > MAX_EXACT_STATES / domain.longValue()) {
                    return false;
                }
                states *= domain.longValue();
            }
            return states <= MAX_EXACT_STATES;
        }

        Result enumerate() throws InterruptedException {
            enumerateAt(0);
            if (this.profile != null && !this.structuralFailure) {
                this.profile.hubExact = true;
            }
            return new Result(this.bestVector, this.bestObjectives, !this.structuralFailure, this.hubs);
        }

        private void enumerateAt(int index) throws InterruptedException {
            if (index == this.hubs.size()) {
                evaluate();
                return;
            }
            int col = this.hubs.get(index);
            BigInteger upper = this.model.variables.get(col).upper;
            for (BigInteger value = BigInteger.ZERO; value.compareTo(upper) <= 0; value = value.add(BigInteger.ONE)) {
                this.values[col] = value;
                enumerateAt(index + 1);
            }
            this.values[col] = BigInteger.ZERO;
        }

        Result repair() throws InterruptedException {
            for (int mode = 0; mode < 4; mode++) {
                for (int col : this.hubs) {
                    this.values[col] = switchValue(col, mode);
                }
                evaluate();
            }
            for (int pass = 0; pass < MAX_REPAIR_PASSES; pass++) {
                boolean changed = false;
                for (int col : this.hubs) {
                    BigInteger before = this.values[col];
                    BigInteger bestValue = before;
                    List<BigInteger> beforeObjectives = this.bestObjectives;
                    for (BigInteger value : breakpoints(col, before)) {
                        this.values[col] = value;
                        List<BigInteger> objectives = evaluate();
                        if (objectives != null && (beforeObjectives == null || compare(objectives, beforeObjectives) < 0)) {
                            bestValue = value;
                            beforeObjectives = objectives;
                        }
                    }
                    this.values[col] = bestValue;
                    if (!bestValue.equals(before)) {
                        changed = true;
                        evaluate();
                    } else {
                        this.bestObjectives = beforeObjectives;
                    }
                }
                if (!changed) {
                    break;
                }
            }
            return new Result(this.bestVector, this.bestObjectives, false, this.hubs);
        }

        private TreeSet<BigInteger> breakpoints(int col, BigInteger current) {
            TreeSet<BigInteger> result = new TreeSet<>();
            result.add(current);
            result.add(BigInteger.ZERO);
            result.add(BigInteger.ONE);
            BigInteger upper = this.model.variables.get(col).upper;
            if (upper != null) {
                result.add(upper);
            }
            for (java.util.Map.Entry<Integer, BigInteger> entry : this.model.columns.get(col).entrySet()) {
                int row = entry.getKey();
                BigInteger coefficient = entry.getValue();
                result.add(this.model.stockLimit(row));
                if (coefficient.signum() > 0 && this.model.rhs(row).signum() > 0) {
                    BigInteger[] qr = this.model.rhs(row).divideAndRemainder(coefficient);
                    result.add(qr[0]);
                    if (qr[1].signum() != 0) {
                        result.add(qr[0].add(BigInteger.ONE));
                    }
                }
            }
            result.removeIf(value -> value.signum() < 0 || upper != null && value.compareTo(upper) > 0);
            return result;
        }

        private BigInteger switchValue(int col, int mode) {
            switch (mode) {
                case 0:
                    return BigInteger.ZERO;
                case 1:
                    return BigInteger.ONE;
                case 2:
                    BigInteger stock = null;
                    for (java.util.Map.Entry<Integer, BigInteger> entry : this.model.columns.get(col).entrySet()) {
                        if (entry.getValue().signum() < 0) {
                            BigInteger limit = this.model.stockLimit(entry.getKey());
                            if (limit.signum() > 0 && (stock == null || limit.compareTo(stock) < 0)) {
                                stock = limit;
                            }
                        }
                    }
                    return stock == null ? BigInteger.ZERO : stock;
                case 3:
                    BigInteger upper = this.model.variables.get(col).upper;
                    return upper == null ? BigInteger.ZERO : upper;
                default:
                    throw new IllegalArgumentException("未知枢纽候选模式");
            }
        }

        List<BigInteger> evaluate() throws InterruptedException {
            this.budget.check();
            if (this.profile != null) {
                this.profile.hubEvaluations++;
            }
            TornDagEvaluator.Result evaluated = TornDagEvaluator.evaluate(this.model, this.fixed, this.values,
                    this.budget);
            if (!evaluated.accepted()) {
                if (evaluated.reason != TornDagEvaluator.Reason.FIXED_BOUNDS
                        && evaluated.reason != TornDagEvaluator.Reason.UPPER_BOUND) {
                    this.structuralFailure = true;
                    if (this.profile != null) {
                        this.profile.hubRejection = evaluated.reason.name() + ':' + evaluated.detail;
                    }
                }
                return null;
            }
            List<BigInteger> objectives = IntegerSolver.evaluateObjectives(this.model, this.demand, evaluated.vector);
            if (this.bestVector == null || compare(objectives, this.bestObjectives) < 0) {
                this.bestVector = evaluated.vector;
                this.bestObjectives = objectives;
                if (this.profile != null) {
                    this.profile.hubCandidates++;
                }
            }
            return objectives;
        }
    }

    private static int compare(List<BigInteger> first, List<BigInteger> second) {
        for (int index = 0; index < first.size(); index++) {
            int comparison = first.get(index).compareTo(second.get(index));
            if (comparison != 0) {
                return comparison;
            }
        }
        return 0;
    }
}

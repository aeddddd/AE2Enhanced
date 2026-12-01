package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 以精确 LP Benders 下界搜索分隔活动，条件分量只在主活动取整后提交整数候选。 */
final class SeparatorSolver {
    private final SeparatorModel decomposition;
    private final List<Integer> demandRows;
    private final boolean[] demand;
    private final SearchBudget budget;
    private final ImProfile.Solve profile;
    private final int startNodes;
    private final int startPivots;
    private final List<PartState> parts = new ArrayList<>();
    private final List<IntegerSolver.ContinuousObjective> masterFixed = new ArrayList<>();
    private final List<Cut> cuts = new ArrayList<>();
    private final Set<String> cutKeys = new HashSet<>();
    private Candidate best;

    private SeparatorSolver(SeparatorModel decomposition, List<Integer> demandRows, SearchBudget budget,
            ImProfile.Solve profile) {
        this.decomposition = decomposition;
        this.demandRows = demandRows;
        this.demand = new boolean[decomposition.model.keys.size()];
        for (int row : demandRows) {
            this.demand[row] = true;
        }
        this.budget = budget;
        this.profile = profile;
        this.startNodes = budget.nodes();
        this.startPivots = budget.pivots();
        for (SeparatorModel.Part part : decomposition.parts) {
            this.parts.add(new PartState(part));
        }
    }

    static IntegerSolver.Result trySolveForTest(IntegerModel model, List<Integer> demandRows, SearchBudget budget,
            ImProfile.Solve profile) throws InterruptedException {
        int nodes = budget.nodes();
        int pivots = budget.pivots();
        try {
            IntegerModel reduced = StockSourceElimination.apply(model);
            SeparatorModel decomposition = SeparatorModel.create(reduced, demandRows, budget);
            if (decomposition == null) {
                return null;
            }
            if (profile != null) {
                profile.kind = "SEPARATOR(" + decomposition.parts.size() + ",master="
                        + decomposition.master.model.variables.size() + ",max=" + decomposition.largestPartRows + ")";
                profile.structure = decomposition.separatorKeys.toString();
            }
            IntegerSolver.Result transformed = new SeparatorSolver(decomposition, demandRows, budget, profile).solve();
            return transformed == null ? null : IntegerSolver.restoreOriginal(model, transformed, demandRows);
        } catch (SearchBudget.BudgetException | ArithmeticException e) {
            return IntegerSolver.Result.failure(IntegerSolver.Status.UNRESOLVED, e.getMessage(),
                    budget.nodes() - nodes, budget.pivots() - pivots);
        }
    }

    private static IntegerSolver.Bounds withUpper(IntegerSolver.Bounds source, int col, BigInteger value) {
        BigInteger[] lower = source.lower.clone();
        BigInteger[] upper = source.upper.clone();
        upper[col] = upper[col] == null ? value : upper[col].min(value);
        return new IntegerSolver.Bounds(lower, upper);
    }

    private static IntegerSolver.Bounds withLower(IntegerSolver.Bounds source, int col, BigInteger value) {
        BigInteger[] lower = source.lower.clone();
        BigInteger[] upper = source.upper.clone();
        lower[col] = lower[col].max(value);
        return new IntegerSolver.Bounds(lower, upper);
    }

    private static boolean valid(IntegerSolver.Bounds bounds) {
        if (bounds == null) {
            return false;
        }
        for (int col = 0; col < bounds.lower.length; col++) {
            if (bounds.upper[col] != null && bounds.lower[col].compareTo(bounds.upper[col]) > 0) {
                return false;
            }
        }
        return true;
    }

    private static IntegerSolver.Bounds extend(IntegerSolver.Bounds source, int extra) {
        BigInteger[] lower = Arrays.copyOf(source.lower, source.lower.length + extra);
        Arrays.fill(lower, source.lower.length, lower.length, BigInteger.ZERO);
        BigInteger[] upper = Arrays.copyOf(source.upper, source.upper.length + extra);
        return new IntegerSolver.Bounds(lower, upper);
    }

    private static Rational[] extend(Rational[] source, int extra) {
        Rational[] result = Arrays.copyOf(source, source.length + extra);
        Arrays.fill(result, source.length, result.length, Rational.ZERO);
        return result;
    }

    private static Rational[] cost(BigInteger[] source, int extra) {
        Rational[] result = new Rational[source.length + extra];
        for (int col = 0; col < source.length; col++) {
            result[col] = Rational.of(source[col]);
        }
        for (int index = 0; index < extra; index++) {
            result[source.length + index] = Rational.ONE;
        }
        return result;
    }

    private static Rational directObjective(Rational[] cost, Rational[] vector) {
        Rational result = Rational.ZERO;
        for (int col = 0; col < vector.length; col++) {
            result = result.add(cost[col].multiply(vector[col]));
        }
        return result;
    }

    private static Rational dot(Rational[] left, Rational[] right) {
        Rational result = Rational.ZERO;
        for (int col = 0; col < left.length; col++) {
            result = result.add(left[col].multiply(right[col]));
        }
        return result;
    }

    private static boolean allZero(BigInteger[] values) {
        for (BigInteger value : values) {
            if (value.signum() != 0) {
                return false;
            }
        }
        return true;
    }

    private IntegerSolver.Result solve() throws InterruptedException {
        for (int stage = 0; stage < 5; stage++) {
            BigInteger[] integerCost = IntegerSolver.stageCost(this.decomposition.master.model,
                    this.decomposition.master.demandRows, stage);
            if (allZero(integerCost)) {
                Rational[] masterCost = cost(integerCost, 0);
                this.masterFixed.add(new IntegerSolver.ContinuousObjective(masterCost, Rational.ZERO));
                for (PartState part : this.parts) {
                    part.fixed.add(new IntegerSolver.ContinuousObjective(cost(
                            IntegerSolver.stageCost(part.part.model, part.part.demandRows, stage), 0), Rational.ZERO));
                }
                continue;
            }
            Candidate stageBest = solveStage(stage);
            if (stageBest == null) {
                return IntegerSolver.Result.failure(this.best == null ? IntegerSolver.Status.INFEASIBLE
                        : IntegerSolver.Status.UNRESOLVED, "分隔主搜索未闭合",
                        this.budget.nodes() - this.startNodes, this.budget.pivots() - this.startPivots);
            }
            this.best = stageBest;
            if (this.best.vector == null) {
                return IntegerSolver.Result.failure(IntegerSolver.Status.INFEASIBLE, "分隔模型没有整数候选",
                        this.budget.nodes() - this.startNodes, this.budget.pivots() - this.startPivots);
            }
        }
        if (this.best == null) {
            return IntegerSolver.Result.failure(IntegerSolver.Status.UNRESOLVED, "分隔模型未开始求解",
                    this.budget.nodes() - this.startNodes, this.budget.pivots() - this.startPivots);
        }
        this.decomposition.model.verify(this.best.vector);
        return IntegerSolver.result(this.decomposition.model, this.best.vector, this.best.objectives,
                this.best.objectives, this.budget.nodes() - this.startNodes, this.budget.pivots() - this.startPivots,
                false);
    }

    private Candidate solveStage(int stage) throws InterruptedException {
        this.cuts.clear();
        this.cutKeys.clear();
        NodeLp root = null;
        Candidate incumbent = null;
        Deque<IntegerSolver.Bounds> pending = new ArrayDeque<>();
        pending.push(IntegerSolver.rootBounds(this.decomposition.master.model,
                this.decomposition.master.model.columns.size()));
        while (!pending.isEmpty()) {
            this.budget.enterNode();
            IntegerSolver.Bounds bounds = pending.pop();
            NodeLp node = solveNode(stage, bounds);
            if (root == null) {
                root = node;
            }
            if (node.status == ExactRelaxation.Status.INFEASIBLE) {
                continue;
            }
            if (node.status != ExactRelaxation.Status.OPTIMAL) {
                return null;
            }
            if (incumbent != null && node.objective.ceil().compareTo(incumbent.objectives.get(stage)) >= 0) {
                continue;
            }
            if (integral(node.masterVector)) {
                Candidate candidate = evaluateInteger(stage, node.masterVector);
                if (candidate != null) {
                    if (incumbent == null || candidate.objectives.get(stage)
                            .compareTo(incumbent.objectives.get(stage)) < 0) {
                        incumbent = candidate;
                    }
                    if (candidate.objectives.get(stage).compareTo(node.objective.ceil()) == 0) {
                        continue;
                    }
                }
            }
            IntegerSolver.Bounds[] branches = branch(bounds, node.masterVector);
            if (branches == null) {
                return null;
            }
            if (branches[1] != null) {
                pending.push(branches[1]);
            }
            if (branches[0] != null) {
                pending.push(branches[0]);
            }
        }
        if (root != null && root.status == ExactRelaxation.Status.OPTIMAL) {
            Rational[] masterCost = cost(IntegerSolver.stageCost(this.decomposition.master.model,
                    this.decomposition.master.demandRows, stage), 0);
            this.masterFixed.add(new IntegerSolver.ContinuousObjective(masterCost,
                    directObjective(masterCost, root.masterVector)));
            for (int index = 0; index < this.parts.size(); index++) {
                PartState part = this.parts.get(index);
                Rational[] cost = cost(IntegerSolver.stageCost(part.part.model, part.part.demandRows, stage), 0);
                part.fixed.add(new IntegerSolver.ContinuousObjective(cost, root.partStages[index].objective));
            }
        }
        return incumbent;
    }

    private NodeLp solveNode(int stage, IntegerSolver.Bounds nodeBounds) throws InterruptedException {
        int masterVariables = this.decomposition.master.model.columns.size();
        int partCount = this.parts.size();
        IntegerSolver.Bounds bounds = extend(nodeBounds, partCount);
        Rational[] cost = cost(IntegerSolver.stageCost(this.decomposition.master.model,
                this.decomposition.master.demandRows, stage), partCount);
        for (int iteration = 0; iteration < 256; iteration++) {
            this.budget.check();
            IntegerSolver.Problem base = IntegerSolver.baseProblem(this.decomposition.master.model);
            List<IntegerSolver.ContinuousObjective> fixed = new ArrayList<>();
            for (IntegerSolver.ContinuousObjective objective : this.masterFixed) {
                fixed.add(new IntegerSolver.ContinuousObjective(extend(objective.cost, partCount), objective.value));
            }
            List<Rational[]> rows = new ArrayList<>();
            List<Rational> rhs = new ArrayList<>();
            for (Cut cut : this.cuts) {
                rows.add(cut.row);
                rhs.add(cut.rhs);
            }

            IntegerSolver.ContinuousStage master = IntegerSolver.solveContinuousStage(base, cost, fixed, rows, rhs,
                    bounds, this.budget, null);
            if (master.status != ExactRelaxation.Status.OPTIMAL) {
                return new NodeLp(master.status, master.reason, null, master.objective, null);
            }
            Rational[] masterVector = Arrays.copyOf(master.vector, masterVariables);
            Rational[] originalMaster = originalMaster(masterVector);
            Rational upper = directObjective(cost, masterVector);
            IntegerSolver.ContinuousStage[] partStages = new IntegerSolver.ContinuousStage[partCount];
            List<Cut> appended = new ArrayList<>();
            for (int index = 0; index < partCount; index++) {
                PartState part = this.parts.get(index);
                IntegerSolver.Problem partBase = part.part.conditionalProblem(this.decomposition, originalMaster);
                Rational[] partCost = cost(IntegerSolver.stageCost(part.part.model, part.part.demandRows, stage), 0);
                IntegerSolver.ContinuousStage result = IntegerSolver.solveContinuousStage(partBase, partCost,
                        part.fixed, java.util.Collections.emptyList(), java.util.Collections.emptyList(),
                        IntegerSolver.rootBounds(part.part.model, partCost.length), this.budget, null);
                if (result.status == ExactRelaxation.Status.UNRESOLVED) {
                    return new NodeLp(result.status, result.reason, null, result.objective, null);
                }
                Rational[] originalGradient = part.part.gradient(this.decomposition, result);
                Rational[] gradient = localGradient(originalGradient);
                Rational constant = result.dualObjective.subtract(dot(originalGradient, originalMaster));
                if (result.status == ExactRelaxation.Status.INFEASIBLE) {
                    Rational[] row = new Rational[masterVariables + partCount];
                    Arrays.fill(row, Rational.ZERO);
                    for (int col = 0; col < masterVariables; col++) {
                        row[col] = gradient[col].negate();
                    }
                    appended.add(new Cut(row, constant));
                    continue;
                }
                partStages[index] = result;
                upper = upper.add(result.objective);
                Rational[] row = new Rational[masterVariables + partCount];
                Arrays.fill(row, Rational.ZERO);
                for (int col = 0; col < masterVariables; col++) {
                    row[col] = gradient[col].negate();
                }
                row[masterVariables + index] = Rational.ONE;
                appended.add(new Cut(row, constant));
            }
            boolean allOptimal = true;
            for (IntegerSolver.ContinuousStage partStage : partStages) {
                allOptimal &= partStage != null;
            }
            if (allOptimal && master.objective.compareTo(upper) == 0) {
                return new NodeLp(ExactRelaxation.Status.OPTIMAL, null, masterVector, master.objective, partStages);
            }
            boolean added = false;
            for (Cut cut : appended) {
                if (this.cutKeys.add(cut.key())) {
                    this.cuts.add(cut);
                    added = true;
                }
            }
            if (!added) {
                return new NodeLp(ExactRelaxation.Status.UNRESOLVED, "Benders 切重复但上下界未闭合", null,
                        master.objective, null);
            }
        }
        return new NodeLp(ExactRelaxation.Status.UNRESOLVED, "Benders 迭代超过 256 轮", null, null, null);
    }

    private Candidate evaluateInteger(int stage, Rational[] masterVector) throws InterruptedException {
        int masterStructural = this.decomposition.master.model.structuralColumns;
        BigInteger[] masterExecutions = new BigInteger[this.decomposition.master.model.variables.size()];
        for (int index = 0; index < masterExecutions.length; index++) {
            masterExecutions[index] = masterVector[index].integerExact();
        }
        BigInteger[] masterComplete = this.decomposition.master.model.complete(masterExecutions);
        BigInteger[] masterOriginal = new BigInteger[this.decomposition.model.structuralColumns];
        Arrays.fill(masterOriginal, BigInteger.ZERO);
        for (int local = 0; local < masterStructural; local++) {
            masterOriginal[this.decomposition.master.sourceColumns[local]] = masterComplete[local];
        }
        BigInteger[] executions = new BigInteger[this.decomposition.model.variables.size()];
        Arrays.fill(executions, BigInteger.ZERO);
        for (int index = 0; index < this.decomposition.master.sourceVariables.length; index++) {
            executions[this.decomposition.master.sourceVariables[index]] = masterExecutions[index];
        }
        List<IntegerSolver.Result> partResults = new ArrayList<>();
        for (PartState part : this.parts) {
            IntegerModel conditional = part.part.conditionalModel(this.decomposition, masterOriginal);
            IntegerSolver.Result result = IntegerSolver.solve(conditional, part.part.demandRows, this.budget, null);
            if (result.status == IntegerSolver.Status.INFEASIBLE) {
                return null;
            }
            if (result.status != IntegerSolver.Status.OPTIMAL) {
                throw new ArithmeticException("整数条件分量未闭合: " + result.reason);
            }
            if (stage > 0) {
                BigInteger expected = this.best.partResults.get(partResults.size()).objectives.get(stage - 1);
                if (result.objectives.get(stage - 1).compareTo(expected) != 0) {
                    throw new ArithmeticException("条件分量前序字典序目标不一致");
                }
            }
            for (int index = 0; index < result.executions.length; index++) {
                executions[part.part.sourceVariables[index]] = result.executions[index];
            }
            partResults.add(result);
        }
        BigInteger[] vector = this.decomposition.model.complete(executions);
        List<BigInteger> objectives = IntegerSolver.evaluateObjectives(this.decomposition.model, this.demand, vector);
        boolean[] masterDemand = new boolean[this.decomposition.master.model.keys.size()];
        for (int row : this.decomposition.master.demandRows) {
            masterDemand[row] = true;
        }
        List<BigInteger> masterObjectives = IntegerSolver.evaluateObjectives(this.decomposition.master.model,
                masterDemand, masterComplete);
        BigInteger expected = masterObjectives.get(stage);
        for (IntegerSolver.Result result : partResults) {
            expected = expected.add(result.objectives.get(stage));
        }
        if (expected.compareTo(objectives.get(stage)) != 0) {
            throw new ArithmeticException("分隔目标求和与原模型不一致");
        }
        return new Candidate(vector, objectives, partResults, masterOriginal);
    }

    private IntegerSolver.Bounds[] branch(IntegerSolver.Bounds bounds, Rational[] master) {
        for (int col = 0; col < this.decomposition.master.model.structuralColumns; col++) {
            if (!decision(col)) {
                continue;
            }
            if (!master[col].isInteger()) {
                BigInteger floor = master[col].floor();
                IntegerSolver.Bounds down = withUpper(bounds, col, floor);
                IntegerSolver.Bounds up = withLower(bounds, col, floor.add(BigInteger.ONE));
                return new IntegerSolver.Bounds[] { valid(down) ? down : null, valid(up) ? up : null };
            }
        }
        for (int col = 0; col < this.decomposition.master.model.structuralColumns; col++) {
            if (!decision(col)) {
                continue;
            }
            BigInteger value = master[col].integerExact();
            IntegerSolver.Bounds down = withUpper(bounds, col, value.subtract(BigInteger.ONE));
            IntegerSolver.Bounds up = withLower(bounds, col, value.add(BigInteger.ONE));
            return new IntegerSolver.Bounds[] { valid(down) ? down : null, valid(up) ? up : null };
        }
        return null;
    }

    private boolean decision(int col) {
        return col < this.decomposition.master.model.variables.size()
                || this.decomposition.master.model.kind(col) == IntegerModel.ActivityKind.SEED_ACTIVATION;
    }

    private boolean integral(Rational[] master) {
        for (int col = 0; col < this.decomposition.master.model.structuralColumns; col++) {
            if (decision(col) && !master[col].isInteger()) {
                return false;
            }
        }
        return true;
    }

    private Rational[] localGradient(Rational[] original) {
        Rational[] result = new Rational[this.decomposition.master.model.columns.size()];
        Arrays.fill(result, Rational.ZERO);
        for (int index = 0; index < this.decomposition.master.sourceColumns.length; index++) {
            result[index] = original[this.decomposition.master.sourceColumns[index]];
        }
        return result;
    }

    private Rational[] originalMaster(Rational[] local) {
        Rational[] result = new Rational[this.decomposition.model.structuralColumns];
        Arrays.fill(result, Rational.ZERO);
        for (int index = 0; index < this.decomposition.master.sourceColumns.length; index++) {
            result[this.decomposition.master.sourceColumns[index]] = local[index];
        }
        return result;
    }

    private static final class PartState {
        final SeparatorModel.Part part;
        final List<IntegerSolver.ContinuousObjective> fixed = new ArrayList<>();

        PartState(SeparatorModel.Part part) {
            this.part = part;
        }
    }

    private static final class Cut {
        final Rational[] row;
        final Rational rhs;

        Cut(Rational[] row, Rational rhs) {
            this.row = row;
            this.rhs = rhs;
        }

        String key() {
            return Arrays.toString(this.row) + ">=" + this.rhs;
        }
    }

    private static final class NodeLp {
        final ExactRelaxation.Status status;
        final String reason;
        final Rational[] masterVector;
        final Rational objective;
        final IntegerSolver.ContinuousStage[] partStages;

        NodeLp(ExactRelaxation.Status status, String reason, Rational[] masterVector, Rational objective,
                IntegerSolver.ContinuousStage[] partStages) {
            this.status = status;
            this.reason = reason;
            this.masterVector = masterVector;
            this.objective = objective;
            this.partStages = partStages;
        }
    }

    private static final class Candidate {
        final BigInteger[] vector;
        final List<BigInteger> objectives;
        final List<IntegerSolver.Result> partResults;
        final BigInteger[] masterVector;

        Candidate(BigInteger[] vector, List<BigInteger> objectives, List<IntegerSolver.Result> partResults,
                BigInteger[] masterVector) {
            this.vector = vector;
            this.objectives = objectives;
            this.partResults = partResults;
            this.masterVector = masterVector;
        }
    }
}

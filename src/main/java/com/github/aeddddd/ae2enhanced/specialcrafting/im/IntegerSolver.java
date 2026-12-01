package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** 精确整数分支定界；只有主活动与种子激活需要分支，其余列由完整约束恢复。 */
public final class IntegerSolver {
    private IntegerSolver() {
    }

    public static Result solve(IntegerModel model, List<Integer> demandRows, SearchBudget budget)
            throws InterruptedException {
        return solve(model, demandRows, budget, null);
    }

    static Result solve(IntegerModel model, List<Integer> demandRows, SearchBudget budget, ImProfile.Solve profile)
            throws InterruptedException {
        return solve(model, demandRows, budget, profile, true);
    }

    static Result solve(IntegerModel model, List<Integer> demandRows, SearchBudget budget, ImProfile.Solve profile,
            boolean allowTearing) throws InterruptedException {
        return solve(model, demandRows, budget, profile, allowTearing, false);
    }

    static Result solve(IntegerModel model, List<Integer> demandRows, SearchBudget budget, ImProfile.Solve profile,
            boolean allowTearing, boolean structuralBranching) throws InterruptedException {
        ExternalDeficitElimination.Transformation external = ExternalDeficitElimination.apply(model, demandRows, budget);
        IntegerModel working = external == null ? model : external.model;
        List<Integer> workingDemands = external == null ? demandRows : external.demands(demandRows);
        if (profile != null && external != null) {
            profile.externalEliminatedRows = external.eliminated;
        }
        long substitutionStarted = profile == null ? 0L : System.nanoTime();
        ZeroDeficitSubstitution.Transformation substitution = ZeroDeficitSubstitution.apply(working, budget);
        if (substitution != null) {
            IntegerModel stocked = StockSourceElimination.apply(substitution.model);
            IntegerModel substituted = LinkedOutputElimination.apply(stocked);
            List<Integer> substitutionDemands = workingDemands;
            ExternalDeficitElimination.Transformation secondExternal = ExternalDeficitElimination.apply(substituted,
                    substitutionDemands, budget);
            if (secondExternal != null) {
                substituted = secondExternal.model;
                substitutionDemands = secondExternal.demands(substitutionDemands);
            }
            if (profile != null) {
                profile.zeroSubstitutionColumns = substitution.eliminated;
                profile.stockEliminatedColumns = substitution.model.structuralColumns - stocked.structuralColumns;
                profile.stockStructuralAfter = stocked.structuralColumns;
                profile.linkedEliminatedColumns = stocked.structuralColumns - substituted.structuralColumns;
                profile.linkedStructuralAfter = substituted.structuralColumns;
                if (secondExternal != null) {
                    profile.externalEliminatedRows += secondExternal.eliminated;
                }
            }
            Result candidate = solveTransformed(substituted, substitutionDemands, budget, profile, allowTearing,
                    structuralBranching);
            if (profile != null) {
                profile.zeroSubstitutionOutcome = candidate.status.name();
                profile.zeroSubstitutionReason = candidate.reason;
            }
            if (candidate.status == Status.OPTIMAL && candidate.objectives.get(0).signum() == 0
                    && substitution.constantCost.signum() == 0) {
                BigInteger[] vector = model.complete(substitution.restore(candidate.executions));
                List<BigInteger> objectives = evaluateObjectives(model, demandFlags(model, demandRows), vector);
                if (objectives.get(0).signum() != 0) {
                    throw new ArithmeticException("链代入恢复改变零缺料目标");
                }
                if (profile != null) {
                    profile.zeroSubstitutionAccepted = true;
                    profile.zeroSubstitutionNanos = System.nanoTime() - substitutionStarted;
                }
                return result(model, vector, objectives, objectives, candidate.nodes, candidate.pivots,
                        candidate.closedForm);
            }
            if (profile != null) {
                profile.zeroSubstitutionNanos = System.nanoTime() - substitutionStarted;
            }
        }
        IntegerModel stocked = StockSourceElimination.apply(working);
        IntegerModel reduced = LinkedOutputElimination.apply(stocked);
        ExternalDeficitElimination.Transformation secondExternal = ExternalDeficitElimination.apply(reduced,
                workingDemands, budget);
        if (secondExternal != null) {
            reduced = secondExternal.model;
            workingDemands = secondExternal.demands(workingDemands);
            if (profile != null) {
                profile.externalEliminatedRows += secondExternal.eliminated;
            }
        }
        if (reduced != working) {
            if (profile != null) {
                profile.stockEliminatedColumns = working.structuralColumns - stocked.structuralColumns;
                profile.stockStructuralAfter = stocked.structuralColumns;
                profile.linkedEliminatedColumns = stocked.structuralColumns - reduced.structuralColumns;
                profile.linkedStructuralAfter = reduced.structuralColumns;
            }
            Result transformed = solveTransformed(reduced, workingDemands, budget, profile, allowTearing,
                    structuralBranching);
            return restoreOriginal(model, transformed, demandRows);
        }
        Result direct = solveTransformed(working, workingDemands, budget, profile, allowTearing, structuralBranching);
        return external == null ? direct : restoreOriginal(model, direct, demandRows);
    }

    static Result restoreOriginal(IntegerModel model, Result transformed, List<Integer> demandRows) {
        if (transformed.executions == null) {
            return Result.failure(transformed.status, transformed.reason, transformed.nodes, transformed.pivots);
        }
        BigInteger[] vector = model.complete(transformed.executions);
        List<BigInteger> objectives = evaluateObjectives(model, demandFlags(model, demandRows), vector);
        BigInteger[] deficits = new BigInteger[model.keys.size()];
        int[] deficitColumns = model.deficitCol();
        for (int row = 0; row < deficits.length; row++) {
            deficits[row] = vector[deficitColumns[row]];
        }
        return new Result(transformed.status, transformed.reason, transformed.executions, deficits, vector, objectives,
                transformed.lowerBounds, transformed.nodes, transformed.pivots, transformed.closedForm);
    }

    static Result solveTransformed(IntegerModel model, List<Integer> demandRows, SearchBudget budget,
            ImProfile.Solve profile, boolean allowTearing, boolean structuralBranching) throws InterruptedException {
        int startNodes = budget.nodes();
        int startPivots = budget.pivots();
        long started = profile == null ? 0L : System.nanoTime();
        try {
            boolean[] demand = demandFlags(model, demandRows);
            IntegerModelComponents.Decomposition decomposition = IntegerModelComponents.decompose(model);
            if (decomposition.eliminatedCount == 0 && decomposition.parts.size() == 1
                    && decomposition.parts.get(0).model == model) {
                return solveConnected(model, demandRows, budget, startNodes, startPivots, profile, allowTearing, structuralBranching);
            }
            if (profile != null) {
                profile.kind = decomposition.eliminatedCount == 0 ? "PARTS(" + decomposition.parts.size() + ")"
                        : "REDUCED(cut=" + decomposition.eliminatedCount + ",parts=" + decomposition.parts.size() + ")";
            }
            return solveParts(model, demand, decomposition, budget, startNodes, startPivots, profile, allowTearing, structuralBranching);
        } catch (SearchBudget.BudgetException | ArithmeticException e) {
            return Result.failure(Status.UNRESOLVED, e.getMessage(), budget.nodes() - startNodes,
                    budget.pivots() - startPivots);
        } finally {
            if (profile != null) {
                profile.totalNanos = System.nanoTime() - started;
                profile.nodes = budget.nodes() - startNodes;
                profile.pivots = budget.pivots() - startPivots;
            }
        }
    }

    private static Result solveParts(IntegerModel model, boolean[] demand,
            IntegerModelComponents.Decomposition decomposition, SearchBudget budget, int startNodes, int startPivots,
            ImProfile.Solve profile, boolean allowTearing, boolean structuralBranching) throws InterruptedException {
        BigInteger[] executions = new BigInteger[model.variables.size()];
        Arrays.fill(executions, BigInteger.ZERO);
        boolean[] assigned = new boolean[executions.length];
        boolean closedForm = true;
        for (IntegerModelComponents.Part part : decomposition.parts) {
            List<Integer> partDemands = new ArrayList<>();
            for (int row = 0; row < part.sourceRows.length; row++) {
                if (demand[part.sourceRows[row]]) {
                    partDemands.add(row);
                }
            }
            ImProfile.Solve partProfile = profile == null ? null : new ImProfile.Solve();
            Result result;
            try {
                result = solveConnected(part.model, partDemands, budget, budget.nodes(), budget.pivots(), partProfile,
                        allowTearing, structuralBranching);
            } finally {
                if (profile != null) {
                    mergeProfile(profile, partProfile);
                }
            }
            if (result.status != Status.OPTIMAL) {
                return Result.failure(result.status, result.reason, budget.nodes() - startNodes,
                        budget.pivots() - startPivots);
            }
            closedForm &= result.closedForm;
            for (int col = 0; col < result.executions.length; col++) {
                int source = part.sourceColumns[col];
                if (assigned[source]) {
                    throw new ArithmeticException("IM 主活动被多个分量重复求解: " + source);
                }
                assigned[source] = true;
                executions[source] = result.executions[col];
            }
        }
        long verifyStarted = profile == null ? 0L : System.nanoTime();
        BigInteger[] vector;
        try {
            vector = model.complete(executions);
        } finally {
            if (profile != null) {
                profile.verificationNanos += System.nanoTime() - verifyStarted;
            }
        }
        List<BigInteger> objectives = evaluateObjectives(model, demand, vector);
        return result(model, vector, objectives, objectives, budget.nodes() - startNodes,
                budget.pivots() - startPivots, closedForm);
    }

    static List<BigInteger> evaluateObjectives(IntegerModel model, boolean[] demand, BigInteger[] vector) {
        BigInteger[] cost = model.cost();
        int[] deficitColumns = model.deficitCol();
        BigInteger total = BigInteger.ZERO;
        BigInteger root = BigInteger.ZERO;
        BigInteger executionCount = BigInteger.ZERO;
        BigInteger rank = BigInteger.ZERO;
        BigInteger variants = BigInteger.ZERO;
        for (int col = 0; col < model.structuralColumns; col++) {
            total = total.add(cost[col].multiply(vector[col]));
        }
        for (int col = 0; col < model.variables.size(); col++) {
            BigInteger count = vector[col];
            executionCount = executionCount.add(count);
            rank = rank.add(BigInteger.valueOf(model.variables.get(col).rank).multiply(count));
            if (!model.variables.get(col).variantInputs.isEmpty()) {
                variants = variants.add(count);
            }
        }
        for (int row = 0; row < demand.length; row++) {
            BigInteger deficit = vector[deficitColumns[row]];
            total = total.add(cost[deficitColumns[row]].multiply(deficit));
            if (demand[row]) {
                root = root.add(deficit);
            }
        }
        return objectives(total, root, executionCount, rank, variants);
    }

    static Result result(IntegerModel model, BigInteger[] vector, List<BigInteger> objectives,
            List<BigInteger> lowerBounds, int nodes, int pivots, boolean closedForm) {
        int[] deficitColumns = model.deficitCol();
        BigInteger[] deficits = new BigInteger[deficitColumns.length];
        for (int row = 0; row < deficits.length; row++) {
            deficits[row] = vector[deficitColumns[row]];
        }
        return new Result(Status.OPTIMAL, null, Arrays.copyOf(vector, model.variables.size()), deficits, vector,
                objectives, lowerBounds, nodes, pivots, closedForm);
    }

    private static void mergeProfile(ImProfile.Solve target, ImProfile.Solve part) {
        target.baseProblemNanos += part.baseProblemNanos;
        target.verificationNanos += part.verificationNanos;
        target.solvedParts += part.solvedParts;
        target.dagParts += part.dagParts;
        if (target.structure.isEmpty()) {
            target.structure = part.structure;
        } else if (!target.structure.equals(part.structure)) {
            target.structure = "MIXED";
        }
        for (ImProfile.Phase phase : part.phases) {
            ImProfile.Phase total = null;
            for (ImProfile.Phase candidate : target.phases) {
                if (candidate.stage == phase.stage) {
                    total = candidate;
                    break;
                }
            }
            if (total == null) {
                total = new ImProfile.Phase(phase.stage, 0, 0, 0);
                target.phases.add(total);
            }
            total.add(phase);
        }
    }

    private static Result solveConnected(IntegerModel model, List<Integer> demandRows, SearchBudget budget,
            int startNodes, int startPivots, ImProfile.Solve profile, boolean allowTearing, boolean structuralBranching)
            throws InterruptedException {
        LeontiefStructure.Summary structure = LeontiefStructure.analyze(model);
        if (profile != null) {
            profile.solvedParts = 1;
            profile.structure = structure.overall() + "(" + structure.components + ",pure="
                    + structure.pureConversions + ",joint=" + structure.jointActivities + ",gainfree="
                    + structure.gainfreeComponents + ",gaining=" + structure.gainingComponents + ")";
        }
        if (structure.isDag() && !hasStructuralCost(model)) {
            BigInteger[] vector = LeontiefDag.solve(model, budget);
            if (vector != null) {
                if (profile != null) {
                    profile.kind = "DAG-CLOSED";
                    profile.dagParts = 1;
                }
                List<BigInteger> objectives = evaluateObjectives(model, demandFlags(model, demandRows), vector);
                return result(model, vector, objectives, objectives, budget.nodes() - startNodes,
                        budget.pivots() - startPivots, true);
            }
        }
        if (model.structuralColumns == 0) {
            if (profile != null) {
                profile.kind = "ZERO";
            }
            return zeroStructural(model, demandRows, budget, startNodes, startPivots);
        }
        if (model.structuralColumns == 1) {
            if (profile != null) {
                profile.kind = "SINGLE";
            }
            return singleVariable(model, demandRows, budget, startNodes, startPivots);
        }
        return branchStages(model, demandRows, budget, startNodes, startPivots, profile, allowTearing, structuralBranching);
    }

    private static boolean hasStructuralCost(IntegerModel model) {
        BigInteger[] cost = model.cost();
        for (int col = 0; col < model.structuralColumns; col++) {
            if (cost[col].signum() != 0) {
                return true;
            }
        }
        return false;
    }

    private static Result zeroStructural(IntegerModel model, List<Integer> demandRows, SearchBudget budget,
            int startNodes, int startPivots) {
        BigInteger[] executions = new BigInteger[model.variables.size()];
        Arrays.fill(executions, BigInteger.ZERO);
        BigInteger[] vector = model.complete(executions);
        List<BigInteger> objectives = evaluateObjectives(model, demandFlags(model, demandRows), vector);
        return result(model, vector, objectives, objectives, budget.nodes() - startNodes,
                budget.pivots() - startPivots, true);
    }

    private static Result singleVariable(IntegerModel model, List<Integer> demandRows, SearchBudget budget,
            int startNodes, int startPivots) throws InterruptedException {
        IntegerModel.Variable variable = model.variables.get(0);
        TreeSet<BigInteger> candidates = new TreeSet<>();
        candidates.add(BigInteger.ZERO);
        if (variable.upper != null) {
            candidates.add(variable.upper);
        }
        Map<Integer, BigInteger> column = model.columns.get(0);
        boolean[] infinite = model.infiniteSupply();
        for (int row = 0; row < model.keys.size(); row++) {
            if (infinite[row]) {
                continue;
            }
            BigInteger a = column.getOrDefault(row, BigInteger.ZERO);
            BigInteger rhs = model.rhs(row);
            if (a.signum() <= 0 || rhs.signum() <= 0) {
                continue;
            }
            BigInteger[] qr = rhs.divideAndRemainder(a);
            candidates.add(qr[0]);
            if (qr[1].signum() != 0) {
                candidates.add(qr[0].add(BigInteger.ONE));
            }
        }
        if (variable.upper != null) {
            candidates.removeIf(value -> value.signum() < 0 || value.compareTo(variable.upper) > 0);
        } else {
            candidates.removeIf(value -> value.signum() < 0);
        }
        BigInteger[] best = null;
        List<BigInteger> bestObjectives = null;
        boolean[] demand = demandFlags(model, demandRows);
        for (BigInteger candidate : candidates) {
            budget.check();
            BigInteger[] vector = model.complete(new BigInteger[] { candidate });
            List<BigInteger> current = evaluateObjectives(model, demand, vector);
            if (bestObjectives == null || compare(current, bestObjectives) < 0) {
                best = vector;
                bestObjectives = current;
            }
        }
        return result(model, best, bestObjectives, bestObjectives, budget.nodes() - startNodes,
                budget.pivots() - startPivots, true);
    }

    private static Result branchStages(IntegerModel model, List<Integer> demandRows, SearchBudget budget,
            int startNodes, int startPivots, ImProfile.Solve profile, boolean allowTearing, boolean structuralBranching)
            throws InterruptedException {
        GcdTrace.model(model);
        if (profile != null) {
            profile.kind = "BRANCH";
        }
        BigInteger[] hubCandidate = null;
        List<Integer> branchOrder = structuralBranching ? Collections.emptyList() : null;
        ImProfile.Phase hubPhase = null;
        if (allowTearing) {
            hubPhase = profile == null ? null : new ImProfile.Phase(0, budget.nodes(), budget.pivots(), 0);
            long hubStarted = hubPhase == null ? 0L : System.nanoTime();
            HubCandidateMaster.Result hubResult = HubCandidateMaster.solve(model, demandRows, budget, hubPhase);
            if (structuralBranching) {
                branchOrder = hubResult.branchOrder;
            }
            if (hubPhase != null) {
                hubPhase.totalNanos = System.nanoTime() - hubStarted;
                hubPhase.nodes = budget.nodes() - hubPhase.startNodes;
                hubPhase.pivots = budget.pivots() - hubPhase.startPivots;
                hubPhase.calls = 1;
                if (hubResult.vector != null) {
                    hubPhase.firstCandidateNanos = hubPhase.totalNanos;
                    hubPhase.firstCandidateNodes = budget.nodes();
                    hubPhase.firstCandidatePivots = budget.pivots();
                    hubPhase.firstCandidateObjective = hubResult.objectives.get(0).toString();
                    hubPhase.incumbentObjective = hubResult.objectives.get(0).toString();
                }
            }
            if (hubResult.exhausted && hubResult.vector != null) {
                model.verify(hubResult.vector);
                if (hubPhase != null) {
                    hubPhase.firstCandidateNanos = hubPhase.totalNanos;
                    hubPhase.firstCandidateNodes = budget.nodes();
                    hubPhase.firstCandidatePivots = budget.pivots();
                    hubPhase.firstCandidateObjective = hubResult.objectives.get(0).toString();
                    hubPhase.incumbentObjective = hubResult.objectives.get(0).toString();
                    hubPhase.rootLpObjective = hubResult.objectives.get(0).toString();
                    hubPhase.rootLpNanos = 0L;
                    hubPhase.rootBoundSource = hubResult.objectives.get(0).signum() == 0 ? "ZERO_OBJECTIVE"
                            : "HUB_EXHAUSTIVE";
                    profile.phases.add(hubPhase);
                }
                return result(model, hubResult.vector, hubResult.objectives, hubResult.objectives,
                        budget.nodes() - startNodes, budget.pivots() - startPivots, true);
            }
            hubCandidate = hubResult.vector;
        }
        Problem fullProblem = null;
        Problem reducedProblem = null;
        List<Objective> fixed = new ArrayList<>();
        List<BigInteger> objectiveValues = new ArrayList<>();
        SearchResult search = null;
        for (int stage = 0; stage < 5; stage++) {
            BigInteger[] cost = stageCost(model, demandRows, stage);
            if (allZero(cost)) {
                objectiveValues.add(BigInteger.ZERO);
                continue;
            }
            if (stage == 1 && fixed.size() == 1 && fixed.get(0).value.signum() == 0) {
                objectiveValues.add(BigInteger.ZERO);
                fixed.add(new Objective(cost, BigInteger.ZERO));
                continue;
            }
            boolean reducedDeficits = stage == 0 && fixed.isEmpty();
            Problem problem;
            long problemStarted = profile == null ? 0L : System.nanoTime();
            try {
                if (reducedDeficits) {
                    if (reducedProblem == null) {
                        reducedProblem = implicitProblem(model);
                    }
                    problem = reducedProblem;
                } else {
                    if (fullProblem == null) {
                        fullProblem = baseProblem(model);
                    }
                    problem = fullProblem;
                }
            } finally {
                if (profile != null) {
                    profile.baseProblemNanos += System.nanoTime() - problemStarted;
                }
            }
            ImProfile.Phase phase = profile == null ? null
                    : new ImProfile.Phase(stage, budget.nodes(), budget.pivots(), 0);
            if (phase != null && stage == 0 && hubPhase != null) {
                phase.add(hubPhase);
                hubPhase = null;
            }
            long stageStarted = phase == null ? 0L : System.nanoTime();
            try {
                search = search(model, problem, cost, fixed, budget, phase,
                        stage == 0 && fixed.isEmpty() ? hubCandidate : null, branchOrder);
                if (search.status != Status.OPTIMAL) {
                    Status exposed = search.status == Status.FEASIBLE ? Status.UNRESOLVED : search.status;
                    return Result.failure(exposed, "整数候选未闭合最优证书: " + search.reason,
                            budget.nodes() - startNodes, budget.pivots() - startPivots);
                }
                objectiveValues.add(search.objective);
                fixed.add(new Objective(cost, search.objective));
            } finally {
                if (phase != null) {
                    phase.totalNanos = System.nanoTime() - stageStarted;
                    phase.nodes = budget.nodes() - phase.startNodes;
                    phase.pivots = budget.pivots() - phase.startPivots;
                    profile.phases.add(phase);
                }
            }
        }
        if (profile != null && hubPhase != null) {
            profile.phases.add(hubPhase);
        }
        if (search == null) {
            return zeroStructural(model, demandRows, budget, startNodes, startPivots);
        }
        long verifyStarted = profile == null ? 0L : System.nanoTime();
        try {
            model.verify(search.vector);
        } finally {
            if (profile != null) {
                profile.verificationNanos = System.nanoTime() - verifyStarted;
            }
        }
        return result(model, search.vector, objectiveValues, objectiveValues, budget.nodes() - startNodes,
                budget.pivots() - startPivots, false);
    }

    static ContinuousResult solveContinuousForTest(IntegerModel model, List<Integer> demandRows, SearchBudget budget,
            ImProfile.Solve profile) throws InterruptedException {
        Problem base = baseProblem(model);
        List<ContinuousObjective> fixed = new ArrayList<>();
        List<Rational> objectives = new ArrayList<>();
        List<Rational[]> duals = new ArrayList<>();
        Rational[] vector = null;
        for (int stage = 0; stage < 5; stage++) {
            BigInteger[] integerCost = stageCost(model, demandRows, stage);
            if (allZero(integerCost)) {
                objectives.add(Rational.ZERO);
                duals.add(new Rational[0]);
                continue;
            }
            Rational[] cost = new Rational[integerCost.length];
            for (int col = 0; col < cost.length; col++) {
                cost[col] = Rational.of(integerCost[col]);
            }
            ImProfile.Phase phase = profile == null ? null : new ImProfile.Phase(stage, budget.nodes(), budget.pivots(), 0);
            ContinuousStage current = solveContinuousStage(base, cost, fixed, java.util.Collections.emptyList(),
                    java.util.Collections.emptyList(), rootBounds(model, cost.length), budget, phase);
            if (current.status != ExactRelaxation.Status.OPTIMAL) {
                return new ContinuousResult(current.status, current.reason, null, objectives, duals);
            }
            objectives.add(current.objective);
            duals.add(current.dual);
            vector = current.vector;
            fixed.add(new ContinuousObjective(cost, current.objective));
        }
        return new ContinuousResult(ExactRelaxation.Status.OPTIMAL, null, vector, objectives, duals);
    }

    static ContinuousStage solveContinuousStage(Problem base, Rational[] cost, List<ContinuousObjective> fixed,
            List<Rational[]> extraRows, List<Rational> extraRhs, Bounds bounds, SearchBudget budget,
            ImProfile.Phase profile) throws InterruptedException {
        List<Rational[]> rows = base.rows;
        List<Rational> rhs = base.rhs;
        appendBounds(rows, rhs, bounds, cost.length);
        for (ContinuousObjective objective : fixed) {
            rows.add(objective.cost);
            rhs.add(objective.value);
            rows.add(negate(objective.cost));
            rhs.add(objective.value.negate());
        }
        rows.addAll(extraRows);
        rhs.addAll(extraRhs);
        for (int index = 0; index < rows.size(); index++) {
            Rational[] row = rows.get(index);
            if (row.length < cost.length) {
                Rational[] expanded = Arrays.copyOf(row, cost.length);
                Arrays.fill(expanded, row.length, cost.length, Rational.ZERO);
                rows.set(index, expanded);
            }
        }
        ExactRelaxation.Result result = ExactRelaxation.minimize(rows.toArray(new Rational[0][]),
                rhs.toArray(new Rational[0]), cost, base.structural, budget, profile);
        result = enforceInventoryBounds(base, bounds, result, budget, profile);
        ContinuousStage stage = new ContinuousStage(result, rhs);
        if (stage.status == ExactRelaxation.Status.OPTIMAL && stage.dualObjective.compareTo(stage.objective) != 0) {
            throw new ArithmeticException("连续 LP 强对偶不相等: primal=" + stage.objective + " dual="
                    + stage.dualObjective);
        }
        return stage;
    }

    static Bounds rootBounds(IntegerModel model, int variables) {
        BigInteger[] lower = new BigInteger[variables];
        Arrays.fill(lower, BigInteger.ZERO);
        System.arraycopy(model.lower(), 0, lower, 0, model.lower().length);
        BigInteger[] upper = new BigInteger[variables];
        System.arraycopy(model.upper(), 0, upper, 0, model.upper().length);
        for (int source : model.sourceCol()) {
            if (source >= 0) {
                upper[source] = null;
            }
        }
        return new Bounds(lower, upper);
    }

    private static Rational[] negate(Rational[] cost) {
        Rational[] result = new Rational[cost.length];
        for (int col = 0; col < cost.length; col++) {
            result[col] = cost[col].negate();
        }
        return result;
    }

    static Problem baseProblem(IntegerModel model) {
        int structural = model.structuralColumns;
        int variables = model.columns.size();
        List<Rational[]> rows = new ArrayList<>();
        List<Rational> rhs = new ArrayList<>();
        appendResourceRows(model, variables, false, rows, rhs);
        return new Problem(rows, rhs, variables, structural, model, false);
    }

    /** 阶段 0 的缩减 LP：资源行只含结构列，缺料由 {@link Problem#elasticCosts} 行内表达。 */
    static Problem implicitProblem(IntegerModel model) {
        int structural = model.structuralColumns;
        List<Rational[]> rows = new ArrayList<>();
        List<Rational> rhs = new ArrayList<>();
        appendResourceRows(model, structural, true, rows, rhs);
        return new Problem(rows, rhs, structural, structural, model, true);
    }

    private static void appendResourceRows(IntegerModel model, int variables, boolean implicit,
            List<Rational[]> rows, List<Rational> rhs) {
        boolean[] infinite = model.infiniteSupply();
        int[] deficits = model.deficitCol();
        for (int row = 0; row < model.keys.size(); row++) {
            if (infinite[row]) {
                continue;
            }
            Rational[] cover = zeroes(variables);
            for (int col = 0; col < model.structuralColumns; col++) {
                BigInteger value = model.columns.get(col).get(row);
                if (value != null) {
                    cover[col] = Rational.of(value);
                }
            }
            if (!implicit) {
                cover[deficits[row]] = Rational.ONE;
            }
            rows.add(cover);
            rhs.add(Rational.of(model.rhs(row)));
        }
        for (IntegerModel.CoverRow constraint : model.auxiliaryRows) {
            appendCover(rows, rhs, constraint.coefficients, constraint.rhs, variables);
            if (!constraint.reverseCoefficients.isEmpty()) {
                appendCover(rows, rhs, constraint.reverseCoefficients, constraint.rhs, variables);
            }
        }
    }

    private static void appendCover(List<Rational[]> rows, List<Rational> rhs, Map<Integer, BigInteger> coefficients,
            BigInteger right, int variables) {
        Rational[] cover = zeroes(variables);
        for (Map.Entry<Integer, BigInteger> entry : coefficients.entrySet()) {
            cover[entry.getKey()] = Rational.of(entry.getValue());
        }
        rows.add(cover);
        rhs.add(Rational.of(right));
    }

    /** 未违反的库存界不进入基；所有界在每个 LP 最优解处复核，缺失界对偶为零。 */
    private static ExactRelaxation.Result enforceInventoryBounds(Problem base, Bounds bounds,
            ExactRelaxation.Result relaxation, SearchBudget budget, ImProfile.Phase profile) throws InterruptedException {
        int[] sources = base.inventorySources;
        ExactRelaxation.Result current = relaxation;
        while (true) {
            List<Rational[]> appended = new ArrayList<>();
            List<Rational> rhs = new ArrayList<>();
            for (int row = 0; row < sources.length; row++) {
                int source = sources[row];
                if (source < 0) {
                    continue;
                }
                Rational limit = base.inventoryLimits[row];
                if (current.vector[source].compareTo(limit) > 0) {
                    Rational[] cover = zeroes(base.variables);
                    cover[source] = Rational.ONE.negate();
                    appended.add(cover);
                    rhs.add(limit.negate());
                }
            }
            if (appended.isEmpty()) {
                return current;
            }
            current = ExactRelaxation.reoptimize(current.reoptimization, appended.toArray(new Rational[0][]),
                    rhs.toArray(new Rational[0]), budget, profile);
            expandImplicit(base, current);
            if (current.status != ExactRelaxation.Status.OPTIMAL) {
                return current;
            }
            if (bounds.parent == null) {
                base.rows.addAll(appended);
                base.rhs.addAll(rhs);
            }
            if (profile != null) {
                profile.lazyStockRows += appended.size();
            }
        }
    }

    /**
     * 缩减 LP 只解结构列；把结果回扩为模型完整向量，缺料取 LP 资源行上的精确松弛。
     * 展开后 {@code reducedCosts} 与 {@code vector} 同为 {@code model.columns.size()}，供原有剪枝循环使用。
     */
    static void expandImplicit(Problem base, ExactRelaxation.Result result) {
        if (!base.implicitDeficits || result.vector == null) {
            return;
        }
        IntegerModel model = base.model;
        int width = base.variables;
        int[] deficits = model.deficitCol();
        Rational[] vector = new Rational[model.columns.size()];
        Arrays.fill(vector, Rational.ZERO);
        System.arraycopy(result.vector, 0, vector, 0, width);
        Rational[] reduced = null;
        if (result.reducedCosts != null) {
            reduced = new Rational[model.columns.size()];
            Arrays.fill(reduced, Rational.ZERO);
            System.arraycopy(result.reducedCosts, 0, reduced, 0, width);
        }
        for (int index = 0; index < base.sourceRows.length; index++) {
            int resourceRow = base.sourceRows[index];
            if (resourceRow < 0) {
                continue;
            }
            int deficitColumn = deficits[resourceRow];
            if (reduced != null) {
                Rational elastic = base.elasticCosts[index];
                Rational dual = index < result.dual.length ? result.dual[index] : Rational.ZERO;
                reduced[deficitColumn] = elastic == null ? Rational.ZERO : elastic.subtract(dual);
            }
            Rational[] row = base.rows.get(index);
            Rational.Accumulator activity = new Rational.Accumulator(Rational.ZERO);
            for (int col = 0; col < width; col++) {
                if (vector[col].signum() != 0 && row[col].signum() != 0) {
                    activity.addProduct(row[col], vector[col]);
                }
            }
            Rational deficit = base.rhs.get(index).subtract(activity.value());
            vector[deficitColumn] = deficit.signum() > 0 ? deficit : Rational.ZERO;
        }
        result.vector = vector;
        if (reduced != null) {
            result.reducedCosts = reduced;
        }
    }

    private static SearchResult search(IntegerModel model, Problem base, BigInteger[] integerCost,
            List<Objective> fixed, SearchBudget budget, ImProfile.Phase profile, BigInteger[] hubCandidate,
            List<Integer> branchOrder) throws InterruptedException {
        int width = base.variables;
        base.verifyElasticCosts(integerCost);
        Rational[] cost = new Rational[width];
        for (int col = 0; col < width; col++) {
            cost[col] = Rational.of(integerCost[col]);
        }
        boolean reducedDeficits = base.implicitDeficits;
        if (reducedDeficits && !fixed.isEmpty()) {
            throw new ArithmeticException("隐式缺料 LP 不支持前序固定目标");
        }
        if (profile != null && reducedDeficits) {
            profile.implicitDeficits = true;
        }
        Deque<Bounds> pending = new ArrayDeque<>();
        BigInteger[] initialUpper = model.upper();
        for (int source : model.sourceCol()) {
            if (source >= 0) {
                initialUpper[source] = null;
            }
        }
        pending.push(new Bounds(model.lower(), initialUpper));
        BigInteger[] incumbent = hubCandidate;
        BigInteger incumbentCost = hubCandidate == null ? null : dot(integerCost, hubCandidate);
        boolean incomplete = false;
        String incompleteReason = null;
        // 行内整数下界针对阶段 0 的完整成本；阶段 1-4 目标是另一线性型，不能与该阶段 incumbent 比较。
        LocalIntegerBounds localBounds = fixed.isEmpty() ? LocalIntegerBounds.create(model) : null;
        while (!pending.isEmpty()) {
            budget.enterNode();
            if (profile != null) {
                profile.calls++;
            }
            Bounds bounds = pending.pop();
            long searchStarted = profile == null ? 0L : System.nanoTime();
            if (bounds.parent == null && fixed.isEmpty()) {
                long candidateStarted = profile == null ? 0L : System.nanoTime();
                try {
                    BigInteger[] initial = initialCandidate(model, integerCost, bounds, budget, profile);
                    if (initial != null) {
                        BigInteger initialObjective = dot(integerCost, initial);
                        if (incumbentCost == null || initialObjective.compareTo(incumbentCost) < 0) {
                            incumbent = initial;
                            incumbentCost = initialObjective;
                            if (profile != null) {
                                profile.incumbentUpdates++;
                                profile.incumbentObjective = incumbentCost.toString();
                                profile.firstCandidateNanos = System.nanoTime() - searchStarted;
                                profile.firstCandidateNodes = budget.nodes();
                                profile.firstCandidatePivots = budget.pivots();
                                profile.firstCandidateObjective = incumbentCost.toString();
                            }
                        }
                    }
                    if (incumbentCost != null && incumbentCost.signum() == 0) {
                        if (profile != null) {
                            profile.rootLpObjective = "0";
                            profile.rootLpNanos = 0L;
                            profile.rootBoundSource = "ZERO_OBJECTIVE";
                        }
                        continue;
                    }
                } finally {
                    if (profile != null) {
                        profile.candidateNanos += System.nanoTime() - candidateStarted;
                    }
                }
            }
            BigInteger localLower = localBounds == null ? null : localBounds.evaluate(bounds, budget);
            if (localLower != null && incumbentCost != null && localLower.compareTo(incumbentCost) >= 0) {
                if (profile != null) {
                    profile.boundPrunes++;
                    profile.localIntegerPrunes++;
                    profile.localIntegerBound = localLower.toString();
                    if (bounds.parent == null) {
                        profile.rootLpObjective = localLower.toString();
                        profile.rootLpNanos = 0L;
                        profile.rootBoundSource = "LOCAL_INTEGER";
                    }
                }
                continue;
            }
            long assemblyStarted = profile == null ? 0L : System.nanoTime();
            Rational[][] matrix = null;
            Rational[] right = null;
            Rational[] elastic = null;
            try {
                if (bounds.parent == null) {
                    List<Rational[]> rows = new ArrayList<>(base.rows);
                    List<Rational> rhs = new ArrayList<>(base.rhs);
                    appendBounds(rows, rhs, bounds, width);
                    for (Objective objective : fixed) {
                        appendObjective(rows, rhs, objective.cost, objective.value, false);
                        appendObjective(rows, rhs, objective.cost, objective.value, true);
                    }
                    if (incumbentCost != null && incumbentCost.signum() > 0) {
                        rows.add(negate(cost));
                        rhs.add(Rational.of(incumbentCost.negate().add(BigInteger.ONE)));
                        if (profile != null) {
                            profile.objectiveCutoffRows++;
                            profile.objectiveCutoffReduced |= reducedDeficits;
                        }
                    }
                    matrix = rows.toArray(new Rational[0][]);
                    right = rhs.toArray(new Rational[0]);
                    if (reducedDeficits) {
                        elastic = new Rational[matrix.length];
                        System.arraycopy(base.elasticCosts, 0, elastic, 0, base.elasticCosts.length);
                    }
                }
            } finally {
                if (profile != null) {
                    profile.assemblyNanos += System.nanoTime() - assemblyStarted;
                }
            }
            long relaxationStarted = profile == null ? 0L : System.nanoTime();
            ExactRelaxation.Result relaxation;
            try {
                if (bounds.parent == null) {
                    relaxation = ExactRelaxation.minimize(matrix, right, cost, base.structural, elastic,
                            budget, profile);
                } else {
                    relaxation = ExactRelaxation.reoptimize(bounds.parent,
                            new Rational[][] { bounds.appendedRow }, new Rational[] { bounds.appendedRhs }, budget,
                            profile);
                }
                expandImplicit(base, relaxation);
            } finally {
                if (profile != null) {
                    profile.relaxationNanos += System.nanoTime() - relaxationStarted;
                }
            }
            if (relaxation.status == ExactRelaxation.Status.INFEASIBLE) {
                continue;
            }
            if (relaxation.status != ExactRelaxation.Status.OPTIMAL) {
                incomplete = true;
                if (incompleteReason == null) {
                    incompleteReason = relaxation.reason;
                }
                continue;
            }
            long inventoryStarted = profile == null ? 0L : System.nanoTime();
            try {
                relaxation = enforceInventoryBounds(base, bounds, relaxation, budget, profile);
            } finally {
                if (profile != null) {
                    profile.relaxationNanos += System.nanoTime() - inventoryStarted;
                }
            }
            if (relaxation.status == ExactRelaxation.Status.INFEASIBLE) {
                continue;
            }
            if (relaxation.status != ExactRelaxation.Status.OPTIMAL) {
                incomplete = true;
                if (incompleteReason == null) {
                    incompleteReason = relaxation.reason;
                }
                continue;
            }
            if (relaxation.status == ExactRelaxation.Status.INFEASIBLE) {
                continue;
            }
            if (relaxation.status != ExactRelaxation.Status.OPTIMAL) {
                incomplete = true;
                if (incompleteReason == null) {
                    incompleteReason = relaxation.reason;
                }
                continue;
            }
            if (bounds.parent == null) {
                if (profile != null) {
                    profile.rootLpObjective = relaxation.objective.toString();
                    profile.rootLpNanos = System.nanoTime() - relaxationStarted;
                }
                long candidateStarted = profile == null ? 0L : System.nanoTime();
                BigInteger[] candidate;
                try {
                    candidate = bestRoundedCandidate(model, integerCost, relaxation.vector, bounds, fixed, budget, profile);
                } finally {
                    if (profile != null) {
                        profile.candidateNanos += System.nanoTime() - candidateStarted;
                    }
                }
                if (candidate != null) {
                    BigInteger objective = dot(integerCost, candidate);
                    if (incumbentCost == null || objective.compareTo(incumbentCost) < 0) {
                        if (profile != null && incumbent == null) {
                            profile.firstCandidateNanos = profile.rootLpNanos + System.nanoTime() - candidateStarted;
                            profile.firstCandidateNodes = budget.nodes();
                            profile.firstCandidatePivots = budget.pivots();
                            profile.firstCandidateObjective = objective.toString();
                        }
                        incumbent = candidate;
                        incumbentCost = objective;
                        if (profile != null) {
                            profile.roundedIncumbents++;
                            profile.incumbentUpdates++;
                            profile.incumbentObjective = objective.toString();
                        }
                    }
                }
            }
            if (incumbentCost != null && relaxation.reducedCosts != null) {
                boolean[] basicVariables = new boolean[relaxation.vector.length];
                for (int variable : relaxation.basic) {
                    if (variable < basicVariables.length) {
                        basicVariables[variable] = true;
                    }
                }
                List<Rational[]> fixingRows = new ArrayList<>();
                List<Rational> fixingRhs = new ArrayList<>();
                List<Integer> fixingColumns = new ArrayList<>();
                Rational incumbentRational = Rational.of(incumbentCost);
                int fixingColumnsLimit = reducedDeficits ? width : relaxation.vector.length;
                for (int col = 0; col < fixingColumnsLimit; col++) {
                    if (basicVariables[col] || relaxation.vector[col].signum() != 0
                            || relaxation.reducedCosts[col].signum() <= 0
                            || bounds.upper[col] != null && bounds.upper[col].signum() == 0) {
                        continue;
                    }
                    if (relaxation.objective.add(relaxation.reducedCosts[col]).compareTo(incumbentRational) >= 0) {
                        Rational[] row = zeroes(width);
                        row[col] = Rational.ONE.negate();
                        fixingRows.add(row);
                        fixingRhs.add(Rational.ZERO);
                        fixingColumns.add(col);
                    }
                }
                if (!fixingColumns.isEmpty()) {
                    relaxation = ExactRelaxation.reoptimize(relaxation.reoptimization,
                            fixingRows.toArray(new Rational[0][]), fixingRhs.toArray(new Rational[0]), budget, profile);
                    expandImplicit(base, relaxation);
                    if (relaxation.status == ExactRelaxation.Status.OPTIMAL) {
                        for (int col : fixingColumns) {
                            bounds.upper[col] = BigInteger.ZERO;
                        }
                        if (profile != null) {
                            profile.fixedByReducedCost += fixingColumns.size();
                        }
                        BigInteger[] fixedCandidate = bestRoundedCandidate(model, integerCost, relaxation.vector,
                                bounds, fixed, budget, profile);
                        if (fixedCandidate != null) {
                            BigInteger objective = dot(integerCost, fixedCandidate);
                            if (objective.compareTo(incumbentCost) < 0) {
                                incumbent = fixedCandidate;
                                incumbentCost = objective;
                                if (profile != null) {
                                    profile.incumbentUpdates++;
                                    profile.incumbentObjective = objective.toString();
                                }
                            }
                        }
                    }
                }
            }
            if (relaxation.status == ExactRelaxation.Status.INFEASIBLE) {
                continue;
            }
            if (relaxation.status != ExactRelaxation.Status.OPTIMAL) {
                incomplete = true;
                if (incompleteReason == null) {
                    incompleteReason = relaxation.reason;
                }
                continue;
            }
            Rational effectiveLower = relaxation.objective;
            if (localLower != null) {
                Rational localRational = Rational.of(localLower);
                if (localRational.compareTo(effectiveLower) > 0) {
                    effectiveLower = localRational;
                }
            }
            if (incumbentCost != null && effectiveLower.ceil().compareTo(incumbentCost) >= 0) {
                if (profile != null) {
                    profile.boundPrunes++;
                    if (localLower != null) {
                        profile.localIntegerBound = localLower.toString();
                        if (localLower.compareTo(incumbentCost) >= 0) {
                            profile.localIntegerPrunes++;
                        }
                    }
                }
                continue;
            }
            int fractional = fractionalDecision(model, relaxation.vector, branchOrder);
            if (fractional < 0) {
                BigInteger[] executions = new BigInteger[model.variables.size()];
                for (int col = 0; col < executions.length; col++) {
                    executions[col] = relaxation.vector[col].integerExact();
                }
                BigInteger[] vector = model.complete(executions);
                BigInteger objective = dot(integerCost, vector);
                if (incumbentCost == null || objective.compareTo(incumbentCost) < 0) {
                    incumbent = vector;
                    incumbentCost = objective;
                    if (profile != null) {
                        profile.incumbentUpdates++;
                    }
                }
                continue;
            }
            if (relaxation.reoptimization == null) {
                throw new ArithmeticException("LP 最优结果缺少已认证父基");
            }
            Bounds[] branches = createBranches(bounds, relaxation, fractional, width);
            Bounds down = branches[0];
            Bounds up = branches[1];
            if (up.upper[up.branchColumn] == null
                    || up.lower[up.branchColumn].compareTo(up.upper[up.branchColumn]) <= 0) {
                pending.push(up);
            }
            if (down.upper[down.branchColumn].compareTo(down.lower[down.branchColumn]) >= 0) {
                pending.push(down);
            }
        }
        String detail = incompleteReason == null ? "" : "；首个 LP 未决: " + incompleteReason;
        if (incumbent == null) {
            return new SearchResult(incomplete ? Status.UNRESOLVED : Status.INFEASIBLE, null, null,
                    incomplete ? "整数搜索未完成" + detail : null);
        }
        return new SearchResult(incomplete ? Status.FEASIBLE : Status.OPTIMAL, incumbent, incumbentCost,
                incomplete ? "incumbent 与合法下界之间仍有 gap" + detail : null);
    }

    static int fractionalDecision(IntegerModel model, Rational[] vector, List<Integer> branchOrder) {
        if (branchOrder != null) {
            for (IntegerModel.SeedActivation seed : model.seedActivations) {
                if (!vector[seed.activationColumn].isInteger()) {
                    return seed.activationColumn;
                }
            }
            for (int col : branchOrder) {
                if (col >= 0 && col < model.variables.size() && !vector[col].isInteger()) {
                    return col;
                }
            }
        }
        for (int col = 0; col < model.variables.size(); col++) {
            if (!vector[col].isInteger()) {
                return col;
            }
        }
        return -1;
    }

    private static Bounds[] createBranches(Bounds bounds, ExactRelaxation.Result relaxation, int fractional,
            int width) {
        BigInteger floor = relaxation.vector[fractional].floor();
        return new Bounds[] { branchBound(bounds, relaxation, fractional, floor, true, width),
                branchBound(bounds, relaxation, fractional, floor.add(BigInteger.ONE), false, width) };
    }

    private static Bounds branchBound(Bounds bounds, ExactRelaxation.Result relaxation, int col,
            BigInteger bound, boolean upper, int width) {
        Rational[] row = zeroes(width);
        Rational rhs;
        Bounds child;
        if (upper) {
            row[col] = Rational.ONE.negate();
            rhs = Rational.of(bound.negate());
            child = new Bounds(bounds, relaxation.reoptimization, row, rhs);
            child.upper[col] = min(child.upper[col], bound);
        } else {
            row[col] = Rational.ONE;
            rhs = Rational.of(bound);
            child = new Bounds(bounds, relaxation.reoptimization, row, rhs);
            child.lower[col] = child.lower[col].max(bound);
        }
        child.branchColumn = col;
        return child;
    }

    private static BigInteger[] initialCandidate(IntegerModel model, BigInteger[] cost, Bounds bounds,
            SearchBudget budget, ImProfile.Phase profile) throws InterruptedException {
        BigInteger[] best = null;
        BigInteger bestObjective = null;
        for (int mode = 0; mode < 2; mode++) {
            BigInteger[] executions = new BigInteger[model.variables.size()];
            Arrays.fill(executions, mode == 0 ? BigInteger.ONE : BigInteger.ZERO);
            boolean withinBounds = true;
            for (int col = 0; col < executions.length; col++) {
                if (executions[col].compareTo(bounds.lower[col]) < 0
                        || bounds.upper[col] != null && executions[col].compareTo(bounds.upper[col]) > 0) {
                    withinBounds = false;
                    break;
                }
            }
            if (!withinBounds) {
                continue;
            }
            try {
                BigInteger[] candidate = model.complete(executions);
                BigInteger objective = dot(cost, candidate);
                if (best == null || objective.compareTo(bestObjective) < 0) {
                    best = candidate;
                    bestObjective = objective;
                }
            } catch (ArithmeticException ignored) {
                // 种子不足的起点不参与候选，另一起点仍须经过完整模型复核。
            }
        }
        return best;
    }

    private static BigInteger[] bestRoundedCandidate(IntegerModel model, BigInteger[] cost,
            Rational[] relaxation, Bounds bounds, List<Objective> fixed, SearchBudget budget, ImProfile.Phase profile)
            throws InterruptedException {
        BigInteger[] best = null;
        BigInteger bestObjective = null;
        for (int mode = 0; mode < 2; mode++) {
            BigInteger[] candidate = roundedCandidate(model, relaxation, bounds, fixed, mode == 1);
            if (candidate != null) {
                BigInteger objective = dot(cost, candidate);
                if (best == null || objective.compareTo(bestObjective) < 0) {
                    best = candidate;
                    bestObjective = objective;
                }
            }
        }
        if (best == null) {
            BigInteger[] idle = new BigInteger[model.variables.size()];
            Arrays.fill(idle, BigInteger.ZERO);
            try {
                best = model.complete(idle);
            } catch (ArithmeticException ignored) {
                return null;
            }
            for (Objective objective : fixed) {
                if (dot(objective.cost, best).compareTo(objective.value) != 0) {
                    return null;
                }
            }
        }
        BigInteger[][] fixedCosts = new BigInteger[fixed.size()][];
        BigInteger[] fixedValues = new BigInteger[fixed.size()];
        for (int index = 0; index < fixed.size(); index++) {
            fixedCosts[index] = fixed.get(index).cost;
            fixedValues[index] = fixed.get(index).value;
        }
        BigInteger[] repaired = IntegerCandidateRepair.improve(model, best, cost, fixedCosts, fixedValues, bounds,
                budget, profile);
        for (Objective objective : fixed) {
            if (dot(objective.cost, repaired).compareTo(objective.value) != 0) {
                return null;
            }
        }
        return repaired;
    }

    private static BigInteger[] roundedCandidate(IntegerModel model, Rational[] relaxation, Bounds bounds,
            List<Objective> fixed, boolean nearest) {
        BigInteger[] executions = new BigInteger[model.variables.size()];
        for (int col = 0; col < executions.length; col++) {
            if (nearest) {
                BigInteger floor = relaxation[col].floor();
                Rational fraction = relaxation[col].subtract(Rational.of(floor));
                executions[col] = fraction.compareTo(Rational.of(BigInteger.ONE, BigInteger.valueOf(2))) < 0
                        ? floor : floor.add(BigInteger.ONE);
            } else {
                executions[col] = relaxation[col].ceil();
            }
        }
        BigInteger[] candidate;
        try {
            candidate = model.complete(executions);
        } catch (ArithmeticException e) {
            return null;
        }
        for (int col = 0; col < candidate.length; col++) {
            if (candidate[col].compareTo(bounds.lower[col]) < 0
                    || bounds.upper[col] != null && candidate[col].compareTo(bounds.upper[col]) > 0) {
                return null;
            }
        }
        for (Objective objective : fixed) {
            if (dot(objective.cost, candidate).compareTo(objective.value) != 0) {
                return null;
            }
        }
        return candidate;
    }

    static void appendBounds(List<Rational[]> rows, List<Rational> rhs, Bounds bounds, int width) {
        for (int col = 0; col < bounds.lower.length; col++) {
            if (col >= width) {
                if (bounds.lower[col].signum() > 0 || bounds.upper[col] != null && bounds.upper[col].signum() != 0) {
                    throw new ArithmeticException("缩减 LP 无法表达辅助列界: " + col);
                }
                continue;
            }
            if (bounds.lower[col].signum() > 0) {
                Rational[] row = zeroes(width);
                row[col] = Rational.ONE;
                rows.add(row);
                rhs.add(Rational.of(bounds.lower[col]));
            }
            if (bounds.upper[col] != null) {
                Rational[] row = zeroes(width);
                row[col] = Rational.ONE.negate();
                rows.add(row);
                rhs.add(Rational.of(bounds.upper[col].negate()));
            }
        }
    }

    private static void appendObjective(List<Rational[]> rows, List<Rational> rhs, BigInteger[] cost,
            BigInteger value, boolean negate) {
        Rational[] row = zeroes(cost.length);
        for (int col = 0; col < cost.length; col++) {
            BigInteger coefficient = negate ? cost[col].negate() : cost[col];
            row[col] = Rational.of(coefficient);
        }
        rows.add(row);
        rhs.add(Rational.of(negate ? value.negate() : value));
    }

    static BigInteger[] stageCost(IntegerModel model, List<Integer> demandRows, int stage) {
        BigInteger[] cost = new BigInteger[model.columns.size()];
        Arrays.fill(cost, BigInteger.ZERO);
        if (stage == 0) {
            return model.cost();
        }
        int[] deficits = model.deficitCol();
        if (stage == 1) {
            for (int row : demandRows) {
                cost[deficits[row]] = BigInteger.ONE;
            }
            return cost;
        }
        for (int col = 0; col < model.variables.size(); col++) {
            IntegerModel.Variable variable = model.variables.get(col);
            if (stage == 2) {
                cost[col] = BigInteger.ONE;
            } else if (stage == 3) {
                cost[col] = BigInteger.valueOf(variable.rank);
            } else if (!variable.variantInputs.isEmpty()) {
                cost[col] = BigInteger.ONE;
            }
        }
        return cost;
    }

    private static boolean[] demandFlags(IntegerModel model, List<Integer> demandRows) {
        boolean[] result = new boolean[model.keys.size()];
        for (int row : demandRows) {
            if (row < 0 || row >= result.length) {
                throw new IllegalArgumentException("需求行越界: " + row);
            }
            result[row] = true;
        }
        return result;
    }

    private static List<BigInteger> objectives(BigInteger... values) {
        return Arrays.asList(values);
    }

    private static int compare(List<BigInteger> a, List<BigInteger> b) {
        for (int index = 0; index < a.size(); index++) {
            int comparison = a.get(index).compareTo(b.get(index));
            if (comparison != 0) {
                return comparison;
            }
        }
        return 0;
    }

    private static Rational[] zeroes(int size) {
        Rational[] result = new Rational[size];
        Arrays.fill(result, Rational.ZERO);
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

    private static BigInteger dot(BigInteger[] cost, BigInteger[] vector) {
        BigInteger result = BigInteger.ZERO;
        for (int col = 0; col < cost.length; col++) {
            result = result.add(cost[col].multiply(vector[col]));
        }
        return result;
    }

    private static BigInteger min(BigInteger a, BigInteger b) {
        return a == null || b.compareTo(a) < 0 ? b : a;
    }

    public enum Status { OPTIMAL, FEASIBLE, INFEASIBLE, UNRESOLVED }

    public static final class Result {
        public final Status status;
        public final String reason;
        public final BigInteger[] executions;
        public final BigInteger[] deficits;
        public final List<BigInteger> objectives;
        public final List<BigInteger> lowerBounds;
        public final int nodes;
        public final int pivots;
        public final boolean closedForm;
        final BigInteger[] vector;

        private Result(Status status, String reason, BigInteger[] executions, BigInteger[] deficits,
                BigInteger[] vector, List<BigInteger> objectives, List<BigInteger> lowerBounds, int nodes, int pivots,
                boolean closedForm) {
            this.status = status;
            this.reason = reason;
            this.executions = executions;
            this.deficits = deficits;
            this.vector = vector;
            this.objectives = Collections.unmodifiableList(new ArrayList<>(objectives));
            this.lowerBounds = Collections.unmodifiableList(new ArrayList<>(lowerBounds));
            this.nodes = nodes;
            this.pivots = pivots;
            this.closedForm = closedForm;
        }

        static Result failure(Status status, String reason, int nodes, int pivots) {
            return new Result(status, reason, null, null, null, Collections.emptyList(), Collections.emptyList(), nodes,
                    pivots, false);
        }
    }

    static final class ContinuousObjective {
        final Rational[] cost;
        final Rational value;

        ContinuousObjective(Rational[] cost, Rational value) {
            this.cost = cost;
            this.value = value;
        }
    }

    static final class ContinuousStage {
        final ExactRelaxation.Status status;
        final Rational objective;
        final Rational[] vector;
        final Rational[] dual;
        final Rational[] farkas;
        final Rational dualObjective;
        final String reason;

        ContinuousStage(ExactRelaxation.Result result, List<Rational> dualRhs) {
            this.status = result.status;
            this.objective = result.objective;
            this.vector = result.vector;
            this.dual = result.dual;
            this.farkas = result.farkas;
            Rational[] witness = this.farkas != null ? this.farkas : this.dual;
            Rational objective = Rational.ZERO;
            if (witness != null) {
                for (int row = 0; row < witness.length; row++) {
                    objective = objective.add(dualRhs.get(row).multiply(witness[row]));
                }
            }
            this.dualObjective = objective;
            this.reason = result.reason;
        }
    }

    static final class ContinuousResult {
        final ExactRelaxation.Status status;
        final String reason;
        final Rational[] vector;
        final List<Rational> objectives;
        final List<Rational[]> duals;

        ContinuousResult(ExactRelaxation.Status status, String reason, Rational[] vector, List<Rational> objectives,
                List<Rational[]> duals) {
            this.status = status;
            this.reason = reason;
            this.vector = vector;
            this.objectives = objectives;
            this.duals = duals;
        }
    }

    static final class Problem {
        final List<Rational[]> rows;
        final List<Rational> rhs;
        final int variables;
        final int structural;
        final int[] inventorySources;
        final Rational[] inventoryLimits;
        final int[] sourceRows;
        final IntegerModel model;
        final boolean implicitDeficits;
        /** 隐式缺料时长度等于 LP 行数；null 表示该行只有 surplus，没有缺料列。 */
        final Rational[] elasticCosts;

        Problem(List<Rational[]> rows, List<Rational> rhs, int variables, int structural, IntegerModel model,
                boolean implicitDeficits) {
            this.rows = rows;
            this.rhs = rhs;
            this.variables = variables;
            this.structural = structural;
            this.model = model;
            this.inventorySources = model.sourceCol();
            this.inventoryLimits = new Rational[this.inventorySources.length];
            for (int row = 0; row < this.inventorySources.length; row++) {
                if (this.inventorySources[row] >= 0) {
                    this.inventoryLimits[row] = Rational.of(model.stockLimit(row));
                }
            }
            boolean[] infinite = model.infiniteSupply();
            List<Integer> sources = new ArrayList<>();
            for (int row = 0; row < model.keys.size(); row++) {
                if (!infinite[row]) {
                    sources.add(row);
                }
            }
            for (IntegerModel.CoverRow constraint : model.auxiliaryRows) {
                sources.add(-1);
                if (!constraint.reverseCoefficients.isEmpty()) {
                    sources.add(-1);
                }
            }
            this.sourceRows = sources.stream().mapToInt(Integer::intValue).toArray();
            this.implicitDeficits = implicitDeficits;
            if (!implicitDeficits) {
                this.elasticCosts = null;
                return;
            }
            if (this.sourceRows.length != rows.size()) {
                throw new IllegalStateException("隐式 LP 行与资源行映射不一致");
            }
            BigInteger[] cost = model.cost();
            int[] deficits = model.deficitCol();
            Rational[] elastic = new Rational[this.sourceRows.length];
            for (int index = 0; index < this.sourceRows.length; index++) {
                int resourceRow = this.sourceRows[index];
                if (resourceRow >= 0) {
                    elastic[index] = Rational.of(cost[deficits[resourceRow]]);
                }
            }
            this.elasticCosts = elastic;
        }

        /** 隐式 LP 只能承载结构列目标；缺料成本必须与该目标一致。 */
        void verifyElasticCosts(BigInteger[] fullCost) {
            if (!this.implicitDeficits) {
                return;
            }
            if (fullCost.length != this.model.columns.size()) {
                throw new ArithmeticException("隐式 LP 阶段目标维度不一致");
            }
            int[] deficits = this.model.deficitCol();
            for (int index = 0; index < this.sourceRows.length; index++) {
                Rational elastic = this.elasticCosts[index];
                if (elastic == null) {
                    continue;
                }
                int resourceRow = this.sourceRows[index];
                if (Rational.of(fullCost[deficits[resourceRow]]).compareTo(elastic) != 0) {
                    throw new ArithmeticException("隐式 LP 缺料成本与阶段目标不一致: " + resourceRow);
                }
            }
        }
    }

    static final class Bounds {
        final BigInteger[] lower;
        final BigInteger[] upper;
        final RevisedDual.ReoptimizationState parent;
        final Rational[] appendedRow;
        final Rational appendedRhs;
        int branchColumn = -1;

        Bounds(BigInteger[] lower, BigInteger[] upper) {
            this.lower = lower;
            this.upper = upper;
            this.parent = null;
            this.appendedRow = null;
            this.appendedRhs = null;
        }

        Bounds(Bounds source, RevisedDual.ReoptimizationState parent, Rational[] appendedRow, Rational appendedRhs) {
            this.lower = source.lower.clone();
            this.upper = source.upper.clone();
            this.parent = parent;
            this.appendedRow = appendedRow;
            this.appendedRhs = appendedRhs;
        }
    }

    private static final class Objective {
        final BigInteger[] cost;
        final BigInteger value;

        Objective(BigInteger[] cost, BigInteger value) {
            this.cost = cost;
            this.value = value;
        }
    }

    private static final class SearchResult {
        final Status status;
        final BigInteger[] vector;
        final BigInteger objective;
        final String reason;

        SearchResult(Status status, BigInteger[] vector, BigInteger objective, String reason) {
            this.status = status;
            this.vector = vector;
            this.objective = objective;
            this.reason = reason;
        }
    }
}

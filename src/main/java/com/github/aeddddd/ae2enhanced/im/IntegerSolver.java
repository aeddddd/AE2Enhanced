package com.github.aeddddd.ae2enhanced.im;

import java.math.BigInteger;
import java.util.*;

/** 精确整数分支定界；只有主活动与种子激活需要分支，其余列由完整约束恢复。 */
public final class IntegerSolver {
    private IntegerSolver() {
    }

    public static Result solve(IntegerModel model, List<Integer> demandRows, SearchBudget budget)
            throws InterruptedException {
        return solve(model, demandRows, budget, true);
    }

    static Result solve(IntegerModel model, List<Integer> demandRows, SearchBudget budget,
            boolean allowTearing) throws InterruptedException {
        return solve(model, demandRows, budget, allowTearing, false);
    }

    static Result solve(IntegerModel model, List<Integer> demandRows, SearchBudget budget,
            boolean allowTearing, boolean structuralBranching) throws InterruptedException {
        ExternalDeficitElimination.Transformation external = ExternalDeficitElimination.apply(model, demandRows, budget);
        IntegerModel working = external == null ? model : external.model;
        List<Integer> workingDemands = external == null ? demandRows : external.demands(demandRows);
        long substitutionStarted = 0L;
        ZeroDeficitSubstitution.Transformation substitution = ZeroDeficitSubstitution.apply(working, budget);
        if (substitution != null) {
            // 普通配方要能为自增殖活动提供首启，库存来源不能先被折进右端。
            IntegerModel stocked = eliminateStock(substitution.model);
            IntegerModel substituted = LinkedOutputElimination.apply(stocked);
            List<Integer> substitutionDemands = workingDemands;
            ExternalDeficitElimination.Transformation secondExternal = ExternalDeficitElimination.apply(substituted,
                    substitutionDemands, budget);
            if (secondExternal != null) {
                substituted = secondExternal.model;
                substitutionDemands = secondExternal.demands(substitutionDemands);
            }
            Result candidate = solveTransformed(substituted, substitutionDemands, budget, allowTearing,
                    structuralBranching);
            if (candidate.status == Status.OPTIMAL && candidate.objectives.get(0).signum() == 0
                    && substitution.constantCost.signum() == 0) {
                BigInteger[] vector = model.complete(substitution.restore(candidate.executions));
                List<BigInteger> objectives = evaluateObjectives(model, demandFlags(model, demandRows), vector);
                if (objectives.get(0).signum() != 0) {
                    throw new ArithmeticException("链代入恢复改变零缺料目标");
                }
                return result(model, vector, objectives, objectives, candidate.nodes, candidate.pivots,
                        candidate.closedForm);
            }
        }
        IntegerModel stocked = eliminateStock(working);
        IntegerModel reduced = LinkedOutputElimination.apply(stocked);
        ExternalDeficitElimination.Transformation secondExternal = ExternalDeficitElimination.apply(reduced,
                workingDemands, budget);
        if (secondExternal != null) {
            reduced = secondExternal.model;
            workingDemands = secondExternal.demands(workingDemands);
        }
        if (reduced != working) {
            Result transformed = solveTransformed(reduced, workingDemands, budget, allowTearing,
                    structuralBranching);
            return restoreOriginal(model, transformed, demandRows);
        }
        Result direct = solveTransformed(working, workingDemands, budget, allowTearing, structuralBranching);
        return external == null ? direct : restoreOriginal(model, direct, demandRows);
    }

    private static IntegerModel eliminateStock(IntegerModel model) {
        return model.hasOrdinarySeedProvider() ? model : StockSourceElimination.apply(model);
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

    static Result solveTransformed(IntegerModel model, List<Integer> demandRows, SearchBudget budget, boolean allowTearing, boolean structuralBranching) throws InterruptedException {
        int startNodes = budget.nodes();
        int startPivots = budget.pivots();
        long started = 0L;
        try {
            boolean[] demand = demandFlags(model, demandRows);
            IntegerModelComponents.Decomposition decomposition = IntegerModelComponents.decompose(model);
            if (decomposition.eliminatedCount == 0 && decomposition.parts.size() == 1
                    && decomposition.parts.get(0).model == model) {
                return solveConnected(model, demandRows, budget, startNodes, startPivots, allowTearing, structuralBranching);
            }
            return solveParts(model, demand, decomposition, budget, startNodes, startPivots, allowTearing, structuralBranching);
        } catch (SearchBudget.BudgetException | ArithmeticException e) {
            return Result.failure(Status.UNRESOLVED, e.getMessage(), budget.nodes() - startNodes,
                    budget.pivots() - startPivots);
        } finally {
        }
    }

    private static Result solveParts(IntegerModel model, boolean[] demand,
            IntegerModelComponents.Decomposition decomposition, SearchBudget budget, int startNodes, int startPivots, boolean allowTearing, boolean structuralBranching) throws InterruptedException {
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
            Result result;
            try {
                result = solveConnected(part.model, partDemands, budget, budget.nodes(), budget.pivots(),
                        allowTearing, structuralBranching);
            } finally {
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
        long verifyStarted = 0L;
        BigInteger[] vector;
        try {
            vector = model.complete(executions);
        } finally {
        }
        List<BigInteger> objectives = evaluateObjectives(model, demand, vector);
        return result(model, vector, objectives, objectives, budget.nodes() - startNodes,
                budget.pivots() - startPivots, closedForm);
    }

    static List<BigInteger> evaluateObjectives(IntegerModel model, boolean[] demand, BigInteger[] vector) {
        int[] deficitColumns = model.deficitCol();
        BigInteger total = model.shortageCost(vector);
        BigInteger root = BigInteger.ZERO;
        BigInteger executionCount = BigInteger.ZERO;
        BigInteger rank = BigInteger.ZERO;
        BigInteger variants = BigInteger.ZERO;
        for (int col = 0; col < model.variables.size(); col++) {
            BigInteger count = vector[col];
            executionCount = executionCount.add(count);
            rank = rank.add(BigInteger.valueOf(model.variables.get(col).rank).multiply(count));
            if (!model.variables.get(col).variantInputs.isEmpty()) {
                variants = variants.add(count);
            }
        }
        for (int row = 0; row < demand.length; row++) {
            if (demand[row]) {
                root = root.add(vector[deficitColumns[row]]);
            }
        }
        return objectives(total, root, executionCount, rank, variants);
    }

    static Result result(IntegerModel model, BigInteger[] vector, List<BigInteger> objectives,
            List<BigInteger> lowerBounds, int nodes, int pivots, boolean closedForm) {
        return new Result(Status.OPTIMAL, null, Arrays.copyOf(vector, model.variables.size()), deficits(model, vector),
                vector, objectives, lowerBounds, nodes, pivots, closedForm);
    }

    private static BigInteger[] deficits(IntegerModel model, BigInteger[] vector) {
        int[] deficitColumns = model.deficitCol();
        BigInteger[] deficits = new BigInteger[deficitColumns.length];
        for (int row = 0; row < deficits.length; row++) {
            deficits[row] = vector[deficitColumns[row]];
        }
        return deficits;
    }

    private static Result solveConnected(IntegerModel model, List<Integer> demandRows, SearchBudget budget,
            int startNodes, int startPivots, boolean allowTearing, boolean structuralBranching)
            throws InterruptedException {
        LeontiefStructure.Summary structure = LeontiefStructure.analyze(model);
        // 外部普通配方供种需要整数资源行与启动覆盖行共同参与，不能走只按库存核种子的 DAG 闭式。
        if (structure.isDag() && !hasStructuralCost(model) && !model.hasOrdinarySeedProvider()) {
            BigInteger[] vector = LeontiefDag.solve(model, budget);
            if (vector != null) {
                List<BigInteger> objectives = evaluateObjectives(model, demandFlags(model, demandRows), vector);
                return result(model, vector, objectives, objectives, budget.nodes() - startNodes,
                        budget.pivots() - startPivots, true);
            }
        }
        if (model.structuralColumns == 0) {
            return zeroStructural(model, demandRows, budget, startNodes, startPivots);
        }
        if (model.structuralColumns == 1) {
            return singleVariable(model, demandRows, budget, startNodes, startPivots);
        }
        return branchStages(model, demandRows, budget, startNodes, startPivots, allowTearing, structuralBranching,
                Collections.emptyList(), false);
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

    static Result solveProduction(IntegerModel model, List<Integer> demandRows, SearchBudget budget)
            throws InterruptedException {
        return solveProduction(model, demandRows, demandRows, budget);
    }

    /** 联合求解时，跨单元的中间物仍须生产，但只有原始需求参与根缺料目标。 */
    static Result solveProduction(IntegerModel model, List<Integer> demandRows, Collection<Integer> deliveryRows,
            SearchBudget budget) throws InterruptedException {
        return solveProduction(model, demandRows, deliveryRows, budget, false);
    }

    static Result solveProduction(IntegerModel model, List<Integer> demandRows, Collection<Integer> deliveryRows,
            SearchBudget budget, boolean boundedTieBreak) throws InterruptedException {
        budget.check();
        List<Integer> production = new ArrayList<>();
        for (int row : deliveryRows) {
            for (int col = 0; col < model.variables.size(); col++) {
                if (model.columns.get(col).getOrDefault(row, BigInteger.ZERO).signum() > 0) {
                    production.add(row);
                    break;
                }
            }
        }
        if (production.isEmpty()) {
            return solve(model, demandRows, budget);
        }
        if (model.variables.size() == 1) {
            BigInteger count = BigInteger.ZERO;
            Map<Integer, BigInteger> changes = model.executionChanges().get(0);
            for (int row : production) {
                BigInteger need = model.rhs(row).subtract(model.stockLimit(row)).max(BigInteger.ZERO);
                BigInteger output = changes.getOrDefault(row, BigInteger.ZERO);
                if (output.signum() <= 0)
                    return branchStages(model, demandRows, budget, budget.nodes(), budget.pivots(), false, false,
                            production, boundedTieBreak);
                count = count.max(need.add(output).subtract(BigInteger.ONE).divide(output));
            }
            BigInteger limit = model.upper()[0];
            boolean simple = model.auxiliaryRows.size() == model.activityLinks.size() + model.seedActivations.size()
                    && model.lower()[0].signum() == 0
                    && (limit == null || count.compareTo(limit) <= 0);
            for (Map.Entry<Integer, BigInteger> e : changes.entrySet()) {
                int row = e.getKey();
                // 只用主产物正产量强制增加执行次数，联产物按实际执行量入账。
                if (model.columns.get(0).getOrDefault(row, BigInteger.ZERO).signum() > 0
                        && e.getValue().signum() > 0
                        && model.stockLimit(row).add(e.getValue().multiply(count)).compareTo(model.rhs(row)) < 0)
                    simple = false;
            }
            if (!simple)
                return branchStages(model, demandRows, budget, budget.nodes(), budget.pivots(), false, false,
                        production, boundedTieBreak);
            BigInteger[] vector = model.previewDemand(new BigInteger[] { count });
            List<BigInteger> objectives = evaluateObjectives(model, demandFlags(model, demandRows), vector);
            return result(model, vector, objectives, objectives, 0, 0, true);
        }
        Result forced = forcedProduction(model, demandRows, budget);
        if (forced != null) return forced;
        return branchStages(model, demandRows, budget, budget.nodes(), budget.pivots(), false, false, production,
                boundedTieBreak);
    }

    /** 从零开始只提高唯一净生产者的必需次数。若这些逐列下界已满足原模型，任何增量只会增加调用数。 */
    private static Result forcedProduction(IntegerModel model, List<Integer> demandRows, SearchBudget budget)
            throws InterruptedException {
        if (model.auxiliaryRows.size() != model.activityLinks.size() + model.seedActivations.size()) return null;
        Map<Integer, Map<Integer, BigInteger>> changes = model.executionChanges();
        BigInteger[] need = model.b();
        BigInteger[] counts = minimumCounts(model, changes, null, need, budget);
        if (counts == null) return null;
        boolean[] infinite = model.infiniteSupply();
        for (int row = 0; row < need.length; row++) if (!infinite[row] && need[row].signum() > 0) return null;
        // 零缺料预解要求的次数可能超出上游活动界；允许报缺的正式模型仍可能有解。
        BigInteger[] upper = model.upper();
        BigInteger[] lower = model.lower();
        for (int col = 0; col < counts.length; col++) {
            if (counts[col].compareTo(lower[col]) < 0
                    || upper[col] != null && counts[col].compareTo(upper[col]) > 0) return null;
        }
        BigInteger[] vector = model.previewDemand(counts);
        budget.check();
        for (int deficit : model.deficitCol()) if (vector[deficit].signum() > 0) return null;
        List<BigInteger> objectives = evaluateObjectives(model, demandFlags(model, demandRows), vector);
        return result(model, vector, objectives, objectives, 0, 0, true);
    }

    // required 为空时仅为零缺料候选传播。允许缺料的搜索只能从强制交付行推导硬下界。
    private static BigInteger[] minimumCounts(IntegerModel model, Map<Integer, Map<Integer, BigInteger>> changes,
            boolean[] required, BigInteger[] need, SearchBudget budget) throws InterruptedException {
        int[] owners = new int[model.keys.size()];
        Arrays.fill(owners, -1);
        for (int col = 0; col < model.variables.size(); col++) {
            if ((col & 63) == 0) budget.check();
            for (Map.Entry<Integer, BigInteger> term : changes.get(col).entrySet()) {
                if (term.getValue().signum() <= 0) continue;
                int row = term.getKey();
                if (required != null && !required[row]) continue;
                owners[row] = owners[row] == -1 ? col : -2;
            }
        }
        BigInteger[] counts = new BigInteger[model.variables.size()];
        Arrays.fill(counts, BigInteger.ZERO);
        ArrayDeque<Integer> pending = new ArrayDeque<>();
        for (int row = 0; row < owners.length; row++) {
            if ((row & 63) == 0) budget.check();
            need[row] = need[row].subtract(model.stockLimit(row));
            if (need[row].signum() > 0 && owners[row] >= 0) pending.add(row);
        }
        int work = 0;
        while (!pending.isEmpty()) {
            if ((work++ & 63) == 0) budget.check();
            if (work > 2L * (owners.length + counts.length)) return null;
            int row = pending.removeFirst();
            if (need[row].signum() <= 0) continue;
            int col = owners[row];
            BigInteger gain = changes.get(col).get(row);
            BigInteger extra = need[row].subtract(BigInteger.ONE).divide(gain).add(BigInteger.ONE);
            counts[col] = counts[col].add(extra);
            for (Map.Entry<Integer, BigInteger> term : changes.get(col).entrySet()) {
                int key = term.getKey();
                need[key] = need[key].subtract(term.getValue().multiply(extra));
                if (owners[key] >= 0 && need[key].signum() > 0) pending.add(key);
            }
        }
        return counts;
    }

    // 联合模型中多个单元必须交付。把已证实的上游整数批次数下界直接交给松弛，
    // 避免对每段独立的整批进位反复分支。非交付行仍然可以报缺，不能沿这些行强制生产。
    private static void appendBatchFloors(IntegerModel model, Problem problem, List<Integer> production,
            SearchBudget budget) throws InterruptedException {
        if (production.size() < 2) return;
        Map<Integer, Map<Integer, BigInteger>> changes = model.executionChanges();
        BigInteger[] need = model.b();
        BigInteger[] minimum = minimumCounts(model, changes, demandFlags(model, production), need, budget);
        if (minimum == null) return;
        for (int col = 0; col < minimum.length; col++) {
            if (minimum[col].signum() == 0) continue;
            Rational[] bound = zeroes(problem.variables);
            bound[col] = Rational.ONE;
            problem.rows.add(bound);
            problem.rhs.add(Rational.of(minimum[col]));
        }
        // 多来源时不指定路线。超出逐列下界的需求，即使全部使用最大产量，也至少还需这么多次。
        for (int row : production) {
            if (need[row].signum() <= 0) continue;
            budget.check();
            BigInteger largest = BigInteger.ZERO;
            BigInteger committed = BigInteger.ZERO;
            Rational[] producers = zeroes(problem.variables);
            for (int col = 0; col < minimum.length; col++) {
                BigInteger gain = changes.get(col).get(row);
                if (gain == null || gain.signum() <= 0) continue;
                producers[col] = Rational.ONE;
                largest = largest.max(gain);
                committed = committed.add(minimum[col]);
            }
            if (largest.signum() == 0) continue;
            BigInteger extra = need[row].subtract(BigInteger.ONE).divide(largest).add(BigInteger.ONE);
            problem.rows.add(producers);
            problem.rhs.add(Rational.of(committed.add(extra)));
        }
    }

    private static Result branchStages(IntegerModel model, List<Integer> demandRows, SearchBudget budget,
            int startNodes, int startPivots, boolean allowTearing, boolean structuralBranching,
            List<Integer> productionRows, boolean boundedTieBreak) throws InterruptedException {
        BigInteger[] hubCandidate = null;
        List<Integer> branchOrder = structuralBranching ? Collections.emptyList() : null;
        if (allowTearing) {
            HubCandidateMaster.Result hubResult = HubCandidateMaster.solve(model, demandRows, budget);
            if (structuralBranching) {
                branchOrder = hubResult.branchOrder;
            }
            if (hubResult.exhausted && hubResult.vector != null) {
                model.verify(hubResult.vector);
                return result(model, hubResult.vector, hubResult.objectives, hubResult.objectives,
                        budget.nodes() - startNodes, budget.pivots() - startPivots, true);
            }
            hubCandidate = hubResult.vector;
        }
        Problem fullProblem = null;
        List<Objective> fixed = new ArrayList<>();
        List<Integer> ordinary = new ArrayList<>(productionRows);
        boolean[] startup = new boolean[model.variables.size()];
        boolean planStartup = false;
        if (!productionRows.isEmpty()) {
            for (IntegerModel.SeedActivation seed : model.seedActivations) {
                ordinary.remove(Integer.valueOf(seed.resourceRow));
                startup[seed.executionColumn] = true;
                planStartup = true;
            }
            for (IntegerModel.ActivityLink link : model.activityLinks) {
                for (int row : model.columns.get(link.outputColumn).keySet()) {
                    if (model.partialReturn(link, row).signum() > 0) {
                        startup[link.executionColumn] = true;
                        planStartup = true;
                    }
                }
            }
            fixed.add(new Objective(stageCost(model, ordinary, 1), BigInteger.ZERO));
        }
        List<BigInteger> objectiveValues = new ArrayList<>();
        SearchResult search = null;
        // 各阶段共用完整生产约束。小型单交付和专用结构保留原分支顺序。
        boolean splitBatches = branchOrder == null && !productionRows.isEmpty()
                && (productionRows.size() > 1 || planStartup || model.variables.size() >= 6);
        boolean combined = false;
        for (int stage = 0; stage < 5; stage++) {
            if (combined && stage == 3) continue;
            BigInteger[] cost = stageCost(model, demandRows, stage);
            if ((stage == 1 && ordinary.containsAll(demandRows)) || allZero(cost)) {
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
            if (reducedDeficits) {
                problem = implicitProblem(model);
            } else {
                if (fullProblem == null) {
                    fullProblem = baseProblem(model);
                    for (int row : productionRows) {
                        appendProductionCover(model, fullProblem, row, !ordinary.contains(row));
                    }
                    appendBatchFloors(model, fullProblem, productionRows, budget);
                }
                problem = fullProblem;
            }
            // 在同一完整模型中复用可行点，按本阶段成本重新计价，不放松前三项证明。
            boolean tie = boundedTieBreak && stage >= 3 && search != null;
            BigInteger[] initial = reducedDeficits ? hubCandidate : null;
            if (tie || splitBatches && search != null) {
                initial = search.vector;
                verifyFixed(model, initial, fixed);
            }
            if (stage == 2 && splitBatches && !boundedTieBreak && initial != null && model.variables.size() >= 6) {
                // 只需比较执行次数不超过已验证候选的解，其排名总和严格小于 scale。
                BigInteger[] rank = stageCost(model, demandRows, 3);
                BigInteger maxRank = BigInteger.ZERO;
                for (BigInteger rankCost : rank) maxRank = maxRank.max(rankCost);
                BigInteger scale = dot(cost, initial).multiply(maxRank).add(BigInteger.ONE);
                for (int k = 0; k < cost.length; k++) cost[k] = cost[k].multiply(scale).add(rank[k]);
                if (objectiveValues.get(0).signum() > 0 && objectiveValues.get(1).signum() == 0
                        && ordinary.containsAll(demandRows) && fixed.size() == 2
                        && Arrays.equals(fixed.get(1).cost, model.cost())) {
                    // 缺料成本已闭合。增加一单位的代价超过该候选全部后续成本。
                    BigInteger shortageScale = dot(cost, initial).add(BigInteger.ONE);
                    BigInteger[] price = model.cost();
                    for (int j = 0; j < cost.length; j++) cost[j] = cost[j].add(shortageScale.multiply(price[j]));
                    fixed.remove(1);
                }
                combined = true;
            }
            Incumbent best = new Incumbent(cost, initial);
            if (stage == 0 && splitBatches && model.variables.size() >= 6 && !problem.implicitDeficits
                    && budget.canRefine(model) && hasStock(model)) {
                // 在独立松弛中试探零缺料候选，工作量回计整单。
                Incumbent probe = new Incumbent(cost, null);
                List<Objective> requireZero = new ArrayList<>(fixed);
                requireZero.add(new Objective(cost, BigInteger.ZERO));
                Problem trial = baseProblem(model);
                trial.rows.addAll(problem.rows.subList(trial.rows.size(), problem.rows.size()));
                trial.rhs.addAll(problem.rhs.subList(trial.rhs.size(), problem.rhs.size()));
                SearchBudget pocket = budget.probe(trial.variables);
                if (pocket != null) {
                    try {
                        search(model, trial, cost, requireZero, pocket, probe, null, planStartup ? startup : null,
                                true, true);
                    } catch (SearchBudget.BudgetException | ArithmeticException ex) {
                        probe.vector = null;
                    } finally {
                        budget.charge(pocket);
                    }
                }
                if (probe.vector != null && probe.value.signum() == 0) {
                    verifyFixed(model, probe.vector, requireZero);
                    search = new SearchResult(Status.OPTIMAL, probe.vector, BigInteger.ZERO, null);
                    objectiveValues.add(BigInteger.ZERO);
                    fixed.add(new Objective(cost, BigInteger.ZERO));
                    continue;
                }
            }
            try {
                search = search(model, problem, cost, fixed, budget, best, branchOrder,
                        planStartup ? startup : null, tie, splitBatches);
            } catch (SearchBudget.BudgetException exhausted) {
                budget.check();
                if (!tie) throw exhausted;
                search = new SearchResult(Status.FEASIBLE, best.vector, best.value, exhausted.getMessage());
            }
            if (tie && search.status == Status.FEASIBLE && search.vector != null) {
                verifyFixed(model, search.vector, fixed);
                List<BigInteger> values = evaluateObjectives(model, demandFlags(model, demandRows), search.vector);
                return new Result(Status.FEASIBLE, search.reason,
                        Arrays.copyOf(search.vector, model.variables.size()), deficits(model, search.vector),
                        search.vector, values, Collections.emptyList(), budget.nodes() - startNodes,
                        budget.pivots() - startPivots, false);
            }
            if (search.status != Status.OPTIMAL) {
                Status exposed = search.status == Status.FEASIBLE ? Status.UNRESOLVED : search.status;
                return Result.failure(exposed, "整数候选未闭合最优证书: " + search.reason,
                        budget.nodes() - startNodes, budget.pivots() - startPivots);
            }
            if (combined && stage == 2) {
                if (!dot(model.cost(), search.vector).equals(objectiveValues.get(0)))
                    throw new ArithmeticException("IM 合并决胜阶段改变了缺料成本");
                if (fixed.size() == 1) fixed.add(new Objective(model.cost(), objectiveValues.get(0)));
                for (int i = 2; i <= 3; i++) {
                    BigInteger[] part = stageCost(model, demandRows, i);
                    BigInteger price = dot(part, search.vector);
                    objectiveValues.add(price);
                    fixed.add(new Objective(part, price));
                }
                continue;
            }
            objectiveValues.add(search.objective);
            fixed.add(new Objective(cost, search.objective));
        }
        if (search == null) {
            return zeroStructural(model, demandRows, budget, startNodes, startPivots);
        }
        verifyFixed(model, search.vector, fixed);
        return result(model, search.vector, objectiveValues, objectiveValues, budget.nodes() - startNodes,
                budget.pivots() - startPivots, false);
    }

    private static void verifyFixed(IntegerModel model, BigInteger[] vector, List<Objective> fixed) {
        model.verify(vector);
        for (Objective objective : fixed) {
            if (!dot(objective.cost, vector).equals(objective.value)) {
                throw new ArithmeticException("整数计划与固定目标不一致");
            }
        }
    }



    static Bounds rootBoundsForTest(IntegerModel model, int variables) {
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
            ExactRelaxation.Result relaxation, SearchBudget budget) throws InterruptedException {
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
                    rhs.toArray(new Rational[0]), budget);
            expandImplicit(base, current);
            if (current.status != ExactRelaxation.Status.OPTIMAL) {
                return current;
            }
            if (bounds.parent == null) {
                base.rows.addAll(appended);
                base.rhs.addAll(rhs);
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

    private static Rational[] resourceCover(IntegerModel model, int row) {
        Rational[] cover = zeroes(model.columns.size());
        for (int col = 0; col < model.structuralColumns; col++) {
            BigInteger coefficient = model.columns.get(col).get(row);
            if (coefficient != null) {
                cover[col] = Rational.of(coefficient);
            }
        }
        return cover;
    }

    private static void appendProductionCover(IntegerModel model, Problem problem, int row, boolean seed) {
        BigInteger need = model.rhs(row).subtract(model.stockLimit(row));
        BigInteger gcd = BigInteger.ZERO;
        BigInteger largest = BigInteger.ZERO;
        for (int col = 0; col < model.structuralColumns; col++) {
            if (model.kind(col) != IntegerModel.ActivityKind.INVENTORY_SOURCE) {
                BigInteger coefficient = model.columns.get(col).getOrDefault(row, BigInteger.ZERO);
                gcd = gcd.gcd(coefficient);
                largest = largest.max(coefficient);
            }
        }
        // 库存最多为 S，非库存列的整数净产量只能落在系数公约数的倍数上。
        BigInteger rounded = need.add(need.negate().mod(gcd));
        if (seed || !rounded.equals(need)) {
            Rational[] cover = resourceCover(model, row);
            for (int col = 0; col < model.structuralColumns; col++) {
                if (model.kind(col) == IntegerModel.ActivityKind.INVENTORY_SOURCE) {
                    cover[col] = Rational.ZERO;
                }
            }
            problem.rows.add(cover);
            problem.rhs.add(Rational.of(rounded));
        }
        if (need.signum() > 0 && !largest.equals(gcd)) {
            Rational[] batches = zeroes(model.columns.size());
            for (int col = 0; col < model.structuralColumns; col++) {
                if (model.kind(col) != IntegerModel.ActivityKind.INVENTORY_SOURCE
                        && model.columns.get(col).getOrDefault(row, BigInteger.ZERO).signum() > 0) {
                    batches[col] = Rational.ONE;
                }
            }
            problem.rows.add(batches);
            problem.rhs.add(Rational.of(rounded.add(largest).subtract(BigInteger.ONE).divide(largest)));
        }
    }

    private static ExactRelaxation.Result enforceStartup(IntegerModel model, Bounds bounds,
            ExactRelaxation.Result relaxation, SearchBudget budget) throws InterruptedException {
        List<Rational[]> rows = new ArrayList<>();
        List<Rational> rhs = new ArrayList<>();
        int[] deficits = model.deficitCol();
        if (!model.seedActivations.isEmpty()) {
            boolean[] providerRow = new boolean[model.keys.size()];
            for (IntegerModel.SeedActivation seed : model.seedActivations) {
                if (bounds.lower[seed.executionColumn].signum() <= 0) {
                    continue;
                }
                providerRow[seed.resourceRow] |= !model.sourcesFor(seed).isEmpty();
            }
            BigInteger[] legacyShortfall = new BigInteger[model.keys.size()];
            Arrays.fill(legacyShortfall, BigInteger.ZERO);
            for (IntegerModel.SeedActivation seed : model.seedActivations) {
                if (bounds.lower[seed.executionColumn].signum() <= 0) {
                    continue;
                }
                int row = seed.resourceRow;
                BigInteger shortfall = seed.amount.subtract(model.stockLimit(row));
                if (shortfall.signum() <= 0) {
                    continue;
                }
                int col = deficits[row];
                if (!providerRow[row] && !model.isReturnedCatalyst(seed)) {
                    // 自增活动独占种子。催化剂按每张已选样板分别约束同一缺料列，取最大缺口。
                    legacyShortfall[row] = legacyShortfall[row].add(shortfall);
                    continue;
                }
                Map<Integer, BigInteger> providers = model.sourcesFor(seed);
                // 外部普通配方每执行一次的净产出直接抵扣首启缺口；剩余部分才由缺料承担。
                Rational[] cover = zeroes(model.columns.size());
                for (Map.Entry<Integer, BigInteger> provider : providers.entrySet()) {
                    cover[provider.getKey()] = Rational.of(provider.getValue());
                }
                cover[col] = Rational.ONE;
                rows.add(cover);
                rhs.add(Rational.of(shortfall));
            }
            for (int row = 0; row < legacyShortfall.length; row++) {
                if (legacyShortfall[row].signum() <= 0) {
                    continue;
                }
                int col = deficits[row];
                if (legacyShortfall[row].compareTo(bounds.lower[col]) > 0) {
                    Rational[] cover = zeroes(model.columns.size());
                    cover[col] = Rational.ONE;
                    bounds.lower[col] = legacyShortfall[row];
                    rows.add(cover);
                    rhs.add(Rational.of(legacyShortfall[row]));
                }
            }
        }
        for (IntegerModel.ActivityLink link : model.activityLinks) {
            if (link.executionColumn != bounds.branchColumn) {
                continue;
            }
            for (int row : model.columns.get(link.outputColumn).keySet()) {
                BigInteger returned = model.partialReturn(link, row);
                if (returned.signum() > 0) {
                    Rational[] cover = resourceCover(model, row);
                    // 与 previewDemand 使用相同的返还阈值。链接列仍计产出，只抵扣后续净消耗。
                    for (Map.Entry<Integer, BigInteger> loss : model.laterLosses(row, returned).entrySet()) {
                        int col = loss.getKey();
                        cover[col] = cover[col].add(Rational.of(loss.getValue()));
                    }
                    cover[deficits[row]] = Rational.ONE;
                    rows.add(cover);
                    rhs.add(Rational.of(returned));
                }
            }
        }
        return rows.isEmpty() ? relaxation : ExactRelaxation.reoptimize(relaxation.reoptimization,
                rows.toArray(new Rational[0][]), rhs.toArray(new Rational[0]), budget);
    }

    /** 每阶段独立保存；预算异常跨过搜索栈时仍能取回已改善的候选。 */
    private static final class Incumbent {
        private final BigInteger[] cost;
        private BigInteger[] vector;
        private BigInteger value;

        Incumbent(BigInteger[] cost, BigInteger[] initial) {
            this.cost = cost;
            if (initial != null) consider(initial);
        }

        void consider(BigInteger[] candidate) {
            BigInteger objective = dot(cost, candidate);
            if (value == null || objective.compareTo(value) < 0) {
                vector = candidate;
                value = objective;
            }
        }
    }

    private static boolean hasStock(IntegerModel model) {
        for (int i = 0; i < model.keys.size(); i++) {
            if (model.stockLimit(i).signum() > 0) return true;
        }
        return false;
    }

    // 当前分支要严格改进已知解所必需的整数界，不能单独作为可行性证明。
    private static final class BranchLimits {
        final int n;
        final List<int[]> idx = new ArrayList<>();
        final List<BigInteger[]> val = new ArrayList<>();
        final List<BigInteger> rhs = new ArrayList<>();
        final List<Integer> conditional = new ArrayList<>();
        BigInteger[] lo, hi;

        BranchLimits(IntegerModel m, List<Objective> fixed, BigInteger[] cost, SearchBudget budget)
                throws InterruptedException {
            n = m.columns.size();
            int[] deficit = m.deficitCol();
            boolean[] infinite = m.infiniteSupply();
            for (Objective f : fixed) {
                add(f.cost, f.value);
                add(negative(f.cost), f.value.negate());
            }
            // 合并等量链接并扣除库存上限。启动条件只会进一步收紧这些必要条件。
            Map<Integer, Map<Integer, BigInteger>> net = m.executionChanges();
            for (int i = 0; i < deficit.length; i++) {
                if (infinite[i]) continue;
                budget.check();
                BigInteger[] row = new BigInteger[n];
                Arrays.fill(row, BigInteger.ZERO);
                for (int j = 0; j < m.variables.size(); j++) row[j] = net.get(j).getOrDefault(i, BigInteger.ZERO);
                row[deficit[i]] = BigInteger.ONE;
                add(row, m.rhs(i).subtract(m.stockLimit(i)));
            }
            for (IntegerModel.SeedActivation activation : m.seedActivations) {
                BigInteger need = activation.amount.subtract(m.stockLimit(activation.resourceRow));
                if (need.signum() <= 0) continue;
                BigInteger[] row = new BigInteger[n];
                Arrays.fill(row, BigInteger.ZERO);
                row[deficit[activation.resourceRow]] = BigInteger.ONE;
                for (Map.Entry<Integer, BigInteger> e : m.sourcesFor(activation).entrySet())
                    row[e.getKey()] = e.getValue();
                add(row, need);
                conditional.set(conditional.size() - 1, activation.executionColumn);
            }
            add(negative(cost), null);
        }
        static BigInteger[] negative(BigInteger[] c) {
            BigInteger[] v = c.clone();
            for (int i = 0; i < v.length; i++) v[i] = v[i].negate();
            return v;
        }
        void add(BigInteger[] v, BigInteger b) {
            int n = 0;
            for (BigInteger x : v)
                if (x.signum() != 0) n++;
            int[] id = new int[n];
            BigInteger[] coef = new BigInteger[n];
            for (int j = 0, k = 0; j < v.length; j++)
                if (v[j].signum() != 0) {
                    id[k] = j;
                    coef[k++] = v[j];
                }
            idx.add(id);
            val.add(coef);
            rhs.add(b);
            conditional.add(-1);
        }

        boolean possible(Bounds b, BigInteger incumbent, SearchBudget budget) throws InterruptedException {
            lo = b.lower.clone();
            hi = b.upper.clone();
            return refine(incumbent, budget);
        }
        boolean refine(BigInteger incumbent, SearchBudget budget) throws InterruptedException {
            for (int round = 0; round < 8; round++) {
                budget.check();
                boolean changed = false;
                for (int r = rhs.size() - 1; r >= 0; r--) {
                    BigInteger need = rhs.get(r);
                    if (need == null) {
                        if (incumbent == null) continue;
                        need = BigInteger.ONE.subtract(incumbent);
                    }
                    int[] list = idx.get(r);
                    BigInteger[] coef = val.get(r);
                    BigInteger slack = need.negate();
                    int free = -1;
                    for (int k = 0; k < list.length; k++) {
                        int col = list[k];
                        BigInteger a = coef[k], x = a.signum() > 0 ? hi[col] : lo[col];
                        if (x == null) {
                            if (free >= 0) {
                                free = -2;
                                break;
                            }
                            free = k;
                        } else if (x.signum() != 0)
                            slack = slack.add(x.multiply(a));
                    }
                    if (free == -2) continue;
                    int trigger = conditional.get(r);
                    if (trigger >= 0 && lo[trigger].signum() == 0) {
                        if (free == -1 && slack.signum() < 0 && (hi[trigger] == null || hi[trigger].signum() > 0)) {
                            hi[trigger] = BigInteger.ZERO;
                            changed = true;
                        }
                        continue;
                    }
                    if (free == -1 && slack.signum() < 0) return false;
                    if (free >= 0 && slack.signum() >= 0) continue;
                    for (int k = free >= 0 ? free : 0; k < (free >= 0 ? free + 1 : list.length); k++) {
                        int col = list[k];
                        BigInteger a = coef[k];
                        if (a.signum() > 0) {
                            BigInteger l = free >= 0 ? slack.negate().add(a).subtract(BigInteger.ONE).divide(a)
                                                     : hi[col].subtract(slack.divide(a));
                            if (l.compareTo(lo[col]) > 0) {
                                lo[col] = l;
                                changed = true;
                            }
                        } else {
                            BigInteger h = lo[col].add(slack.divide(a.negate()));
                            if (hi[col] == null || hi[col].compareTo(h) > 0) {
                                hi[col] = h;
                                changed = true;
                            }
                        }
                        if (hi[col] != null && lo[col].compareTo(hi[col]) > 0) return false;
                    }
                }
                if (!changed) break;
            }
            return true;
        }
        ExactRelaxation.Result tighten(Problem p, Bounds b, ExactRelaxation.Result rel, SearchBudget budget)
                throws InterruptedException {
            List<Rational[]> rows = new ArrayList<>();
            List<Rational> right = new ArrayList<>();
            for (int c = 0; c < n; c++) {
                boolean l = rel.vector[c].compareTo(Rational.of(lo[c])) < 0;
                if (!l && (hi[c] == null || rel.vector[c].compareTo(Rational.of(hi[c])) <= 0)) continue;
                Rational[] row = zeroes(n);
                row[c] = l ? Rational.ONE : Rational.ONE.negate();
                rows.add(row);
                right.add(Rational.of(l ? lo[c] : hi[c].negate()));
            }
            if (rows.isEmpty() || !budget.canRefine(rel.reoptimization.m + rows.size(), n)) return rel;
            rel = ExactRelaxation.reoptimize(
                    rel.reoptimization, rows.toArray(new Rational[0][]), right.toArray(new Rational[0]), budget);
            return rel.status == ExactRelaxation.Status.OPTIMAL ? enforceInventoryBounds(p, b, rel, budget) : rel;
        }
    }

    static BigInteger[] zeroDeficitCandidate(IntegerModel m, int root, SearchBudget budget, BigInteger runs)
            throws InterruptedException {
        return supplyCandidate(m, null, stageCost(m, Collections.singletonList(root), 2), budget, runs);
    }

    // 只允许原料行有缺口。返回值是整数候选，不构成任何可调度性或最优性证明。
    static BigInteger[] rawCandidate(IntegerModel m, boolean[] raw, SearchBudget budget) throws InterruptedException {
        return supplyCandidate(m, raw, m.cost(), budget, null);
    }

    private static BigInteger[] supplyCandidate(IntegerModel m, boolean[] raw, BigInteger[] cost,
            SearchBudget budget, BigInteger runs) throws InterruptedException {
        boolean[] active = new boolean[m.variables.size()];
        for (IntegerModel.SeedActivation a : m.seedActivations) active[a.executionColumn] = true;
        for (IntegerModel.ActivityLink l : m.activityLinks)
            for (int i : m.columns.get(l.outputColumn).keySet())
                if (m.partialReturn(l, i).signum() > 0) active[l.executionColumn] = true;
        List<Objective> fixed = new ArrayList<>();
        BigInteger[] deficits = new BigInteger[m.columns.size()];
        Arrays.fill(deficits, BigInteger.ZERO);
        int[] columns = m.deficitCol();
        for (int i = 0; i < columns.length; i++) {
            if (raw == null || !raw[i]) deficits[columns[i]] = BigInteger.ONE;
        }
        fixed.add(new Objective(deficits, BigInteger.ZERO));
        Incumbent best = new Incumbent(cost, null);
        try {
            Problem probe = baseProblem(m);
            if (runs != null) {
                Rational[] cutoff = zeroes(probe.variables);
                for (int j = 0; j < m.variables.size(); j++) cutoff[j] = Rational.ONE.negate();
                probe.rows.add(cutoff);
                probe.rhs.add(Rational.of(BigInteger.ONE.subtract(runs)));
            }
            try {
                search(m, probe, cost, fixed, budget, best, null, active, raw == null && m.variables.size() < 24, true);
            } catch (SearchBudget.BudgetException exhausted) {
                budget.check();
            }
            if (best.vector != null) verifyFixed(m, best.vector, fixed);
            return best.vector;
        } catch (ArithmeticException | SearchBudget.BudgetException ex) {
            budget.check();
            return null;
        }
    }

    // 平移到非负整数变量后对单行作整数舍入；只追加当前松弛点违反的必要条件。
    private static ExactRelaxation.Result roundRows(Problem p, Bounds b, BranchLimits l, ExactRelaxation.Result rel,
            SearchBudget budget) throws InterruptedException {
        List<Rational[]> rows = new ArrayList<>();
        List<Rational> right = new ArrayList<>();
        for (int i = l.idx.size() - 2; i >= 0 && rows.size() < 8; i--) {
            if (l.conditional.get(i) >= 0) continue;
            int[] id = l.idx.get(i);
            if (id.length > 10) continue;
            BigInteger[] a = l.val.get(i);
            BigInteger need = l.rhs.get(i);
            boolean[] flip = new boolean[id.length];
            BigInteger[] anchor = new BigInteger[id.length];
            for (int k = 0; k < id.length; k++) {
                int j = id[k];
                flip[k] = l.hi[j] != null && rel.vector[j].compareTo(Rational.of(l.hi[j])) >= 0;
                anchor[k] = flip[k] ? l.hi[j] : l.lo[j];
                need = need.subtract(a[k].multiply(anchor[k]));
            }
            for (BigInteger coef : a) {
                BigInteger d = coef.abs();
                if (d.compareTo(BigInteger.ONE) <= 0 || d.bitLength() > 8) continue;
                BigInteger r = need.mod(d);
                if (r.signum() == 0) continue;
                BigInteger cut = need.subtract(r).divide(d).add(BigInteger.ONE).multiply(r);
                Rational[] row = zeroes(p.variables);
                Rational.Accumulator value = new Rational.Accumulator(Rational.ZERO);
                for (int k = 0; k < id.length; k++) {
                    int j = id[k];
                    BigInteger v = flip[k] ? a[k].negate() : a[k];
                    BigInteger residue = v.mod(d);
                    BigInteger w = v.subtract(residue).divide(d).multiply(r).add(residue.min(r));
                    if (flip[k]) w = w.negate();
                    row[j] = Rational.of(w);
                    cut = cut.add(w.multiply(anchor[k]));
                    value.addProduct(row[j], rel.vector[j]);
                }
                if (value.value().compareTo(Rational.of(cut)) < 0) {
                    rows.add(row);
                    right.add(Rational.of(cut));
                    break;
                }
            }
        }
        if (rows.isEmpty() || !budget.canRefine(rel.reoptimization.m + rows.size(), p.variables)) return rel;
        rel = ExactRelaxation.reoptimize(
                rel.reoptimization, rows.toArray(new Rational[0][]), right.toArray(new Rational[0]), budget);
        return rel.status == ExactRelaxation.Status.OPTIMAL ? enforceInventoryBounds(p, b, rel, budget) : rel;
    }

    // 对整数等式 -Ax + s = -b 取基逆的一行，通分后对分母 D 取余。
    // 右端余数为 F 时，使用 min(t(D-F), (D-t)F)，再代回 s = Ax - b。
    private static BigInteger residue(BigInteger x, BigInteger d, BigInteger f) {
        BigInteger t = x.mod(d);
        return t.multiply(d.subtract(f)).min(d.subtract(t).multiply(f));
    }

    private static boolean cut(RevisedDual.ReoptimizationState seed, int r, List<Rational[]> rows, List<Rational> rhs,
            SearchBudget budget) throws InterruptedException {
        Rational[] unit = zeroes(seed.m);
        unit[r] = Rational.ONE;
        Rational[] w = seed.applyInverse(unit, true, budget);
        BigInteger d = BigInteger.ONE;
        for (Rational z : w) {
            d = d.divide(d.gcd(z.denominator)).multiply(z.denominator);
            if (d.bitLength() > 16) return false;
        }
        if (d.equals(BigInteger.ONE)) return false;
        BigInteger[] a = new BigInteger[seed.n];
        BigInteger[] wInt = new BigInteger[seed.m];
        Arrays.fill(a, BigInteger.ZERO);
        BigInteger b = BigInteger.ZERO;
        for (int i = 0; i < w.length; i++) {
            if (w[i].signum() == 0) continue;
            BigInteger p = w[i].numerator.multiply(d.divide(w[i].denominator)).mod(d);
            if (p.signum() == 0) continue;
            wInt[i] = p;
            b = b.subtract(p.multiply(seed.rhs[i].integerExact()));
            for (int j = 0; j < a.length; j++)
                if (seed.coverA[i][j].signum() != 0)
                    a[j] = a[j].subtract(p.multiply(seed.coverA[i][j].integerExact()));
        }
        BigInteger f = b.mod(d);
        if (f.signum() == 0) return false;
        b = f.multiply(d.subtract(f));
        for (int j = 0; j < a.length; j++) a[j] = residue(a[j], d, f);
        for (int i = 0; i < w.length; i++)
            if (wInt[i] != null) {
                BigInteger p = residue(wInt[i], d, f);
                b = b.add(p.multiply(seed.rhs[i].integerExact()));
                for (int j = 0; j < a.length; j++)
                    if (seed.coverA[i][j].signum() != 0)
                        a[j] = a[j].add(p.multiply(seed.coverA[i][j].integerExact()));
            }
        BigInteger g = b.abs();
        for (BigInteger z : a) g = g.gcd(z);
        if (g.signum() == 0) return false;
        Rational[] row = zeroes(a.length);
        int nz = 0;
        for (int j = 0; j < a.length; j++)
            if (a[j].signum() != 0) {
                BigInteger v = a[j].divide(g);
                if (v.bitLength() > 10 || ++nz > 12) return false;
                row[j] = Rational.of(v);
            }
        rows.add(row);
        rhs.add(Rational.of(b.divide(g)));
        return true;
    }

    private static ExactRelaxation.Result strengthen(Problem base, Bounds bounds, ExactRelaxation.Result rel,
            SearchBudget budget) throws InterruptedException {
        for (int round = 0; round < 2; round++) {
            RevisedDual.ReoptimizationState seed = rel.reoptimization;
            if (seed == null || seed.elasticCosts != null) return rel;
            List<Rational[]> rows = new ArrayList<>();
            List<Rational> rhs = new ArrayList<>();
            for (int i = 0; i < seed.m && rows.size() < 4; i++) {
                if (seed.basicVar[i] < base.model.variables.size() && !seed.xb[i].isInteger()) {
                    cut(seed, i, rows, rhs, budget);
                }
            }
            if (rows.isEmpty() || !budget.canRefine(seed.m + rows.size(), seed.n)) break;
            rel = ExactRelaxation.reoptimize(
                    seed, rows.toArray(new Rational[0][]), rhs.toArray(new Rational[0]), budget);
            if (rel.status != ExactRelaxation.Status.OPTIMAL) return rel;
            rel = enforceInventoryBounds(base, bounds, rel, budget);
            if (rel.status != ExactRelaxation.Status.OPTIMAL) return rel;
        }
        return rel;
    }

    private static SearchResult search(IntegerModel model, Problem base, BigInteger[] integerCost,
            List<Objective> fixed, SearchBudget budget, Incumbent best,
            List<Integer> branchOrder, boolean[] startup, boolean tie, boolean splitBatches) throws InterruptedException {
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
        Deque<Bounds> pending = new ArrayDeque<>();
        BigInteger[] initialUpper = model.upper();
        for (int source : model.sourceCol()) {
            if (source >= 0) {
                initialUpper[source] = null;
            }
        }
        Bounds root = new Bounds(model.lower(), initialUpper);
        pending.push(root);
        long pendingCells = root.retainedCells();
        boolean incomplete = false;
        String incompleteReason = null;
        // 行内整数下界针对阶段 0 的完整成本；阶段 1-4 目标是另一线性型，不能与该阶段 incumbent 比较。
        LocalIntegerBounds localBounds = fixed.isEmpty() ? LocalIntegerBounds.create(model) : null;
        BranchLimits limits = splitBatches && !base.implicitDeficits && (!tie || best.vector == null)
                        && model.variables.size() >= 6
                ? new BranchLimits(model, fixed, integerCost, budget)
                : null;
        int stageStart = budget.nodes();
        while (!pending.isEmpty()) {
            // 每个决胜阶段最多尝试模型列数个节点；只限制优化工作，不裁剪可行域。
            if (tie && (budget.nodes() - stageStart >= width || !budget.canEnterNode())) {
                budget.check();
                return new SearchResult(Status.FEASIBLE, best.vector, best.value, "联合决胜搜索未闭合");
            }
            budget.enterNode();
            Bounds bounds = pending.pop();
            pendingCells -= bounds.retainedCells();
            // 同胞分支共享父基，弹出即将执行的一支后再计待回溯部分，避免重复计入父基。
            budget.checkPendingCells(pendingCells);
            long searchStarted = 0L;
            if (bounds.parent == null && fixed.isEmpty()) {
                long candidateStarted = 0L;
                try {
                    BigInteger[] initial = initialCandidate(model, integerCost, bounds, budget);
                    if (initial != null) best.consider(initial);
                    if (best.value != null && best.value.signum() == 0) {
                        continue;
                    }
                } finally {
                }
            }
            BigInteger localLower = localBounds == null ? null : localBounds.evaluate(bounds, budget);
            if (localLower != null && best.value != null && localLower.compareTo(best.value) >= 0) {
                continue;
            }
            if (limits != null && !limits.possible(bounds, best.value, budget)) continue;
            if (bounds.parent == null && tie && best.vector == null && limits != null) {
                for (int j = 0; j < model.variables.size(); j++) {
                    if (limits.hi[j] != null && limits.hi[j].signum() == 0) bounds.upper[j] = BigInteger.ZERO;
                }
            }
            long assemblyStarted = 0L;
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
                    if (best.value != null && best.value.signum() > 0) {
                        rows.add(negate(cost));
                        rhs.add(Rational.of(best.value.negate().add(BigInteger.ONE)));
                    }
                    matrix = rows.toArray(new Rational[0][]);
                    right = rhs.toArray(new Rational[0]);
                    if (reducedDeficits) {
                        elastic = new Rational[matrix.length];
                        System.arraycopy(base.elasticCosts, 0, elastic, 0, base.elasticCosts.length);
                    }
                }
            } finally {
            }
            long relaxationStarted = 0L;
            ExactRelaxation.Result relaxation;
            try {
                if (bounds.parent == null) {
                    relaxation = ExactRelaxation.minimize(matrix, right, cost, base.structural, elastic,
                            budget);
                } else {
                    relaxation = ExactRelaxation.reoptimize(bounds.parent,
                            new Rational[][] { bounds.appendedRow }, new Rational[] { bounds.appendedRhs }, budget);
                }
                expandImplicit(base, relaxation);
                if (startup != null && bounds.parent != null && startup[bounds.branchColumn]
                        && bounds.appendedRhs.compareTo(Rational.ONE) == 0 && relaxation.status == ExactRelaxation.Status.OPTIMAL) {
                    relaxation = enforceStartup(model, bounds, relaxation, budget);
                }
            } finally {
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
            long inventoryStarted = 0L;
            try {
                relaxation = enforceInventoryBounds(base, bounds, relaxation, budget);
                if (limits != null && relaxation.status == ExactRelaxation.Status.OPTIMAL
                        && (best.value == null || relaxation.objective.ceil().compareTo(best.value) < 0)
                        && (bounds.parent == null || bounds.parent.depth < 4))
                    relaxation = roundRows(base, bounds, limits, relaxation, budget);
                if (limits != null && relaxation.status == ExactRelaxation.Status.OPTIMAL
                        && (best.value == null || relaxation.objective.ceil().compareTo(best.value) < 0))
                    relaxation = limits.tighten(base, bounds, relaxation, budget);
                if (limits != null && !tie && model.variables.size() <= 16
                        && (bounds.parent == null || bounds.parent.depth < 12 || bounds.parent.depth % 16 == 0)
                        && relaxation.status == ExactRelaxation.Status.OPTIMAL
                        && (best.value == null || relaxation.objective.ceil().compareTo(best.value) < 0))
                    relaxation = strengthen(base, bounds, relaxation, budget);
            } finally {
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
            if (startup == null && bounds.parent == null) {
                long candidateStarted = 0L;
                BigInteger[] candidate;
                try {
                    candidate = bestRoundedCandidate(model, integerCost, relaxation.vector, bounds, fixed, budget);
                } finally {
                }
                if (candidate != null) best.consider(candidate);
            }
            if (best.value != null && relaxation.objective.ceil().compareTo(best.value) >= 0) continue;
            if (limits != null && best.value != null && relaxation.reducedCosts != null) {
                Rational room = Rational.of(best.value.subtract(BigInteger.ONE)).subtract(relaxation.objective);
                boolean changed = false;
                for (int c = 0; c < width; c++) {
                    Rational rc = relaxation.reducedCosts[c];
                    if (rc.signum() <= 0) continue;
                    BigInteger cap = room.divide(rc).floor();
                    if (limits.hi[c] == null || cap.compareTo(limits.hi[c]) < 0) {
                        if (cap.compareTo(limits.lo[c]) < 0) {
                            changed = true;
                            limits.hi[c] = cap;
                            break;
                        }
                        limits.hi[c] = cap;
                        changed = true;
                    }
                }
                if (changed) {
                    boolean impossible = false;
                    for (int c = 0; c < width; c++)
                        if (limits.hi[c] != null && limits.hi[c].compareTo(limits.lo[c]) < 0) impossible = true;
                    if (impossible || !limits.refine(best.value, budget)) continue;
                    relaxation = limits.tighten(base, bounds, relaxation, budget);
                    if (relaxation.status == ExactRelaxation.Status.INFEASIBLE) continue;
                    if (relaxation.status != ExactRelaxation.Status.OPTIMAL) {
                        incomplete = true;
                        incompleteReason = relaxation.reason;
                        continue;
                    }
                }
            }
            if (startup == null && best.value != null && relaxation.reducedCosts != null) {
                boolean[] basicVariables = new boolean[relaxation.vector.length];
                for (int variable : relaxation.basic) {
                    if (variable < basicVariables.length) {
                        basicVariables[variable] = true;
                    }
                }
                List<Rational[]> fixingRows = new ArrayList<>();
                List<Rational> fixingRhs = new ArrayList<>();
                List<Integer> fixingColumns = new ArrayList<>();
                Rational incumbentRational = Rational.of(best.value);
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
                            fixingRows.toArray(new Rational[0][]), fixingRhs.toArray(new Rational[0]), budget);
                    expandImplicit(base, relaxation);
                    if (relaxation.status == ExactRelaxation.Status.OPTIMAL) {
                        for (int col : fixingColumns) {
                            bounds.upper[col] = BigInteger.ZERO;
                        }
                        BigInteger[] fixedCandidate = bestRoundedCandidate(model, integerCost, relaxation.vector,
                                bounds, fixed, budget);
                        if (fixedCandidate != null) best.consider(fixedCandidate);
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
            if (best.value != null && effectiveLower.ceil().compareTo(best.value) >= 0) {
                continue;
            }
            // 无需 Big-M：首次使用的样板分成 x=0 与 x≥1 两支，正支才承担一次启动缺口。
            if (startup != null) {
                int optional = -1;
                for (int col = 0; col < startup.length; col++) {
                    if (startup[col] && bounds.lower[col].signum() == 0 && relaxation.vector[col].signum() > 0) {
                        optional = col;
                        break;
                    }
                }
                if (optional >= 0) {
                    Bounds active = branchBound(bounds, relaxation, optional, BigInteger.ONE, false, width);
                    Bounds idle = branchBound(bounds, relaxation, optional, BigInteger.ZERO, true, width);
                    pending.push(active);
                    pending.push(idle);
                    pendingCells += active.retainedCells() + idle.retainedCells();
                    continue;
                }
            }
            int fractional;
            if (!splitBatches) {
                fractional = fractionalDecision(model, relaxation.vector, branchOrder);
            } else if (!tie && model.variables.size() >= 6) {
                fractional = pricedFractional(relaxation, model);
            } else {
                fractional = mostFractional(model, relaxation.vector);
            }
            if (fractional < 0) {
                BigInteger[] executions = new BigInteger[model.variables.size()];
                for (int col = 0; col < executions.length; col++) {
                    executions[col] = relaxation.vector[col].integerExact();
                }
                BigInteger[] vector = startup != null ? model.previewDemand(executions) : model.complete(executions);
                best.consider(vector);
                continue;
            }
            if (relaxation.reoptimization == null) {
                throw new ArithmeticException("LP 最优结果缺少已认证父基");
            }
            Bounds[] branches = createBranches(bounds, relaxation, fractional, width);
            Rational value = relaxation.vector[fractional];
            boolean upFirst = splitBatches && value.numerator.mod(value.denominator).shiftLeft(1)
                    .compareTo(value.denominator) >= 0;
            // 栈后入先出。优先靠近松弛点的一侧，仍保留两个合法分支。
            for (int i = 0; i < 2; i++) {
                Bounds child = branches[upFirst ? i : 1 - i];
                if (child.upper[fractional] == null
                        || child.lower[fractional].compareTo(child.upper[fractional]) <= 0) {
                    pending.push(child);
                    pendingCells += child.retainedCells();
                }
            }
        }
        String detail = incompleteReason == null ? "" : "；首个 LP 未决: " + incompleteReason;
        if (best.vector == null) {
            return new SearchResult(incomplete ? Status.UNRESOLVED : Status.INFEASIBLE, null, null,
                    incomplete ? "整数搜索未完成" + detail : null);
        }
        return new SearchResult(incomplete ? Status.FEASIBLE : Status.OPTIMAL, best.vector, best.value,
                incomplete ? "incumbent 与合法下界之间仍有 gap" + detail : null);
    }

    /** 对偶价与分数距离仅用于排序；非有限值回退精确距离，两个分支仍各自核对。 */
    private static int pricedFractional(ExactRelaxation.Result rel, IntegerModel m) {
        int chosen = -1;
        double best = -1;
        boolean[] infinite = m.infiniteSupply();
        int[] mapping = new int[infinite.length];
        int next = 0;
        for (int i = 0; i < infinite.length; i++) mapping[i] = infinite[i] ? -1 : next++;
        for (int j = 0; j < m.variables.size(); j++) {
            Rational value = rel.vector[j];
            if (value.isInteger()) continue;
            BigInteger f = value.numerator.mod(value.denominator);
            double distance = f.min(value.denominator.subtract(f)).doubleValue() / value.denominator.doubleValue();
            if (!Double.isFinite(distance)) return mostFractional(m, rel.vector);
            double gain = 0;
            for (Map.Entry<Integer, BigInteger> t : m.columns.get(j).entrySet()) {
                int row = mapping[t.getKey()];
                if (t.getValue().signum() <= 0 || row < 0) continue;
                Rational price = rel.dual[row];
                gain += price.numerator.doubleValue() / price.denominator.doubleValue()
                        * t.getValue().doubleValue();
            }
            double score = (1 + gain) * distance;
            if (!Double.isFinite(score)) return mostFractional(m, rel.vector);
            if (chosen < 0 || score > best) {
                best = score;
                chosen = j;
            }
        }
        return chosen;
    }

    private static int mostFractional(IntegerModel model, Rational[] vector) {
        int column = -1;
        Rational largest = Rational.ZERO;
        for (int i = 0; i < model.variables.size(); i++) {
            Rational value = vector[i];
            if (value.isInteger()) continue;
            BigInteger remainder = value.numerator.mod(value.denominator);
            Rational distance = Rational.of(remainder.min(value.denominator.subtract(remainder)), value.denominator);
            if (distance.compareTo(largest) > 0) {
                column = i;
                largest = distance;
                if (distance.denominator.equals(BigInteger.valueOf(2))) break;
            }
        }
        return column;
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
            SearchBudget budget) throws InterruptedException {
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
            Rational[] relaxation, Bounds bounds, List<Objective> fixed, SearchBudget budget)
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
        if (model.hasOrdinarySeedProvider() || model.auxiliaryRows.stream().anyMatch(row -> row.rhs.signum() > 0)) {
            // 单列增量修复不维护跨活动启动约束，保留已经完整复验的取整候选。
            return best;
        }
        BigInteger[][] fixedCosts = new BigInteger[fixed.size()][];
        BigInteger[] fixedValues = new BigInteger[fixed.size()];
        for (int index = 0; index < fixed.size(); index++) {
            fixedCosts[index] = fixed.get(index).cost;
            fixedValues[index] = fixed.get(index).value;
        }
        BigInteger[] repaired = IntegerCandidateRepair.improve(model, best, cost, fixedCosts, fixedValues, bounds,
                budget);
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

        // 仅计分支与父基快照直接持有的数组槽，不遍历共享矩阵的行或递归估算 JVM 字节数。
        long retainedCells() {
            long cells = (long) lower.length + upper.length;
            if (parent == null) return cells;
            return cells + appendedRow.length + parent.coverA.length + parent.rhs.length + parent.cost.length
                    + parent.basicVar.length + parent.xb.length + parent.basicPosition.length
                    + (parent.elasticCosts == null ? 0 : parent.elasticCosts.length);
        }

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

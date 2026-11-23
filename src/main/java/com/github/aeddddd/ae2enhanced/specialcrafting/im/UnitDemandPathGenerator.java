package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;

/**
 * 单元模型上的通用需求路径生成：生产者表完全由 {@code columns/variables} 推出，不读物品名或快照下标。
 *
 * <p>对每个 {@code rhs>0} 的行做活动闭包，Kahn 拓扑得到上游→下游的列路径；唯一生产者直接使用，
 * 多生产者取最小列并累计 {@code alternatives}，无生产者视为边界。目标行形成的首←末反馈通过
 * 跳过目标行依赖打开，其余环由 {@link DemandPathPropagation#propagateAllowingExternal} 拒绝。
 * 多需求分别传播后用 {@link CircuitComposition#merge} 在同源模型内合并，只调用一次 {@code complete}；
 * 外部输入/激活输入在合并后的 assignment 上按 {@code collectExternal} 口径记录（×count / 一次），
 * 发射键由调用方 predicate 跳过。候选不声称最优、全局不可行或调度见证。</p>
 *
 * <p>仅当原始路径整体没有可用赋值时，第二遍才把当前残环的全部合格库存环口一次聚合断环：
 * 这些行有真实库存且不是目标行/目标生产者产出，不再选择生产者，而让原模型 {@code complete}
 * 用库存来源结算。全过程共用同一 {@link SearchBudget}，成功仍要求原模型传播接受；
 * 库存不足保留精确缺料，仍成环或传播拒绝则明确失败，不静默丢路线，也不截断目标生产。</p>
 */
final class UnitDemandPathGenerator {
    private static final BigInteger ZERO = BigInteger.ZERO;

    /** 单个需求的路径诊断；成功时 reason 为 null。 */
    static final class PathDiagnostic {
        final int demandRow;
        final IAEItemStack demandKey;
        final BigInteger demand;
        final int[] path;
        final String reason;

        PathDiagnostic(int demandRow, IAEItemStack demandKey, BigInteger demand, int[] path, String reason) {
            this.demandRow = demandRow;
            this.demandKey = RecursiveCraftingHelper.canon(demandKey);
            this.demand = demand;
            this.path = path == null ? new int[0] : path.clone();
            this.reason = reason;
        }
    }

    /** 候选结果；成功时 assignment/recovery 非空，失败时 reason 必有值。 */
    static final class Result {
        final ExecutionAssignment assignment;
        final ExecutionAssignment.Result recovery;
        final Map<IAEItemStack, BigInteger> externalBoundary;
        final Map<IAEItemStack, BigInteger> activationBoundary;
        final List<PathDiagnostic> paths;
        final int alternatives;
        final String reason;

        private Result(ExecutionAssignment assignment, ExecutionAssignment.Result recovery,
                Map<IAEItemStack, BigInteger> externalBoundary,
                Map<IAEItemStack, BigInteger> activationBoundary, List<PathDiagnostic> paths, int alternatives,
                String reason) {
            this.assignment = assignment;
            this.recovery = recovery;
            this.externalBoundary = externalBoundary;
            this.activationBoundary = activationBoundary;
            this.paths = Collections.unmodifiableList(new ArrayList<>(paths));
            this.alternatives = alternatives;
            this.reason = reason;
        }

        static Result ready(ExecutionAssignment assignment, ExecutionAssignment.Result recovery,
                Map<IAEItemStack, BigInteger> externalBoundary,
                Map<IAEItemStack, BigInteger> activationBoundary, List<PathDiagnostic> paths, int alternatives) {
            return new Result(assignment, recovery, externalBoundary, activationBoundary, paths, alternatives, null);
        }

        static Result failed(ExecutionAssignment assignment, ExecutionAssignment.Result recovery,
                Map<IAEItemStack, BigInteger> externalBoundary,
                Map<IAEItemStack, BigInteger> activationBoundary, List<PathDiagnostic> paths, int alternatives,
                String reason) {
            return new Result(assignment, recovery, externalBoundary, activationBoundary, paths, alternatives, reason);
        }

        static Result rejected(String reason, List<PathDiagnostic> paths, int alternatives) {
            return new Result(null, null, Collections.emptyMap(), Collections.emptyMap(), paths, alternatives, reason);
        }

        boolean ready() {
            return this.assignment != null && this.recovery != null && this.recovery.reason == null;
        }
    }

    private UnitDemandPathGenerator() {
    }

    /** 发射键由样板索引判定（与规划器 {@code collectExternal} 转发前的过滤一致）。 */
    static Result generate(IntegerModel unitModel, NetworkPatternIndex index) {
        if (index == null) {
            return Result.rejected("样板索引为空", Collections.emptyList(), 0);
        }
        return generate(unitModel, index::canEmit);
    }

    /** 显式发射判定；返回 true 的键不进入外部边界（由发射台/调度负责）。 */
    static Result generate(IntegerModel unitModel, Predicate<IAEItemStack> emitter) {
        try {
            return generateInternal(unitModel, emitter, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("无预算生成被中断", e);
        }
    }

    /** 带预算的索引版本：取消/超时照常传播，不产生超墙钟后的免费候选。 */
    static Result generate(IntegerModel unitModel, NetworkPatternIndex index, SearchBudget budget)
            throws InterruptedException {
        if (index == null) {
            return Result.rejected("样板索引为空", Collections.emptyList(), 0);
        }
        return generateInternal(unitModel, index::canEmit, budget);
    }

    /** 带预算的显式发射判定版本。 */
    static Result generate(IntegerModel unitModel, Predicate<IAEItemStack> emitter, SearchBudget budget)
            throws InterruptedException {
        return generateInternal(unitModel, emitter, budget);
    }

    private static Result generateInternal(IntegerModel unitModel, Predicate<IAEItemStack> emitter,
            SearchBudget budget) throws InterruptedException {
        if (unitModel == null) {
            return Result.rejected("单元模型为空", Collections.emptyList(), 0);
        }
        if (emitter == null) {
            return Result.rejected("发射判定为空", Collections.emptyList(), 0);
        }
        checkBudget(budget);
        List<List<Integer>> producers = producers(unitModel, budget);
        List<PathDiagnostic> diagnostics = new ArrayList<>();
        List<ExecutionAssignment> assignments = new ArrayList<>();
        boolean hasStock = false;
        for (int row = 0; row < unitModel.keys.size(); row++) {
            hasStock |= unitModel.stockLimit(row).signum() > 0;
        }
        int alternatives = 0;
        for (int pass = 0; pass < 2 && assignments.isEmpty(); pass++) {
            if (pass == 1 && !hasStock) {
                break;
            }
            if (pass == 1) {
                diagnostics.clear();
                alternatives = 0;
            }
            for (int row = 0; row < unitModel.keys.size(); row++) {
                checkBudget(budget);
                BigInteger demand = unitModel.rhs(row);
                if (demand.signum() <= 0) {
                    continue;
                }
                IAEItemStack key = unitModel.keys.get(row);
                Path path = findPath(unitModel, producers, row, key, demand, pass == 1, budget);
                if (path.columns == null) {
                    diagnostics.add(new PathDiagnostic(row, key, demand, new int[0], path.reason));
                    continue;
                }
                alternatives += path.alternatives;
                DemandPathPropagation.Candidate candidate = DemandPathPropagation
                        .propagateAllowingExternal(unitModel, path.columns, key, demand);
                if (candidate.assignment == null) {
                    diagnostics.add(new PathDiagnostic(row, key, demand, path.columns, candidate.reason));
                    continue;
                }
                diagnostics.add(new PathDiagnostic(row, key, demand, path.columns, null));
                assignments.add(candidate.assignment);
            }
        }
        if (assignments.isEmpty()) {
            return Result.rejected("没有可用的需求路径: " + summarize(diagnostics), diagnostics, alternatives);
        }
        checkBudget(budget);
        ExecutionAssignment merged;
        try {
            merged = CircuitComposition.merge(unitModel, assignments);
        } catch (IllegalArgumentException e) {
            return Result.rejected("合并失败: " + e.getMessage(), diagnostics, alternatives);
        }
        checkBudget(budget);
        ExecutionAssignment.Result recovery = budget == null ? merged.evaluate() : merged.evaluate(budget);
        Map<IAEItemStack, BigInteger> external = externalBoundary(unitModel, merged, emitter);
        Map<IAEItemStack, BigInteger> activation = activationBoundary(unitModel, merged, emitter);
        if (recovery.reason != null) {
            return Result.failed(merged, recovery, external, activation, diagnostics, alternatives, recovery.reason);
        }
        return Result.ready(merged, recovery, external, activation, diagnostics, alternatives);
    }

    private static void checkBudget(SearchBudget budget) throws InterruptedException {
        if (budget != null) {
            budget.check();
        }
    }

    /** 行 -> 升序生产者列：执行列正系数加同一执行的 ActivityLink 链接列正系数。 */
    private static List<List<Integer>> producers(IntegerModel model, SearchBudget budget)
            throws InterruptedException {
        int rows = model.keys.size();
        List<TreeSet<Integer>> table = new ArrayList<>(rows);
        for (int row = 0; row < rows; row++) {
            table.add(new TreeSet<>());
        }
        for (int column = 0; column < model.variables.size(); column++) {
            if ((column & 63) == 0) {
                checkBudget(budget);
            }
            Map<Integer, BigInteger> signed = new TreeMap<>();
            for (Map.Entry<Integer, BigInteger> entry : model.columns.get(column).entrySet()) {
                signed.merge(entry.getKey(), entry.getValue(), BigInteger::add);
            }
            for (IntegerModel.ActivityLink link : model.activityLinks) {
                if (link.executionColumn != column) {
                    continue;
                }
                for (Map.Entry<Integer, BigInteger> entry : model.columns.get(link.outputColumn).entrySet()) {
                    signed.merge(entry.getKey(), entry.getValue(), BigInteger::add);
                }
            }
            for (Map.Entry<Integer, BigInteger> entry : signed.entrySet()) {
                if (entry.getValue().signum() > 0) {
                    table.get(entry.getKey()).add(column);
                }
            }
        }
        List<List<Integer>> result = new ArrayList<>(rows);
        for (TreeSet<Integer> row : table) {
            result.add(new ArrayList<>(row));
        }
        return result;
    }

    private static Path findPath(IntegerModel model, List<List<Integer>> producers, int targetRow,
            IAEItemStack demandKey, BigInteger demand, boolean allowStockBoundary, SearchBudget budget)
            throws InterruptedException {
        if (producers.get(targetRow).isEmpty()) {
            return Path.failure("需求行没有净生产者");
        }
        // 初次生成保持既有语义：只认执行列生产者，不把库存当作路径边界。
        Selection selection = select(model, producers, targetRow, Collections.emptySet(), budget);
        if (selection.targetProducer < 0) {
            return Path.failure("需求行没有净生产者");
        }
        Topology topology = topologize(model, selection, targetRow, budget);
        if (topology.order != null) {
            if (topology.order.get(topology.order.size() - 1) != selection.targetProducer) {
                return Path.failure("目标生产者无法排在路径末位");
            }
            return Path.success(columns(topology.order), selection.alternatives);
        }
        if (!allowStockBoundary) {
            return Path.failure("选中子图仍有非首←末环");
        }
        // 只有原始路径整体失败后才进入第二遍：把有真实库存的环内行交给原模型库存来源结算。
        TreeSet<Integer> boundary = stockBoundaryRows(model, selection, topology.residual, targetRow, budget);
        if (boundary.isEmpty()) {
            return Path.failure("选中子图仍有非首←末环");
        }
        // 对当前残环的全部合格库存环口一次成环检查，避免逐需求行重复构造大量单环口候选。
        Path attempt = attempt(model, producers, targetRow, demandKey, demand, boundary, budget);
        return attempt != null ? attempt : Path.failure("库存边界断环失败: 选中子图仍有非首←末环或候选不可用");
    }

    /**
     * 以 {@code boundaryRows} 为库存边界重选路径；仍成环、目标不在末位或原模型传播不接受时返回 null。
     * 传播校验与最终候选同一口径，避免把只在本类拓扑里成链、真实传播却拒绝的路径当成断环成功。
     */
    private static Path attempt(IntegerModel model, List<List<Integer>> producers, int targetRow,
            IAEItemStack demandKey, BigInteger demand, Set<Integer> boundaryRows, SearchBudget budget)
            throws InterruptedException {
        Selection selection = select(model, producers, targetRow, boundaryRows, budget);
        if (selection.targetProducer < 0) {
            return null;
        }
        Topology topology = topologize(model, selection, targetRow, budget);
        if (topology.order == null
                || topology.order.get(topology.order.size() - 1) != selection.targetProducer) {
            return null;
        }
        int[] columns = columns(topology.order);
        DemandPathPropagation.Candidate candidate = DemandPathPropagation.propagateAllowingExternal(model,
                columns, demandKey, demand);
        if (candidate.assignment == null) {
            return null;
        }
        return Path.success(columns, selection.alternatives);
    }

    /** 从目标行沿最小生产者列做活动闭包；{@code boundaryRows} 的行不选生产者，留给库存来源结算。 */
    private static Selection select(IntegerModel model, List<List<Integer>> producers, int targetRow,
            Set<Integer> boundaryRows, SearchBudget budget) throws InterruptedException {
        Selection selection = new Selection();
        ArrayDeque<Integer> pending = new ArrayDeque<>();
        Set<Integer> seen = new HashSet<>();
        pending.add(targetRow);
        while (!pending.isEmpty()) {
            checkBudget(budget);
            int row = pending.removeFirst();
            if (!seen.add(row)) {
                continue;
            }
            if (row != targetRow && boundaryRows.contains(row)) {
                continue;
            }
            List<Integer> owners = producers.get(row);
            if (owners.isEmpty()) {
                continue;
            }
            int producer = owners.get(0);
            if (owners.size() > 1) {
                selection.alternatives++;
            }
            selection.chosen.put(row, producer);
            if (!selection.columns.add(producer)) {
                continue;
            }
            for (Map.Entry<Integer, BigInteger> input : model.columns.get(producer).entrySet()) {
                if (input.getValue().signum() < 0) {
                    pending.addLast(input.getKey());
                }
            }
        }
        selection.targetProducer = selection.chosen.getOrDefault(targetRow, -1);
        return selection;
    }

    private static Topology topologize(IntegerModel model, Selection selection, int targetRow,
            SearchBudget budget) throws InterruptedException {
        Map<Integer, Set<Integer>> incoming = new TreeMap<>();
        Map<Integer, Set<Integer>> outgoing = new TreeMap<>();
        for (int column : selection.columns) {
            incoming.put(column, new TreeSet<>());
            outgoing.put(column, new TreeSet<>());
        }
        for (int column : selection.columns) {
            checkBudget(budget);
            for (Map.Entry<Integer, BigInteger> input : model.columns.get(column).entrySet()) {
                if (input.getValue().signum() >= 0) {
                    continue;
                }
                Integer owner = selection.chosen.get(input.getKey());
                if (owner == null || owner == column || !selection.columns.contains(owner)) {
                    continue;
                }
                // 目标行依赖是唯一允许打开的首←末反馈，不参与拓扑。
                if (input.getKey() == targetRow) {
                    continue;
                }
                incoming.get(column).add(owner);
                outgoing.get(owner).add(column);
            }
        }
        List<Integer> consumers = new ArrayList<>();
        checkBudget(budget);
        for (int column : selection.columns) {
            BigInteger coefficient = model.columns.get(column).get(targetRow);
            if (coefficient != null && coefficient.signum() < 0) {
                consumers.add(column);
            }
        }
        Collections.sort(consumers);
        Integer first = null;
        if (!consumers.isEmpty() && incoming.get(consumers.get(0)).isEmpty()) {
            first = consumers.get(0);
        }
        return kahn(selection.columns, incoming, outgoing, first);
    }

    /**
     * 库存边界候选：Kahn 残环边的行，且有真实库存来源、不是目标行、不是目标生产者的产出。
     * 目标行与目标生产者产出永不改为边界，保证目标继续由生产交付而不是被库存截断。
     */
    private static TreeSet<Integer> stockBoundaryRows(IntegerModel model, Selection selection,
            Map<Integer, Set<Integer>> residual, int targetRow, SearchBudget budget)
            throws InterruptedException {
        TreeSet<Integer> rows = new TreeSet<>();
        for (Map.Entry<Integer, Set<Integer>> entry : residual.entrySet()) {
            checkBudget(budget);
            int column = entry.getKey();
            for (Map.Entry<Integer, BigInteger> input : model.columns.get(column).entrySet()) {
                if (input.getValue().signum() >= 0) {
                    continue;
                }
                int row = input.getKey();
                if (row == targetRow) {
                    continue;
                }
                Integer owner = selection.chosen.get(row);
                if (owner == null || owner == column || owner == selection.targetProducer
                        || !entry.getValue().contains(owner)) {
                    continue;
                }
                if (model.stockLimit(row).signum() <= 0) {
                    continue;
                }
                rows.add(row);
            }
        }
        return rows;
    }

    private static Topology kahn(Set<Integer> selected, Map<Integer, Set<Integer>> incoming,
            Map<Integer, Set<Integer>> outgoing, Integer first) {
        Map<Integer, Set<Integer>> pending = new TreeMap<>();
        for (int column : selected) {
            pending.put(column, new TreeSet<>(incoming.get(column)));
        }
        List<Integer> order = new ArrayList<>(selected.size());
        if (first != null) {
            order.add(first);
            pending.remove(first);
            for (int target : outgoing.get(first)) {
                Set<Integer> owners = pending.get(target);
                if (owners != null) {
                    owners.remove(first);
                }
            }
        }
        PriorityQueue<Integer> ready = new PriorityQueue<>();
        for (Map.Entry<Integer, Set<Integer>> entry : pending.entrySet()) {
            if (entry.getValue().isEmpty()) {
                ready.add(entry.getKey());
            }
        }
        while (!ready.isEmpty()) {
            int column = ready.poll();
            order.add(column);
            pending.remove(column);
            for (int target : outgoing.get(column)) {
                if (pending.containsKey(target)) {
                    pending.get(target).remove(column);
                    if (pending.get(target).isEmpty()) {
                        ready.add(target);
                    }
                }
            }
        }
        return pending.isEmpty() ? new Topology(order, null) : new Topology(null, pending);
    }

    private static int[] columns(List<Integer> order) {
        int[] columns = new int[order.size()];
        for (int index = 0; index < order.size(); index++) {
            columns[index] = order.get(index);
        }
        return columns;
    }

    private static Map<IAEItemStack, BigInteger> externalBoundary(IntegerModel model,
            ExecutionAssignment assignment, Predicate<IAEItemStack> emitter) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (int index = 0; index < assignment.columns().size(); index++) {
            int column = assignment.columns().get(index);
            BigInteger count = assignment.counts().get(index);
            for (Map.Entry<IAEItemStack, BigInteger> input : model.variables.get(column).externalInputs.entrySet()) {
                if (emitter.test(input.getKey())) {
                    continue;
                }
                result.merge(input.getKey(), input.getValue().multiply(count), BigInteger::add);
            }
        }
        return stable(result);
    }

    private static Map<IAEItemStack, BigInteger> activationBoundary(IntegerModel model,
            ExecutionAssignment assignment, Predicate<IAEItemStack> emitter) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (int index = 0; index < assignment.columns().size(); index++) {
            int column = assignment.columns().get(index);
            for (Map.Entry<IAEItemStack, BigInteger> seed : model.variables.get(column).activationInputs.entrySet()) {
                if (emitter.test(seed.getKey())) {
                    continue;
                }
                result.merge(seed.getKey(), seed.getValue(), BigInteger::add);
            }
        }
        return stable(result);
    }

    private static Map<IAEItemStack, BigInteger> stable(Map<IAEItemStack, BigInteger> source) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : StableOrder.sortedEntries(source)) {
            if (entry.getValue().signum() > 0) {
                result.put(RecursiveCraftingHelper.canon(entry.getKey()), entry.getValue());
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static String summarize(List<PathDiagnostic> diagnostics) {
        StringBuilder builder = new StringBuilder();
        for (PathDiagnostic diagnostic : diagnostics) {
            if (diagnostic.reason == null) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append("; ");
            }
            builder.append(StableOrder.keyOf(diagnostic.demandKey)).append(": ").append(diagnostic.reason);
            if (builder.length() > 240) {
                break;
            }
        }
        return builder.toString();
    }

    /** 一次活动闭包选择：行 -> 选中的生产者列、去重后的列集与多生产者计数。 */
    private static final class Selection {
        final TreeSet<Integer> columns = new TreeSet<>();
        final Map<Integer, Integer> chosen = new TreeMap<>();
        int targetProducer = -1;
        int alternatives;
    }

    /** 拓扑结果：成功时 {@code order} 非空，失败时 {@code residual} 保存 Kahn 残环边。 */
    private static final class Topology {
        final List<Integer> order;
        final Map<Integer, Set<Integer>> residual;

        private Topology(List<Integer> order, Map<Integer, Set<Integer>> residual) {
            this.order = order;
            this.residual = residual;
        }
    }

    private static final class Path {
        final int[] columns;
        final int alternatives;
        final String reason;

        private Path(int[] columns, int alternatives, String reason) {
            this.columns = columns;
            this.alternatives = alternatives;
            this.reason = reason;
        }

        static Path success(int[] columns, int alternatives) {
            return new Path(columns, alternatives, null);
        }

        static Path failure(String reason) {
            return new Path(null, 0, reason);
        }
    }
}

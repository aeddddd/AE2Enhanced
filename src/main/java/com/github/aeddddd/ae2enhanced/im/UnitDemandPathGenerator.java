package com.github.aeddddd.ae2enhanced.im;

import appeng.api.storage.data.IAEItemStack;

import java.math.BigInteger;
import java.util.*;
import java.util.function.Predicate;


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
 * <p>每个需求独立尝试原始路径，失败时才把该路径残环的全部合格库存环口一次聚合断环：
 * 这些行有真实库存且不是目标行/目标生产者产出，不再选择生产者，而让原模型 {@code complete}
 * 用库存来源结算。全过程共用同一 {@link SearchBudget}，成功仍要求原模型传播接受；
 * 库存不足保留精确缺料，仍成环或传播拒绝则明确失败，不静默丢路线，也不截断目标生产。</p>
 */
final class UnitDemandPathGenerator {
    private static final BigInteger ZERO = BigInteger.ZERO;
    private static final BigInteger NEGATIVE_ONE = BigInteger.ONE.negate();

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
        try {
            return generate(unitModel, index, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("无预算生成被中断", e);
        }
    }

    /** 纯路径诊断：输入模型未补回目标库存，保留逐需求拓扑与拒绝原因。 */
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
        if (unitModel == null) {
            return Result.rejected("单元模型为空", Collections.emptyList(), 0);
        }
        checkBudget(budget);
        List<List<Integer>> producers = producers(unitModel, budget);
        Result stocked = stockCandidate(unitModel, producers, index::canEmit, budget);
        if (stocked != null) {
            return stocked;
        }
        return generatePaths(unitModel, producers, index::canEmit, budget);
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
        return generatePaths(unitModel, producers(unitModel, budget), emitter, budget);
    }

    // 生产模型的根需求已补回原库存。按净余额排队，避免把库存已覆盖的上游环也展开。
    private static Result stockCandidate(IntegerModel model, List<List<Integer>> producers,
            Predicate<IAEItemStack> emitter, SearchBudget budget) throws InterruptedException {
        int rows = model.keys.size();
        BigInteger[] remaining = model.b();
        int[] owners = new int[rows];
        boolean[] queued = new boolean[rows];
        boolean[] infinite = model.infiniteSupply();
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        int alternatives = 0;
        for (int row = 0; row < rows; row++) {
            remaining[row] = remaining[row].subtract(model.stockLimit(row));
            owners[row] = infinite[row] ? -1 : primaryProducer(model, producers, row);
            if (owners[row] >= 0 && remaining[row].signum() > 0) {
                queue.add(row);
                queued[row] = true;
            }
            if (producers.get(row).size() > 1) {
                alternatives++;
            }
        }
        Map<Integer, List<Integer>> links = new TreeMap<>();
        for (IntegerModel.ActivityLink link : model.activityLinks) {
            links.computeIfAbsent(link.executionColumn, ignored -> new ArrayList<>()).add(link.outputColumn);
        }
        int[] exchange = ExchangeRoutes.select(model, owners, producers, links, budget);
        // 主活动列号连续。回边可反复追加同一列，换路按列号撤销，最后才按升序归集。
        BigInteger[] totals = new BigInteger[model.variables.size()];
        Arrays.fill(totals, ZERO);
        int[] visits = new int[rows];
        boolean[] rerouted = new boolean[rows];
        while (!queue.isEmpty()) {
            checkBudget(budget);
            int row = queue.removeFirst();
            queued[row] = false;
            if (remaining[row].signum() <= 0) {
                continue;
            }
            int col = owners[row];
            BigInteger output = model.columns.get(col).get(row);
            BigInteger count = BigInteger.ONE.equals(output) ? remaining[row]
                    : remaining[row].subtract(BigInteger.ONE).divide(output).add(BigInteger.ONE);
            int other = exchange[row];
            if (other >= 0) {
                // 直接交付仍须展开到配方输入；回流消耗不能再被当成新的交付义务。
                BigInteger direct = model.rhs(row).subtract(model.stockLimit(row)).max(ZERO)
                        .add(output).subtract(BigInteger.ONE).divide(output).subtract(totals[col]);
                count = count.min(direct.max(ExchangeRoutes.availableBatches(model, owners, exchange, remaining, row)));
                if (count.signum() <= 0) {
                    continue;
                }
            }
            if (++visits[row] > rows) {
                // 多输入回边不能按互转消去。只撤回受影响的生产链，独立需求保留；
                // 含链接产出、共享输入的列也必须恢复到同一份 remaining 后才能换路。
                if (!rerouted[row] && ExchangeRoutes.reopen(model, row, producers, owners, exchange,
                        totals, links, remaining, budget)) {
                    rerouted[row] = true;
                    for (int i = 0; i < rows; i++) {
                        visits[i] = 0;
                        if (!queued[i] && owners[i] >= 0 && remaining[i].signum() > 0) {
                            queue.addLast(i);
                            queued[i] = true;
                        }
                    }
                    continue;
                }
                return null;
            }
            totals[col] = totals[col].add(count);
            applyColumn(model, col, count, remaining);
            for (int linked : links.getOrDefault(col, Collections.emptyList())) {
                applyColumn(model, linked, count, remaining);
            }
            for (int input : model.columns.get(col).keySet()) {
                if (!queued[input] && owners[input] >= 0 && remaining[input].signum() > 0) {
                    queued[input] = true;
                    queue.addLast(input);
                }
            }
        }
        TreeMap<Integer, BigInteger> counts = new TreeMap<>();
        for (int col = 0; col < totals.length; col++) {
            if (totals[col].signum() > 0) counts.put(col, totals[col]);
        }
        if (!links.isEmpty()) {
            trimSurplus(model, counts, links, remaining, budget);
        }
        ExecutionAssignment assignment = ExecutionAssignment.of(model,
                counts.keySet().stream().mapToInt(Integer::intValue).toArray(), counts.values().toArray(new BigInteger[0]));
        ExecutionAssignment.Result recovery = assignment.evaluatePreview();
        checkBudget(budget);
        if (recovery.reason != null || assignment.isEmpty() && !recovery.deficitFree) {
            return null;
        }
        // 可再生产的中间行不能仅因断开了库存边界就成为缺料。仅允许缺种子、
        // 无净来源或首次投入后的返还差额；主路线漏算则交回通用路径。
        for (int row : recovery.deficits.keySet()) {
            if (owners[row] >= 0 && exchange[row] < 0 && remaining[row].signum() > 0) {
                return null;
            }
        }
        return Result.ready(assignment, recovery, externalBoundary(model, assignment, emitter),
                activationBoundary(model, assignment, emitter), Collections.emptyList(), alternatives);
    }

    // 晚到的副产物可能覆盖先前批次。撤销前必须同时保住该批次的所有净产出。
    private static void trimSurplus(IntegerModel model, TreeMap<Integer, BigInteger> counts,
            Map<Integer, List<Integer>> links, BigInteger[] remaining, SearchBudget budget) throws InterruptedException {
        for (Map.Entry<Integer, BigInteger> batch : counts.descendingMap().entrySet()) {
            checkBudget(budget);
            int col = batch.getKey();
            Map<Integer, BigInteger> net = model.columns.get(col);
            if (links.containsKey(col)) {
                net = new TreeMap<>(net);
                for (int linked : links.get(col)) {
                    for (Map.Entry<Integer, BigInteger> term : model.columns.get(linked).entrySet()) {
                        net.merge(term.getKey(), term.getValue(), BigInteger::add);
                    }
                }
            }
            BigInteger remove = batch.getValue();
            for (Map.Entry<Integer, BigInteger> term : net.entrySet()) {
                if (term.getValue().signum() > 0) {
                    remove = remove.min(remaining[term.getKey()].negate().divide(term.getValue()));
                    if (remove.signum() <= 0) {
                        break;
                    }
                }
            }
            if (remove.signum() > 0) {
                batch.setValue(batch.getValue().subtract(remove));
                for (Map.Entry<Integer, BigInteger> term : net.entrySet()) {
                    int row = term.getKey();
                    remaining[row] = remaining[row].add(term.getValue().multiply(remove));
                }
            }
        }
    }

    private static Result generatePaths(IntegerModel unitModel, List<List<Integer>> producers,
            Predicate<IAEItemStack> emitter, SearchBudget budget) throws InterruptedException {
        List<PathDiagnostic> diagnostics = new ArrayList<>();
        List<ExecutionAssignment> assignments = new ArrayList<>();
        boolean hasStock = false;
        for (int row = 0; row < unitModel.keys.size(); row++) {
            hasStock |= unitModel.stockLimit(row).signum() > 0;
        }
        int alternatives = 0;
        for (int row = 0; row < unitModel.keys.size(); row++) {
            checkBudget(budget);
            BigInteger demand = unitModel.rhs(row);
            if (demand.signum() <= 0) {
                continue;
            }
            IAEItemStack key = unitModel.keys.get(row);
            Path path = findPath(unitModel, producers, row, key, demand, hasStock, budget);
            if (path.columns == null) {
                diagnostics.add(new PathDiagnostic(row, key, demand, new int[0], path.reason));
                continue;
            }
            alternatives += path.alternatives;
            DemandPathPropagation.Candidate candidate = DemandPathPropagation
                    .propagateAllowingExternal(unitModel, path.columns, key, demand);
            diagnostics.add(new PathDiagnostic(row, key, demand, path.columns, candidate.reason));
            if (candidate.assignment != null) {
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
        ExecutionAssignment.Result recovery = merged.evaluatePreview();
        checkBudget(budget);
        if (recovery.reason == null && !recovery.deficitFree) {
            List<Integer> blocked = new ArrayList<>();
            boolean[] delivered = new boolean[unitModel.keys.size()];
            for (PathDiagnostic path : diagnostics) {
                delivered[path.demandRow] = path.reason == null;
            }
            for (int row : recovery.deficits.keySet()) {
                // 已覆盖的直接需求若因首尾反馈缺种，不能将该缺口再作为新交付展开。
                if (!delivered[row] && primaryProducer(unitModel, producers, row) >= 0) {
                    blocked.add(row);
                }
            }
            if (!blocked.isEmpty()) {
                merged = expandBlocked(unitModel, merged, producers, blocked, budget);
                checkBudget(budget);
                recovery = merged.evaluatePreview();
                checkBudget(budget);
                for (int row : blocked) {
                    if (!recovery.deficits.containsKey(row)) {
                        continue;
                    }
                    // 环内消耗可重新产生缺口，但不得把直接需求本身当作原料跳过。
                    BigInteger covered = unitModel.stockLimit(row);
                    for (int col : producers.get(row)) {
                        BigInteger yield = unitModel.columns.get(col).getOrDefault(row, ZERO);
                        if (yield.signum() > 0) {
                            covered = covered.add(yield.multiply(merged.countOf(col)));
                        }
                    }
                    if (covered.compareTo(unitModel.rhs(row)) < 0) {
                        return Result.rejected("存在未覆盖的生产需求: " + StableOrder.keyOf(unitModel.keys.get(row)),
                                diagnostics, alternatives);
                    }
                }
            }
        }
        Map<IAEItemStack, BigInteger> external = externalBoundary(unitModel, merged, emitter);
        Map<IAEItemStack, BigInteger> activation = activationBoundary(unitModel, merged, emitter);
        if (recovery.reason != null) {
            return Result.failed(merged, recovery, external, activation, diagnostics, alternatives, recovery.reason);
        }
        return Result.ready(merged, recovery, external, activation, diagnostics, alternatives);
    }

    private static int primaryProducer(IntegerModel model, List<List<Integer>> producers, int row) {
        for (int col : producers.get(row)) {
            if (model.columns.get(col).getOrDefault(row, ZERO).signum() > 0) {
                return col;
            }
        }
        return -1;
    }

    // 按合并后的真实余量展开未覆盖的主需求；回边只结算一次，残量由原模型复验。
    private static ExecutionAssignment expandBlocked(IntegerModel model, ExecutionAssignment assignment,
            List<List<Integer>> producers, List<Integer> blocked, SearchBudget budget) throws InterruptedException {
        BigInteger[] remaining = model.b();
        for (int row = 0; row < remaining.length; row++) {
            remaining[row] = remaining[row].subtract(model.stockLimit(row));
        }
        Map<Integer, List<Integer>> links = new TreeMap<>();
        for (IntegerModel.ActivityLink link : model.activityLinks) {
            links.computeIfAbsent(link.executionColumn, ignored -> new ArrayList<>()).add(link.outputColumn);
        }
        int[] owners = new int[remaining.length];
        for (int row = 0; row < remaining.length; row++) {
            owners[row] = primaryProducer(model, producers, row);
        }
        int[] exchange = ExchangeRoutes.select(model, owners, producers, links, budget);
        for (int col : assignment.columns()) {
            BigInteger count = assignment.countOf(col);
            applyColumn(model, col, count, remaining);
            for (int linked : links.getOrDefault(col, Collections.emptyList())) {
                applyColumn(model, linked, count, remaining);
            }
        }
        ArrayDeque<Integer> queue = new ArrayDeque<>(blocked);
        boolean[] expanded = new boolean[remaining.length];
        TreeMap<Integer, BigInteger> extra = new TreeMap<>();
        while (!queue.isEmpty()) {
            checkBudget(budget);
            int row = queue.removeFirst();
            if (expanded[row] || remaining[row].signum() <= 0) {
                continue;
            }
            expanded[row] = true;
            int col = owners[row];
            if (col < 0) {
                continue;
            }
            BigInteger output = model.columns.get(col).get(row);
            BigInteger count = remaining[row].add(output).subtract(BigInteger.ONE).divide(output);
            if (exchange[row] >= 0 && model.rhs(row).signum() == 0) {
                count = count.min(ExchangeRoutes.availableBatches(model, owners, exchange, remaining, row));
                if (count.signum() <= 0) {
                    continue;
                }
            }
            extra.merge(col, count, BigInteger::add);
            applyColumn(model, col, count, remaining);
            for (int linked : links.getOrDefault(col, Collections.emptyList())) {
                applyColumn(model, linked, count, remaining);
            }
            for (Map.Entry<Integer, BigInteger> input : model.columns.get(col).entrySet()) {
                if (input.getValue().signum() < 0 && remaining[input.getKey()].signum() > 0) {
                    queue.addLast(input.getKey());
                }
            }
        }
        return assignment.plus(ExecutionAssignment.of(model, extra.keySet().stream().mapToInt(Integer::intValue).toArray(),
                extra.values().toArray(new BigInteger[0])));
    }

    private static void applyColumn(IntegerModel model, int column, BigInteger count, BigInteger[] remaining) {
        for (Map.Entry<Integer, BigInteger> term : model.columns.get(column).entrySet()) {
            int row = term.getKey();
            BigInteger coefficient = term.getValue();
            if (BigInteger.ONE.equals(coefficient)) remaining[row] = remaining[row].subtract(count);
            else if (NEGATIVE_ONE.equals(coefficient)) remaining[row] = remaining[row].add(count);
            else remaining[row] = remaining[row].subtract(coefficient.multiply(count));
        }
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
        Map<Integer, List<Integer>> linksByColumn = new TreeMap<>();
        for (IntegerModel.ActivityLink link : model.activityLinks) {
            linksByColumn.computeIfAbsent(link.executionColumn, ignored -> new ArrayList<>()).add(link.outputColumn);
        }
        for (int column = 0; column < model.variables.size(); column++) {
            if ((column & 63) == 0) {
                checkBudget(budget);
            }
            Map<Integer, BigInteger> signed = new TreeMap<>();
            for (Map.Entry<Integer, BigInteger> entry : model.columns.get(column).entrySet()) {
                signed.merge(entry.getKey(), entry.getValue(), BigInteger::add);
            }
            for (int output : linksByColumn.getOrDefault(column, Collections.emptyList())) {
                for (Map.Entry<Integer, BigInteger> entry : model.columns.get(output).entrySet()) {
                    signed.merge(entry.getKey(), entry.getValue(), BigInteger::add);
                }
            }
            for (Map.Entry<Integer, BigInteger> entry : signed.entrySet()) {
                if (entry.getValue().signum() > 0) {
                    table.get(entry.getKey()).add(column);
                }
            }
        }
        boolean[] blocked = new boolean[model.variables.size()];
        for (IntegerModel.SeedActivation seed : model.seedActivations) {
            if (model.stockLimit(seed.resourceRow).compareTo(seed.amount) < 0) {
                blocked[seed.executionColumn] = true;
            }
        }
        List<List<Integer>> result = new ArrayList<>(rows);
        for (TreeSet<Integer> row : table) {
            List<Integer> owners = new ArrayList<>(row);
            if (owners.size() > 1 && blocked[owners.get(0)]) {
                owners.sort((left, right) -> Boolean.compare(blocked[left], blocked[right]));
            }
            result.add(owners);
        }
        return result;
    }

    private static Path findPath(IntegerModel model, List<List<Integer>> producers, int targetRow,
            IAEItemStack demandKey, BigInteger demand, boolean allowStockBoundary, SearchBudget budget)
            throws InterruptedException {
        if (producers.get(targetRow).isEmpty()) {
            return Path.failure("需求行没有净生产者");
        }
        // 首次拓扑不把库存当作路径边界。
        Selection selection = select(model, producers, targetRow, Collections.emptySet(), budget);
        if (selection.targetProducer < 0) {
            return Path.failure("需求行没有净生产者");
        }
        Topology topology = topologize(model, selection, targetRow, budget);
        if (topology.order != null) {
            if (topology.order[topology.order.length - 1] != selection.targetProducer) {
                return Path.failure("目标生产者无法排在路径末位");
            }
            return Path.success(topology.order, selection.alternatives);
        }
        if (!allowStockBoundary) {
            return Path.failure("选中子图仍有非首←末环");
        }
        // 当前需求的残环独立断开，其他需求路径的成功不能掩盖它。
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
                || topology.order[topology.order.length - 1] != selection.targetProducer) {
            return null;
        }
        int[] columns = topology.order;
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
        Selection selection = new Selection(producers.size());
        ArrayDeque<Integer> pending = new ArrayDeque<>();
        boolean[] seen = new boolean[producers.size()];
        boolean[] selected = new boolean[model.variables.size()];
        pending.add(targetRow);
        while (!pending.isEmpty()) {
            checkBudget(budget);
            int row = pending.removeFirst();
            if (seen[row]) {
                continue;
            }
            seen[row] = true;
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
            selection.chosen[row] = producer + 1;
            if (selected[producer]) {
                continue;
            }
            selected[producer] = true;
            selection.columns.add(producer);
            for (Map.Entry<Integer, BigInteger> input : model.columns.get(producer).entrySet()) {
                if (input.getValue().signum() < 0) {
                    pending.addLast(input.getKey());
                }
            }
        }
        selection.targetProducer = selection.chosen[targetRow] - 1;
        return selection;
    }

    private static Topology topologize(IntegerModel model, Selection selection, int targetRow,
            SearchBudget budget) throws InterruptedException {
        int size = model.variables.size();
        int[] indegree = new int[size];
        int[] lastConsumer = new int[size];
        int[] head = new int[size];
        int edges = 0;
        for (int column : selection.columns) {
            edges = Math.addExact(edges, model.columns.get(column).size());
        }
        int[] next = new int[edges];
        int[] target = new int[edges];
        int count = 0;
        int first = -1;
        for (int column : selection.columns) {
            checkBudget(budget);
            for (Map.Entry<Integer, BigInteger> input : model.columns.get(column).entrySet()) {
                if (input.getValue().signum() >= 0) {
                    continue;
                }
                if (input.getKey() == targetRow) {
                    if (first < 0 || column < first) {
                        first = column;
                    }
                    continue;
                }
                int owner = selection.chosen[input.getKey()] - 1;
                // 同一生产者的多个共产行只形成一条依赖；0 保留为空链/未访问。
                if (owner < 0 || owner == column || lastConsumer[owner] == column + 1) {
                    continue;
                }
                lastConsumer[owner] = column + 1;
                indegree[column]++;
                target[count] = column;
                next[count] = head[owner];
                head[owner] = ++count;
            }
        }
        checkBudget(budget);
        PriorityQueue<Integer> ready = new PriorityQueue<>();
        for (int column : selection.columns) {
            if (indegree[column] == 0 && column != first) {
                ready.add(column);
            }
        }
        int[] order = new int[selection.columns.size()];
        int used = 0;
        // 仅当最小目标消费者本来就绪时才优先；其余始终按最小列号出队。
        int preferred = first >= 0 && indegree[first] == 0 ? first : -1;
        while (preferred >= 0 || !ready.isEmpty()) {
            int column = preferred >= 0 ? preferred : ready.remove();
            preferred = -1;
            order[used++] = column;
            for (int edge = head[column]; edge != 0; edge = next[edge - 1]) {
                int consumer = target[edge - 1];
                if (--indegree[consumer] == 0) {
                    ready.add(consumer);
                }
            }
        }
        return used == order.length ? new Topology(order, null) : new Topology(null, indegree);
    }

    /**
     * 库存边界候选：Kahn 残环边的行，且有真实库存来源、不是目标行、不是目标生产者的产出。
     * 目标行与目标生产者产出永不改为边界，保证目标继续由生产交付而不是被库存截断。
     */
    private static TreeSet<Integer> stockBoundaryRows(IntegerModel model, Selection selection,
            int[] residual, int targetRow, SearchBudget budget) throws InterruptedException {
        TreeSet<Integer> rows = new TreeSet<>();
        for (int column : selection.columns) {
            if (residual[column] == 0) {
                continue;
            }
            checkBudget(budget);
            for (Map.Entry<Integer, BigInteger> input : model.columns.get(column).entrySet()) {
                if (input.getValue().signum() >= 0) {
                    continue;
                }
                int row = input.getKey();
                if (row == targetRow) {
                    continue;
                }
                int owner = selection.chosen[row] - 1;
                if (owner < 0 || owner == column || owner == selection.targetProducer || residual[owner] == 0) {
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
        final List<Integer> columns = new ArrayList<>();
        final int[] chosen;
        int targetProducer = -1;
        int alternatives;

        Selection(int rows) {
            chosen = new int[rows];
        }
    }

    /** 失败时 residual 为剩余入度，正值表示仍在 Kahn 残图内。 */
    private static final class Topology {
        final int[] order;
        final int[] residual;

        private Topology(int[] order, int[] residual) {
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

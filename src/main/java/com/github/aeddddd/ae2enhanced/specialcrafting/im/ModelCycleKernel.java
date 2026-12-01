package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.RecipeMathematics;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;

/**
 * 从既有 {@link IntegerModel} 直接切出的 2..4 活动小循环核。
 *
 * <p>与 {@link CycleKernel} 不同，本类不经过 {@code NetworkPatternIndex} 重新建核，而是从原模型
 * 的活动列反推活动图（主产物行正系数 + 消费该行的负系数列），取一个强连通分量，把选中活动的
 * 执行列、对应资源行与库存来源列原样切出来。它服务于"对真实大模型做子核探针"：{@link #model()}
 * 是仅含该子核的独立 {@link IntegerModel}，{@link #resolve}/{@link #evaluate} 复用同一套
 * {@link IntegerSolver} 与 {@link KernelValue}，不引入第二套最优性口径。</p>
 *
 * <p>切片的语义边界必须明确：被排除活动的执行列不再存在，保留行若失去生产者就退化为库存/缺料行；
 * 被排除的产出链接或种子激活列一旦触及保留行则直接拒绝，避免静默改变结构。切片没有样板索引，
 * 因此不产生调度见证。{@link Status#READY} 只表示"该切片自身形状干净"，不表示它等价于原模型。</p>
 */
public final class ModelCycleKernel {
    public enum Status { READY, REJECTED, NOT_APPLICABLE }

    private static final BigInteger ZERO = BigInteger.ZERO;
    private static final String NO_WITNESS = "模型切片没有样板索引，调度见证由调用方边界负责";

    public final Status status;
    public final String reason;
    public final int maxActivities;
    /** 选中活动在原模型中的执行列下标（升序）。 */
    public final List<Integer> activities;
    public final List<IAEItemStack> keys;
    public final List<IAEItemStack> domain;
    public final List<ICraftingPatternDetails> patterns;
    public final Map<IAEItemStack, BigInteger> initialStock;
    public final List<Integer> demandRows;

    private final IntegerModel model;
    /** 切片行 -> 原模型行；供探针把结果映射回原模型。 */
    private final List<Integer> sourceRows;

    private ModelCycleKernel(Status status, String reason, int maxActivities, List<Integer> activities,
            IntegerModel model, List<Integer> sourceRows, List<IAEItemStack> keys, List<IAEItemStack> domain,
            List<ICraftingPatternDetails> patterns, Map<IAEItemStack, BigInteger> initialStock,
            List<Integer> demandRows) {
        this.status = status;
        this.reason = reason;
        this.maxActivities = maxActivities;
        this.activities = Collections.unmodifiableList(new ArrayList<>(activities));
        this.model = model;
        this.sourceRows = sourceRows == null ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(sourceRows));
        this.keys = Collections.unmodifiableList(new ArrayList<>(keys));
        this.domain = Collections.unmodifiableList(new ArrayList<>(domain));
        this.patterns = Collections.unmodifiableList(new ArrayList<>(patterns));
        this.initialStock = Collections.unmodifiableMap(new LinkedHashMap<>(initialStock));
        this.demandRows = Collections.unmodifiableList(new ArrayList<>(demandRows));
    }

    private static ModelCycleKernel rejected(String reason, int maxActivities, List<Integer> activities) {
        return new ModelCycleKernel(Status.REJECTED, reason, maxActivities, activities, null, null,
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyMap(),
                Collections.emptyList());
    }

    private static ModelCycleKernel notApplicable(String reason, int maxActivities) {
        return new ModelCycleKernel(Status.NOT_APPLICABLE, reason, maxActivities, Collections.emptyList(), null,
                null, Collections.emptyList(), Collections.emptyList(), Collections.emptyList(),
                Collections.emptyMap(), Collections.emptyList());
    }

    /** 自动取一个 2..{@code maxActivities} 活动的小循环分量（按大小、主产物键串确定性选择）。 */
    public static ModelCycleKernel create(IntegerModel source, int maxActivities) {
        return create(source, maxActivities, (Collection<Integer>) null, null);
    }

    /** 指定活动集：原模型执行列下标；必须自身在诱导子图内构成单一循环。 */
    public static ModelCycleKernel create(IntegerModel source, int maxActivities, Collection<Integer> activities) {
        return create(source, maxActivities, activities, null);
    }

    /** 自动选环，但按模型 b 值口径覆盖需求（键必须落在切片保留行内）。 */
    public static ModelCycleKernel create(IntegerModel source, int maxActivities,
            Map<IAEItemStack, BigInteger> demands) {
        return create(source, maxActivities, null, demands);
    }

    /**
     * 指定活动集并按模型 b 值口径覆盖需求。{@code demands} 的键必须是切片保留行，且不能是发射资源；
     * 未覆盖的行沿用原模型 b 值，不做库存/净需求换算。
     */
    public static ModelCycleKernel create(IntegerModel source, int maxActivities, Collection<Integer> activities,
            Map<IAEItemStack, BigInteger> demands) {
        Objects.requireNonNull(source, "源模型");
        if (maxActivities < 2 || maxActivities > 4) {
            return rejected("活动数上限只接受 2..4，实际 " + maxActivities, maxActivities,
                    Collections.emptyList());
        }
        if (source.variables.isEmpty()) {
            return notApplicable("源模型没有主活动", maxActivities);
        }
        List<Integer> selected;
        if (activities == null) {
            List<List<Integer>> components = activityComponents(source);
            selected = pick(source, components, maxActivities);
            if (selected == null) {
                return notApplicable(noCandidateReason(source, components, maxActivities), maxActivities);
            }
        } else {
            selected = normalizeActivities(activities, source.variables.size());
            if (selected == null) {
                return rejected("活动集必须是原模型内不重复的执行列下标", maxActivities, Collections.emptyList());
            }
            if (selected.size() < 2 || selected.size() > maxActivities) {
                return rejected("选中活动数 " + selected.size() + " 不在 2.." + maxActivities, maxActivities,
                        selected);
            }
            if (!inducedCycle(source, selected)) {
                return rejected("给定活动集在自身诱导子图中不是单一强连通循环", maxActivities, selected);
            }
        }
        String problem = selectionProblem(source, selected, maxActivities);
        if (problem != null) {
            return rejected(problem, maxActivities, selected);
        }
        Map<IAEItemStack, BigInteger> overrides = normalizeDemands(demands);
        if (overrides == null) {
            return rejected("需求覆盖必须是非负数量的规范键", maxActivities, selected);
        }
        return slice(source, selected, overrides, maxActivities);
    }

    private static List<Integer> normalizeActivities(Collection<Integer> activities, int columns) {
        Set<Integer> unique = new TreeSet<>();
        for (Integer column : activities) {
            if (column == null || column < 0 || column >= columns) {
                return null;
            }
            unique.add(column);
        }
        if (unique.size() != activities.size()) {
            return null;
        }
        return new ArrayList<>(unique);
    }

    private static Map<IAEItemStack, BigInteger> normalizeDemands(Map<IAEItemStack, BigInteger> demands) {
        if (demands == null || demands.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : StableOrder.sortedEntries(demands)) {
            if (entry.getKey() == null || entry.getValue() == null || entry.getValue().signum() < 0) {
                return null;
            }
            result.put(RecursiveCraftingHelper.canon(entry.getKey()), entry.getValue());
        }
        return result;
    }

    /** 活动图：列 j 的主产物行被列 i 负系数消费时连边 j→i。 */
    private static List<List<Integer>> adjacency(IntegerModel source) {
        int columns = source.variables.size();
        List<List<Integer>> consumers = new ArrayList<>(source.keys.size());
        for (int row = 0; row < source.keys.size(); row++) {
            consumers.add(new ArrayList<>());
        }
        for (int column = 0; column < columns; column++) {
            for (Map.Entry<Integer, BigInteger> entry : source.columns.get(column).entrySet()) {
                if (entry.getValue().signum() < 0) {
                    consumers.get(entry.getKey()).add(column);
                }
            }
        }
        List<List<Integer>> adjacency = new ArrayList<>(columns);
        for (int column = 0; column < columns; column++) {
            int row = primaryRow(source, column);
            List<Integer> targets = new ArrayList<>();
            if (row >= 0) {
                for (int consumer : consumers.get(row)) {
                    if (consumer != column) {
                        targets.add(consumer);
                    }
                }
            }
            adjacency.add(targets);
        }
        return adjacency;
    }

    /** 活动列 j 真正生产其主产物（该行存在且列系数为正）时返回行下标，否则 -1。 */
    private static int primaryRow(IntegerModel source, int column) {
        ICraftingPatternDetails pattern = source.variables.get(column).pattern;
        IAEItemStack primary = pattern == null ? null : pattern.getPrimaryOutput();
        if (primary == null) {
            return -1;
        }
        int row = source.keys.indexOf(RecursiveCraftingHelper.canon(primary));
        if (row < 0) {
            return -1;
        }
        BigInteger coefficient = source.columns.get(column).get(row);
        return coefficient != null && coefficient.signum() > 0 ? row : -1;
    }

    /** 主产物活动图的完整 SCC；只描述图投影，不表示切片可脱离边界独立求解。 */
    static List<List<Integer>> activityComponents(IntegerModel source) {
        List<List<Integer>> adjacency = adjacency(source);
        List<List<Integer>> reverse = new ArrayList<>(adjacency.size());
        for (int column = 0; column < adjacency.size(); column++) {
            reverse.add(new ArrayList<>());
        }
        for (int from = 0; from < adjacency.size(); from++) {
            for (int to : adjacency.get(from)) {
                reverse.get(to).add(from);
            }
        }
        int size = adjacency.size();
        boolean[] visited = new boolean[size];
        int[] finish = new int[size];
        int finished = 0;
        int[] stack = new int[size];
        int[] cursor = new int[size];
        for (int start = 0; start < size; start++) {
            if (visited[start]) {
                continue;
            }
            int top = 0;
            stack[0] = start;
            cursor[0] = 0;
            visited[start] = true;
            while (top >= 0) {
                int node = stack[top];
                List<Integer> next = adjacency.get(node);
                if (cursor[top] < next.size()) {
                    int target = next.get(cursor[top]++);
                    if (!visited[target]) {
                        visited[target] = true;
                        top++;
                        stack[top] = target;
                        cursor[top] = 0;
                    }
                } else {
                    finish[finished++] = node;
                    top--;
                }
            }
        }
        boolean[] assigned = new boolean[size];
        List<List<Integer>> result = new ArrayList<>();
        for (int order = finished - 1; order >= 0; order--) {
            int start = finish[order];
            if (assigned[start]) {
                continue;
            }
            List<Integer> component = new ArrayList<>();
            int top = 0;
            stack[0] = start;
            assigned[start] = true;
            while (top >= 0) {
                int node = stack[top--];
                component.add(node);
                for (int previous : reverse.get(node)) {
                    if (!assigned[previous]) {
                        assigned[previous] = true;
                        stack[++top] = previous;
                    }
                }
            }
            Collections.sort(component);
            result.add(component);
        }
        return result;
    }

    private static List<Integer> pick(IntegerModel source, List<List<Integer>> components, int maxActivities) {
        List<List<Integer>> candidates = new ArrayList<>();
        for (List<Integer> component : components) {
            if (component.size() >= 2 && component.size() <= maxActivities) {
                candidates.add(component);
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        candidates.sort((left, right) -> {
            int bySize = Integer.compare(left.size(), right.size());
            return bySize != 0 ? bySize : signature(source, left).compareTo(signature(source, right));
        });
        return candidates.get(0);
    }

    private static String noCandidateReason(IntegerModel source, List<List<Integer>> components,
            int maxActivities) {
        int largest = 0;
        for (List<Integer> component : components) {
            largest = Math.max(largest, component.size());
        }
        if (largest > maxActivities) {
            return "最大循环分量包含 " + largest + " 个活动，超过上限 " + maxActivities + "（不做截断）";
        }
        return "没有 2.." + maxActivities + " 个活动的循环分量";
    }

    private static String signature(IntegerModel source, List<Integer> component) {
        StringBuilder builder = new StringBuilder();
        for (int column : component) {
            IAEItemStack primary = source.variables.get(column).pattern.getPrimaryOutput();
            builder.append(StableOrder.keyOf(RecursiveCraftingHelper.canon(primary))).append('\n');
        }
        return builder.toString();
    }

    private static boolean inducedCycle(IntegerModel source, List<Integer> selected) {
        List<List<Integer>> adjacency = adjacency(source);
        Set<Integer> members = new HashSet<>(selected);
        for (int from : selected) {
            Set<Integer> reach = new HashSet<>();
            List<Integer> stack = new ArrayList<>();
            reach.add(from);
            stack.add(from);
            while (!stack.isEmpty()) {
                int node = stack.remove(stack.size() - 1);
                for (int target : adjacency.get(node)) {
                    if (members.contains(target) && reach.add(target)) {
                        stack.add(target);
                    }
                }
            }
            for (int target : selected) {
                if (!reach.contains(target)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static String selectionProblem(IntegerModel source, List<Integer> selected, int maxActivities) {
        Set<Integer> members = new HashSet<>(selected);
        for (int column : selected) {
            ICraftingPatternDetails pattern = source.variables.get(column).pattern;
            IAEItemStack primary = pattern.getPrimaryOutput();
            String label = primary == null ? "列 " + column : StableOrder.keyOf(RecursiveCraftingHelper
                    .canon(primary));
            if (!source.variables.get(column).variantInputs.isEmpty()
                    || RecipeMathematics.expandVariants(pattern).size() != 1) {
                return "选中活动含替代变体: " + label;
            }
            if (!source.variables.get(column).activationInputs.isEmpty()) {
                return "选中活动含一次性激活输入: " + label;
            }
            String production = productionProblem(pattern);
            if (production != null) {
                return production + ": " + label;
            }
            if (primaryRow(source, column) < 0) {
                return "选中活动的主产物不是模型行或没有被净生产: " + label;
            }
        }
        for (IntegerModel.ActivityLink link : source.activityLinks) {
            if (members.contains(link.executionColumn)) {
                return "选中活动存在 ActivityLink 产出，切片不支持";
            }
        }
        for (IntegerModel.SeedActivation seed : source.seedActivations) {
            if (members.contains(seed.executionColumn)) {
                return "选中活动需要 SeedActivation，切片不支持";
            }
        }
        for (IntegerModel.CoverRow row : source.auxiliaryRows) {
            for (int column : row.coefficients.keySet()) {
                if (members.contains(column)) {
                    return "辅助约束引用选中活动列 " + column + "，切片不支持";
                }
            }
            for (int column : row.reverseCoefficients.keySet()) {
                if (members.contains(column)) {
                    return "辅助约束引用选中活动列 " + column + "，切片不支持";
                }
            }
        }
        Set<Integer> retained = new TreeSet<>();
        for (int column : selected) {
            retained.addAll(source.columns.get(column).keySet());
        }
        for (int column = 0; column < source.structuralColumns; column++) {
            if (members.contains(column)) {
                continue;
            }
            IntegerModel.ActivityKind kind = source.kind(column);
            if (kind != IntegerModel.ActivityKind.LINKED_OUTPUT
                    && kind != IntegerModel.ActivityKind.SEED_ACTIVATION) {
                continue;
            }
            for (int row : source.columns.get(column).keySet()) {
                if (retained.contains(row)) {
                    return "被排除的" + (kind == IntegerModel.ActivityKind.LINKED_OUTPUT ? "产出链接" : "种子激活")
                            + "列触及保留行 " + StableOrder.keyOf(source.keys.get(row));
                }
            }
        }
        return null;
    }

    private static String productionProblem(ICraftingPatternDetails pattern) {
        IAEItemStack primary = pattern.getPrimaryOutput();
        if (primary == null) {
            return "主活动缺少主产物";
        }
        IAEItemStack primaryKey = RecursiveCraftingHelper.canon(primary);
        Set<IAEItemStack> outputs = new LinkedHashSet<>();
        for (IAEItemStack output : pattern.getCondensedOutputs()) {
            if (output != null && output.getStackSize() > 0) {
                outputs.add(RecursiveCraftingHelper.canon(output));
            }
        }
        if (outputs.size() != 1 || !outputs.contains(primaryKey)) {
            return "选中活动含额外产出（共产）";
        }
        if (!RecipeMathematics.returnsPerCraft(pattern).isEmpty()) {
            return "选中活动含每次返还";
        }
        return null;
    }

    private static ModelCycleKernel slice(IntegerModel source, List<Integer> selected,
            Map<IAEItemStack, BigInteger> overrides, int maxActivities) {
        Set<Integer> touched = new TreeSet<>();
        Set<Integer> produced = new TreeSet<>();
        for (int column : selected) {
            for (Map.Entry<Integer, BigInteger> entry : source.columns.get(column).entrySet()) {
                touched.add(entry.getKey());
                if (entry.getValue().signum() > 0) {
                    produced.add(entry.getKey());
                }
            }
        }
        List<Integer> rows = new ArrayList<>(touched.size());
        int rawRows = 0;
        for (int row : touched) {
            if (produced.contains(row)) {
                rows.add(row);
            }
        }
        for (int row : touched) {
            if (!produced.contains(row)) {
                rows.add(row);
                rawRows++;
            }
        }
        int[] rowMap = new int[source.keys.size()];
        java.util.Arrays.fill(rowMap, -1);
        List<IAEItemStack> keys = new ArrayList<>(rows.size());
        for (int local = 0; local < rows.size(); local++) {
            rowMap[rows.get(local)] = local;
            keys.add(source.keys.get(rows.get(local)));
        }
        BigInteger[] b = new BigInteger[rows.size()];
        boolean[] infinite = new boolean[rows.size()];
        for (int local = 0; local < rows.size(); local++) {
            b[local] = source.rhs(rows.get(local));
            infinite[local] = source.infiniteSupply()[rows.get(local)];
        }
        for (Map.Entry<IAEItemStack, BigInteger> override : overrides.entrySet()) {
            int sourceRow = source.keys.indexOf(override.getKey());
            int local = sourceRow < 0 ? -1 : rowMap[sourceRow];
            if (local < 0) {
                return rejected("需求键不在切片保留行内: " + StableOrder.keyOf(override.getKey()), maxActivities,
                        selected);
            }
            if (infinite[local] && override.getValue().signum() > 0) {
                return rejected("需求键由发射台供给，不能作为切片需求: " + StableOrder.keyOf(override.getKey()),
                        maxActivities, selected);
            }
            b[local] = override.getValue();
        }
        List<IntegerModel.Variable> variables = new ArrayList<>(selected.size());
        List<IntegerModel.ActivityKind> kinds = new ArrayList<>();
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        List<BigInteger> lower = new ArrayList<>();
        List<BigInteger> upper = new ArrayList<>();
        List<BigInteger> cost = new ArrayList<>();
        BigInteger[] sourceLower = source.lower();
        BigInteger[] sourceUpper = source.upper();
        BigInteger[] sourceCost = source.cost();
        for (int column : selected) {
            IntegerModel.Variable original = source.variables.get(column);
            variables.add(new IntegerModel.Variable(original.pattern, original.variantInputs, original.upper,
                    original.externalInputs, variables.size(), original.activationInputs));
            kinds.add(IntegerModel.ActivityKind.EXECUTION);
            columns.add(remap(source.columns.get(column), rowMap));
            lower.add(sourceLower[column]);
            upper.add(sourceUpper[column]);
            cost.add(sourceCost[column]);
        }
        int[] sourceColumns = new int[rows.size()];
        java.util.Arrays.fill(sourceColumns, -1);
        int[] originalSources = source.sourceCol();
        Map<IAEItemStack, BigInteger> initialStock = new LinkedHashMap<>();
        for (int local = 0; local < rows.size(); local++) {
            int sourceColumn = originalSources[rows.get(local)];
            if (sourceColumn < 0) {
                continue;
            }
            sourceColumns[local] = columns.size();
            columns.add(new TreeMap<>(Collections.singletonMap(local, BigInteger.ONE)));
            kinds.add(IntegerModel.ActivityKind.INVENTORY_SOURCE);
            lower.add(BigInteger.ZERO);
            upper.add(sourceUpper[sourceColumn]);
            cost.add(sourceCost[sourceColumn]);
            BigInteger limit = sourceUpper[sourceColumn];
            if (limit.signum() > 0) {
                initialStock.put(keys.get(local), limit);
            }
        }
        int structural = columns.size();
        int[] deficitColumns = new int[rows.size()];
        int[] originalDeficits = source.deficitCol();
        for (int local = 0; local < rows.size(); local++) {
            deficitColumns[local] = columns.size();
            columns.add(new TreeMap<>(Collections.singletonMap(local, BigInteger.ONE)));
            lower.add(BigInteger.ZERO);
            upper.add(sourceUpper[originalDeficits[rows.get(local)]]);
            cost.add(sourceCost[originalDeficits[rows.get(local)]]);
        }
        IntegerModel model = new IntegerModel(IntegerModel.resourceSnapshots(keys), keys, variables, structural,
                kinds.toArray(new IntegerModel.ActivityKind[0]), columns, Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList(), b, cost.toArray(new BigInteger[0]),
                lower.toArray(new BigInteger[0]), upper.toArray(new BigInteger[0]), deficitColumns,
                sourceColumns, infinite, rawRows);
        List<ICraftingPatternDetails> patterns = new ArrayList<>(variables.size());
        for (IntegerModel.Variable variable : variables) {
            patterns.add(variable.pattern);
        }
        List<Integer> demandRows = new ArrayList<>();
        for (int local = 0; local < b.length; local++) {
            if (b[local].signum() > 0) {
                demandRows.add(local);
            }
        }
        return new ModelCycleKernel(Status.READY, null, maxActivities, selected, model, rows, keys,
                domain(keys, patterns), patterns, initialStock, demandRows);
    }

    private static Map<Integer, BigInteger> remap(Map<Integer, BigInteger> column, int[] rowMap) {
        Map<Integer, BigInteger> result = new TreeMap<>();
        for (Map.Entry<Integer, BigInteger> entry : column.entrySet()) {
            int local = rowMap[entry.getKey()];
            if (local >= 0) {
                result.put(local, entry.getValue());
            }
        }
        return result;
    }

    private static List<IAEItemStack> domain(List<IAEItemStack> keys, List<ICraftingPatternDetails> patterns) {
        Set<IAEItemStack> domain = new LinkedHashSet<>();
        for (IAEItemStack key : keys) {
            domain.add(RecursiveCraftingHelper.canon(key));
        }
        for (ICraftingPatternDetails pattern : patterns) {
            domain.add(RecursiveCraftingHelper.canon(pattern.getPrimaryOutput()));
            for (IAEItemStack input : pattern.getInputs()) {
                if (input != null) {
                    domain.add(RecursiveCraftingHelper.canon(input));
                }
            }
            for (IAEItemStack input : pattern.getCondensedInputs()) {
                if (input != null) {
                    domain.add(RecursiveCraftingHelper.canon(input));
                }
            }
            for (IAEItemStack output : pattern.getOutputs()) {
                if (output != null) {
                    domain.add(RecursiveCraftingHelper.canon(output));
                }
            }
            for (IAEItemStack output : pattern.getCondensedOutputs()) {
                if (output != null) {
                    domain.add(RecursiveCraftingHelper.canon(output));
                }
            }
            for (IAEItemStack returned : RecipeMathematics.returnsPerCraft(pattern).keySet()) {
                domain.add(RecursiveCraftingHelper.canon(returned));
            }
        }
        return StableOrder.sortedKeys(domain);
    }

    /**
     * 与 {@link #evaluate} 共用同一次局部求解：切片形状不合法或未闭合时明确区分，不伪造最优证书。
     */
    public CycleKernel.Resolution resolve(SearchBudget budget, ImProfile.Solve profile)
            throws InterruptedException {
        if (this.status != Status.READY) {
            return CycleKernel.Resolution.rejected(this.reason);
        }
        Objects.requireNonNull(budget, "搜索预算");
        IntegerSolver.Result result = IntegerSolver.solve(this.model, this.demandRows, budget, profile);
        if (result.status != IntegerSolver.Status.OPTIMAL) {
            String detail = result.reason == null ? "" : " (" + result.reason + ")";
            return CycleKernel.Resolution.unresolved("切片模型未闭合: " + result.status + detail);
        }
        if (result.objectives.size() != 5) {
            return CycleKernel.Resolution.unresolved("切片目标段数不是 5");
        }
        return CycleKernel.Resolution.ready(this.model, result);
    }

    /** 切片局部求值：没有样板索引，因此不产生调度见证，必须由调用方边界负责。 */
    public KernelValue evaluate(SearchBudget budget, ImProfile.Solve profile) throws InterruptedException {
        if (this.status != Status.READY) {
            throw new IllegalStateException("不可求值的循环切片: " + this.status + " " + this.reason);
        }
        CycleKernel.Resolution resolution = resolve(budget, profile);
        if (resolution.status != CycleKernel.Resolution.Status.READY) {
            return KernelValue.unresolved(resolution.reason, this.keys, this.domain);
        }
        return KernelValue.of(this.model, resolution.result, this.keys, this.domain, this.initialStock, null,
                NO_WITNESS);
    }

    /** 供同包测试与探针复用的切片模型；生产代码不应把它当作全局模型使用。 */
    IntegerModel model() {
        return this.model;
    }

    /** 切片行到原模型行的映射（升序原行号）；未就绪时为空。 */
    List<Integer> sourceRowsForTest() {
        return this.sourceRows;
    }
}

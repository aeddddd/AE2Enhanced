package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecipeMathematics;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecipeUnitPartition;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;

/**
 * 双活动循环核：恰好两个主活动，其主产物互为对方的输入，外加环外原料。
 *
 * <p>节点由 {@code NetworkPatternIndex + 根键 + 初始库存 + 目标} 参数化：{@link #create} 用
 * {@link IntegerModelBuilder} 在原模型口径下建核，只接受干净的双活动循环；任何种子激活、
 * 产出链接、替代变体、共产/返还或非循环结构都明确拒绝，不做静默简化。{@link #evaluate}
 * 直接调用现有 {@link IntegerSolver} 与 {@code IntegerModel.complete/verify}，返回
 * {@link KernelValue.Status#EXACT_LOCAL}：它只是"该核子模型的精确最优"，不是整单全局最优。</p>
 */
public final class CycleKernel {
    public enum Status { READY, REJECTED }

    private static final BigInteger ZERO = BigInteger.ZERO;

    public final Status status;
    public final String reason;
    public final IAEItemStack root;
    /** 节点根键的需求量（节点根不在需求中时为 0）；多需求请用 {@link #demands}。 */
    public final BigInteger target;
    /** 全部需求键与净需求量（不含库存），规范键、稳定顺序、只含正值。 */
    public final Map<IAEItemStack, BigInteger> demands;
    public final List<IAEItemStack> keys;
    public final List<IAEItemStack> domain;
    public final List<ICraftingPatternDetails> patterns;
    public final Map<IAEItemStack, BigInteger> initialStock;
    /** 显式边界行（即使是别处生产的中间物也强制建模为资源行）；默认空。 */
    public final List<IAEItemStack> boundaryRows;
    /** 该核允许的主活动数上限：{@link #create} 固定为 2，{@link #createSmall} 可放到 4。 */
    public final int maxActivities;

    /**
     * 局部精确求解的一次性结果：原模型 + 求解结果，供规划器直接接入既有 postsolve。
     * 与 {@link #evaluate} 共用同一次求解，不产生第二套最优性口径。
     */
    public static final class Resolution {
        public enum Status { READY, REJECTED, UNRESOLVED }

        public final Status status;
        public final String reason;
        public final IntegerModel model;
        public final IntegerSolver.Result result;

        private Resolution(Status status, String reason, IntegerModel model, IntegerSolver.Result result) {
            this.status = status;
            this.reason = reason;
            this.model = model;
            this.result = result;
        }

        static Resolution rejected(String reason) {
            return new Resolution(Status.REJECTED, reason, null, null);
        }

        static Resolution unresolved(String reason) {
            return new Resolution(Status.UNRESOLVED, reason, null, null);
        }

        static Resolution ready(IntegerModel model, IntegerSolver.Result result) {
            return new Resolution(Status.READY, null, model, result);
        }
    }

    private final NetworkPatternIndex index;
    private final IntegerModel model;
    private final List<Integer> demandRows;
    /** 规划器接入风格：外层给定的需求就是模型 b 值（已含库存）。 */
    private final boolean modelDemandsIncludeStock;

    private CycleKernel(Status status, String reason, IAEItemStack root, BigInteger target,
            Map<IAEItemStack, BigInteger> demands, List<IAEItemStack> keys, List<IAEItemStack> domain,
            List<ICraftingPatternDetails> patterns, Map<IAEItemStack, BigInteger> initialStock,
            List<IAEItemStack> boundaryRows, int maxActivities, NetworkPatternIndex index, IntegerModel model,
            List<Integer> demandRows, boolean modelDemandsIncludeStock) {
        this.status = status;
        this.reason = reason;
        this.root = root;
        this.target = target;
        this.demands = Collections.unmodifiableMap(new LinkedHashMap<>(demands));
        this.keys = keys;
        this.domain = domain;
        this.patterns = patterns;
        this.initialStock = initialStock;
        this.boundaryRows = Collections.unmodifiableList(new ArrayList<>(boundaryRows));
        this.maxActivities = maxActivities;
        this.index = index;
        this.model = model;
        this.demandRows = demandRows;
        this.modelDemandsIncludeStock = modelDemandsIncludeStock;
    }

    private static CycleKernel rejected(IAEItemStack root, BigInteger target, String reason) {
        return rejected(root, target, reason, 2);
    }

    private static CycleKernel rejected(IAEItemStack root, BigInteger target, String reason, int maxActivities) {
        return new CycleKernel(Status.REJECTED, reason, root, target, Collections.emptyMap(),
                Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), Collections.emptyMap(),
                Collections.emptyList(), maxActivities, null, null, Collections.emptyList(), false);
    }

    /** 参数化构建：根键 + 初始库存 + 目标；不合形状时返回 {@link Status#REJECTED} 并给出原因。 */
    public static CycleKernel create(NetworkPatternIndex index, IAEItemStack root,
            Map<IAEItemStack, BigInteger> stock, BigInteger target) {
        IAEItemStack rootKey = RecursiveCraftingHelper.canon(Objects.requireNonNull(root, "根键"));
        if (target == null || target.signum() <= 0) {
            return rejected(rootKey, target, "根请求必须为正整数");
        }
        return create(index, root, stock, Collections.singletonMap(rootKey, target), Collections.emptyList(), 2,
                false, false);
    }

    /**
     * 小型干净循环核：允许 2..4 个互为主产物输入的主活动（{@code create} 的固定双活动语义不变）。
     * {@code maxActivities} 只是形状上限，不是 topK 搜索或全局最优承诺；模型构建、精确求解与
     * 见证仍复用既有实现。
     */
    public static CycleKernel createSmallForTest(NetworkPatternIndex index, IAEItemStack root,
            Map<IAEItemStack, BigInteger> stock, BigInteger target, int maxActivities) {
        IAEItemStack rootKey = RecursiveCraftingHelper.canon(Objects.requireNonNull(root, "根键"));
        if (maxActivities < 2 || maxActivities > 4) {
            return rejected(rootKey, target, "小型核活动数上限只接受 2..4，实际 " + maxActivities, maxActivities);
        }
        if (target == null || target.signum() <= 0) {
            return rejected(rootKey, target, "根请求必须为正整数", maxActivities);
        }
        return create(index, root, stock, Collections.singletonMap(rootKey, target), Collections.emptyList(),
                maxActivities, false, false);
    }

    /**
     * 同一小型循环单元内的多需求版本：{@code unitRoot} 只用于定位请求单元，{@code demands} 可含该单元
     * 多个真实需求键与数量（非负、至少一个为正）。所有需求键必须本来就是该单元的资源行，否则明确拒绝，
     * 绝不静默退化成免费输入。形状/SCC/种子/共产/变体/辅助约束检查与 {@link #createSmall} 完全一致。
     */
    public static CycleKernel createForDemandsForTest(NetworkPatternIndex index, IAEItemStack unitRoot,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> demands, int maxActivities) {
        IAEItemStack rootKey = RecursiveCraftingHelper.canon(Objects.requireNonNull(unitRoot, "单元根键"));
        if (maxActivities < 2 || maxActivities > 4) {
            return rejected(rootKey, ZERO, "小型核活动数上限只接受 2..4，实际 " + maxActivities, maxActivities);
        }
        if (demands == null || demands.isEmpty()) {
            return rejected(rootKey, ZERO, "至少需要一个非零需求", maxActivities);
        }
        Map<IAEItemStack, BigInteger> amounts = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : StableOrder.sortedEntries(demands)) {
            IAEItemStack key = RecursiveCraftingHelper.canon(Objects.requireNonNull(entry.getKey(), "需求键"));
            BigInteger amount = entry.getValue();
            if (amount == null || amount.signum() < 0) {
                return rejected(rootKey, ZERO, "需求数量不能为负: " + StableOrder.keyOf(key), maxActivities);
            }
            if (amount.signum() > 0) {
                amounts.put(key, amount);
            }
        }
        if (amounts.isEmpty()) {
            return rejected(rootKey, ZERO, "至少需要一个非零需求", maxActivities);
        }
        return create(index, unitRoot, stock, amounts, Collections.emptyList(), maxActivities, true, false);
    }

    private static CycleKernel create(NetworkPatternIndex index, IAEItemStack root,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> demandAmounts,
            List<IAEItemStack> boundaryRows, int maxActivities, boolean deriveRoot,
            boolean demandsIncludeStock) {
        Objects.requireNonNull(index, "样板索引");
        IAEItemStack rootKey = RecursiveCraftingHelper.canon(Objects.requireNonNull(root, "根键"));
        Map<IAEItemStack, BigInteger> source = stock == null ? Collections.emptyMap() : stock;
        BigInteger anchorTarget = demandAmounts.getOrDefault(rootKey, ZERO);
        RecipeUnitPartition partition = index.requestPartition();
        IAEItemStack unit = partition.find(rootKey);
        List<IAEItemStack> unitKeys = StableOrder.sortedKeys(partition.members(unit));
        Map<IAEItemStack, BigInteger> demands = new LinkedHashMap<>();
        Map<IAEItemStack, BigInteger> netDemands = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : StableOrder.sortedEntries(demandAmounts)) {
            IAEItemStack key = RecursiveCraftingHelper.canon(entry.getKey());
            BigInteger amount = entry.getValue();
            BigInteger stockAmount = nonNegative(source, key);
            if (demandsIncludeStock) {
                demands.put(key, amount);
                netDemands.put(key, amount.subtract(stockAmount).max(ZERO));
            } else {
                demands.put(key, amount.add(stockAmount));
                netDemands.put(key, amount);
            }
        }
        Set<IAEItemStack> excluded = new java.util.LinkedHashSet<>(boundaryRows);
        IntegerModel built;
        try {
            built = IntegerModelBuilder.build(index, unitKeys, source, demands, excluded);
            // 单元独占原料才会成为资源行；被其它单元同时消费的环外原料在当前单元里会被当成免费外部输入。
            // 对局部核来说必须把它显式建模成资源行，否则共享库存不产生任何作用（分配/缺料都会失真）。
            // 显式边界键（例如上游生产的中间物）必须无条件建成资源行，绝不能退化成免费输入。
            List<IAEItemStack> extended = new ArrayList<>(unitKeys);
            for (IAEItemStack boundary : boundaryRows) {
                if (!extended.contains(boundary)) {
                    extended.add(boundary);
                }
            }
            for (IntegerModel.Variable variable : built.variables) {
                for (IAEItemStack external : variable.externalInputs.keySet()) {
                    if (index.canEmit(external) || !index.patternsFor(external).isEmpty()
                            || extended.contains(external)) {
                        continue;
                    }
                    extended.add(RecursiveCraftingHelper.canon(external));
                }
            }
            if (extended.size() != unitKeys.size()) {
                built = IntegerModelBuilder.build(index, StableOrder.sortedKeys(extended), source, demands,
                        excluded);
            }
        } catch (ArithmeticException | IllegalArgumentException e) {
            return rejected(rootKey, anchorTarget, "模型构建失败: " + e.getMessage());
        }
        for (IAEItemStack demanded : demandAmounts.keySet()) {
            int demandRow = built.keys.indexOf(demanded);
            if (demandRow < 0) {
                return rejected(rootKey, anchorTarget, "需求键不是该单元的资源行: " + StableOrder.keyOf(demanded),
                        maxActivities);
            }
            if (built.infiniteSupply()[demandRow]) {
                return rejected(rootKey, anchorTarget,
                        "需求键由发射台供给，不能作为核需求: " + StableOrder.keyOf(demanded), maxActivities);
            }
        }
        for (IntegerModel.Variable variable : built.variables) {
            if (!variable.variantInputs.isEmpty()) {
                return rejected(rootKey, anchorTarget, "主活动含替代变体: " + StableOrder.keyOf(variable.pattern.getPrimaryOutput()));
            }
            if (!variable.activationInputs.isEmpty()) {
                return rejected(rootKey, anchorTarget, "主活动含一次性激活输入: "
                        + StableOrder.keyOf(variable.pattern.getPrimaryOutput()));
            }
            String production = productionProblem(variable.pattern);
            if (production != null) {
                return rejected(rootKey, anchorTarget, production);
            }
            if (RecipeMathematics.expandVariants(variable.pattern).size() != 1) {
                return rejected(rootKey, anchorTarget, "主活动含替代变体: "
                        + StableOrder.keyOf(variable.pattern.getPrimaryOutput()));
            }
        }
        if (!built.seedActivations.isEmpty()) {
            return rejected(rootKey, anchorTarget, "主活动需要 SeedActivation，超出双活动循环核");
        }
        if (!built.activityLinks.isEmpty()) {
            return rejected(rootKey, anchorTarget, "主活动存在 ActivityLink 产出，超出双活动循环核");
        }
        for (IntegerModel.CoverRow row : built.auxiliaryRows) {
            for (int column : row.coefficients.keySet()) {
                if (column < built.variables.size()) {
                    return rejected(rootKey, anchorTarget, "辅助约束引用主活动列 " + column);
                }
            }
            for (int column : row.reverseCoefficients.keySet()) {
                if (column < built.variables.size()) {
                    return rejected(rootKey, anchorTarget, "辅助约束引用主活动列 " + column);
                }
            }
        }
        int activityCount = built.variables.size();
        if (activityCount < 2 || activityCount > maxActivities) {
            if (maxActivities == 2) {
                return rejected(rootKey, anchorTarget, "需要恰好两个主活动，实际 " + activityCount);
            }
            return rejected(rootKey, anchorTarget, "需要 2.." + maxActivities + " 个主活动，实际 " + activityCount,
                    maxActivities);
        }
        String cycleProblem = cycleProblem(built, rootKey, !deriveRoot);
        if (cycleProblem != null) {
            return rejected(rootKey, anchorTarget, cycleProblem, maxActivities);
        }
        IAEItemStack nodeRoot = rootKey;
        if (deriveRoot) {
            List<IAEItemStack> primaries = new ArrayList<>(built.variables.size());
            for (IntegerModel.Variable variable : built.variables) {
                primaries.add(RecursiveCraftingHelper.canon(variable.pattern.getPrimaryOutput()));
            }
            if (!primaries.contains(nodeRoot)) {
                nodeRoot = StableOrder.sortedKeys(primaries).get(0);
            }
        }
        BigInteger nodeTarget = netDemands.getOrDefault(nodeRoot, ZERO);
        List<IAEItemStack> domainKeys = domain(built);
        Map<IAEItemStack, BigInteger> initialStock = restrictedStock(source, domainKeys);
        List<ICraftingPatternDetails> orderedPatterns = new ArrayList<>(built.variables.size());
        for (IntegerModel.Variable variable : built.variables) {
            orderedPatterns.add(variable.pattern);
        }
        List<Integer> demandRows = new ArrayList<>();
        for (int row = 0; row < built.keys.size(); row++) {
            IAEItemStack key = built.keys.get(row);
            if (demands.getOrDefault(key, ZERO).signum() > 0) {
                demandRows.add(row);
            }
        }
        return new CycleKernel(Status.READY, null, nodeRoot, nodeTarget,
                Collections.unmodifiableMap(new LinkedHashMap<>(netDemands)),
                Collections.unmodifiableList(new ArrayList<>(built.keys)),
                Collections.unmodifiableList(domainKeys),
                Collections.unmodifiableList(orderedPatterns),
                Collections.unmodifiableMap(initialStock),
                Collections.unmodifiableList(new ArrayList<>(boundaryRows)), maxActivities, index, built,
                Collections.unmodifiableList(demandRows), demandsIncludeStock);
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
            return "主活动含额外产出（共产），超出双活动循环核: " + StableOrder.keyOf(primaryKey);
        }
        if (!RecipeMathematics.returnsPerCraft(pattern).isEmpty()) {
            return "主活动含每次返还，超出双活动循环核: " + StableOrder.keyOf(primaryKey);
        }
        return null;
    }

    /**
     * 用"主产物正输出 + 主活动输入"建活动图，要求全部主活动属于同一个强连通分量：
     * 环外原料允许作为只入不出或无入的输入，但主活动之间必须整体成环，而不是只有某两两互耗。
     */
    private static String cycleProblem(IntegerModel model, IAEItemStack rootKey, boolean requireRootPrimary) {
        int count = model.variables.size();
        List<IAEItemStack> primaries = new ArrayList<>(count);
        List<Map<IAEItemStack, Long>> inputs = new ArrayList<>(count);
        for (IntegerModel.Variable variable : model.variables) {
            IAEItemStack primary = variable.pattern.getPrimaryOutput();
            if (primary == null) {
                return "主活动缺少主产物";
            }
            primaries.add(RecursiveCraftingHelper.canon(primary));
            inputs.add(inputs(variable));
        }
        Set<IAEItemStack> distinct = new LinkedHashSet<>(primaries);
        if (distinct.size() != count) {
            return "存在主产物相同的主活动，不是循环";
        }
        for (IAEItemStack primary : primaries) {
            if (!model.keys.contains(primary)) {
                return "主产物未同时成为资源行，循环未建模";
            }
        }
        boolean[][] reach = new boolean[count][count];
        for (int node = 0; node < count; node++) {
            reach[node][node] = true;
        }
        for (int consumer = 0; consumer < count; consumer++) {
            for (int producer = 0; producer < count; producer++) {
                if (producer != consumer && inputs.get(consumer).containsKey(primaries.get(producer))) {
                    reach[producer][consumer] = true;
                }
            }
        }
        for (int via = 0; via < count; via++) {
            for (int from = 0; from < count; from++) {
                if (!reach[from][via]) {
                    continue;
                }
                for (int to = 0; to < count; to++) {
                    if (reach[via][to]) {
                        reach[from][to] = true;
                    }
                }
            }
        }
        for (int from = 0; from < count; from++) {
            for (int to = 0; to < count; to++) {
                if (from != to && !reach[from][to]) {
                    return "主活动未形成单一强连通循环（" + StableOrder.keyOf(primaries.get(from)) + " 无法到达 "
                            + StableOrder.keyOf(primaries.get(to)) + "）";
                }
            }
        }
        if (requireRootPrimary && !distinct.contains(rootKey)) {
            return "根键不是任一主活动的主产物";
        }
        return null;
    }

    private static Map<IAEItemStack, Long> inputs(IntegerModel.Variable variable) {
        return RecipeMathematics.condensedInputs(variable.pattern, variable.variantInputs);
    }

    private static List<IAEItemStack> domain(IntegerModel model) {
        Set<IAEItemStack> domain = new LinkedHashSet<>();
        for (IAEItemStack key : model.keys) {
            domain.add(RecursiveCraftingHelper.canon(key));
        }
        for (IntegerModel.Variable variable : model.variables) {
            ICraftingPatternDetails pattern = variable.pattern;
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

    private static BigInteger nonNegative(Map<IAEItemStack, BigInteger> stock, IAEItemStack key) {
        BigInteger value = stock.get(key);
        return value == null || value.signum() <= 0 ? ZERO : value;
    }

    private static Map<IAEItemStack, BigInteger> restrictedStock(Map<IAEItemStack, BigInteger> stock,
            List<IAEItemStack> domain) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (IAEItemStack key : StableOrder.sortedKeys(domain)) {
            BigInteger value = nonNegative(stock, key);
            if (value.signum() > 0) {
                result.put(key, value);
            }
        }
        return result;
    }

    /**
     * 用新的初始库存重建同一节点：保留本核的样板索引、根键与目标，其余由 {@link #create} 重新识别。
     * 供共享资源分配时按不同份额重新参数化；被拒绝的核不可重新参数化。
     */
    public CycleKernel withInitialStock(Map<IAEItemStack, BigInteger> stock) {
        if (this.status != Status.READY) {
            throw new IllegalStateException("被拒绝的循环核不可重新参数化: " + this.reason);
        }
        requireParameterizable();
        return create(this.index, this.root, stock, this.demands, this.boundaryRows, this.maxActivities, true,
                false);
    }

    /** 同 index/root/初始库存，只把目标换成给定值重新建核（用于上游按交付量重新求值）。 */
    public CycleKernel withTarget(BigInteger target) {
        if (this.status != Status.READY) {
            throw new IllegalStateException("被拒绝的循环核不可重新参数化: " + this.reason);
        }
        if (target == null || target.signum() <= 0) {
            throw new IllegalArgumentException("根请求必须为正整数");
        }
        requireParameterizable();
        return create(this.index, this.root, this.initialStock,
                Collections.singletonMap(this.root, target), this.boundaryRows, this.maxActivities, false, false);
    }

    /** 多需求版本：保留 index/root/初始库存/边界/活动上限，只替换全部需求映射（非负、至少一个为正）。 */
    public CycleKernel withDemandsForTest(Map<IAEItemStack, BigInteger> demands) {
        if (this.status != Status.READY) {
            throw new IllegalStateException("被拒绝的循环核不可重新参数化: " + this.reason);
        }
        Map<IAEItemStack, BigInteger> amounts = new LinkedHashMap<>();
        if (demands != null) {
            for (Map.Entry<IAEItemStack, BigInteger> entry : StableOrder.sortedEntries(demands)) {
                if (entry.getValue() == null || entry.getValue().signum() < 0) {
                    throw new IllegalArgumentException("需求数量不能为负");
                }
                if (entry.getValue().signum() > 0) {
                    amounts.put(RecursiveCraftingHelper.canon(entry.getKey()), entry.getValue());
                }
            }
        }
        if (amounts.isEmpty()) {
            throw new IllegalArgumentException("至少需要一个非零需求");
        }
        requireParameterizable();
        return create(this.index, this.root, this.initialStock, amounts, this.boundaryRows, this.maxActivities,
                true, false);
    }

    /**
     * 显式边界：把给定键强制建成本核资源行（即使是别处生产的中间物），并换用新的初始库存。
     * 下游消费上游中间物时必须走这条路径，否则中间物会退化成免费外部输入。
     */
    public CycleKernel withInitialBoundary(IAEItemStack boundaryKey, Map<IAEItemStack, BigInteger> stock) {
        if (this.status != Status.READY) {
            throw new IllegalStateException("被拒绝的循环核不可重新参数化: " + this.reason);
        }
        List<IAEItemStack> boundaries = new ArrayList<>(this.boundaryRows);
        IAEItemStack boundary = RecursiveCraftingHelper.canon(Objects.requireNonNull(boundaryKey, "边界键"));
        if (!boundaries.contains(boundary)) {
            boundaries.add(boundary);
        }
        requireParameterizable();
        return create(this.index, this.root, stock, this.demands, boundaries, this.maxActivities, true, false);
    }

    private void requireParameterizable() {
        if (this.status != Status.READY) {
            throw new IllegalStateException("被拒绝的循环核不可重新参数化: " + this.reason);
        }
        if (this.modelDemandsIncludeStock) {
            throw new IllegalStateException("规划器接入核的需求已含库存，不可按净需求重新参数化");
        }
    }

    /**
     * 与 {@link #evaluate} 共用同一次局部精确求解：返回原模型与求解结果，供规划器接入既有 postsolve。
     * REJECTED（形状/需求不合法）与 UNRESOLVED（局部未闭合）必须区分，规划器只采用 READY。
     */
    public Resolution resolve(SearchBudget budget, ImProfile.Solve profile) throws InterruptedException {
        if (this.status != Status.READY) {
            return Resolution.rejected(this.reason);
        }
        Objects.requireNonNull(budget, "搜索预算");
        IntegerSolver.Result result = IntegerSolver.solve(this.model, this.demandRows, budget, profile);
        if (result.status != IntegerSolver.Status.OPTIMAL) {
            String detail = result.reason == null ? "" : " (" + result.reason + ")";
            return Resolution.unresolved("局部模型未闭合: " + result.status + detail);
        }
        if (result.objectives.size() != 5) {
            return Resolution.unresolved("局部目标段数不是 5");
        }
        return Resolution.ready(this.model, result);
    }

    /**
     * 规划器接入：把单元模型的 b 值（已含库存）直接作为需求建核（只建模型，不求值）。
     * 形状检查、模型构建与 {@link #createForDemands} 完全同一套，只是需求口径不同；
     * 规划器可比对模型等价后再调用 {@link #resolve}，避免为不匹配的单元浪费求解。
     */
    static CycleKernel buildForUnit(NetworkPatternIndex index, IAEItemStack unitRoot,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> demandsInModel, int maxActivities) {
        Objects.requireNonNull(unitRoot, "单元根键");
        if (maxActivities < 2 || maxActivities > 4 || demandsInModel == null || demandsInModel.isEmpty()) {
            return rejected(RecursiveCraftingHelper.canon(unitRoot), ZERO, "单元需求为空或活动上限非法",
                    Math.max(2, Math.min(4, maxActivities)));
        }
        Map<IAEItemStack, BigInteger> modelDemands = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : StableOrder.sortedEntries(demandsInModel)) {
            if (entry.getValue() == null || entry.getValue().signum() <= 0) {
                continue;
            }
            modelDemands.put(RecursiveCraftingHelper.canon(entry.getKey()), entry.getValue());
        }
        if (modelDemands.isEmpty()) {
            return rejected(RecursiveCraftingHelper.canon(unitRoot), ZERO, "单元需求全为非正", maxActivities);
        }
        return create(index, unitRoot, stock, modelDemands, Collections.emptyList(), maxActivities, true, true);
    }

    /** 局部精确求值：调用现有整数求解器与调度器，不引入第二套最优性口径。 */
    public KernelValue evaluate(SearchBudget budget, ImProfile.Solve profile) throws InterruptedException {
        if (this.status != Status.READY) {
            throw new IllegalStateException("被拒绝的循环核不可求值: " + this.reason);
        }
        Resolution resolution = resolve(budget, profile);
        if (resolution.status != Resolution.Status.READY) {
            return KernelValue.unresolved(resolution.reason, this.keys, this.domain);
        }
        IntegerSolver.Result result = resolution.result;
        List<IntegerPlan.Execution> executions = new ArrayList<>();
        for (int column = 0; column < this.model.variables.size(); column++) {
            IntegerModel.Variable variable = this.model.variables.get(column);
            if (result.vector[column].signum() > 0) {
                executions.add(new IntegerPlan.Execution(variable.pattern, variable.variantInputs,
                        result.vector[column]));
            }
        }
        ScheduleWitness witness = null;
        String witnessFailure = null;
        try {
            IntegerScheduler.Result scheduled = IntegerScheduler.schedule(this.index, executions, this.initialStock,
                this.demands, budget);
            if (scheduled.witness != null) {
                witness = scheduled.witness;
            } else {
                witnessFailure = scheduled.failure == null ? "调度见证缺失" : scheduled.failure;
            }
        } catch (ArithmeticException e) {
            witnessFailure = "调度失败: " + e.getMessage();
        }
        return KernelValue.of(this.model, result, this.keys, this.domain, this.initialStock, witness,
                witnessFailure);
    }

    /** 供同包测试复用的局部模型；生产代码不应把它当作全局模型使用。 */
    IntegerModel model() {
        return this.model;
    }

    public List<Integer> demandRowsForTest() {
        return this.demandRows;
    }
}

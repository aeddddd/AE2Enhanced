package com.github.aeddddd.ae2enhanced.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

/**
 * 带库存来源的 Leontief 整数模型。
 *
 * <p>每个主活动只有一个主产物正系数，联合输入均为负系数。其他产出由等式链接到主活动，
 * 库存 {@code u∈[0,S]} 与缺料 {@code d≥0} 是独立来源，资源行为
 * {@code Σa[i,j]·x[j] + d[i] + u[i] ≥ D[i]}。辅助行只包含结构列，不生成缺料。</p>
 */
public final class IntegerModel {
    public final List<ResourceKey> resources;
    public final List<IAEItemStack> keys;
    public final List<Variable> variables;
    public final List<Map<Integer, BigInteger>> columns;
    public final List<ActivityLink> activityLinks;
    public final List<SeedActivation> seedActivations;
    public final List<CoverRow> auxiliaryRows;
    public final int structuralColumns;
    public final int rawRows;
    private final ActivityKind[] kinds;
    private final BigInteger[] b;
    private final BigInteger[] cost;
    private final BigInteger[] lower;
    private final BigInteger[] upper;
    private final int[] deficitCol;
    private final int[] sourceCol;
    private final boolean[] infiniteSupply;
    IntegerModel(List<ResourceKey> resources, List<IAEItemStack> keys, List<Variable> variables,
            int structuralColumns, ActivityKind[] kinds, List<Map<Integer, BigInteger>> columns,
            List<ActivityLink> activityLinks, List<SeedActivation> seedActivations, List<CoverRow> auxiliaryRows,
            BigInteger[] b, BigInteger[] cost, BigInteger[] lower, BigInteger[] upper, int[] deficitCol,
            int[] sourceCol, boolean[] infiniteSupply, int rawRows) {
        this.resources = Collections.unmodifiableList(new ArrayList<>(resources));
        this.keys = immutableKeys(keys);
        this.variables = Collections.unmodifiableList(new ArrayList<>(variables));
        this.structuralColumns = structuralColumns;
        this.kinds = kinds.clone();
        this.columns = immutableColumns(columns, b.length);
        this.activityLinks = Collections.unmodifiableList(new ArrayList<>(activityLinks));
        this.seedActivations = Collections.unmodifiableList(new ArrayList<>(seedActivations));
        this.auxiliaryRows = Collections.unmodifiableList(new ArrayList<>(auxiliaryRows));
        this.b = b.clone();
        this.cost = cost.clone();
        this.lower = lower.clone();
        this.upper = upper.clone();
        this.deficitCol = deficitCol.clone();
        this.sourceCol = sourceCol.clone();
        this.infiniteSupply = infiniteSupply.clone();
        this.rawRows = rawRows;
        validate();
    }

    private static void verifyCover(Map<Integer, BigInteger> coefficients, BigInteger rhs, BigInteger[] vector) {
        BigInteger activity = BigInteger.ZERO;
        for (Map.Entry<Integer, BigInteger> entry : coefficients.entrySet()) {
            activity = activity.add(entry.getValue().multiply(vector[entry.getKey()]));
        }
        if (activity.compareTo(rhs) < 0) {
            throw new ArithmeticException("IM 辅助覆盖行不可行");
        }
    }

    private BigInteger[] activities(BigInteger[] vector) {
        BigInteger[] sums = new BigInteger[this.keys.size()];
        Arrays.fill(sums, BigInteger.ZERO);
        for (int col = 0; col < this.structuralColumns; col++) {
            BigInteger count = vector[col];
            if (count.signum() == 0) {
                continue;
            }
            for (Map.Entry<Integer, BigInteger> term : this.columns.get(col).entrySet()) {
                int row = term.getKey();
                if (!this.infiniteSupply[row]) {
                    sums[row] = sums[row].add(term.getValue().multiply(count));
                }
            }
        }
        return sums;
    }

    static List<ResourceKey> resourceSnapshots(List<IAEItemStack> keys) {
        List<ResourceKey> result = new ArrayList<>(keys.size());
        for (IAEItemStack key : keys) {
            result.add(resourceOf(key));
        }
        return result;
    }

    private static ResourceKey resourceOf(IAEItemStack key) {
        return Objects.requireNonNull(ResourceKey.from(Objects.requireNonNull(key, "资源键")), "资源快照");
    }

    private static Map<ResourceKey, Long> resourceAmounts(Map<IAEItemStack, Long> inputs) {
        Map<ResourceKey, Long> result = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, Long> entry : inputs.entrySet()) {
            result.put(resourceOf(entry.getKey()), Objects.requireNonNull(entry.getValue(), "变体数量"));
        }
        return Collections.unmodifiableMap(result);
    }

    private static Map<ResourceKey, BigInteger> resourceCoefficients(Map<IAEItemStack, BigInteger> inputs) {
        Map<ResourceKey, BigInteger> result = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : inputs.entrySet()) {
            result.put(resourceOf(entry.getKey()), Objects.requireNonNull(entry.getValue(), "环外系数"));
        }
        return Collections.unmodifiableMap(result);
    }

    private static List<IAEItemStack> immutableKeys(List<IAEItemStack> keys) {
        List<IAEItemStack> result = new ArrayList<>(keys.size());
        for (IAEItemStack key : keys) {
            result.add(RecursiveCraftingHelper.canon(Objects.requireNonNull(key, "资源键")));
        }
        return Collections.unmodifiableList(result);
    }

    private static Map<IAEItemStack, Long> immutableVariants(Map<IAEItemStack, Long> inputs) {
        Map<IAEItemStack, Long> result = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, Long> entry : inputs.entrySet()) {
            result.put(RecursiveCraftingHelper.canon(entry.getKey()),
                    Objects.requireNonNull(entry.getValue(), "变体数量"));
        }
        return Collections.unmodifiableMap(result);
    }

    private static Map<IAEItemStack, BigInteger> immutableExternal(Map<IAEItemStack, BigInteger> inputs) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : inputs.entrySet()) {
            result.put(RecursiveCraftingHelper.canon(entry.getKey()),
                    Objects.requireNonNull(entry.getValue(), "环外系数"));
        }
        return Collections.unmodifiableMap(result);
    }

    private static Map<Integer, BigInteger> immutableColumn(Map<Integer, BigInteger> column) {
        Map<Integer, BigInteger> copy = new TreeMap<>();
        for (Map.Entry<Integer, BigInteger> entry : column.entrySet()) {
            if (entry.getKey() == null || entry.getKey() < 0) {
                throw new IllegalArgumentException("IM 辅助矩阵列越界");
            }
            if (Objects.requireNonNull(entry.getValue(), "矩阵系数").signum() != 0) {
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    private static List<Map<Integer, BigInteger>> immutableColumns(List<Map<Integer, BigInteger>> columns, int rows) {
        List<Map<Integer, BigInteger>> result = new ArrayList<>(columns.size());
        for (Map<Integer, BigInteger> column : columns) {
            Map<Integer, BigInteger> copy = immutableColumn(column);
            for (int row : copy.keySet()) {
                if (row >= rows) {
                    throw new IllegalArgumentException("IM 矩阵行越界: " + row);
                }
            }
            result.add(copy);
        }
        return Collections.unmodifiableList(result);
    }

    public BigInteger rhs(int row) {
        return this.b[row];
    }

    public BigInteger[] b() {
        return this.b.clone();
    }

    BigInteger shortageCost(BigInteger[] vector) {
        BigInteger total = BigInteger.ZERO;
        for (int col = 0; col < vector.length; col++) {
            if (this.cost[col].signum() != 0 && vector[col].signum() > 0) {
                total = total.add(this.cost[col].multiply(vector[col]));
            }
        }
        return total;
    }

    public BigInteger[] cost() {
        return this.cost.clone();
    }

    public BigInteger[] lower() {
        return this.lower.clone();
    }

    public BigInteger[] upper() {
        return this.upper.clone();
    }

    public int[] deficitCol() {
        return this.deficitCol.clone();
    }

    public int[] sourceCol() {
        return this.sourceCol.clone();
    }

    public boolean[] infiniteSupply() {
        return this.infiniteSupply.clone();
    }

    public ActivityKind kind(int column) {
        return this.kinds[column];
    }

    public BigInteger stockLimit(int row) {
        int source = this.sourceCol[row];
        return source < 0 ? BigInteger.ZERO : this.upper[source];
    }

    /** 由主活动次数确定性恢复全部辅助列；每一行独立选择合法库存来源与缺料。 */
    public BigInteger[] complete(BigInteger[] executions) {
        return complete(executions, false);
    }

    BigInteger[] seedRequirements(BigInteger[] counts) {
        BigInteger[] required = new BigInteger[this.keys.size()];
        for (SeedActivation seed : this.seedActivations) {
            if (counts[seed.executionColumn].signum() > 0) {
                int row = seed.resourceRow;
                required[row] = required[row] == null ? seed.amount : required[row].add(seed.amount);
            }
        }
        return required;
    }

    BigInteger partialReturn(ActivityLink link, int row) {
        BigInteger returned = this.columns.get(link.outputColumn).get(row);
        BigInteger input = this.columns.get(link.executionColumn).get(row);
        if (input == null || input.add(returned).signum() >= 0 || this.b[row].signum() > 0) {
            return BigInteger.ZERO;
        }
        return returned;
    }

    private BigInteger unusedReturn(ActivityLink link, int row, BigInteger[] counts) {
        BigInteger remaining = partialReturn(link, row);
        for (int col = 0; col < counts.length && remaining.signum() > 0; col++) {
            if (col != link.executionColumn && counts[col].signum() > 0) {
                BigInteger input = this.columns.get(col).getOrDefault(row, BigInteger.ZERO);
                if (input.signum() < 0) {
                    remaining = remaining.add(input.multiply(counts[col]));
                }
            }
        }
        return remaining.max(BigInteger.ZERO);
    }

    // 模拟时未备齐的种子只进入缺料，不能用当轮产出激活。
    BigInteger[] previewDemand(BigInteger[] counts) {
        return complete(counts, true);
    }

    private BigInteger[] complete(BigInteger[] executions, boolean preview) {
        if (executions.length != this.variables.size()) {
            throw new IllegalArgumentException("IM 主活动向量维度不一致");
        }
        BigInteger[] result = new BigInteger[this.columns.size()];
        Arrays.fill(result, BigInteger.ZERO);
        for (int col = 0; col < executions.length; col++) {
            if (executions[col] == null || executions[col].signum() < 0) {
                throw new ArithmeticException("IM 主活动次数为负或缺失");
            }
            result[col] = executions[col];
            if (this.upper[col] != null && executions[col].compareTo(this.upper[col]) > 0) {
                throw new ArithmeticException("IM 主活动次数超过上界");
            }
        }
        for (ActivityLink link : this.activityLinks) {
            result[link.outputColumn] = executions[link.executionColumn];
        }
        BigInteger[] required = this.seedActivations.isEmpty() ? null : seedRequirements(executions);
        for (SeedActivation seed : this.seedActivations) {
            if (executions[seed.executionColumn].signum() > 0
                    && (!preview || stockLimit(seed.resourceRow).compareTo(seed.amount) >= 0)) {
                result[seed.activationColumn] = BigInteger.ONE;
            }
        }
        BigInteger[] sums = activities(result);
        if (preview) {
            for (ActivityLink link : this.activityLinks) {
                if (executions[link.executionColumn].signum() > 0) {
                    for (int row : this.columns.get(link.outputColumn).keySet()) {
                        sums[row] = sums[row].subtract(unusedReturn(link, row, executions));
                    }
                }
            }
        }
        for (int row = 0; row < this.keys.size(); row++) {
            if (this.infiniteSupply[row]) {
                continue;
            }
            BigInteger activity = sums[row];
            BigInteger seedRequirement = required == null || required[row] == null ? BigInteger.ZERO : required[row];
            int source = this.sourceCol[row];
            BigInteger limit = source < 0 ? BigInteger.ZERO : this.upper[source];
            if (limit == null) {
                limit = BigInteger.ZERO;
            }
            BigInteger available = this.b[row].subtract(activity).max(seedRequirement)
                    .max(BigInteger.ZERO).min(limit);
            // 种子不是凭空可用：库存上限不足时显式记缺料，不能把 seedRequirement 当成库存。
            BigInteger seedDeficit = seedRequirement.subtract(limit).max(BigInteger.ZERO);
            if (source >= 0) {
                result[source] = available;
            }
            result[this.deficitCol[row]] = this.b[row].subtract(activity).subtract(available)
                    .max(seedDeficit).max(BigInteger.ZERO);
        }
        verify(result);
        return result;
    }

    /** 同时复核资源守恒、辅助链接、变量界和缺料，不把辅助列当作样板执行。 */
    public void verify(BigInteger[] vector) {
        if (vector.length != this.columns.size()) {
            throw new ArithmeticException("IM 完整向量维度不一致");
        }
        for (int col = 0; col < vector.length; col++) {
            if (vector[col] == null || vector[col].signum() < 0 || vector[col].compareTo(this.lower[col]) < 0
                    || this.upper[col] != null && vector[col].compareTo(this.upper[col]) > 0) {
                throw new ArithmeticException("IM 变量界不可行: " + col);
            }
            if (col >= this.structuralColumns && this.deficitCol[col - this.structuralColumns] != col) {
                throw new ArithmeticException("IM 缺料列映射不一致: " + col);
            }
        }
        BigInteger[] sums = activities(vector);
        for (int row = 0; row < this.keys.size(); row++) {
            if (this.infiniteSupply[row]) {
                if (vector[this.deficitCol[row]].signum() != 0) {
                    throw new ArithmeticException("IM 发射资源产生缺料");
                }
                continue;
            }
            if (sums[row].add(vector[this.deficitCol[row]]).compareTo(this.b[row]) < 0) {
                throw new ArithmeticException("IM 整数资源行不可行: " + row);
            }
        }
        for (CoverRow row : this.auxiliaryRows) {
            verifyCover(row.coefficients, row.rhs, vector);
            verifyCover(row.reverseCoefficients, row.rhs, vector);
        }
        for (ActivityLink link : this.activityLinks) {
            if (!vector[link.outputColumn].equals(vector[link.executionColumn])) {
                throw new ArithmeticException("IM 产出激活链接不相等");
            }
        }
        for (SeedActivation seed : this.seedActivations) {
            BigInteger x = vector[seed.executionColumn];
            BigInteger z = vector[seed.activationColumn];
            if (!BigInteger.ZERO.equals(z) && !BigInteger.ONE.equals(z) || x.compareTo(z) < 0) {
                throw new ArithmeticException("IM 种子激活链接不可行");
            }
        }
    }

    private void validate() {
        int rows = this.keys.size();
        int cols = this.columns.size();
        if (this.resources.size() != rows || this.b.length != rows || this.infiniteSupply.length != rows
                || this.deficitCol.length != rows || this.sourceCol.length != rows || this.cost.length != cols
                || this.lower.length != cols || this.upper.length != cols || this.variables.size() > this.structuralColumns
                || this.structuralColumns < 0 || this.structuralColumns + rows != cols
                || this.kinds.length != this.structuralColumns || this.rawRows < 0 || this.rawRows > rows) {
            throw new IllegalArgumentException("IM 模型维度不一致");
        }
        if (new HashSet<>(this.keys).size() != rows || new HashSet<>(this.resources).size() != rows) {
            throw new IllegalArgumentException("IM 模型包含重复资源键");
        }
        for (int col = 0; col < this.structuralColumns; col++) {
            if (this.kinds[col] == null || col < this.variables.size() && this.kinds[col] != ActivityKind.EXECUTION) {
                throw new IllegalArgumentException("IM 活动角色非法: " + col);
            }
            if (col < this.variables.size() && !Objects.equals(this.variables.get(col).upper, this.upper[col])) {
                throw new IllegalArgumentException("IM 执行变量与上界不一致: " + col);
            }
        }
        for (int row = 0; row < rows; row++) {
            int deficit = this.structuralColumns + row;
            int source = this.sourceCol[row];
            if (this.b[row] == null || this.deficitCol[row] != deficit
                    || source >= this.structuralColumns || source >= 0 && this.kinds[source] != ActivityKind.INVENTORY_SOURCE
                    || this.infiniteSupply[row] && (source >= 0 || this.b[row].signum() != 0)) {
                throw new IllegalArgumentException("IM 资源行非法: " + row);
            }
            if (source >= 0 && (this.upper[source] == null || this.upper[source].signum() < 0
                    || !BigInteger.ONE.equals(this.columns.get(source).get(row)))) {
                throw new IllegalArgumentException("IM 库存来源非法: " + row);
            }
        }
        for (int col = 0; col < cols; col++) {
            if (this.cost[col] == null || this.lower[col] == null || this.lower[col].signum() < 0
                    || this.upper[col] != null && this.upper[col].compareTo(this.lower[col]) < 0) {
                throw new IllegalArgumentException("IM 变量目标或界非法: " + col);
            }
        }
        for (ActivityLink link : this.activityLinks) {
            if (link.executionColumn < 0 || link.executionColumn >= this.variables.size()
                    || link.outputColumn < this.variables.size() || link.outputColumn >= this.structuralColumns
                    || this.kinds[link.outputColumn] != ActivityKind.LINKED_OUTPUT) {
                throw new IllegalArgumentException("IM 产出链接越界");
            }
        }
        for (SeedActivation seed : this.seedActivations) {
            if (seed.executionColumn < 0 || seed.executionColumn >= this.variables.size()
                    || seed.activationColumn < this.variables.size() || seed.activationColumn >= this.structuralColumns
                    || this.kinds[seed.activationColumn] != ActivityKind.SEED_ACTIVATION || seed.resourceRow < 0
                    || seed.resourceRow >= rows || seed.amount == null || seed.amount.signum() <= 0
                    || this.upper[seed.activationColumn] == null || this.upper[seed.activationColumn].signum() < 0
                    || this.upper[seed.activationColumn].compareTo(BigInteger.ONE) > 0) {
                throw new IllegalArgumentException("IM 种子激活非法");
            }
        }
        for (CoverRow row : this.auxiliaryRows) {
            for (int col : row.coefficients.keySet()) {
                if (col < 0 || col >= this.structuralColumns) {
                    throw new IllegalArgumentException("IM 辅助行引用缺料列或越界");
                }
            }
        }
    }

    public enum ActivityKind { EXECUTION, LINKED_OUTPUT, SEED_ACTIVATION, INVENTORY_SOURCE }

    public static final class Variable {
        public final ICraftingPatternDetails pattern;
        public final Map<IAEItemStack, Long> variantInputs;
        public final Map<ResourceKey, Long> variantResources;
        public final BigInteger upper;
        public final Map<IAEItemStack, BigInteger> externalInputs;
        public final Map<ResourceKey, BigInteger> externalResources;
        /** 环外自增种子仅在主活动首次执行时提取一次。 */
        public final Map<IAEItemStack, BigInteger> activationInputs;
        public final int rank;

        Variable(ICraftingPatternDetails pattern, Map<IAEItemStack, Long> variantInputs, BigInteger upper,
                Map<IAEItemStack, BigInteger> externalInputs, int rank) {
            this(pattern, variantInputs, upper, externalInputs, rank, Collections.emptyMap());
        }

        Variable(ICraftingPatternDetails pattern, Map<IAEItemStack, Long> variantInputs, BigInteger upper,
                Map<IAEItemStack, BigInteger> externalInputs, int rank,
                Map<IAEItemStack, BigInteger> activationInputs) {
            this.pattern = Objects.requireNonNull(pattern, "样板");
            this.variantInputs = immutableVariants(variantInputs);
            this.variantResources = resourceAmounts(variantInputs);
            this.upper = upper;
            this.externalInputs = immutableExternal(externalInputs);
            this.externalResources = resourceCoefficients(externalInputs);
            this.activationInputs = immutableExternal(activationInputs);
            if (rank < 0) {
                throw new IllegalArgumentException("样板秩不能为负");
            }
            this.rank = rank;
        }
    }

    /** 主活动执行次数与对应产出链接列必须相等。 */
    public static final class ActivityLink {
        public final int executionColumn;
        public final int outputColumn;

        public ActivityLink(int executionColumn, int outputColumn) {
            this.executionColumn = executionColumn;
            this.outputColumn = outputColumn;
        }
    }

    /** 首次激活从库存提取一次种子；{@code z≤x} 禁止零执行提取，库存约束另行给出。 */
    public static final class SeedActivation {
        public final int executionColumn;
        public final int activationColumn;
        public final int resourceRow;
        public final BigInteger amount;

        public SeedActivation(int executionColumn, int activationColumn, int resourceRow, BigInteger amount) {
            this.executionColumn = executionColumn;
            this.activationColumn = activationColumn;
            this.resourceRow = resourceRow;
            this.amount = amount;
        }
    }

    /** 等式链接保存正反两个覆盖行，避免依赖行序表达符号。 */
    public static final class CoverRow {
        public final Map<Integer, BigInteger> coefficients;
        public final Map<Integer, BigInteger> reverseCoefficients;
        public final BigInteger rhs;

        public CoverRow(Map<Integer, BigInteger> coefficients, BigInteger rhs) {
            this(coefficients, rhs, Collections.emptyMap());
        }

        public CoverRow(Map<Integer, BigInteger> coefficients, BigInteger rhs,
                Map<Integer, BigInteger> reverseCoefficients) {
            this.coefficients = immutableColumn(coefficients);
            this.reverseCoefficients = immutableColumn(reverseCoefficients);
            this.rhs = Objects.requireNonNull(rhs, "辅助行右端");
        }
    }
}

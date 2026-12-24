package com.github.aeddddd.ae2enhanced.im;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

import java.math.BigInteger;
import java.util.*;

/**
 * 带库存来源的 Leontief 整数模型。
 *
 * <p>每个主活动只有一个主产物正系数，联合输入均为负系数。其他产出由等式链接到主活动，
 * 库存 {@code u∈[0,S]} 与缺料 {@code d≥0} 是独立来源，资源行为
 * {@code Σa[i,j]·x[j] + d[i] + u[i] ≥ D[i]}。辅助行只包含结构列，不生成缺料。</p>
 */
public final class IntegerModel {
    private static final int[] EMPTY_ROUNDS = new int[0];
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
    /** 活动列可启动的依赖层；-1 表示在无库存/无前序供种时不可启动。 */
    private final int[] startRounds;
    /** 资源行 -> 已可启动活动列 -> 每次执行对该行的净产出。 */
    private final Map<Integer, Map<Integer, BigInteger>> startableOutputs;
    private final BitSet returnedCatalysts = new BitSet();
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
        if (this.seedActivations.isEmpty()) {
            // 常见 DAG 没有自增殖种子，不做提供者建图，也不产生额外数组。
            this.startRounds = EMPTY_ROUNDS;
            this.startableOutputs = Collections.emptyMap();
        } else {
            Map<Integer, Map<Integer, BigInteger>> outputs = executionOutputs();
            this.startRounds = computeStartRounds(outputs);
            this.startableOutputs = collectStartableOutputs(outputs);
            // 没有库存也没有普通配方供种时，保持原先“激活恒为零”的硬约束。
            for (SeedActivation seed : this.seedActivations) {
                // 只有完整返还且净产量为零的投入可在不同样板间顺序借用。
                if (!outputs.get(seed.executionColumn).containsKey(seed.resourceRow)) {
                    returnedCatalysts.set(seed.activationColumn);
                }
                if (this.sourceCol[seed.resourceRow] < 0
                        && seedProviders(seed.resourceRow, startRounds[seed.executionColumn]).isEmpty()) {
                    this.upper[seed.activationColumn] = BigInteger.ZERO;
                }
            }
        }
    }

    // 仅用于零缺料候选的私有副本。首次达到门槛前，不能使用同键门槛不低于它的生产者。
    private Map<SeedActivation, Map<Integer, BigInteger>> alternateProviders;

    Map<Integer, BigInteger> sourcesFor(SeedActivation seed) {
        return alternateProviders == null ? seedProviders(seed.resourceRow, startRound(seed.executionColumn))
                : alternateProviders.get(seed);
    }

    IntegerModel alternateSources(SearchBudget budget) throws InterruptedException {
        if (seedActivations.isEmpty()) return null;
        budget.check();
        Map<Integer, Map<Integer, BigInteger>> net = executionOutputs();
        Map<SeedActivation, Map<Integer, BigInteger>> providers = new IdentityHashMap<>();
        Map<Integer, Map<Integer, BigInteger>> thresholds = new HashMap<>();
        for (SeedActivation seed : seedActivations) {
            thresholds.computeIfAbsent(seed.executionColumn, ignored -> new HashMap<>())
                    .merge(seed.resourceRow, seed.amount, BigInteger::max);
        }
        BitSet expanded = new BitSet();
        for (SeedActivation seed : seedActivations) {
            budget.check();
            Map<Integer, BigInteger> sources = new TreeMap<>(sourcesFor(seed));
            if (stockLimit(seed.resourceRow).compareTo(seed.amount) < 0) {
                for (int j = 0; j < variables.size(); j++) {
                    if ((j & 63) == 0) budget.check();
                    if (j == seed.executionColumn || sources.containsKey(j)) continue;
                    BigInteger q = net.get(j).get(seed.resourceRow);
                    if (q == null || q.signum() <= 0) continue;
                    BigInteger threshold = thresholds.getOrDefault(j, Collections.emptyMap()).get(seed.resourceRow);
                    if (threshold != null && threshold.compareTo(seed.amount) >= 0) continue;
                    sources.put(j, q);
                    expanded.set(seed.activationColumn);
                }
            }
            providers.put(seed, Collections.unmodifiableMap(sources));
        }
        budget.check();
        if (expanded.isEmpty()) return null;
        IntegerModel other = requiringStartup(Collections.emptyList());
        other.alternateProviders = Collections.unmodifiableMap(providers);
        for (int col = expanded.nextSetBit(0); col >= 0; col = expanded.nextSetBit(col + 1)) {
            other.upper[col] = BigInteger.ONE;
        }
        return other;
    }

    boolean isReturnedCatalyst(SeedActivation seed) {
        return returnedCatalysts.get(seed.activationColumn);
    }

    IntegerModel requiringStartup(List<CoverRow> startup) {
        List<CoverRow> rows = new ArrayList<>(auxiliaryRows);
        rows.addAll(startup);
        IntegerModel copy = new IntegerModel(resources, keys, variables, structuralColumns, kinds, columns, activityLinks,
                seedActivations, rows, b, cost, lower, upper, deficitCol, sourceCol, infiniteSupply, rawRows);
        if (alternateProviders != null) {
            // 添加启动行只收紧当前候选。普通构造器会按原层次封禁激活列，需恢复该候选的供种关系及界。
            copy.alternateProviders = alternateProviders;
            for (SeedActivation seed : seedActivations) {
                copy.upper[seed.activationColumn] = upper[seed.activationColumn];
            }
        }
        return copy;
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

    private static BigInteger providerSupply(Map<Integer, BigInteger> providers, BigInteger[] counts) {
        BigInteger supply = BigInteger.ZERO;
        for (Map.Entry<Integer, BigInteger> provider : providers.entrySet()) {
            BigInteger count = counts[provider.getKey()];
            if (count.signum() > 0) {
                supply = supply.add(provider.getValue().multiply(count));
            }
        }
        return supply;
    }

    /** 活动列的启动轮次；-1 表示当前库存与更早活动无法启动它。 */
    int startRound(int column) {
        return column >= 0 && column < this.startRounds.length ? this.startRounds[column] : -1;
    }

    /** 只有严格早于使用者的活动可供种；同一层的自增活动不能彼此垫资。 */
    Map<Integer, BigInteger> seedProviders(int row, int roundLimit) {
        if (roundLimit <= 0) {
            return Collections.emptyMap();
        }
        Map<Integer, BigInteger> providers = this.startableOutputs.get(row);
        if (providers == null) {
            return Collections.emptyMap();
        }
        Map<Integer, BigInteger> result = null;
        for (Map.Entry<Integer, BigInteger> provider : providers.entrySet()) {
            int round = this.startRounds[provider.getKey()];
            if (round > 0 && round < roundLimit) {
                if (result == null) {
                    result = new TreeMap<>();
                }
                result.put(provider.getKey(), provider.getValue());
            }
        }
        return result == null ? Collections.<Integer, BigInteger>emptyMap() : result;
    }

    /** 是否存在可由外部普通配方提供的自增殖启动种子。 */
    boolean hasOrdinarySeedProvider() {
        if (this.seedActivations.isEmpty()) {
            return false;
        }
        for (SeedActivation seed : this.seedActivations) {
            if (stockLimit(seed.resourceRow).compareTo(seed.amount) >= 0) {
                continue;
            }
            int round = this.startRounds[seed.executionColumn];
            if (round > 0 && !seedProviders(seed.resourceRow, round).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 每层先穷尽普通生产链，再同时启用能由前层供种的活动。层级只表示候选依赖，
     * 不把“可达”当作“足量”；实际供种数量由已选批次计算，最终仍须调度重放。
     */
    private int[] computeStartRounds(Map<Integer, Map<Integer, BigInteger>> outputs) {
        int variables = this.variables.size();
        int[] rounds = new int[variables];
        Arrays.fill(rounds, -1);
        Map<Integer, List<SeedActivation>> seedsByColumn = new HashMap<>();
        for (SeedActivation seed : this.seedActivations) {
            seedsByColumn.computeIfAbsent(seed.executionColumn, ignored -> new ArrayList<>()).add(seed);
        }
        boolean[] available = new boolean[this.keys.size()];
        boolean[] produced = new boolean[this.keys.size()];
        boolean[] hasProducer = new boolean[this.keys.size()];
        for (Map<Integer, BigInteger> output : outputs.values()) {
            for (int row : output.keySet()) hasProducer[row] = true;
        }
        for (int row = 0; row < available.length; row++) {
            available[row] = this.infiniteSupply[row] || stockLimit(row).signum() > 0 || !hasProducer[row];
        }
        for (int round = 1; ; round += 2) {
            boolean progress;
            do {
                progress = false;
                // 普通配方先建立这一层的供种源；每种配方的批次数量由完整整数模型决定。
                for (int col = 0; col < variables; col++) {
                    if (rounds[col] >= 0 || seedsByColumn.containsKey(col)) continue;
                    if (!inputsReachable(col, available)) continue;
                    rounds[col] = round;
                    progress = true;
                    for (int output : outputs.get(col).keySet()) {
                        available[output] = true;
                        produced[output] = true;
                    }
                }
            } while (progress);
            List<Integer> seedWave = new ArrayList<>();
            for (int col = 0; col < variables; col++) {
                List<SeedActivation> seeds = seedsByColumn.get(col);
                if (rounds[col] >= 0 || seeds == null || !inputsReachable(col, available)) continue;
                boolean ready = true;
                for (SeedActivation seed : seeds) {
                    if (!produced[seed.resourceRow] && stockLimit(seed.resourceRow).compareTo(seed.amount) < 0) {
                        ready = false;
                        break;
                    }
                }
                if (ready) {
                    rounds[col] = round + 1;
                    seedWave.add(col);
                    progress = true;
                }
            }
            if (!progress) break;
            // Seed 同一波不能互相供种；只有前一波产物可用后，下一轮才继续固定点。
            for (int col : seedWave) {
                for (int output : outputs.get(col).keySet()) {
                    available[output] = true;
                    produced[output] = true;
                }
            }
        }
        return rounds;
    }

    private boolean inputsReachable(int col, boolean[] available) {
        for (Map.Entry<Integer, BigInteger> input : this.columns.get(col).entrySet()) {
            if (input.getValue().signum() < 0 && !available[input.getKey()]) return false;
        }
        return true;
    }

    Map<Integer, Map<Integer, BigInteger>> executionChanges() {
        Map<Integer, Map<Integer, BigInteger>> result = new HashMap<>();
        for (int col = 0; col < this.variables.size(); col++) {
            result.put(col, new TreeMap<>(this.columns.get(col)));
        }
        for (ActivityLink link : this.activityLinks) {
            Map<Integer, BigInteger> net = result.get(link.executionColumn);
            for (Map.Entry<Integer, BigInteger> output : this.columns.get(link.outputColumn).entrySet()) {
                net.merge(output.getKey(), output.getValue(), BigInteger::add);
            }
        }
        return result;
    }

    private Map<Integer, Map<Integer, BigInteger>> executionOutputs() {
        Map<Integer, Map<Integer, BigInteger>> result = executionChanges();
        for (Map<Integer, BigInteger> net : result.values()) {
            net.values().removeIf(amount -> amount.signum() <= 0);
        }
        return result;
    }

    private Map<Integer, Map<Integer, BigInteger>> collectStartableOutputs(
            Map<Integer, Map<Integer, BigInteger>> outputs) {
        Map<Integer, Map<Integer, BigInteger>> result = new HashMap<>();
        for (int col = 0; col < this.variables.size(); col++) {
            if (this.startRounds[col] <= 0) {
                continue;
            }
            for (Map.Entry<Integer, BigInteger> entry : outputs.get(col).entrySet()) {
                if (entry.getValue().signum() > 0) {
                    result.computeIfAbsent(entry.getKey(), ignored -> new TreeMap<>())
                            .put(col, entry.getValue());
                }
            }
        }
        return result;
    }

    BigInteger partialReturn(ActivityLink link, int row) {
        BigInteger returned = this.columns.get(link.outputColumn).get(row);
        BigInteger input = this.columns.get(link.executionColumn).get(row);
        if (input == null || input.add(returned).signum() >= 0 || this.b[row].compareTo(returned) >= 0) {
            return BigInteger.ZERO;
        }
        return returned;
    }

    /** 对同一键，返还多的净消耗活动先做可使所需初始量最小。最后一次返还至少 R 的
     * 活动结束时仍有 R，之后只有返还少于 R 的活动能净消耗这部分余量。 */
    Map<Integer, BigInteger> laterLosses(int row, BigInteger threshold) {
        Map<Integer, BigInteger> returned = new HashMap<>();
        for (ActivityLink link : activityLinks) {
            BigInteger amount = columns.get(link.outputColumn).get(row);
            if (amount != null) returned.put(link.executionColumn, amount);
        }
        Map<Integer, BigInteger> losses = new LinkedHashMap<>();
        for (int col = 0; col < variables.size(); col++) {
            BigInteger input = columns.get(col).get(row);
            if (input == null || input.signum() >= 0) continue;
            BigInteger credit = returned.getOrDefault(col, BigInteger.ZERO);
            BigInteger loss = input.negate().subtract(credit);
            if (loss.signum() > 0 && credit.compareTo(threshold) < 0) losses.put(col, loss);
        }
        return losses;
    }

    private void reserveLastReturns(BigInteger[] sums, BigInteger[] executions) {
        Map<Integer, BigInteger> reserve = new HashMap<>();
        for (ActivityLink link : activityLinks) {
            if (executions[link.executionColumn].signum() == 0) continue;
            for (int row : columns.get(link.outputColumn).keySet()) {
                BigInteger returned = partialReturn(link, row);
                if (returned.signum() == 0) continue;
                BigInteger remaining = returned.subtract(b[row]);
                for (Map.Entry<Integer, BigInteger> loss : laterLosses(row, returned).entrySet()) {
                    remaining = remaining.subtract(loss.getValue().multiply(executions[loss.getKey()]));
                }
                if (remaining.signum() > 0) reserve.merge(row, remaining, BigInteger::max);
            }
        }
        reserve.forEach((row, amount) -> sums[row] = sums[row].subtract(amount));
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
        BigInteger[] seedNeedByRow = null;
        if (!this.seedActivations.isEmpty()) {
            seedNeedByRow = new BigInteger[this.keys.size()];
            BigInteger[] seedNeedMax = new BigInteger[this.keys.size()];
            boolean[] providerRow = new boolean[this.keys.size()];
            Arrays.fill(seedNeedByRow, BigInteger.ZERO);
            Arrays.fill(seedNeedMax, BigInteger.ZERO);
            for (SeedActivation seed : this.seedActivations) {
                if (executions[seed.executionColumn].signum() <= 0) {
                    continue;
                }
                int row = seed.resourceRow;
                // 每个种子只需在它自己的启动轮次前有库存或更早活动供种。
                Map<Integer, BigInteger> providers = sourcesFor(seed);
                BigInteger supply = providerSupply(providers, executions);
                BigInteger need = seed.amount.subtract(supply).max(BigInteger.ZERO);
                boolean covered = stockLimit(row).compareTo(need) >= 0;
                // 非模拟路径必须证明种子真实可启动；模拟路径只把未覆盖部分记入缺料。
                if (!preview && !covered) {
                    throw new ArithmeticException("IM 种子启动资源不足: " + row);
                }
                if (covered) {
                    result[seed.activationColumn] = BigInteger.ONE;
                }
                // 自增活动保留独立种子。完整返还的催化剂只要求峰值，先后顺序由调度器证明。
                if (!isReturnedCatalyst(seed)) {
                    seedNeedByRow[row] = seedNeedByRow[row].add(need);
                }
                seedNeedMax[row] = seedNeedMax[row].max(need);
                providerRow[row] |= !providers.isEmpty();
            }
            for (int row = 0; row < seedNeedByRow.length; row++) {
                seedNeedByRow[row] = providerRow[row] ? seedNeedMax[row] : seedNeedByRow[row].max(seedNeedMax[row]);
            }
        }
        BigInteger[] sums = activities(result);
        if (preview && !activityLinks.isEmpty()) reserveLastReturns(sums, executions);
        for (int row = 0; row < this.keys.size(); row++) {
            if (this.infiniteSupply[row]) {
                continue;
            }
            BigInteger activity = sums[row];
            BigInteger seedNeed = seedNeedByRow == null ? BigInteger.ZERO : seedNeedByRow[row];
            int source = this.sourceCol[row];
            BigInteger limit = source < 0 ? BigInteger.ZERO : this.upper[source];
            if (limit == null) {
                limit = BigInteger.ZERO;
            }
            BigInteger available = this.b[row].subtract(activity).max(seedNeed)
                    .max(BigInteger.ZERO).min(limit);
            // 普通配方产出先抵扣启动种子；库存不足的部分仍显式记缺料。
            BigInteger seedDeficit = seedNeed.subtract(limit).max(BigInteger.ZERO);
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
            if (!row.reverseCoefficients.isEmpty()) {
                verifyCover(row.reverseCoefficients, row.rhs, vector);
            }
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
            if (z.signum() <= 0) {
                continue;
            }
            int row = seed.resourceRow;
            BigInteger supply = providerSupply(sourcesFor(seed), vector);
            int source = this.sourceCol[row];
            BigInteger stock = source < 0 ? BigInteger.ZERO : vector[source];
            if (stock.add(supply).compareTo(seed.amount) < 0) {
                throw new ArithmeticException("IM 种子启动资源不可行: " + row);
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

    /** 首次激活从库存或可启动的普通配方提取一次种子；{@code z≤x} 禁止零执行提取。 */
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

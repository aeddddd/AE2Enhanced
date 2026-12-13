package com.github.aeddddd.ae2enhanced.test.lp;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.craftingapi.ReturnsProvider;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.im.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.im.RecipeMathematics;
import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.im.StableOrder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.JsonToNBT;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 快照驱动的计划测试共享支持(基准测试/回放测试共用):
 * StackRef → AE 物品重建、库存映射、快照样板 mock.
 */
public final class SnapshotPlanSupport {

    private SnapshotPlanSupport() {
    }

    public static IAEItemStack toAe(PlanSnapshot.StackRef ref, Map<String, Item> items) {
        return toAe(ref, items, null);
    }

    /** 重建库存映射(canon 键 → 数量;与 ImCraftingJob 同口径). */
    static Map<IAEItemStack, Long> stockOf(SimulationEnv env) {
        Map<IAEItemStack, Long> stock = new HashMap<>();
        for (IAEItemStack stack : env.networkStorage()) {
            if (stack.getStackSize() > 0) {
                stock.merge(RecursiveCraftingHelper.canon(stack), stack.getStackSize(), Long::sum);
            }
        }
        return stock;
    }

    // ===== 基准矩阵共享口径：库存梯度、种子推导、请求难度排序 =====

    /** 库存梯度；{@code LEAVES} 保留既有"无样板叶 2^4096"兼容语义。 */
    public enum StockMode {
        SNAPSHOT, ZERO, SEED, RANDOM, FULL, LEAVES
    }

    /** 由简到繁的四档梯度；{@code SNAPSHOT} 作为原始基准保留在中间。 */
    public static final List<StockMode> GRADIENT = Collections.unmodifiableList(Arrays.asList(
            StockMode.ZERO, StockMode.SEED, StockMode.RANDOM, StockMode.SNAPSHOT, StockMode.FULL));

    /** FULL 每键的明确大数量（不是无穷大，也不使用 2^4096 冒充全库存）。 */
    public static final BigInteger FULL_STOCK_PER_KEY = BigInteger.ONE.shiftLeft(40);

    /** 解析逗号分隔库存模式；{@code GRADIENT}/{@code ALL} 展开四档梯度。 */
    public static List<StockMode> parseStockModes(String spec) {
        if (spec == null || spec.trim().isEmpty()) {
            return Collections.singletonList(StockMode.SNAPSHOT);
        }
        List<StockMode> modes = new ArrayList<>();
        for (String token : spec.split(",")) {
            String trimmed = token.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if ("GRADIENT".equalsIgnoreCase(trimmed) || "ALL".equalsIgnoreCase(trimmed)) {
                for (StockMode mode : GRADIENT) {
                    if (!modes.contains(mode)) {
                        modes.add(mode);
                    }
                }
                continue;
            }
            StockMode mode;
            try {
                mode = StockMode.valueOf(trimmed.toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("未知库存模式: " + trimmed + "（可选 SNAPSHOT/ZERO/SEED/RANDOM/FULL/LEAVES/GRADIENT）");
            }
            if (!modes.contains(mode)) {
                modes.add(mode);
            }
        }
        if (modes.isEmpty()) {
            throw new IllegalArgumentException("库存模式列表为空");
        }
        return modes;
    }

    /** 一次库存构造结果；{@code available=false} 时 stock 为空且 reason 给出可审计原因。 */
    public static final class StockSet {
        public final StockMode mode;
        public final boolean available;
        public final Map<IAEItemStack, BigInteger> stock;
        public final String detail;
        public final int knownKeys;

        private StockSet(StockMode mode, boolean available, Map<IAEItemStack, BigInteger> stock,
                String detail, int knownKeys) {
            this.mode = mode;
            this.available = available;
            this.stock = stock;
            this.detail = detail;
            this.knownKeys = knownKeys;
        }

        private static StockSet available(StockMode mode, Map<IAEItemStack, BigInteger> stock,
                String detail, int knownKeys) {
            return new StockSet(mode, true, Collections.unmodifiableMap(stock), detail, knownKeys);
        }

        private static StockSet unavailable(StockMode mode, String detail) {
            return new StockSet(mode, false, Collections.emptyMap(), detail, 0);
        }
    }

    /**
     * 按模式构造规划前库存。
     *
     * <p>返回的 {@code stock} 不可变；生产规划器在求解过程中会就地补充副产物库存，
     * 调用方必须复制一份可变映射传入求解，并保留本快照用于 {@code verifyPartialWitness}。</p>
     *
     * @param graph 已由同一 env 构建的结构图（排名与种子共用，避免重复解析快照）
     */
    public static StockSet stockFor(StockMode mode, PlanSnapshot snapshot, SimulationEnv env,
            NetworkPatternIndex index, SnapshotGraph graph, Map<String, Item> items,
            IAEItemStack root) {
        return stockFor(mode, snapshot, env, index, graph, items, root, null);
    }

    /**
     * 同上；{@code knownKeys} 可跨请求复用以避免反复解析完整快照 NBT
     * （{@code null} 时按本次 root 现算）。传入表只读，不会被修改。
     */
    public static StockSet stockFor(StockMode mode, PlanSnapshot snapshot, SimulationEnv env,
            NetworkPatternIndex index, SnapshotGraph graph, Map<String, Item> items,
            IAEItemStack root, List<IAEItemStack> knownKeys) {
        switch (mode) {
            case SNAPSHOT:
                return StockSet.available(mode, snapshotStock(env), "快照原库存", 0);
            case ZERO:
                return StockSet.available(mode, new LinkedHashMap<>(), "真正全 0（不含任何键）", 0);
            case LEAVES:
                return StockSet.available(mode, leavesStock(snapshot, env, index, items, root, true),
                        "快照库存 + 无样板叶 2^4096", 0);
            case FULL:
                return fullStock(mode, snapshot, items, root, knownKeys);
            case RANDOM:
                return randomStock(mode, snapshot, items, root, knownKeys);
            case SEED:
                return seedStock(mode, graph, index, root);
            default:
                throw new IllegalArgumentException("未处理的库存模式: " + mode);
        }
    }

    private static Map<IAEItemStack, BigInteger> snapshotStock(SimulationEnv env) {
        Map<IAEItemStack, BigInteger> stock = new LinkedHashMap<>();
        for (IAEItemStack stack : env.networkStorage()) {
            if (stack.getStackSize() > 0) {
                stock.merge(RecursiveCraftingHelper.canon(stack), BigInteger.valueOf(stack.getStackSize()),
                        BigInteger::add);
            }
        }
        return stock;
    }

    /** 既有 LEAVES 语义：快照库存 + 无生产者/无发射台/无副产物生产的资源键 2^4096。 */
    static Map<IAEItemStack, BigInteger> leavesStock(PlanSnapshot snapshot, SimulationEnv env,
            NetworkPatternIndex index, Map<String, Item> items, IAEItemStack root, boolean infinite) {
        Map<IAEItemStack, BigInteger> stock = snapshotStock(env);
        if (!infinite) {
            return stock;
        }
        BigInteger unlimited = BigInteger.ONE.shiftLeft(4096);
        NbtItemMap nbtItems = new NbtItemMap();
        addLeafUnlimited(stock, root, index, unlimited);
        addLeafUnlimited(stock, snapshot.stock, index, items, nbtItems, unlimited);
        for (PlanSnapshot.PatternEntry entry : snapshot.patterns) {
            addLeafUnlimited(stock, entry.inputs, index, items, nbtItems, unlimited);
            addLeafUnlimited(stock, entry.outputs, index, items, nbtItems, unlimited);
            addLeafUnlimited(stock, entry.rawSlots, index, items, nbtItems, unlimited);
            if (entry.substitutes != null) {
                for (List<PlanSnapshot.StackRef> refs : entry.substitutes.values()) {
                    addLeafUnlimited(stock, refs, index, items, nbtItems, unlimited);
                }
            }
        }
        return stock;
    }

    private static void addLeafUnlimited(Map<IAEItemStack, BigInteger> stock, List<PlanSnapshot.StackRef> refs,
            NetworkPatternIndex index, Map<String, Item> items, NbtItemMap nbtItems, BigInteger unlimited) {
        if (refs == null) {
            return;
        }
        for (PlanSnapshot.StackRef ref : refs) {
            IAEItemStack key = toAe(ref, items, nbtItems);
            if (key != null) {
                addLeafUnlimited(stock, key, index, unlimited);
            }
        }
    }

    private static void addLeafUnlimited(Map<IAEItemStack, BigInteger> stock, IAEItemStack key,
            NetworkPatternIndex index, BigInteger unlimited) {
        IAEItemStack canon = RecursiveCraftingHelper.canon(key);
        if (!index.canEmit(canon) && index.patternsFor(canon).isEmpty()
                && !index.byproductMapForTest().containsKey(canon)) {
            stock.put(canon, unlimited);
        }
    }

    private static StockSet fullStock(StockMode mode, PlanSnapshot snapshot, Map<String, Item> items,
            IAEItemStack root, List<IAEItemStack> knownKeys) {
        List<IAEItemStack> known = knownKeys != null ? knownKeys : knownResourceKeys(snapshot, items, root);
        Map<IAEItemStack, BigInteger> stock = new LinkedHashMap<>();
        for (IAEItemStack key : known) {
            stock.put(key, FULL_STOCK_PER_KEY);
        }
        return StockSet.available(mode, stock, "全部已知资源键每键=" + FULL_STOCK_PER_KEY, known.size());
    }

    private static StockSet randomStock(StockMode mode, PlanSnapshot snapshot, Map<String, Item> items,
            IAEItemStack root, List<IAEItemStack> knownKeys) {
        long seed = Long.getLong("ae2e.benchRandomSeed", 20260915L);
        List<IAEItemStack> known = knownKeys != null ? knownKeys : knownResourceKeys(snapshot, items, root);
        java.util.Random random = new java.util.Random(seed);
        Map<IAEItemStack, BigInteger> stock = new LinkedHashMap<>();
        for (IAEItemStack key : known) {
            if (random.nextDouble() < 0.5) {
                stock.put(key, BigInteger.valueOf(1L << random.nextInt(11)));
            }
        }
        if (stock.isEmpty() && !known.isEmpty()) {
            stock.put(known.get(0), BigInteger.ONE);
        }
        return StockSet.available(mode, stock,
                "确定性子集 seed=" + seed + " 键=" + stock.size() + "/" + known.size(), known.size());
    }

    private static StockSet seedStock(StockMode mode, SnapshotGraph graph, NetworkPatternIndex index,
            IAEItemStack root) {
        SeedResult seeds = deriveSeeds(graph, index, root);
        if (!seeds.confirmed) {
            return StockSet.unavailable(mode, "种子无法确认: " + seeds.reason);
        }
        Map<IAEItemStack, BigInteger> stock = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : seeds.seeds.entrySet()) {
            stock.put(RecursiveCraftingHelper.canon(entry.getKey()), entry.getValue());
        }
        return StockSet.available(mode, stock, "种子: " + seeds.reason, seeds.seeds.size());
    }

    /** 种子推导结论：{@code confirmed=false} 表示生产者数据不一致或变体无法展开，拒绝该模式。 */
    public static final class SeedResult {
        public final boolean confirmed;
        public final Map<IAEItemStack, BigInteger> seeds;
        public final String reason;

        private SeedResult(boolean confirmed, Map<IAEItemStack, BigInteger> seeds, String reason) {
            this.confirmed = confirmed;
            this.seeds = Collections.unmodifiableMap(seeds);
            this.reason = reason;
        }
    }

    /**
     * 通用种子推导：与 {@code IntegerModelBuilder} 的一次性种子激活同口径。
     *
     * <p>遍历根请求 {@link NetworkPatternIndex#primaryDemandClosure} 中每条样板的每个
     * {@link RecipeMathematics#expandVariants} 变体，用凝聚输入、凝聚输出与返还计算
     * 每个输入键的 {@code gain = produced − input}。{@code gain > 0} 时，该次首激活需要
     * 精确的输入数量；同一 pattern+variant 的同一键只计一次。不同 pattern/variant 的
     * 种子激活彼此隔离，所以同一键的数量按激活求和，而不是取最大值或每 SCC 取一个。
     * emitter 可免费供给的键不进入种子库存。</p>
     *
     * <p>结果是"所有候选路线的首激活种子"，不声称最小，也不保证完成整单目标。
     * 只有配方图与索引的生产者数据不一致（图上被生产、索引却查不到生产者）或变体展开失败时
     * 才拒绝该模式，不用名称规则或外部猜测补种子。</p>
     */
    public static SeedResult deriveSeeds(SnapshotGraph graph, NetworkPatternIndex index, IAEItemStack root) {
        IAEItemStack rootKey = RecursiveCraftingHelper.canon(root);
        SnapshotGraph closure = graph.reachable(root);
        for (IAEItemStack key : closure.adj.keySet()) {
            if (!graph.adj.containsKey(key)) {
                // 根可能是纯原料：reachable 会把它注入闭包，但全局配方图并不生产它。
                continue;
            }
            if (!hasProducer(index, key) && !index.canEmit(key)) {
                return new SeedResult(false, new LinkedHashMap<>(),
                        "键 " + StableOrder.keyOf(key) + " 在配方图上被生产，但索引缺少生产者");
            }
        }
        Map<IAEItemStack, BigInteger> seeds = new LinkedHashMap<>();
        int activations = 0;
        int emitterSkipped = 0;
        Set<ICraftingPatternDetails> closurePatterns = index.primaryDemandClosure(
                Collections.singleton(rootKey));
        for (ICraftingPatternDetails pattern : StableOrder.sortedPatterns(closurePatterns)) {
            List<Map<IAEItemStack, Long>> variants;
            try {
                variants = RecipeMathematics.expandVariants(pattern);
            } catch (ArithmeticException e) {
                return new SeedResult(false, seeds, "样板变体展开失败: " + e.getMessage());
            }
            Map<IAEItemStack, Long> produced = producedPerCraft(pattern);
            for (Map<IAEItemStack, Long> variant : variants) {
                Map<IAEItemStack, Long> inputs;
                try {
                    inputs = RecipeMathematics.condensedInputs(pattern, variant);
                } catch (ArithmeticException e) {
                    return new SeedResult(false, seeds, "样板输入计算失败: " + e.getMessage());
                }
                boolean activation = false;
                for (Map.Entry<IAEItemStack, Long> input : inputs.entrySet()) {
                    BigInteger amount = BigInteger.valueOf(input.getValue());
                    BigInteger gain = BigInteger.valueOf(produced.getOrDefault(input.getKey(), 0L))
                            .subtract(amount);
                    if (gain.signum() <= 0) {
                        continue;
                    }
                    if (index.canEmit(input.getKey())) {
                        emitterSkipped++;
                        continue;
                    }
                    seeds.merge(RecursiveCraftingHelper.canon(input.getKey()), amount, BigInteger::add);
                    activation = true;
                }
                if (activation) {
                    activations++;
                }
            }
        }
        if (seeds.isEmpty()) {
            return new SeedResult(true, new LinkedHashMap<>(),
                    "无首激活种子（候选路线无 gain>0 自输入，或均由发射台免费供给；emitter 跳过="
                            + emitterSkipped + "）");
        }
        return new SeedResult(true, seeds, "首激活种子（所有候选路线求和，非最小、不保证完成目标）：活动="
                + activations + " 键=" + seeds.size() + " emitter跳过=" + emitterSkipped);
    }

    private static boolean hasProducer(NetworkPatternIndex index, IAEItemStack key) {
        return !index.patternsFor(key).isEmpty() || index.byproductMapForTest().containsKey(key);
    }

    private static Map<IAEItemStack, Long> producedPerCraft(ICraftingPatternDetails pattern) {
        Map<IAEItemStack, Long> produced = new LinkedHashMap<>();
        for (IAEItemStack output : pattern.getCondensedOutputs()) {
            if (output != null && output.getStackSize() > 0) {
                produced.merge(RecursiveCraftingHelper.canon(output), output.getStackSize(), Long::sum);
            }
        }
        for (Map.Entry<IAEItemStack, Long> returned : RecipeMathematics.returnsPerCraft(pattern).entrySet()) {
            if (returned.getValue() != null && returned.getValue() > 0) {
                produced.merge(RecursiveCraftingHelper.canon(returned.getKey()), returned.getValue(), Long::sum);
            }
        }
        return produced;
    }

    /** 全快照出现过的资源键（库存 + 样板输入/输出/返还/替代 + 根），按 StableOrder 升序。 */
    static List<IAEItemStack> knownResourceKeys(PlanSnapshot snapshot, Map<String, Item> items,
            IAEItemStack root) {
        NbtItemMap nbtItems = new NbtItemMap();
        Map<IAEItemStack, IAEItemStack> unique = new LinkedHashMap<>();
        if (root != null) {
            unique.put(RecursiveCraftingHelper.canon(root), RecursiveCraftingHelper.canon(root));
        }
        for (PlanSnapshot.StackRef ref : SnapshotGraph.references(snapshot, false)) {
            IAEItemStack stack = toAe(ref, items, nbtItems);
            if (stack != null) {
                unique.put(RecursiveCraftingHelper.canon(stack), RecursiveCraftingHelper.canon(stack));
            }
        }
        return StableOrder.sortedKeys(unique.keySet());
    }

    public static List<RankedRequest> sampleRequests(PlanSnapshot snapshot, SimulationEnv env,
            Map<String, Item> items, int limit) {
        return rankRequests(snapshot, SnapshotGraph.analyze(env), items, limit, true);
    }

    /** 请求难度排序结果：上游闭包键数 → 闭包内部边数 → 根键 SCC 大小 → StableOrder 键。 */
    public static final class RankedRequest {
        public final PlanSnapshot.StackRef ref;
        public final String key;
        public final int closureKeys;
        public final long closureEdges;
        public final int sccSize;
        public final boolean root;

        private RankedRequest(PlanSnapshot.StackRef ref, String key, SnapshotGraph.ClosureStats stats,
                boolean root) {
            this.ref = ref;
            this.key = key;
            this.closureKeys = stats.keys;
            this.closureEdges = stats.edges;
            this.sccSize = stats.sccSize;
            this.root = root;
        }

        public String complexityText() {
            return "keys=" + this.closureKeys + " edges=" + this.closureEdges + " scc=" + this.sccSize
                    + (this.root ? " 根终点" : "");
        }
    }

    private static final Comparator<RankedRequest> COMPLEXITY_ORDER =
            Comparator.comparingInt((RankedRequest request) -> request.closureKeys)
                    .thenComparingLong(request -> request.closureEdges)
                    .thenComparingInt(request -> request.sccSize)
                    .thenComparing(request -> request.key);

    /**
     * 全快照可请求主产物按通用结构复杂度升序排列。
     *
     * <p>候选只取每条样板的 {@code outputs[0]}（与 {@link SnapshotPattern} 的
     * {@code getPrimaryOutput()} 同口径），不按物品名或快照下标指定难易；
     * 平局由 {@link StableOrder#keyOf} 决定。根请求始终作为复杂终点追加在末尾，
     * {@code limit} 只限制排序池数量，不影响根终点是否出现。</p>
     */
    public static List<RankedRequest> rankRequests(PlanSnapshot snapshot, SnapshotGraph graph,
            Map<String, Item> items, int limit) {
        return rankRequests(snapshot, graph, items, limit, false);
    }

    /** {@code span=true} 时从完整排序等距取样，避免小 limit 只覆盖最简单的一端。 */
    public static List<RankedRequest> rankRequests(PlanSnapshot snapshot, SnapshotGraph graph,
            Map<String, Item> items, int limit, boolean span) {
        NbtItemMap nbtItems = new NbtItemMap();
        Map<String, RankedRequest> unique = new LinkedHashMap<>();
        for (PlanSnapshot.PatternEntry entry : snapshot.patterns) {
            List<PlanSnapshot.StackRef> outputs = entry.outputs;
            if (outputs == null || outputs.isEmpty()) {
                continue;
            }
            addRanked(unique, outputs.get(0), graph, items, nbtItems);
        }
        List<RankedRequest> ranked = new ArrayList<>(unique.values());
        ranked.sort(COMPLEXITY_ORDER);
        RankedRequest rootRequest = null;
        if (snapshot.root != null) {
            IAEItemStack rootStack = toAe(snapshot.root, items, nbtItems);
            if (rootStack != null) {
                IAEItemStack rootKey = RecursiveCraftingHelper.canon(rootStack);
                String key = StableOrder.keyOf(rootKey);
                ranked.removeIf(request -> request.key.equals(key));
                rootRequest = new RankedRequest(snapshot.root, key, graph.closureStats(rootKey), true);
            }
        }
        if (limit >= 0 && ranked.size() > limit) {
            if (!span || limit <= 1) {
                ranked = new ArrayList<>(ranked.subList(0, limit));
            } else {
                List<RankedRequest> selected = new ArrayList<>(limit);
                for (int index = 0; index < limit; index++) {
                    int source = (int) ((long) index * (ranked.size() - 1) / (limit - 1));
                    selected.add(ranked.get(source));
                }
                ranked = selected;
            }
        }
        if (rootRequest != null) {
            ranked.add(rootRequest);
        }
        return ranked;
    }

    private static void addRanked(Map<String, RankedRequest> unique, PlanSnapshot.StackRef ref,
            SnapshotGraph graph, Map<String, Item> items, NbtItemMap nbtItems) {
        if (ref == null) {
            return;
        }
        IAEItemStack stack = toAe(ref, items, nbtItems);
        if (stack == null) {
            return;
        }
        IAEItemStack key = RecursiveCraftingHelper.canon(stack);
        String keyString = StableOrder.keyOf(key);
        if (unique.containsKey(keyString)) {
            return;
        }
        unique.put(keyString, new RankedRequest(ref, keyString, graph.closureStats(key), false));
    }

    /** 快照样板的稳定内容签名(与 {@link SnapshotPattern} 一致)，用于把快照下标绑定到真实样板对象。 */
    public static String patternSignature(PlanSnapshot.PatternEntry entry, Map<String, Item> items) {
        return StableOrder.signatureOf(new SnapshotPattern(entry, items));
    }

    /** StackRef → AE 物品；NBT map 按完整身份复用共享栈，不改变资源等值。 */
    static IAEItemStack toAe(PlanSnapshot.StackRef ref, Map<String, Item> items, NbtItemMap nbtItems) {
        if (ref == null || ref.id == null) {
            return null;
        }
        Item item = items.computeIfAbsent(ref.id, id -> {
            Item it = new Item();
            it.setRegistryName(new ResourceLocation(id));
            return it;
        });
        NBTTagCompound nbt = ref.nbt == null || ref.nbt.isEmpty() ? null
                : nbtItems == null ? NbtItemMap.parse(ref) : nbtItems.get(ref);
        int count = ref.count > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) Math.max(1, ref.count);
        ItemStack definition = new ItemStack(item, count, ref.meta);
        definition.setTagCompound(nbt);
        IAEItemStack ae = nbtItems == null ? newIndependentStack(definition) : nbtItems.stack(ref, definition);
        if (ae == null) {
            return null;
        }
        IAEItemStack canon = ae.copy();
        canon.setStackSize(Math.max(1, ref.count > Integer.MAX_VALUE ? Integer.MAX_VALUE : ref.count));
        return canon;
    }

    /** AE 注册表只按 32 位哈希取共享栈；快照包含大量 dummy Item，必须避免碰撞混键。 */
    private static IAEItemStack newIndependentStack(ItemStack definition) {
        return IndependentStackConstructors.newStack(definition);
    }

    public static SimulationEnv envOf(PlanSnapshot snap, Map<String, Item> items) {
        return envOf(snap, items, new NbtItemMap());
    }

    /** 由快照构建等价模拟环境；nbtItems 为 null 时用于测量逐引用解析基线。 */
    static SimulationEnv envOf(PlanSnapshot snap, Map<String, Item> items, NbtItemMap nbtItems) {
        SimulationEnv env = new SimulationEnv();
        for (PlanSnapshot.StackRef ref : snap.stock) {
            IAEItemStack stack = toAe(ref, items, nbtItems);
            if (stack != null && ref.count > 0) {
                IAEItemStack s = stack.copy();
                s.setStackSize(ref.count);
                env.addStoredItem(s);
            }
        }
        for (PlanSnapshot.PatternEntry entry : snap.patterns) {
            env.addPattern(new SnapshotPattern(entry, items, nbtItems));
        }
        return env;
    }

    /** SNBT 解析缓存 + 完整物品身份共享栈；原始串只用于精确分桶，不用哈希碰撞代替等值。 */
    static final class NbtItemMap {
        private final boolean cache;
        private final Map<String, NBTTagCompound> tags = new HashMap<>();
        private final Map<StackKey, IAEItemStack> stacks = new HashMap<>();
        long requests;
        long hits;
        long parses;
        long stackHits;
        long stackCreations;

        NbtItemMap() {
            this(true);
        }

        NbtItemMap(boolean cache) {
            this.cache = cache;
        }

        private static NBTTagCompound parse(PlanSnapshot.StackRef ref) {
            try {
                return JsonToNBT.getTagFromJson(ref.nbt);
            } catch (Exception e) {
                throw new IllegalArgumentException("快照 NBT 解析失败: " + ref.id, e);
            }
        }

        NBTTagCompound get(PlanSnapshot.StackRef ref) {
            if (ref.nbt == null || ref.nbt.isEmpty()) {
                return null;
            }
            this.requests++;
            NBTTagCompound cached = this.cache ? this.tags.get(ref.nbt) : null;
            if (cached != null) {
                this.hits++;
                return cached;
            }
            NBTTagCompound parsed = parse(ref);
            this.parses++;
            if (this.cache) {
                this.tags.put(ref.nbt, parsed);
            }
            return parsed;
        }

        IAEItemStack stack(PlanSnapshot.StackRef ref, ItemStack definition) {
            if (!this.cache) {
                this.stackCreations++;
                return newIndependentStack(definition);
            }
            StackKey key = new StackKey(definition.getItem(), ref.meta, ref.nbt);
            IAEItemStack cached = this.stacks.get(key);
            if (cached != null) {
                this.stackHits++;
                return cached.copy();
            }
            IAEItemStack created = newIndependentStack(definition);
            this.stackCreations++;
            this.stacks.put(key, created);
            return created.copy();
        }

        int size() {
            return this.tags.size();
        }

        int stackSize() {
            return this.stacks.size();
        }

        private static final class StackKey {
            final Item item;
            final int meta;
            final String nbt;

            StackKey(Item item, int meta, String nbt) {
                this.item = item;
                this.meta = meta;
                this.nbt = nbt;
            }

            @Override
            public int hashCode() {
                return java.util.Objects.hash(System.identityHashCode(this.item), this.meta, this.nbt);
            }

            @Override
            public boolean equals(Object other) {
                if (!(other instanceof StackKey)) {
                    return false;
                }
                StackKey that = (StackKey) other;
                return this.item == that.item && this.meta == that.meta
                        && java.util.Objects.equals(this.nbt, that.nbt);
            }
        }
    }

    private static final class IndependentStackConstructors {
        static final java.lang.reflect.Constructor<?> shared;
        static final java.lang.reflect.Constructor<?> stack;

        static {
            try {
                Class<?> sharedType = Class.forName("appeng.util.item.AESharedItemStack");
                shared = sharedType.getDeclaredConstructor(ItemStack.class);
                stack = AEItemStack.class.getDeclaredConstructor(sharedType, long.class);
                shared.setAccessible(true);
                stack.setAccessible(true);
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        static IAEItemStack newStack(ItemStack definition) {
            try {
                ItemStack copy = definition.copy();
                copy.setCount(1);
                Object sharedStack = shared.newInstance(copy);
                return (IAEItemStack) stack.newInstance(sharedStack, (long) definition.getCount());
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("无法建立独立 AE 快照栈", e);
            }
        }
    }

    /** 快照样板 → 等价 mock ICraftingPatternDetails(按采集面逐字段还原). */
    static final class SnapshotPattern implements ICraftingPatternDetails, ReturnsProvider {
        private final IAEItemStack[] inputs;
        private final IAEItemStack[] outputs;
        private final boolean craftable;
        private final boolean canSubstitute;
        private final int priority;
        private final IAEItemStack[] rawSlots;
        private final Map<Integer, List<IAEItemStack>> substitutes;
        private final Map<IAEItemStack, Long> returns;

        SnapshotPattern(PlanSnapshot.PatternEntry e, Map<String, Item> items) {
            this(e, items, new NbtItemMap());
        }

        SnapshotPattern(PlanSnapshot.PatternEntry e, Map<String, Item> items, NbtItemMap nbtItems) {
            this.inputs = toArray(e.inputs, items, nbtItems);
            this.outputs = toArray(e.outputs, items, nbtItems);
            this.craftable = e.craftable;
            this.canSubstitute = e.canSubstitute;
            this.priority = e.priority;
            this.rawSlots = e.rawSlots == null ? null : toArray(e.rawSlots, items, nbtItems);
            this.substitutes = new HashMap<>();
            if (e.substitutes != null) {
                for (Map.Entry<Integer, List<PlanSnapshot.StackRef>> en : e.substitutes.entrySet()) {
                    List<IAEItemStack> cands = new ArrayList<>();
                    for (PlanSnapshot.StackRef ref : en.getValue()) {
                        IAEItemStack ae = toAe(ref, items, nbtItems);
                        if (ae != null) {
                            cands.add(ae);
                        }
                    }
                    if (!cands.isEmpty()) {
                        this.substitutes.put(en.getKey(), cands);
                    }
                }
            }
            this.returns = new java.util.LinkedHashMap<>();
            if (e.returns != null) {
                for (PlanSnapshot.StackRef ref : e.returns) {
                    IAEItemStack ae = toAe(ref, items, nbtItems);
                    if (ae != null && ref.count > 0) {
                        this.returns.merge(RecursiveCraftingHelper.canon(ae), ref.count, Long::sum);
                    }
                }
            }
        }

        @Override
        public Map<IAEItemStack, Long> returnsPerCraft() {
            return java.util.Collections.unmodifiableMap(this.returns);
        }

        private static IAEItemStack[] toArray(List<PlanSnapshot.StackRef> refs, Map<String, Item> items,
                NbtItemMap nbtItems) {
            List<IAEItemStack> list = new ArrayList<>();
            for (PlanSnapshot.StackRef ref : refs) {
                IAEItemStack ae = toAe(ref, items, nbtItems);
                if (ae != null) {
                    list.add(ae);
                }
            }
            return list.toArray(new IAEItemStack[0]);
        }

        @Override
        public ItemStack getPattern() {
            return new ItemStack(net.minecraft.init.Items.PAPER);
        }

        @Override
        public boolean isValidItemForSlot(int slot, ItemStack stack, World world) {
            return true;
        }

        @Override
        public boolean isCraftable() {
            return this.craftable;
        }

        @Override
        public IAEItemStack[] getInputs() {
            return (this.rawSlots != null ? this.rawSlots : this.inputs).clone();
        }

        @Override
        public IAEItemStack[] getCondensedInputs() {
            return this.inputs.clone();
        }

        @Override
        public IAEItemStack[] getCondensedOutputs() {
            return this.outputs.clone();
        }

        @Override
        public IAEItemStack[] getOutputs() {
            return this.outputs.clone();
        }

        @Override
        public boolean canSubstitute() {
            return this.canSubstitute;
        }

        @Override
        public List<IAEItemStack> getSubstituteInputs(int slot) {
            return this.substitutes.getOrDefault(slot, java.util.Collections.emptyList());
        }

        @Override
        public ItemStack getOutput(net.minecraft.inventory.InventoryCrafting ic, World w) {
            return ItemStack.EMPTY;
        }

        @Override
        public int getPriority() {
            return this.priority;
        }

        @Override
        public void setPriority(int p) {
        }
    }
}

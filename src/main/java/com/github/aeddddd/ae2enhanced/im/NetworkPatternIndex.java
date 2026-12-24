package com.github.aeddddd.ae2enhanced.im;

import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.LogManager;
import appeng.api.networking.crafting.ICraftingGrid;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.craftingapi.CraftingGridAccess;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

import javax.annotation.Nullable;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 网络样板索引（按 CraftingGridCache 实例缓存，recalculateCraftingPatterns 后失效重建）.
 * <p>维护三类倒排：主输出键的快照查询（{@link #patternsFor}）、副产物生产者倒排、
 * 消费者倒排；并以 输出键 → 输入键 的键图做 Tarjan SCC 划分，作为 IM 计划器
 * 求解单元划分与成环判定（{@link #isCycleStep}）的基础.</p>
 * <p>构建与查询在线程池线程上并发执行：构建由 MixinCraftingGridCache 同步惰性触发,
 * memo 使用并发容器；键图数据构建后不可变.</p>
 */
public final class NetworkPatternIndex {
    private static final Logger LOGGER = LogManager.getLogger("ae2enhanced.im");


    /** canon 输出键 → 以它为非主索引输出的样板. */
    private final Map<IAEItemStack, List<ICraftingPatternDetails>> byproduct;
    /** canon 输入键 → 消费它的全部样板（单元独占原料判定:消费者是否同属一个求解单元）. */
    private final Map<IAEItemStack, List<ICraftingPatternDetails>> consumers;
    /** canon 键 → 全角色 SCC 编号，只用于图分析。 */
    private final Map<IAEItemStack, Integer> sccId;
    /** canon 键 → 可请求主产物 SCC 编号，只用于需求传播。 */
    private final Map<IAEItemStack, Integer> requestSccId;
    private final Map<ICraftingPatternDetails, Boolean> cycleStepMemo = new ConcurrentHashMap<>();
    private final Map<ICraftingPatternDetails, List<IAEItemStack>> inputSnapshot;
    private final Map<ICraftingPatternDetails, WeightEdges> weightsByPattern = new IdentityHashMap<>();
    /** 可请求单元缓存。 */
    private volatile RecipeUnitPartition requestUnitPartitionMemo;
    private volatile IntegerCraftingPlanner.Closure lastClosure;

    /** 包含备选投入、同单元副产物和原料；库存只按此集合过滤，仍由原始库存快照定量。 */
    public Set<IAEItemStack> requestKeys(IAEItemStack root, SearchBudget budget) throws InterruptedException {
        IntegerCraftingPlanner.Closure closure = requestClosure(RecursiveCraftingHelper.canon(root), budget);
        Set<IAEItemStack> keys = new HashSet<>();
        for (List<IAEItemStack> members : closure.unitKeys.values()) keys.addAll(members);
        return keys;
    }

    IntegerCraftingPlanner.Closure requestClosure(IAEItemStack root, SearchBudget budget) throws InterruptedException {
        IntegerCraftingPlanner.Closure current = this.lastClosure;
        if (current == null || !current.root.equals(root)) {
            current = IntegerCraftingPlanner.closure(this, root, requestPartition(), budget);
            this.lastClosure = current;
        }
        return current;
    }

    /** 构建时的一致性样板快照(canon 键 → 主索引样板表),求解期 patternsFor 用. */
    private final Map<IAEItemStack, List<ICraftingPatternDetails>> patternSnapshot;
    /** 发射台判定回调(快照口径,不受 recalc 重建空窗影响). */
    private final CraftingGridAccess access;

    private NetworkPatternIndex(Map<IAEItemStack, List<ICraftingPatternDetails>> byproduct,
            Map<IAEItemStack, List<ICraftingPatternDetails>> consumers,
            Map<IAEItemStack, Integer> sccId, Map<IAEItemStack, Integer> requestSccId,
            Map<IAEItemStack, List<ICraftingPatternDetails>> patternSnapshot,
            Map<ICraftingPatternDetails, List<IAEItemStack>> inputSnapshot, CraftingGridAccess access) {
        this.inputSnapshot = inputSnapshot;
        for (Map.Entry<ICraftingPatternDetails, List<IAEItemStack>> e : inputSnapshot.entrySet()) {
            List<ResourceKey> outputs = new ArrayList<>(), inputs = new ArrayList<>();
            IAEItemStack[] out = e.getKey().getCondensedOutputs();
            if (out != null) {
                for (IAEItemStack key : out) {
                    ResourceKey item = ResourceKey.from(key);
                    if (item != null) outputs.add(item);
                }
            }
            for (IAEItemStack key : e.getValue()) {
                ResourceKey item = ResourceKey.from(key);
                if (item != null) inputs.add(item);
            }
            weightsByPattern.put(e.getKey(), new WeightEdges(outputs, inputs));
        }
        this.byproduct = byproduct;
        this.consumers = consumers;
        this.sccId = sccId;
        this.requestSccId = requestSccId;
        this.patternSnapshot = patternSnapshot;
        this.access = access;
    }

    /**
     * 取网络的缓存索引（惰性构建）;非本模组缓存实现（如单元测试模拟网格）返回 null,
     * 调用方应回退到逐次扫描.
     */
    @Nullable
    public static NetworkPatternIndex of(ICraftingGrid cc) {
        if (cc instanceof CraftingGridAccess) {
            return (NetworkPatternIndex) ((CraftingGridAccess) cc).ae2enhanced$patternIndex();
        }
        return null;
    }

    /**
     * 全量构建（由 MixinCraftingGridCache 在同步块内调用）.
     * <p>并发约定：craftableItems 是就地 clear+重建的无锁 fastutil map（服务器线程持有）,
     * 重建空窗期任何活读都无法区分空窗与真空网络.故数据源只能是 recalc TAIL
     * （服务器线程、重建刚完成）固化的一致性快照,见
     * {@link CraftingGridAccess#ae2enhanced$craftableSnapshot()}.</p>
     */
    public static NetworkPatternIndex build(ICraftingGrid cc) {
        CraftingGridAccess access = (CraftingGridAccess) cc;
        // 快照在重建完成点固化,无竞态;空窗期可能读到的部分/空视图被排除在外
        return buildFromSnapshot(access.ae2enhanced$craftableSnapshot(), access);
    }

    /** 由一致性快照构建索引(快照:canon 键 → 该键主索引样板表). */
    private static NetworkPatternIndex buildFromSnapshot(
            Map<IAEItemStack, List<ICraftingPatternDetails>> snapshot, CraftingGridAccess access) {
        Map<IAEItemStack, Set<ICraftingPatternDetails>> byproductSets = new HashMap<>();
        Map<IAEItemStack, Set<ICraftingPatternDetails>> consumerSets = new HashMap<>();
        Map<IAEItemStack, Set<IAEItemStack>> adj = new LinkedHashMap<>();
        Map<IAEItemStack, Set<IAEItemStack>> requestAdj = new LinkedHashMap<>();
        Map<ICraftingPatternDetails, List<IAEItemStack>> inputsByPattern = new IdentityHashMap<>();
        for (Map.Entry<IAEItemStack, List<ICraftingPatternDetails>> snapshotEntry
                : StableOrder.sortedEntries(snapshot)) {
            IAEItemStack craftableKey = snapshotEntry.getKey();
            for (ICraftingPatternDetails pattern : snapshotEntry.getValue()) {
                List<IAEItemStack> outputs = graphOutputs(pattern);
                if (!inputsByPattern.containsKey(pattern)) {
                    List<IAEItemStack> inputs = Collections.unmodifiableList(graphInputs(pattern));
                    inputsByPattern.put(pattern, inputs);
                    for (IAEItemStack output : outputs) {
                        Set<IAEItemStack> targets = adj.computeIfAbsent(output, k -> new LinkedHashSet<>());
                        targets.addAll(inputs);
                    }
                    for (IAEItemStack input : inputs) {
                        consumerSets.computeIfAbsent(input,
                                k -> Collections.newSetFromMap(new IdentityHashMap<>())).add(pattern);
                    }
                }
                IAEItemStack primary = pattern.getPrimaryOutput();
                if (primary != null) {
                    requestAdj.computeIfAbsent(RecursiveCraftingHelper.canon(primary),
                            ignored -> new LinkedHashSet<>()).addAll(inputsByPattern.get(pattern));
                }
                for (IAEItemStack outKey : outputs) {
                    if (outKey.equals(craftableKey)) {
                        continue;
                    }
                    byproductSets.computeIfAbsent(outKey,
                            k -> Collections.newSetFromMap(new IdentityHashMap<>())).add(pattern);
                }
            }
        }
        Map<IAEItemStack, Set<IAEItemStack>> orderedAdj = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, Set<IAEItemStack>> entry : adj.entrySet()) {
            orderedAdj.put(entry.getKey(),
                    new LinkedHashSet<>(StableOrder.sortedKeys(entry.getValue())));
        }
        Map<IAEItemStack, Set<IAEItemStack>> orderedRequestAdj = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, Set<IAEItemStack>> entry : requestAdj.entrySet()) {
            orderedRequestAdj.put(entry.getKey(),
                    new LinkedHashSet<>(StableOrder.sortedKeys(entry.getValue())));
        }
        Map<IAEItemStack, List<ICraftingPatternDetails>> byproduct = new HashMap<>();
        for (Map.Entry<IAEItemStack, Set<ICraftingPatternDetails>> entry : byproductSets.entrySet()) {
            List<ICraftingPatternDetails> list = StableOrder.sortedPatterns(entry.getValue());
            byproduct.put(entry.getKey(), Collections.unmodifiableList(list));
        }
        Map<IAEItemStack, List<ICraftingPatternDetails>> consumers = new HashMap<>();
        for (Map.Entry<IAEItemStack, Set<ICraftingPatternDetails>> entry : consumerSets.entrySet()) {
            List<ICraftingPatternDetails> list = StableOrder.sortedPatterns(entry.getValue());
            consumers.put(entry.getKey(), Collections.unmodifiableList(list));
        }
        assertNoSignatureTies(snapshot);
        return new NetworkPatternIndex(byproduct, consumers, tarjanScc(orderedAdj), tarjanScc(orderedRequestAdj),
                snapshot, inputsByPattern, access);
    }

    // 只缓存本索引样板的完整资源身份；不含库存、数量或优先级。
    static final class WeightEdges {
        final List<ResourceKey> outputs, inputs;

        WeightEdges(List<ResourceKey> outputs, List<ResourceKey> inputs) {
            this.outputs = Collections.unmodifiableList(outputs);
            this.inputs = Collections.unmodifiableList(inputs);
        }
    }

    WeightEdges edgesFor(ICraftingPatternDetails pattern) {
        return weightsByPattern.get(pattern);
    }

    List<ICraftingPatternDetails> secondariesOf(IAEItemStack key) {
        return byproduct.getOrDefault(key, Collections.emptyList());
    }

    List<IAEItemStack> inputsFor(ICraftingPatternDetails pattern) {
        return this.inputSnapshot.get(pattern);
    }

    /** 完整配方图的输入：凝聚输入与所有替代候选。 */
    public static List<IAEItemStack> graphInputs(ICraftingPatternDetails pattern) {
        Set<IAEItemStack> keys = new HashSet<>();
        for (IAEItemStack input : pattern.getCondensedInputs()) {
            if (input != null && input.getStackSize() > 0) {
                keys.add(RecursiveCraftingHelper.canon(input));
            }
        }
        keys.addAll(variantCandidateKeysOf(pattern));
        return StableOrder.sortedKeys(keys);
    }

    /** 完整配方图的输出：凝聚输出与返还物。 */
    public static List<IAEItemStack> graphOutputs(ICraftingPatternDetails pattern) {
        Set<IAEItemStack> keys = new HashSet<>();
        for (IAEItemStack output : pattern.getCondensedOutputs()) {
            if (output != null) {
                keys.add(RecursiveCraftingHelper.canon(output));
            }
        }
        keys.addAll(RecipeMathematics.returnsPerCraft(pattern).keySet());
        return StableOrder.sortedKeys(keys);
    }

    private static List<IAEItemStack> variantCandidateKeysOf(ICraftingPatternDetails pattern) {
        if (pattern == null || !pattern.isCraftable() || !pattern.canSubstitute()) {
            return Collections.emptyList();
        }
        Set<IAEItemStack> keys = new HashSet<>();
        IAEItemStack[] slots = pattern.getInputs();
        for (int slot = 0; slot < slots.length; slot++) {
            if (slots[slot] == null || slots[slot].getStackSize() <= 0) {
                continue;
            }
            List<IAEItemStack> substitutes = pattern.getSubstituteInputs(slot);
            if (substitutes == null) {
                continue;
            }
            for (IAEItemStack substitute : substitutes) {
                if (substitute != null) {
                    keys.add(RecursiveCraftingHelper.canon(substitute));
                }
            }
        }
        return StableOrder.sortedKeys(keys);
    }

    /** 同键样板表内是否有同签名并列(门控 {@code -Dae2e.assertOrder=true}). */
    private static final boolean ASSERT_ORDER = Boolean.getBoolean("ae2e.assertOrder");

    /**
     * 门控断言:同键样板表内不得出现同签名并列——并列会让排序退化回输入序,
     * 列序随 JVM 启动漂移(确定性排序的前提被破坏),开发期用本断言显式暴露.
     */
    private static void assertNoSignatureTies(
            Map<IAEItemStack, List<ICraftingPatternDetails>> snapshot) {
        if (!ASSERT_ORDER) {
            return;
        }
        for (Map.Entry<IAEItemStack, List<ICraftingPatternDetails>> entry : snapshot.entrySet()) {
            List<ICraftingPatternDetails> list = entry.getValue();
            if (list == null || list.size() < 2) {
                continue;
            }
            Map<String, ICraftingPatternDetails> bySig = new HashMap<>();
            for (ICraftingPatternDetails pattern : list) {
                String sig = StableOrder.signatureOf(pattern);
                ICraftingPatternDetails prev = bySig.put(sig, pattern);
                if (prev != null && prev != pattern) {
                    String msg = "[AE2E-Order] 同键样板签名并列(排序退化,请检查样板内容/优先级): 键="
                            + entry.getKey() + " 签名=" + sig;
                    LOGGER.warn(msg);
                    throw new IllegalStateException(msg);
                }
            }
        }
    }

    /** 副产物生产者倒排（只读）. */
    public Map<IAEItemStack, List<ICraftingPatternDetails>> byproductMapForTest() {
        return this.byproduct;
    }

    /** 仅用于确定资源归属。副产物索引不能扩展本单的主产物需求闭包。 */
    boolean hasExternalByproduct(IAEItemStack key, Set<ICraftingPatternDetails> eligible,
            Set<ICraftingPatternDetails> localPatterns) {
        for (ICraftingPatternDetails pattern : byproduct.getOrDefault(key, Collections.emptyList())) {
            if (eligible.contains(pattern) && !localPatterns.contains(pattern)) return true;
        }
        return false;
    }

    /**
     * canon 键的主索引样板表(构建时一致性快照,与 getCraftingFor 同语义).
     * 求解期读取一律走此方法——禁止回调 cc.getCraftingFor(recalc 重建空窗竞态).
     */
    public List<ICraftingPatternDetails> patternsFor(IAEItemStack canonKey) {
        return this.patternSnapshot.getOrDefault(canonKey, Collections.emptyList());
    }

    /**
     * 发射台判定快照(与 canEmitFor 同语义,不受 recalc 重建空窗影响).
     * 委托 access 的 volatile 快照:setEmitable 动态增量即时生效.
     */
    public boolean canEmit(IAEItemStack canonKey) {
        return this.access.ae2enhanced$canEmit(canonKey);
    }

    /** 消费某 canon 输入键的全部样板（只读;无消费者返回空表）. */
    public List<ICraftingPatternDetails> consumersOf(IAEItemStack canonKey) {
        return this.consumers.getOrDefault(canonKey, Collections.emptyList());
    }

    /** 保留环键的分量编号，供执行端区分环内回流和单向下游消耗。 */
    public static Map<IAEItemStack, Integer> cyclicComponents(Map<IAEItemStack, Set<IAEItemStack>> edges) {
        Map<IAEItemStack, Integer> components = tarjanScc(edges);
        Map<IAEItemStack, Integer> cyclic = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, Integer> entry : components.entrySet()) {
            IAEItemStack key = entry.getKey();
            // 存在同分量出边等价于可回到自身，包括单点自环。
            for (IAEItemStack next : edges.getOrDefault(key, Collections.emptySet())) {
                if (entry.getValue().equals(components.get(next))) {
                    cyclic.put(key, entry.getValue());
                    break;
                }
            }
        }
        return cyclic;
    }

    /**
     * 迭代 Tarjan SCC（合成线程无大栈保证，递归实现在大网络上会爆栈）.
     * <p>顶点序/邻接遍历序由调用方传入的 canon 有序邻接表决定,故 SCC 编号
     * 跨 JVM 启动确定;返回表按 canon 键升序插入({@link #keyGraphKeys} 的迭代序).</p>
     */
    static Map<IAEItemStack, Integer> tarjanScc(Map<IAEItemStack, Set<IAEItemStack>> adj) {
        Set<IAEItemStack> vertices = new LinkedHashSet<>(adj.keySet());
        for (Set<IAEItemStack> targets : adj.values()) {
            vertices.addAll(targets);
        }
        Map<IAEItemStack, Integer> index = new HashMap<>();
        Map<IAEItemStack, Integer> low = new HashMap<>();
        Map<IAEItemStack, Integer> scc = new HashMap<>();
        ArrayDeque<IAEItemStack> stack = new ArrayDeque<>();
        Set<IAEItemStack> onStack = new HashSet<>();
        int counter = 0;
        int sccCount = 0;
        for (IAEItemStack start : vertices) {
            if (index.containsKey(start)) {
                continue;
            }
            ArrayDeque<IAEItemStack> work = new ArrayDeque<>();
            ArrayDeque<Iterator<IAEItemStack>> iters = new ArrayDeque<>();
            index.put(start, counter);
            low.put(start, counter);
            counter++;
            stack.push(start);
            onStack.add(start);
            work.push(start);
            iters.push(adj.getOrDefault(start, Collections.emptySet()).iterator());
            while (!work.isEmpty()) {
                IAEItemStack v = work.peek();
                Iterator<IAEItemStack> it = iters.peek();
                if (it.hasNext()) {
                    IAEItemStack w = it.next();
                    if (!index.containsKey(w)) {
                        index.put(w, counter);
                        low.put(w, counter);
                        counter++;
                        stack.push(w);
                        onStack.add(w);
                        work.push(w);
                        iters.push(adj.getOrDefault(w, Collections.emptySet()).iterator());
                    } else if (onStack.contains(w)) {
                        low.put(v, Math.min(low.get(v), index.get(w)));
                    }
                } else {
                    work.pop();
                    iters.pop();
                    if (!work.isEmpty()) {
                        IAEItemStack parent = work.peek();
                        low.put(parent, Math.min(low.get(parent), low.get(v)));
                    }
                    if (low.get(v).equals(index.get(v))) {
                        IAEItemStack w;
                        do {
                            w = stack.pop();
                            onStack.remove(w);
                            scc.put(w, sccCount);
                        } while (!w.equals(v));
                        sccCount++;
                    }
                }
            }
        }
        Map<IAEItemStack, Integer> ordered = new LinkedHashMap<>();
        for (IAEItemStack key : StableOrder.sortedKeys(scc.keySet())) {
            ordered.put(key, scc.get(key));
        }
        return ordered;
    }

    /**
     * 样板的替代候选键(P4 单元发现扩边用):{@code canSubstitute && isCraftable} 时,
     * 逐槽取 {@code getSubstituteInputs(slot)} 的 canon 并集(含编码键自身)。
     * <p><b>安全超集</b>:不做 {@code expandVariants} 的槽位可展开性/组合数上限判定,
     * 提供完整的图上候选闭包，不替代 IM 的逐变体变量展开。返回表按 canon 键升序，
     * 缓存于索引(样板集不变)。</p>
     */
    /** 只沿主产物求得的候选样板闭包；副产物和返还不会扩写该集合。 */
    public Set<ICraftingPatternDetails> primaryDemandClosure(Iterable<IAEItemStack> demandedKeys) {
        Set<ICraftingPatternDetails> patterns = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<IAEItemStack> seen = new HashSet<>();
        ArrayDeque<IAEItemStack> pending = new ArrayDeque<>();
        for (IAEItemStack key : demandedKeys) {
            IAEItemStack canon = RecursiveCraftingHelper.canon(key);
            if (seen.add(canon)) {
                pending.add(canon);
            }
        }
        while (!pending.isEmpty()) {
            IAEItemStack key = pending.removeFirst();
            for (ICraftingPatternDetails pattern : patternsFor(key)) {
                if (!patterns.add(pattern)) {
                    continue;
                }
                for (IAEItemStack input : inputsFor(pattern)) {
                    if (seen.add(input)) {
                        pending.add(input);
                    }
                }
            }
        }
        return patterns;
    }

    /** 只沿主产物传播需求的单元划分，副产物和返还不激活样板。 */
    public RecipeUnitPartition requestPartition() {
        RecipeUnitPartition partition = this.requestUnitPartitionMemo;
        if (partition == null) {
            synchronized (this) {
                partition = this.requestUnitPartitionMemo;
                if (partition == null) {
                    partition = RecipeUnitPartition.buildRequest(this);
                    this.requestUnitPartitionMemo = partition;
                }
            }
        }
        return partition;
    }

    /** 键所属 SCC 编号（不在键图中返回 null）;供环枚举的同 SCC 剪枝. */
    @Nullable
    public Integer sccIdOfForTest(IAEItemStack canonKey) {
        return this.sccId.get(canonKey);
    }

    @Nullable
    public Integer requestSccIdOf(IAEItemStack canonKey) {
        return this.requestSccId.get(canonKey);
    }

    /** 键图全部键（只读视图;冷凝分层驱动器构建求解单元时枚举）. */
    public Set<IAEItemStack> keyGraphKeys() {
        return Collections.unmodifiableSet(this.sccId.keySet());
    }

    /**
     * 样板是否成环步骤：某输入键与某输出键处于同一 SCC
     * （输入键可经"被产生"边回到输出键 ⇔ 同 SCC，因本样板自带 输出→输入 边）.
     */
    public boolean isCycleStep(ICraftingPatternDetails pattern) {
        Boolean memo = this.cycleStepMemo.get(pattern);
        if (memo != null) {
            return memo;
        }
        boolean result = this.computeIsCycleStep(pattern);
        this.cycleStepMemo.put(pattern, result);
        return result;
    }

    /** SCC 分量的全部键（只读;不存在返回空表）;供 IM 模型构建器按分量收集键. */
    /** detector 判定 memo:键为 canon(请求物);结果仅依赖样板集,随索引一并失效.
     * 当前无写入方,保留供未来路由层复用 */
    private boolean computeIsCycleStep(ICraftingPatternDetails pattern) {
        for (IAEItemStack input : graphInputs(pattern)) {
            Integer inId = this.sccId.get(input);
            if (inId == null) {
                continue;
            }
            for (IAEItemStack output : graphOutputs(pattern)) {
                if (inId.equals(this.sccId.get(output))) {
                    return true;
                }
            }
        }
        return false;
    }
}

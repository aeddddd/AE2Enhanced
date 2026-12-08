package com.github.aeddddd.ae2enhanced.test.lp;

import com.github.aeddddd.ae2enhanced.im.NetworkPatternIndex;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.craftingapi.CraftingGridAccess;
import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.im.StableOrder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

import java.io.File;
import java.util.*;

/** 生产索引同口径的结构指标；环秩、SCC 和冷凝深度精确计算，不把 SCC 数冒充简单环数。 */
final class SnapshotGraph {
    final Map<IAEItemStack, Set<IAEItemStack>> adj;
    final Set<IAEItemStack> nodes;
    final List<List<IAEItemStack>> components;
    final Map<IAEItemStack, Integer> componentOf;
    final long edges;
    final int selfLoops;
    final int cyclicComponents;
    final int cycleRank;
    final int maxScc;
    final int maxComponentCycleRank;
    final long cycleWeightedNodes;
    final int condensedDepth;
    final int maxOutDegree;
    final int maxInDegree;

    private SnapshotGraph(Map<IAEItemStack, Set<IAEItemStack>> adj) {
        this.adj = adj;
        this.nodes = new LinkedHashSet<>(adj.keySet());
        for (Set<IAEItemStack> targets : adj.values()) {
            this.nodes.addAll(targets);
        }
        this.components = tarjan(this.nodes, adj);
        this.componentOf = new HashMap<>();
        for (int i = 0; i < this.components.size(); i++) {
            for (IAEItemStack node : this.components.get(i)) {
                this.componentOf.put(node, i);
            }
        }

        long edgeCount = 0;
        int loops = 0;
        int outDegree = 0;
        Map<IAEItemStack, Integer> inDegrees = new HashMap<>();
        int[] componentEdges = new int[this.components.size()];
        for (Map.Entry<IAEItemStack, Set<IAEItemStack>> entry : adj.entrySet()) {
            int from = this.componentOf.get(entry.getKey());
            outDegree = Math.max(outDegree, entry.getValue().size());
            for (IAEItemStack target : entry.getValue()) {
                edgeCount++;
                inDegrees.merge(target, 1, Integer::sum);
                if (entry.getKey().equals(target)) {
                    loops++;
                }
                if (from == this.componentOf.get(target)) {
                    componentEdges[from]++;
                }
            }
        }
        int rank = 0;
        int cyclic = 0;
        int largest = 0;
        int largestRank = 0;
        long weightedNodes = 0;
        int maxIn = 0;
        for (int i = 0; i < this.components.size(); i++) {
            int size = this.components.get(i).size();
            largest = Math.max(largest, size);
            int componentRank = componentEdges[i] - size + 1;
            if (size > 1 || componentRank > 0) {
                cyclic++;
                rank += componentRank;
                largestRank = Math.max(largestRank, componentRank);
                weightedNodes += (long) size * componentRank;
            }
        }
        for (int degree : inDegrees.values()) {
            maxIn = Math.max(maxIn, degree);
        }
        this.edges = edgeCount;
        this.selfLoops = loops;
        this.cyclicComponents = cyclic;
        this.cycleRank = rank;
        this.maxScc = largest;
        this.maxComponentCycleRank = largestRank;
        this.cycleWeightedNodes = weightedNodes;
        this.condensedDepth = condensationDepth(adj, this.components, this.componentOf);
        this.maxOutDegree = outDegree;
        this.maxInDegree = maxIn;
    }

    static SnapshotGraph analyze(SimulationEnv env) {
        CraftingGridAccess access = (CraftingGridAccess) env.craftingGrid();
        Map<IAEItemStack, List<ICraftingPatternDetails>> snapshot = access.ae2enhanced$craftableSnapshot();
        Map<IAEItemStack, Set<IAEItemStack>> adj = new LinkedHashMap<>();
        Set<ICraftingPatternDetails> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Map.Entry<IAEItemStack, List<ICraftingPatternDetails>> entry : StableOrder.sortedEntries(snapshot)) {
            for (ICraftingPatternDetails pattern : entry.getValue()) {
                if (!seen.add(pattern)) {
                    continue;
                }
                for (IAEItemStack output : com.github.aeddddd.ae2enhanced.im.NetworkPatternIndex
                        .graphOutputs(pattern)) {
                    Set<IAEItemStack> targets = adj.computeIfAbsent(output, k -> new LinkedHashSet<>());
                    targets.addAll(com.github.aeddddd.ae2enhanced.im.NetworkPatternIndex
                            .graphInputs(pattern));
                }
            }
        }
        Map<IAEItemStack, Set<IAEItemStack>> ordered = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, Set<IAEItemStack>> entry : adj.entrySet()) {
            ordered.put(entry.getKey(), new LinkedHashSet<>(StableOrder.sortedKeys(entry.getValue())));
        }
        return new SnapshotGraph(ordered);
    }

    static File latestSnapshot() {
        File dir = new File("research/plansnapshot");
        File[] files = dir.isDirectory()
                ? dir.listFiles((d, name) -> name.startsWith("plansnapshot-") && name.endsWith(".json")) : null;
        if (files == null || files.length == 0) {
            return null;
        }
        Arrays.sort(files);
        return files[files.length - 1];
    }

    /** 单次 BFS 的闭包规模；排序请求时避免为每个候选重建诱导子图与 SCC。 */
    static final class ClosureStats {
        final int keys;
        final long edges;
        final int sccSize;

        ClosureStats(int keys, long edges, int sccSize) {
            this.keys = keys;
            this.edges = edges;
            this.sccSize = sccSize;
        }

        @Override
        public String toString() {
            return "keys=" + this.keys + " edges=" + this.edges + " scc=" + this.sccSize;
        }
    }

    /**
     * 根请求上游闭包的键数、闭包内部边数与根键所在全局 SCC 规模。
     * <p>只做一次 BFS 与一次集合内边统计，不构建诱导子图、不重跑 Tarjan；
     * 供请求难度排序使用（与 {@link #reachable} 的图语义一致）。</p>
     */
    ClosureStats closureStats(IAEItemStack root) {
        IAEItemStack rootKey = RecursiveCraftingHelper.canon(root);
        Set<IAEItemStack> visited = new LinkedHashSet<>();
        Deque<IAEItemStack> pending = new ArrayDeque<>();
        visited.add(rootKey);
        pending.addLast(rootKey);
        while (!pending.isEmpty()) {
            IAEItemStack current = pending.removeFirst();
            for (IAEItemStack input : this.adj.getOrDefault(current, Collections.emptySet())) {
                if (visited.add(input)) {
                    pending.addLast(input);
                }
            }
        }
        long edgeCount = 0;
        for (IAEItemStack node : visited) {
            for (IAEItemStack target : this.adj.getOrDefault(node, Collections.emptySet())) {
                if (visited.contains(target)) {
                    edgeCount++;
                }
            }
        }
        return new ClosureStats(visited.size(), edgeCount, sccSizeOf(rootKey));
    }

    /** 键所在全局 SCC 的键数；不在键图中返回 0。 */
    int sccSizeOf(IAEItemStack key) {
        Integer id = this.componentOf.get(RecursiveCraftingHelper.canon(key));
        return id == null ? 0 : this.components.get(id).size();
    }

    /** 根请求的全部潜在生产闭包；不含库存门控，也不宣称全部节点都会进入 LP。 */
    SnapshotGraph reachable(IAEItemStack root) {
        IAEItemStack rootKey = RecursiveCraftingHelper.canon(root);
        Set<IAEItemStack> visited = new LinkedHashSet<>();
        Deque<IAEItemStack> pending = new ArrayDeque<>();
        visited.add(rootKey);
        pending.add(rootKey);
        while (!pending.isEmpty()) {
            IAEItemStack current = pending.removeFirst();
            for (IAEItemStack input : this.adj.getOrDefault(current, Collections.emptySet())) {
                if (visited.add(input)) {
                    pending.addLast(input);
                }
            }
        }
        Map<IAEItemStack, Set<IAEItemStack>> induced = new LinkedHashMap<>();
        for (IAEItemStack node : this.nodes) {
            if (!visited.contains(node)) {
                continue;
            }
            Set<IAEItemStack> targets = new LinkedHashSet<>();
            for (IAEItemStack target : this.adj.getOrDefault(node, Collections.emptySet())) {
                if (visited.contains(target)) {
                    targets.add(target);
                }
            }
            induced.put(node, targets);
        }
        if (!induced.containsKey(rootKey)) {
            induced.put(rootKey, Collections.emptySet());
        }
        return new SnapshotGraph(induced);
    }

    static List<PlanSnapshot.StackRef> references(PlanSnapshot snap, boolean includeRoot) {
        List<PlanSnapshot.StackRef> refs = new ArrayList<>();
        if (includeRoot) {
            refs.add(snap.root);
        }
        refs.addAll(snap.stock);
        for (PlanSnapshot.PatternEntry pattern : snap.patterns) {
            refs.addAll(pattern.inputs);
            refs.addAll(pattern.outputs);
            if (pattern.rawSlots != null) {
                refs.addAll(pattern.rawSlots);
            }
            if (pattern.substitutes != null) {
                for (List<PlanSnapshot.StackRef> substitutes : pattern.substitutes.values()) {
                    refs.addAll(substitutes);
                }
            }
            if (pattern.returns != null) {
                refs.addAll(pattern.returns);
            }
        }
        refs.removeIf(ref -> ref == null);
        return refs;
    }

    /** D2：真实图的环秩集中度，不与合成模型的简单环重叠或 D1 分数混用。 */
    double difficultyD2() {
        return 100.0 * (this.nodes.size() / 10_000.0 + 4.0 * this.condensedDepth / 160.0
                + 16.0 * this.cycleRank / 160.0 + 64.0 * this.maxComponentCycleRank / 9.0) / 85.0;
    }

    private static int condensationDepth(Map<IAEItemStack, Set<IAEItemStack>> adj,
            List<List<IAEItemStack>> components, Map<IAEItemStack, Integer> componentOf) {
        int count = components.size();
        List<Set<Integer>> dag = new ArrayList<>();
        int[] indegree = new int[count];
        for (int i = 0; i < count; i++) {
            dag.add(new TreeSet<>());
        }
        for (Map.Entry<IAEItemStack, Set<IAEItemStack>> entry : adj.entrySet()) {
            int from = componentOf.get(entry.getKey());
            for (IAEItemStack target : entry.getValue()) {
                int to = componentOf.get(target);
                if (from != to && dag.get(from).add(to)) {
                    indegree[to]++;
                }
            }
        }
        Deque<Integer> ready = new ArrayDeque<>();
        int[] depth = new int[count];
        for (int i = 0; i < count; i++) {
            if (indegree[i] == 0) {
                ready.add(i);
                depth[i] = 1;
            }
        }
        int visited = 0;
        int longest = 0;
        while (!ready.isEmpty()) {
            int from = ready.removeFirst();
            visited++;
            longest = Math.max(longest, depth[from]);
            for (int to : dag.get(from)) {
                depth[to] = Math.max(depth[to], depth[from] + 1);
                if (--indegree[to] == 0) {
                    ready.addLast(to);
                }
            }
        }
        if (visited != count) {
            throw new AssertionError("SCC 冷凝图不是 DAG");
        }
        return longest;
    }

    private static List<List<IAEItemStack>> tarjan(Set<IAEItemStack> nodes,
            Map<IAEItemStack, Set<IAEItemStack>> adj) {
        Map<IAEItemStack, Integer> indexes = new HashMap<>();
        Map<IAEItemStack, Integer> low = new HashMap<>();
        Set<IAEItemStack> onStack = new LinkedHashSet<>();
        Deque<IAEItemStack> stack = new ArrayDeque<>();
        List<List<IAEItemStack>> components = new ArrayList<>();
        int counter = 0;
        for (IAEItemStack start : nodes) {
            if (indexes.containsKey(start)) {
                continue;
            }
            Deque<Frame> work = new ArrayDeque<>();
            indexes.put(start, counter);
            low.put(start, counter++);
            stack.push(start);
            onStack.add(start);
            work.push(new Frame(start, adj.getOrDefault(start, Collections.emptySet()).iterator()));
            while (!work.isEmpty()) {
                Frame frame = work.peek();
                if (frame.targets.hasNext()) {
                    IAEItemStack target = frame.targets.next();
                    if (!indexes.containsKey(target)) {
                        indexes.put(target, counter);
                        low.put(target, counter++);
                        stack.push(target);
                        onStack.add(target);
                        work.push(new Frame(target, adj.getOrDefault(target, Collections.emptySet()).iterator()));
                    } else if (onStack.contains(target)) {
                        low.put(frame.node, Math.min(low.get(frame.node), indexes.get(target)));
                    }
                    continue;
                }
                work.pop();
                if (!work.isEmpty()) {
                    IAEItemStack parent = work.peek().node;
                    low.put(parent, Math.min(low.get(parent), low.get(frame.node)));
                }
                if (low.get(frame.node).equals(indexes.get(frame.node))) {
                    List<IAEItemStack> component = new ArrayList<>();
                    IAEItemStack member;
                    do {
                        member = stack.pop();
                        onStack.remove(member);
                        component.add(member);
                    } while (!member.equals(frame.node));
                    components.add(component);
                }
            }
        }
        return components;
    }

    Set<String> largestSccKeys() {
        List<IAEItemStack> largest = Collections.emptyList();
        for (List<IAEItemStack> component : this.components) {
            if (component.size() > largest.size()) {
                largest = component;
            }
        }
        Set<String> keys = new LinkedHashSet<>();
        for (IAEItemStack key : largest) {
            keys.add(StableOrder.keyOf(key));
        }
        return keys;
    }

    List<Integer> componentSizesDescending() {
        List<Integer> sizes = new ArrayList<>();
        for (List<IAEItemStack> component : this.components) {
            sizes.add(component.size());
        }
        sizes.sort(Collections.reverseOrder());
        return sizes;
    }

    String summary() {
        return "nodes=" + this.nodes.size() + " edges=" + this.edges + " components=" + this.components.size()
                + " cyclicComponents=" + this.cyclicComponents + " selfLoops=" + this.selfLoops
                + " cycleRank=" + this.cycleRank + " maxScc=" + this.maxScc
                + " maxComponentCycleRank=" + this.maxComponentCycleRank
                + " cycleWeightedNodes=" + this.cycleWeightedNodes
                + " condensedDepth=" + this.condensedDepth + " maxOutDegree=" + this.maxOutDegree
                + " maxInDegree=" + this.maxInDegree + String.format(java.util.Locale.ROOT, " D2=%.4f", difficultyD2());
    }

    private static final class Frame {
        final IAEItemStack node;
        final Iterator<IAEItemStack> targets;

        Frame(IAEItemStack node, Iterator<IAEItemStack> targets) {
            this.node = node;
            this.targets = targets;
        }
    }
}

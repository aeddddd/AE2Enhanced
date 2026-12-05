package com.github.aeddddd.ae2enhanced.test.lp;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.craftingapi.CraftingGridAccess;
import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import net.minecraft.item.Item;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** 真实快照的结构复杂度、NBT 解析复用和无生产者原料的精确缺料基线。 */
@Tag("benchmark")
public class SnapshotComplexityTest {
    private static File file;
    private static PlanSnapshot snap;

    @BeforeAll
    public static void load() throws Exception {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
        String path = System.getProperty("ae2e.planreplay");
        file = path != null ? new File(path) : SnapshotGraph.latestSnapshot();
        assertTrue(file != null && file.isFile(), "缺少计划快照（当前路径: "
                + (file == null ? "无 -Dae2e.planreplay 且 research/plansnapshot/ 下无 plansnapshot-*.json" : file.getPath())
                + "）；请设置 -Dae2e.planreplay=research/plansnapshot/plansnapshot-20260915-211027.json，"
                + "再运行 ./gradlew test --tests '*SnapshotComplexityTest*' -PtestIncludeTags=benchmark");
        snap = PlanSnapshot.load(file);
    }

    private static void assertSameDigest(List<String> expected, List<String> actual) {
        int common = Math.min(expected.size(), actual.size());
        for (int i = 0; i < common; i++) {
            if (!expected.get(i).equals(actual.get(i))) {
                System.out.println("[SNAPSHOT-DIGEST-DIFF] sizes=" + expected.size() + "/" + actual.size()
                        + " missing=" + differences(expected, actual) + " added=" + differences(actual, expected));
                assertEquals(expected.get(i), actual.get(i), "NBT 缓存摘要首个差异 #" + i);
            }
        }
        assertEquals(expected.size(), actual.size(), "NBT 缓存摘要条目数不同");
    }

    private static List<String> differences(List<String> from, List<String> subtract) {
        Map<String, Integer> counts = new HashMap<>();
        for (String row : subtract) {
            counts.merge(row, 1, Integer::sum);
        }
        List<String> result = new ArrayList<>();
        for (String row : from) {
            Integer count = counts.get(row);
            if (count != null && count > 0) {
                counts.put(row, count - 1);
            } else if (result.size() < 4) {
                result.add(row);
            }
        }
        return result;
    }

    private static Build build(PlanSnapshot snapshot, SnapshotPlanSupport.NbtItemMap nbtItems) {
        Map<String, Item> items = new HashMap<>();
        long start = System.nanoTime();
        SimulationEnv env = SnapshotPlanSupport.envOf(snapshot, items, nbtItems);
        return new Build(env, System.nanoTime() - start);
    }

    private static List<String> digest(SimulationEnv env) {
        List<String> result = new ArrayList<>();
        CraftingGridAccess access = (CraftingGridAccess) env.craftingGrid();
        for (Map.Entry<IAEItemStack, List<ICraftingPatternDetails>> entry
                : access.ae2enhanced$craftableSnapshot().entrySet()) {
            for (ICraftingPatternDetails pattern : entry.getValue()) {
                result.add("P" + StableOrder.signatureOf(pattern));
            }
        }
        Map<String, Long> stock = new HashMap<>();
        for (IAEItemStack stack : env.networkStorage()) {
            String key = stack.getDefinition().getItem().getRegistryName() + "@"
                    + stack.getDefinition().getItemDamage() + "#" + stack.getDefinition().getTagCompound();
            stock.merge(key, stack.getStackSize(), Long::sum);
        }
        for (Map.Entry<String, Long> entry : stock.entrySet()) {
            result.add("S" + entry.getKey() + "=" + entry.getValue());
        }
        Collections.sort(result);
        return result;
    }

    private static double median(long[] values) {
        long[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[sorted.length / 2] / 1e6;
    }

    @Test
    public void complexityAndNbtItemMap() {
        SnapshotPlanSupport.NbtItemMap uncached = new SnapshotPlanSupport.NbtItemMap(false);
        SnapshotPlanSupport.NbtItemMap cached = new SnapshotPlanSupport.NbtItemMap();
        SnapshotPlanSupport.envOf(snap, new HashMap<>());

        long[] plainTimes = new long[3];
        long[] cachedTimes = new long[3];
        Build lastPlain = null;
        Build lastCached = null;
        for (int i = 0; i < 3; i++) {
            if ((i & 1) == 0) {
                lastPlain = build(snap, uncached);
                lastCached = build(snap, cached);
            } else {
                lastCached = build(snap, cached);
                lastPlain = build(snap, uncached);
            }
            plainTimes[i] = lastPlain.nanos;
            cachedTimes[i] = lastCached.nanos;
        }
        assertSameDigest(digest(lastPlain.env), digest(lastCached.env));
        assertEquals(uncached.requests, cached.requests, "两路 NBT 引用数不同");
        assertEquals(uncached.requests, uncached.parses, "禁用缓存基线仍发生了复用");
        assertEquals(cached.requests, cached.parses + cached.hits, "缓存计数不守恒");
        assertEquals(cached.parses, cached.size(), "缓存去重数与解析数不一致");
        assertTrue(cached.hits > 0, "真实快照没有可复用 NBT，需更换基准");

        SnapshotGraph graph = SnapshotGraph.analyze(lastCached.env);
        NetworkPatternIndex index = NetworkPatternIndex.of(lastCached.env.craftingGrid());
        Map<Integer, Integer> actualSizes = new HashMap<>();
        for (IAEItemStack key : index.keyGraphKeys()) {
            actualSizes.merge(index.sccIdOf(key), 1, Integer::sum);
        }
        List<Integer> actual = new ArrayList<>(actualSizes.values());
        actual.sort(Collections.reverseOrder());
        assertEquals(graph.nodes.size(), index.keyGraphKeys().size(), "快照图与生产索引的节点数不同");
        assertEquals(graph.componentSizesDescending(), actual, "快照图与生产索引的 SCC 结构不同");
        com.github.aeddddd.ae2enhanced.specialcrafting.RecipeCycleAnalysis.Summary cycles =
                com.github.aeddddd.ae2enhanced.specialcrafting.RecipeCycleAnalysis.analyze(index);
        assertEquals(graph.nodes.size(), cycles.nodeCount);
        assertEquals(graph.edges, cycles.edgeCount);
        assertEquals(graph.maxScc, cycles.fullLargest);
        assertTrue(cycles.primaryBaseLargest <= cycles.coproductBaseLargest);
        assertTrue(cycles.coproductBaseLargest <= cycles.returnBaseLargest);
        assertTrue(cycles.returnBaseLargest <= cycles.fullLargest);
        assertTrue(cycles.largestScc <= cycles.largestUnit);
        System.out.print(cycles.report(12));

        List<PlanSnapshot.StackRef> refs = SnapshotGraph.references(snap, true);
        Set<String> rawTags = new HashSet<>();
        int nbtRefs = 0;
        int nbtChars = 0;
        int maxNbtChars = 0;
        for (PlanSnapshot.StackRef ref : refs) {
            if (ref.nbt != null && !ref.nbt.isEmpty()) {
                nbtRefs++;
                rawTags.add(ref.nbt);
                nbtChars += ref.nbt.length();
                maxNbtChars = Math.max(maxNbtChars, ref.nbt.length());
            }
        }
        SnapshotGraph rootGraph = graph.reachable(SnapshotPlanSupport.toAe(snap.root, new HashMap<>()));
        System.out.println("[SNAPSHOT-COMPLEXITY] file=" + file.getName() + " " + graph.summary());
        System.out.println("[SNAPSHOT-ROOT-GRAPH] potentialProducerClosure " + rootGraph.summary());
        System.out.println("[SNAPSHOT-NBT-REFS] refs=" + refs.size() + " nbtRefs=" + nbtRefs
                + " plainRefs=" + (refs.size() - nbtRefs) + " rawTags=" + rawTags.size()
                + " chars=" + nbtChars + " maxChars=" + maxNbtChars);
        System.out.printf(java.util.Locale.ROOT,
                "[SNAPSHOT-NBT-MAP] uncachedMedian=%.3fms cachedMedian=%.3fms requests=%d parsed=%d hits=%d unique=%d%n",
                median(plainTimes), median(cachedTimes), cached.requests, cached.parses, cached.hits, cached.size());
    }

    @Test
    public void realSingleStepNbtShortagesAreExact() {
        SimulationEnv env = SnapshotPlanSupport.envOf(snap, new HashMap<>());
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        CraftingGridAccess access = (CraftingGridAccess) env.craftingGrid();
        Chain selected = null;
        int selectedTagLength = -1;
        Set<ICraftingPatternDetails> seen = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (Map.Entry<IAEItemStack, List<ICraftingPatternDetails>> entry
                : access.ae2enhanced$craftableSnapshot().entrySet()) {
            for (ICraftingPatternDetails pattern : entry.getValue()) {
                if (!seen.add(pattern) || pattern.canSubstitute()) {
                    continue;
                }
                IAEItemStack[] inputs = pattern.getCondensedInputs();
                IAEItemStack[] outputs = pattern.getCondensedOutputs();
                if (inputs.length != 1 || outputs.length != 1
                        || inputs[0].getStackSize() != 1 || outputs[0].getStackSize() != 1) {
                    continue;
                }
                IAEItemStack raw = RecursiveCraftingHelper.canon(inputs[0]);
                IAEItemStack root = RecursiveCraftingHelper.canon(outputs[0]);
                if (!raw.hasTagCompound() || index.patternsFor(root).size() != 1
                        || index.byproductMap().containsKey(root) || !index.patternsFor(raw).isEmpty()
                        || index.byproductMap().containsKey(raw) || env.networkStorage().findPrecise(raw) == null) {
                    continue;
                }
                int tagLength = StableOrder.canonicalNbt(raw.getDefinition().getTagCompound()).length();
                if (tagLength > selectedTagLength) {
                    selected = new Chain(root, raw, pattern);
                    selectedTagLength = tagLength;
                }
            }
        }
        assertNotNull(selected, "真实快照需要唯一 1:1 样板及无生产者的 NBT 原料");
        Chain chain = selected;
        String previous = System.getProperty("ae2e.lpSolver");
        System.setProperty("ae2e.lpSolver", "auto");
        try {
            for (int missing : new int[] { 20, 50, 80 }) {
                IAEItemStack rootStored = env.networkStorage().findPrecise(chain.root);
                if (rootStored != null) {
                    rootStored.setStackSize(0);
                }
                IAEItemStack stored = env.networkStorage().findPrecise(chain.raw);
                assertNotNull(stored, "缺料夹具的原料库存消失");
                stored.setStackSize(100L - missing);
                assertEquals(100L - missing, SnapshotPlanSupport.stockOf(env).getOrDefault(chain.raw, -1L),
                        "修改后的原料库存与实际快照不一致");
                IAEItemStack request = chain.root.copy();
                request.setStackSize(100);
                com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob job =
                        (com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob) env.runIm(request);
                assertNotNull(job.resolvedPlan(), "LP 不得静默回退原生计划");
                com.github.aeddddd.ae2enhanced.test.support.PlanView plan =
                        com.github.aeddddd.ae2enhanced.test.support.PlanView.of(job);
                assertEquals(missing, job.resolvedPlan().missing().getOrDefault(chain.raw, 0L),
                        "真实快照 ResolvedPlan 缺料错误: " + StableOrder.keyOf(chain.raw)
                                + " 全部缺料=" + job.resolvedPlan().missing());
                assertTrue(plan.simulation(), "缺料计划必须保持模拟态");
                assertEquals(missing, plan.missingItems().getOrDefault(chain.raw, 0L),
                        "真实快照最终缺料错误: " + plan.missingItems());
                assertEquals(100, plan.patternTimes().getOrDefault(chain.pattern, 0L),
                        "真实快照缺料计划应保留完整 1:1 合成树");
            }
        } finally {
            if (previous == null) {
                System.clearProperty("ae2e.lpSolver");
            } else {
                System.setProperty("ae2e.lpSolver", previous);
            }
        }
        System.out.println("[SNAPSHOT-SHORTAGE] " + StableOrder.keyOf(chain.raw)
                + " missing=20,50,80/100 PASS");
    }

    private static final class Build {
        final SimulationEnv env;
        final long nanos;

        Build(SimulationEnv env, long nanos) {
            this.env = env;
            this.nanos = nanos;
        }
    }

    private static final class Chain {
        final IAEItemStack root;
        final IAEItemStack raw;
        final ICraftingPatternDetails pattern;

        Chain(IAEItemStack root, IAEItemStack raw, ICraftingPatternDetails pattern) {
            this.root = root;
            this.raw = raw;
            this.pattern = pattern;
        }
    }
}

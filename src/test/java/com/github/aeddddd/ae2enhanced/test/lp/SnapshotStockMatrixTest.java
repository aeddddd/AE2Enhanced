package com.github.aeddddd.ae2enhanced.test.lp;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.im.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.im.IntegerCraftingPlanner;
import com.github.aeddddd.ae2enhanced.im.IntegerPlan;
import com.github.aeddddd.ae2enhanced.im.SearchBudget;
import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.im.StableOrder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 基准矩阵共享口径的聚焦测试：库存梯度、种子、NBT、请求排序与 LEAVES 兼容。 */
public class SnapshotStockMatrixTest {

    /** 20260915-211027：保留实际流体 NBT、罐产量、工作台与处理机两种明确返还。 */
    @Test
    void bewitchmentJarCanBeRefilledButCannotStartFromItsOwnFutureReturn() throws Exception {
        for (boolean crafting : new boolean[]{true, false}) {
            PlanSnapshot.StackRef target = ref(crafting ? "bewitchment:pentacle" : "bewitchment:focal_chalk", 1);
            PlanSnapshot.StackRef jar = ref("bewitchment:empty_jar", 1);
            PlanSnapshot.StackRef essence = ref("bewitchment:liquid_witchcraft", 1);
            PlanSnapshot.StackRef fluid = ref("ae2fc:fluid_drop", 1000, "{Fluid:\"liquid_witchcraft\"}");
            PlanSnapshot.StackRef first = ref(crafting ? "thermalfoundation:material" : "minecraft:gold_nugget", crafting ? 4 : 1);
            first.meta = crafting ? 194 : 0;
            PlanSnapshot.StackRef second = ref(crafting ? "minecraft:iron_nugget" : "bewitchment:ritual_chalk", crafting ? 4 : 1);
            PlanSnapshot.PatternEntry use = pattern(Collections.singletonList(target), essence, first, second);
            use.craftable = crafting;
            use.returns = Collections.singletonList(jar);
            PlanSnapshot.PatternEntry fill = pattern(Collections.singletonList(essence), jar, fluid);
            PlanSnapshot.StackRef clay = ref("minecraft:clay_ball", 2);
            PlanSnapshot.StackRef chunk = ref("aoa3:charged_runium_chunk", 1);
            PlanSnapshot.StackRef material = ref("appliedenergistics2:material", 1);
            material.meta = 1;
            PlanSnapshot.PatternEntry make = pattern(Collections.singletonList(ref(jar.id, 4)), clay, chunk, material);
            make.craftable = true;
            PlanSnapshot snap = snapshot(target, Arrays.asList(use, fill, make));
            int n = 100001;
            for (PlanSnapshot.StackRef input : Arrays.asList(first, second, fluid)) {
                PlanSnapshot.StackRef supply = ref(input.id, input.count * n, input.nbt);
                supply.meta = input.meta;
                snap.stock.add(supply);
            }
            Fixture f = new Fixture(snap);
            Map<IAEItemStack, BigInteger> stock = new HashMap<>(SnapshotPlanSupport.stockFor(
                    SnapshotPlanSupport.StockMode.SNAPSHOT, snap, f.env, f.index, null, f.items, f.root()).stock);
            for (int jars : new int[]{0, 1, 0}) {
                IAEItemStack empty = key(jar, f.items);
                stock.put(empty, BigInteger.valueOf(jars));
                boolean noStarter = jars == 0 && !stock.containsKey(key(clay, f.items));
                IntegerPlan plan = IntegerCraftingPlanner.solve(f.index, f.root(), BigInteger.valueOf(n), stock,
                        new SearchBudget(20000, 200000, 1000000, Long.MAX_VALUE));
                assertEquals(!noStarter, plan.materializable(), plan.status + " " + plan.reason + plan.missing);
                if (!noStarter) {
                    assertEquals(BigInteger.valueOf(n), plan.witness.finalStock.get(f.root()));
                    assertEquals(BigInteger.valueOf(jars == 0 ? 4 : 1), plan.witness.finalStock.get(empty));
                }
                for (PlanSnapshot.StackRef raw : make.inputs) stock.put(key(raw, f.items), BigInteger.valueOf(raw.count));
            }
        }
    }

    private static PlanSnapshot.StackRef ref(String id, long count) {
        return ref(id, count, null);
    }

    private static PlanSnapshot.StackRef ref(String id, long count, String nbt) {
        PlanSnapshot.StackRef ref = new PlanSnapshot.StackRef();
        ref.id = id;
        ref.meta = 0;
        ref.count = count;
        ref.nbt = nbt;
        return ref;
    }

    private static PlanSnapshot.PatternEntry pattern(List<PlanSnapshot.StackRef> outputs,
            PlanSnapshot.StackRef... inputs) {
        PlanSnapshot.PatternEntry entry = new PlanSnapshot.PatternEntry();
        entry.outputs.addAll(outputs);
        for (PlanSnapshot.StackRef input : inputs) {
            entry.inputs.add(input);
        }
        return entry;
    }

    private static PlanSnapshot snapshot(PlanSnapshot.StackRef root, List<PlanSnapshot.PatternEntry> patterns) {
        PlanSnapshot snapshot = new PlanSnapshot();
        snapshot.root = root;
        snapshot.patterns.addAll(patterns);
        return snapshot;
    }

    private static IAEItemStack key(PlanSnapshot.StackRef ref, Map<String, net.minecraft.item.Item> items) {
        assertNotNull(ref);
        return RecursiveCraftingHelper.canon(SnapshotPlanSupport.toAe(ref, items));
    }

    private static Map<String, BigInteger> byKey(Map<IAEItemStack, BigInteger> stock) {
        Map<String, BigInteger> result = new TreeMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : stock.entrySet()) {
            result.put(StableOrder.keyOf(entry.getKey()), entry.getValue());
        }
        return result;
    }

    private static IAEItemStack findByKey(Map<IAEItemStack, BigInteger> stock, String key) {
        for (IAEItemStack stack : stock.keySet()) {
            if (StableOrder.keyOf(stack).equals(key)) {
                return stack;
            }
        }
        return null;
    }

    private static final class Fixture {
        final PlanSnapshot snapshot;
        final Map<String, net.minecraft.item.Item> items = new HashMap<>();
        final SimulationEnv env;
        final NetworkPatternIndex index;
        final SnapshotGraph graph;

        Fixture(PlanSnapshot snapshot) {
            this.snapshot = snapshot;
            this.env = SnapshotPlanSupport.envOf(snapshot, this.items);
            this.index = NetworkPatternIndex.of(this.env.craftingGrid());
            this.graph = SnapshotGraph.analyze(this.env);
        }

        IAEItemStack root() {
            return key(this.snapshot.root, this.items);
        }

        SnapshotPlanSupport.StockSet stock(SnapshotPlanSupport.StockMode mode) {
            return SnapshotPlanSupport.stockFor(mode, this.snapshot, this.env, this.index, this.graph,
                    this.items, root());
        }
    }

    @Test
    public void zeroStockIsTrulyEmpty() {
        PlanSnapshot.StackRef raw = ref("test:raw", 1);
        PlanSnapshot.StackRef product = ref("test:product", 1);
        PlanSnapshot.StackRef root = ref("test:root_zero", 1);
        PlanSnapshot snapshot = snapshot(root, java.util.Arrays.asList(
                pattern(java.util.Arrays.asList(product), raw),
                pattern(java.util.Arrays.asList(root), product)));
        snapshot.stock.add(ref("test:raw", 64));
        snapshot.stock.add(ref("test:product", 8));

        Fixture fixture = new Fixture(snapshot);
        SnapshotPlanSupport.StockSet zero = fixture.stock(SnapshotPlanSupport.StockMode.ZERO);
        assertTrue(zero.available);
        assertTrue(zero.stock.isEmpty(), "ZERO 必须是真正的全 0，不得混入快照库存");
        assertEquals(0, zero.knownKeys);
    }

    @Test
    public void seedOnlyContainsLegalBootstrapWithExactQuantity() {
        // A 自环净增 1（A1 + raw1 -> A2）；A -> B；B -> A 守恒，构成 SCC{A,B}。
        PlanSnapshot.StackRef a = ref("test:a", 1);
        PlanSnapshot.StackRef b = ref("test:b", 1);
        PlanSnapshot.StackRef raw = ref("test:raw", 1);
        PlanSnapshot.StackRef root = ref("test:root_seed", 1);
        PlanSnapshot snapshot = snapshot(root, java.util.Arrays.asList(
                pattern(java.util.Arrays.asList(ref("test:a", 2)), ref("test:a", 1), raw),
                pattern(java.util.Arrays.asList(ref("test:b", 1)), ref("test:a", 1)),
                pattern(java.util.Arrays.asList(ref("test:a", 2)), ref("test:b", 2)),
                pattern(java.util.Arrays.asList(root), ref("test:a", 1))));

        Fixture fixture = new Fixture(snapshot);
        SnapshotPlanSupport.StockSet seed = fixture.stock(SnapshotPlanSupport.StockMode.SEED);
        assertTrue(seed.available, seed.detail);
        assertEquals(1, seed.stock.size(), "每个 SCC 只取一个确定最小自举种子");
        Map<String, BigInteger> byKey = byKey(seed.stock);
        assertEquals(BigInteger.ONE, byKey.get(StableOrder.keyOf(key(a, fixture.items))),
                "种子数量必须等于该次合成的精确输入量");

        SnapshotPlanSupport.SeedResult result = SnapshotPlanSupport.deriveSeeds(fixture.graph, fixture.index,
                fixture.root());
        assertTrue(result.confirmed);
        assertEquals(1, result.seeds.size());
        assertEquals(BigInteger.ONE, result.seeds.get(key(a, fixture.items)));
    }

    @Test
    public void zeroNetConversionCycleNeedsNoSeedButIsConfirmed() {
        PlanSnapshot.StackRef a = ref("test:a", 1);
        PlanSnapshot.StackRef root = ref("test:root_flat", 1);
        // A1 -> A1 净增 0：属于守恒转换环，不需要自举种子，但仍可确认。
        PlanSnapshot snapshot = snapshot(root, java.util.Arrays.asList(
                pattern(java.util.Arrays.asList(a), ref("test:a", 1)),
                pattern(java.util.Arrays.asList(root), ref("test:a", 1))));
        Fixture fixture = new Fixture(snapshot);
        SnapshotPlanSupport.StockSet seed = fixture.stock(SnapshotPlanSupport.StockMode.SEED);
        assertTrue(seed.available, seed.detail);
        assertTrue(seed.stock.isEmpty(), "守恒环不得伪造种子");
        assertTrue(seed.detail.contains("无首激活种子"), seed.detail);
    }

    @Test
    public void seedRejectedWhenProducerDataMissing() {
        PlanSnapshot.StackRef a = ref("test:a", 1);
        PlanSnapshot.StackRef root = ref("test:root_missing", 1);
        PlanSnapshot cycle = snapshot(root, java.util.Arrays.asList(
                pattern(java.util.Arrays.asList(a), ref("test:a", 1)),
                pattern(java.util.Arrays.asList(root), ref("test:a", 1))));
        Fixture fixture = new Fixture(cycle);

        // 用另一套不含 A 生产者的索引模拟数据不一致：必须拒绝，而不是当作"无需种子"。
        PlanSnapshot unrelated = snapshot(ref("test:other_root", 1), java.util.Arrays.asList(
                pattern(java.util.Arrays.asList(ref("test:other", 1)), ref("test:raw", 1))));
        Map<String, net.minecraft.item.Item> otherItems = new HashMap<>();
        SimulationEnv otherEnv = SnapshotPlanSupport.envOf(unrelated, otherItems);
        NetworkPatternIndex otherIndex = NetworkPatternIndex.of(otherEnv.craftingGrid());

        SnapshotPlanSupport.StockSet seed = SnapshotPlanSupport.stockFor(
                SnapshotPlanSupport.StockMode.SEED, cycle, fixture.env, otherIndex, fixture.graph,
                fixture.items, fixture.root());
        assertFalse(seed.available, "缺少生产者时不能确认自举");
        assertTrue(seed.detail.contains("缺少生产者"), seed.detail);
    }

    @Test
    public void sameSccIndependentNetActivitiesBothNeedSeeds() {
        PlanSnapshot.StackRef a = ref("test:a", 1);
        PlanSnapshot.StackRef b = ref("test:b", 1);
        PlanSnapshot.StackRef root = ref("test:root_scc", 1);
        PlanSnapshot snapshot = snapshot(root, java.util.Arrays.asList(
                pattern(java.util.Arrays.asList(ref("test:a", 2)), ref("test:a", 1)),
                pattern(java.util.Arrays.asList(ref("test:b", 2)), ref("test:b", 1)),
                pattern(java.util.Arrays.asList(ref("test:b", 1)), ref("test:a", 1)),
                pattern(java.util.Arrays.asList(ref("test:a", 1)), ref("test:b", 1)),
                pattern(java.util.Arrays.asList(root), ref("test:a", 1), ref("test:b", 1))));
        Fixture fixture = new Fixture(snapshot);
        assertEquals(2, fixture.graph.sccSizeOf(key(a, fixture.items)),
                "A/B 必须处于同一非平凡 SCC");
        SnapshotPlanSupport.StockSet seed = fixture.stock(SnapshotPlanSupport.StockMode.SEED);
        assertTrue(seed.available, seed.detail);
        Map<String, BigInteger> byKey = byKey(seed.stock);
        assertEquals(2, byKey.size(), "同一 SCC 的两个独立净自增活动都必须保留种子");
        assertEquals(BigInteger.ONE, byKey.get(StableOrder.keyOf(key(a, fixture.items))));
        assertEquals(BigInteger.ONE, byKey.get(StableOrder.keyOf(key(b, fixture.items))));
    }

    @Test
    public void sameKeyAcrossPatternsSumsSeedAmounts() {
        PlanSnapshot.StackRef a = ref("test:a", 1);
        PlanSnapshot.StackRef root = ref("test:root_sum", 1);
        PlanSnapshot snapshot = snapshot(root, java.util.Arrays.asList(
                pattern(java.util.Arrays.asList(ref("test:a", 2)), ref("test:a", 1)),
                pattern(java.util.Arrays.asList(ref("test:a", 3)), ref("test:a", 2)),
                pattern(java.util.Arrays.asList(root), ref("test:a", 1))));
        Fixture fixture = new Fixture(snapshot);
        SnapshotPlanSupport.StockSet seed = fixture.stock(SnapshotPlanSupport.StockMode.SEED);
        assertTrue(seed.available, seed.detail);
        assertEquals(BigInteger.valueOf(3),
                byKey(seed.stock).get(StableOrder.keyOf(key(a, fixture.items))),
                "两个 pattern 的首激活种子必须求和（1+2），不得取最大值");
    }

    @Test
    public void sameKeyAcrossVariantsSumsSeedAmounts() {
        PlanSnapshot.StackRef a = ref("test:a", 1);
        PlanSnapshot.StackRef b = ref("test:b", 1);
        PlanSnapshot.StackRef c = ref("test:c", 1);
        PlanSnapshot.StackRef root = ref("test:root_variant", 1);
        PlanSnapshot.PatternEntry variantPattern = new PlanSnapshot.PatternEntry();
        variantPattern.outputs.add(ref("test:a", 3));
        variantPattern.inputs.add(ref("test:a", 2));
        variantPattern.rawSlots = java.util.Arrays.asList(ref("test:a", 1), ref("test:a", 1));
        variantPattern.substitutes = new java.util.LinkedHashMap<>();
        variantPattern.substitutes.put(0, java.util.Arrays.asList(b));
        variantPattern.substitutes.put(1, java.util.Arrays.asList(c));
        variantPattern.craftable = true;
        variantPattern.canSubstitute = true;
        PlanSnapshot snapshot = snapshot(root, java.util.Arrays.asList(
                variantPattern,
                pattern(java.util.Arrays.asList(root), ref("test:a", 1))));
        Fixture fixture = new Fixture(snapshot);
        SnapshotPlanSupport.StockSet seed = fixture.stock(SnapshotPlanSupport.StockMode.SEED);
        assertTrue(seed.available, seed.detail);
        // 变体输入 A2 / A1+B1 / A1+C1 都满足 gain(A)=produced−input>0，首激活数量求和为 2+1+1。
        assertEquals(BigInteger.valueOf(4),
                byKey(seed.stock).get(StableOrder.keyOf(key(a, fixture.items))),
                "同一键被多个 variant 首激活时必须求和");
    }

    @Test
    public void seedIsEmptyAndConfirmedForAcyclicClosure() {
        PlanSnapshot.StackRef raw = ref("test:raw", 1);
        PlanSnapshot.StackRef root = ref("test:root_dag", 1);
        PlanSnapshot snapshot = snapshot(root, java.util.Arrays.asList(pattern(java.util.Arrays.asList(root), raw)));
        Fixture fixture = new Fixture(snapshot);
        SnapshotPlanSupport.StockSet seed = fixture.stock(SnapshotPlanSupport.StockMode.SEED);
        assertTrue(seed.available, "无环闭包不需要种子，属于可确认的空种子");
        assertTrue(seed.stock.isEmpty());
    }

    @Test
    public void randomStockIsDeterministicPerKey() {
        List<PlanSnapshot.StackRef> outputs = new ArrayList<>();
        List<PlanSnapshot.PatternEntry> patterns = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            PlanSnapshot.StackRef out = ref("test:random_" + i, 1);
            outputs.add(out);
            patterns.add(pattern(java.util.Arrays.asList(out), ref("test:random_raw", 1)));
        }
        PlanSnapshot.StackRef root = ref("test:root_random", 1);
        patterns.add(pattern(java.util.Arrays.asList(root), ref("test:random_0", 1)));
        PlanSnapshot snapshot = snapshot(root, patterns);
        Fixture fixture = new Fixture(snapshot);

        SnapshotPlanSupport.StockSet first = fixture.stock(SnapshotPlanSupport.StockMode.RANDOM);
        SnapshotPlanSupport.StockSet second = fixture.stock(SnapshotPlanSupport.StockMode.RANDOM);
        assertTrue(first.available);
        Map<String, BigInteger> firstByKey = byKey(first.stock);
        assertEquals(firstByKey, byKey(second.stock), "同一快照与固定 seed 必须逐键一致");
        assertFalse(firstByKey.isEmpty());
        assertTrue(firstByKey.size() < first.knownKeys, "RANDOM 必须是真子集");
    }

    @Test
    public void fullStockCoversProducedInternalNbtKeys() {
        PlanSnapshot.StackRef fluidX = ref("test:fluid", 1, "{fluid:\"x\"}");
        PlanSnapshot.StackRef fluidY = ref("test:fluid", 1, "{fluid:\"y\"}");
        PlanSnapshot.StackRef raw = ref("test:raw", 1);
        PlanSnapshot.StackRef root = ref("test:root_full", 1);
        PlanSnapshot snapshot = snapshot(root, java.util.Arrays.asList(
                pattern(java.util.Arrays.asList(fluidX, fluidY), raw),
                pattern(java.util.Arrays.asList(root), fluidX, fluidY)));
        Fixture fixture = new Fixture(snapshot);

        SnapshotPlanSupport.StockSet full = fixture.stock(SnapshotPlanSupport.StockMode.FULL);
        assertTrue(full.available);
        for (String expected : new String[] { "x", "y" }) {
            IAEItemStack found = null;
            for (IAEItemStack stack : full.stock.keySet()) {
                if ("test:fluid".equals(stack.getDefinition().getItem().getRegistryName().toString())
                        && expected.equals(stack.getDefinition().getTagCompound().getString("fluid"))) {
                    found = stack;
                }
            }
            assertNotNull(found, "FULL 必须覆盖有生产者的内部 NBT 键: " + expected);
            assertEquals(SnapshotPlanSupport.FULL_STOCK_PER_KEY, full.stock.get(found),
                    "FULL 每键必须是明确大数量");
        }
        assertFalse(fixture.index.patternsFor(key(fluidX, fixture.items)).isEmpty(),
                "内部键必须由样板生产");
    }

    @Test
    public void requestOrderIsSimpleToComplexAndTieStable() {
        PlanSnapshot.StackRef leaf = ref("test:leaf", 1);
        PlanSnapshot.StackRef aMid = ref("test:a_mid", 1);
        PlanSnapshot.StackRef bTie = ref("test:b_tie", 1);
        PlanSnapshot.StackRef root = ref("test:root_order", 1);
        List<PlanSnapshot.PatternEntry> patterns = java.util.Arrays.asList(
                pattern(java.util.Arrays.asList(leaf)),
                pattern(java.util.Arrays.asList(aMid), leaf),
                pattern(java.util.Arrays.asList(bTie), leaf),
                pattern(java.util.Arrays.asList(root), aMid, bTie));
        PlanSnapshot snapshot = snapshot(root, patterns);
        Map<String, net.minecraft.item.Item> items = new HashMap<>();
        SimulationEnv env = SnapshotPlanSupport.envOf(snapshot, items);
        SnapshotGraph graph = SnapshotGraph.analyze(env);

        List<SnapshotPlanSupport.RankedRequest> ranked = SnapshotPlanSupport.rankRequests(snapshot, graph,
                items, 10);
        List<String> keys = new ArrayList<>();
        for (SnapshotPlanSupport.RankedRequest request : ranked) {
            keys.add(request.key);
        }
        List<String> expected = java.util.Arrays.asList(
                StableOrder.keyOf(key(leaf, items)),
                StableOrder.keyOf(key(aMid, items)),
                StableOrder.keyOf(key(bTie, items)),
                StableOrder.keyOf(key(root, items)));
        assertEquals(expected, keys, "叶子最先、平局按 StableOrder、根作为复杂终点");
        for (int i = 1; i < ranked.size(); i++) {
            assertTrue(ranked.get(i - 1).closureKeys <= ranked.get(i).closureKeys,
                    "请求必须按闭包规模从简到繁");
        }

        List<PlanSnapshot.PatternEntry> reversed = new ArrayList<>(patterns);
        java.util.Collections.reverse(reversed);
        PlanSnapshot reversedSnapshot = snapshot(root, reversed);
        List<SnapshotPlanSupport.RankedRequest> again = SnapshotPlanSupport.rankRequests(reversedSnapshot,
                graph, items, 10);
        List<String> againKeys = new ArrayList<>();
        for (SnapshotPlanSupport.RankedRequest request : again) {
            againKeys.add(request.key);
        }
        assertEquals(keys, againKeys, "样板插入序不得影响排序");
    }

    @Test
    public void spanSelectionCoversBothComplexityEnds() {
        PlanSnapshot.StackRef leaf = ref("test:leaf", 1);
        PlanSnapshot.StackRef middle = ref("test:middle", 1);
        PlanSnapshot.StackRef upper = ref("test:upper", 1);
        PlanSnapshot.StackRef root = ref("test:root_span", 1);
        PlanSnapshot snapshot = snapshot(root, java.util.Arrays.asList(
                pattern(java.util.Arrays.asList(leaf)),
                pattern(java.util.Arrays.asList(middle), leaf),
                pattern(java.util.Arrays.asList(upper), leaf),
                pattern(java.util.Arrays.asList(root), upper)));
        Map<String, net.minecraft.item.Item> items = new HashMap<>();
        SnapshotGraph graph = SnapshotGraph.analyze(SnapshotPlanSupport.envOf(snapshot, items));

        List<SnapshotPlanSupport.RankedRequest> first = SnapshotPlanSupport.rankRequests(snapshot, graph, items, 2);
        List<SnapshotPlanSupport.RankedRequest> span = SnapshotPlanSupport.rankRequests(snapshot, graph, items, 2,
                true);
        assertEquals(3, first.size());
        assertEquals(3, span.size());
        assertEquals(first.get(0).key, span.get(0).key, "两种取样都从最简单请求开始");
        assertEquals(StableOrder.keyOf(key(middle, items)), first.get(1).key);
        assertEquals(StableOrder.keyOf(key(upper, items)), span.get(1).key,
                "span 必须覆盖最复杂的非根候选，而非继续取最简单的一段");
        assertTrue(span.get(2).root);
    }

    @Test
    public void leavesModeKeepsUnlimitedLeafCompatibility() {
        PlanSnapshot.StackRef raw = ref("test:raw", 1);
        PlanSnapshot.StackRef product = ref("test:product", 1);
        PlanSnapshot.StackRef root = ref("test:root_leaves", 1);
        PlanSnapshot snapshot = snapshot(root, java.util.Arrays.asList(
                pattern(java.util.Arrays.asList(product), raw),
                pattern(java.util.Arrays.asList(root), product)));
        snapshot.stock.add(ref("test:product", 5));
        Fixture fixture = new Fixture(snapshot);

        SnapshotPlanSupport.StockSet leaves = fixture.stock(SnapshotPlanSupport.StockMode.LEAVES);
        assertTrue(leaves.available);
        Map<String, BigInteger> byKey = byKey(leaves.stock);
        assertEquals(BigInteger.ONE.shiftLeft(4096), byKey.get(StableOrder.keyOf(key(raw, fixture.items))),
                "无生产者叶仍必须是 2^4096");
        assertEquals(BigInteger.valueOf(5), byKey.get(StableOrder.keyOf(key(product, fixture.items))),
                "有生产者的键不得被叶规则覆盖");

        Map<IAEItemStack, BigInteger> finite = SnapshotPlanSupport.leavesStock(
                snapshot, fixture.env, fixture.index, fixture.items, fixture.root(), false);
        assertEquals(BigInteger.valueOf(5), byKey(finite).get(StableOrder.keyOf(key(product, fixture.items))));
        assertFalse(byKey(finite).containsKey(StableOrder.keyOf(key(raw, fixture.items))),
                "infinite=false 必须保持原快照库存语义");
    }
}

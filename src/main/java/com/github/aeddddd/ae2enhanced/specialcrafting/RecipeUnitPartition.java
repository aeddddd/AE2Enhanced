package com.github.aeddddd.ae2enhanced.specialcrafting;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

/** 完整配方图的 SCC 与共享输出单元划分。 */
public final class RecipeUnitPartition {
    private final Map<IAEItemStack, IAEItemStack> roots;
    private final Map<IAEItemStack, List<IAEItemStack>> members;

    private RecipeUnitPartition(Map<IAEItemStack, IAEItemStack> parent) {
        Map<IAEItemStack, IAEItemStack> flat = new HashMap<>();
        for (IAEItemStack key : parent.keySet()) {
            flat.put(key, rootOf(parent, key));
        }
        Map<IAEItemStack, List<IAEItemStack>> grouped = new HashMap<>();
        for (Map.Entry<IAEItemStack, IAEItemStack> entry : flat.entrySet()) {
            grouped.computeIfAbsent(entry.getValue(), ignored -> new ArrayList<>()).add(entry.getKey());
        }
        for (Map.Entry<IAEItemStack, List<IAEItemStack>> entry : grouped.entrySet()) {
            entry.setValue(Collections.unmodifiableList(StableOrder.sortedKeys(entry.getValue())));
        }
        this.roots = flat;
        this.members = grouped;
    }

    public static RecipeUnitPartition build(NetworkPatternIndex index) {
        Map<IAEItemStack, IAEItemStack> parent = new HashMap<>();
        Map<Integer, IAEItemStack> sccRepresentatives = new HashMap<>();
        for (IAEItemStack key : StableOrder.sortedKeys(index.keyGraphKeys())) {
            Integer id = index.sccIdOf(key);
            if (id == null) {
                continue;
            }
            IAEItemStack representative = sccRepresentatives.putIfAbsent(id, key);
            if (representative != null) {
                union(parent, representative, key);
            }
        }
        Set<ICraftingPatternDetails> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (IAEItemStack key : StableOrder.sortedKeys(index.keyGraphKeys())) {
            List<ICraftingPatternDetails> producers = new ArrayList<>(index.patternsFor(key));
            producers.addAll(index.byproductMap().getOrDefault(key, Collections.emptyList()));
            for (ICraftingPatternDetails pattern : producers) {
                if (!seen.add(pattern)) {
                    continue;
                }
                IAEItemStack first = null;
                for (IAEItemStack output : NetworkPatternIndex.graphOutputs(pattern)) {
                    if (first == null) {
                        first = output;
                    } else {
                        union(parent, first, output);
                    }
                }
            }
        }
        return new RecipeUnitPartition(parent);
    }

    /** 只按可请求的主产物依赖划分，副产物和返还不激活上游样板。 */
    public static RecipeUnitPartition buildRequest(NetworkPatternIndex index) {
        Map<IAEItemStack, IAEItemStack> parent = new HashMap<>();
        Map<Integer, IAEItemStack> representatives = new HashMap<>();
        for (IAEItemStack key : StableOrder.sortedKeys(index.keyGraphKeys())) {
            Integer id = index.requestSccIdOf(key);
            if (id == null) {
                continue;
            }
            IAEItemStack representative = representatives.putIfAbsent(id, key);
            if (representative != null) {
                union(parent, representative, key);
            }
        }
        Set<ICraftingPatternDetails> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (IAEItemStack key : StableOrder.sortedKeys(index.keyGraphKeys())) {
            List<ICraftingPatternDetails> producers = new ArrayList<>(index.patternsFor(key));
            for (ICraftingPatternDetails pattern : producers) {
                if (!seen.add(pattern)) {
                    continue;
                }
                IAEItemStack first = null;
                for (IAEItemStack output : NetworkPatternIndex.graphOutputs(pattern)) {
                    if (first == null) {
                        first = output;
                    } else {
                        union(parent, first, output);
                    }
                }
            }
        }
        Map<IAEItemStack, Set<IAEItemStack>> projected = new java.util.LinkedHashMap<>();
        seen.clear();
        for (IAEItemStack key : StableOrder.sortedKeys(index.keyGraphKeys())) {
            for (ICraftingPatternDetails pattern : index.patternsFor(key)) {
                if (!seen.add(pattern)) {
                    continue;
                }
                IAEItemStack primary = pattern.getPrimaryOutput();
                if (primary == null) {
                    continue;
                }
                IAEItemStack source = rootOf(parent, RecursiveCraftingHelper.canon(primary));
                for (IAEItemStack input : NetworkPatternIndex.graphInputs(pattern)) {
                    projected.computeIfAbsent(source, ignored -> new java.util.LinkedHashSet<>())
                            .add(rootOf(parent, input));
                }
            }
        }
        Map<Integer, IAEItemStack> condensedRepresentatives = new HashMap<>();
        for (Map.Entry<IAEItemStack, Integer> entry : NetworkPatternIndex.tarjanScc(projected).entrySet()) {
            IAEItemStack key = entry.getKey();
            IAEItemStack representative = condensedRepresentatives.putIfAbsent(entry.getValue(), key);
            if (representative != null) {
                union(parent, representative, key);
            }
        }
        return new RecipeUnitPartition(parent);
    }

    private static void union(Map<IAEItemStack, IAEItemStack> parent, IAEItemStack a, IAEItemStack b) {
        IAEItemStack rootA = rootOf(parent, a);
        IAEItemStack rootB = rootOf(parent, b);
        if (rootA.equals(rootB)) {
            return;
        }
        IAEItemStack root = StableOrder.KEY_COMPARATOR.compare(rootA, rootB) <= 0 ? rootA : rootB;
        IAEItemStack child = root == rootA ? rootB : rootA;
        parent.put(child, root);
        parent.putIfAbsent(root, root);
    }

    private static IAEItemStack rootOf(Map<IAEItemStack, IAEItemStack> parent, IAEItemStack key) {
        IAEItemStack current = key;
        Set<IAEItemStack> visited = new HashSet<>();
        while (visited.add(current)) {
            IAEItemStack next = parent.get(current);
            if (next == null || next.equals(current)) {
                return current;
            }
            current = next;
        }
        throw new IllegalStateException("单元并查集出现环");
    }

    public IAEItemStack find(IAEItemStack key) {
        return this.roots.getOrDefault(key, key);
    }

    public List<IAEItemStack> members(IAEItemStack unit) {
        return this.members.getOrDefault(unit, Collections.singletonList(unit));
    }
}

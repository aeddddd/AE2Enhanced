package com.github.aeddddd.ae2enhanced.integration.craftingtree;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.specialcrafting.ResolvedPlan;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

import java.util.*;

/** 从冻结计划产生第三方树兼容数据，不读取经过批量优化的原生执行树。 */
public final class LegacyCraftingTreeAdapter {
    private LegacyCraftingTreeAdapter() {
    }

    public static Snapshot adapt(ResolvedPlan plan) {
        List<Entry> entries = new ArrayList<>();
        Map<ResourceKey, Integer> producers = new TreeMap<>();
        for (ResolvedPlan.ExecutionRecord execution : plan.executions()) {
            int index = entries.size();
            HugeCount calls = HugeCount.of(execution.count());
            Map<ResourceKey, HugeCount> inputs = new TreeMap<>();
            Map<IAEItemStack, Long> variants = execution.variantInputs();
            if (variants.isEmpty()) {
                for (IAEItemStack input : execution.pattern().getCondensedInputs()) {
                    add(inputs, input, calls);
                }
            } else {
                for (Map.Entry<IAEItemStack, Long> input : variants.entrySet()) {
                    ResourceKey key = ResourceKey.from(input.getKey());
                    if (key != null && input.getValue() > 0L) {
                        inputs.merge(key, calls.multiply(input.getValue()), HugeCount::add);
                    }
                }
            }
            for (IAEItemStack output : execution.pattern().getCondensedOutputs()) {
                ResourceKey key = ResourceKey.from(output);
                if (key == null) continue;
                producers.put(key, index);
                entries.add(new Entry(index, execution.pattern(), key, calls,
                        requirements(inputs, Collections.emptyMap())));
            }
        }

        Map<ResourceKey, HugeCount> stock = amounts(plan.initialExtractions());
        Map<ResourceKey, HugeCount> emissions = amounts(plan.emissionObligations());
        Map<ResourceKey, HugeCount> missing = amounts(plan.missing());
        IAEItemStack root = plan.rootDemand();
        ResourceKey rootKey = ResourceKey.from(root);
        Demand demand = new Demand(rootKey, HugeCount.of(root.getStackSize()),
                producers.getOrDefault(rootKey, -1));
        List<Entry> linked = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            List<Requirement> requirements = new ArrayList<>();
            for (Requirement input : entry.requirements) {
                requirements.add(new Requirement(input.key, input.amount,
                        producers.getOrDefault(input.key, -1)));
            }
            linked.add(new Entry(entry.executionIndex, entry.pattern, entry.output, entry.calls,
                    Collections.unmodifiableList(requirements)));
        }
        return new Snapshot(demand, linked, stock, emissions, missing,
                plan.hasCycleBoundary(), plan.unresolvedUnits());
    }

    private static void add(Map<ResourceKey, HugeCount> amounts, IAEItemStack stack, HugeCount multiplier) {
        ResourceKey key = ResourceKey.from(stack);
        if (key != null && stack.getStackSize() > 0L) {
            amounts.merge(key, multiplier.multiply(stack.getStackSize()), HugeCount::add);
        }
    }

    private static Map<ResourceKey, HugeCount> amounts(Map<IAEItemStack, Long> source) {
        Map<ResourceKey, HugeCount> result = new TreeMap<>();
        for (Map.Entry<IAEItemStack, Long> entry : source.entrySet()) {
            ResourceKey key = ResourceKey.from(entry.getKey());
            if (key != null && entry.getValue() > 0L) {
                result.put(key, HugeCount.of(entry.getValue()));
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static List<Requirement> requirements(Map<ResourceKey, HugeCount> inputs,
            Map<ResourceKey, Integer> producers) {
        List<Requirement> result = new ArrayList<>();
        for (Map.Entry<ResourceKey, HugeCount> input : inputs.entrySet()) {
            result.add(new Requirement(input.getKey(), input.getValue(),
                    producers.getOrDefault(input.getKey(), -1)));
        }
        return Collections.unmodifiableList(result);
    }

    public static LegacyAmount legacyAmount(HugeCount value) {
        return new LegacyAmount(value.toLongSaturated(), value.exceedsLong());
    }

    public static final class Snapshot {
        public final Demand root;
        public final List<Entry> entries;
        public final Map<ResourceKey, HugeCount> stock;
        public final Map<ResourceKey, HugeCount> emissions;
        public final Map<ResourceKey, HugeCount> missing;
        public final boolean cyclic;
        public final int unresolvedUnits;

        private Snapshot(Demand root, List<Entry> entries, Map<ResourceKey, HugeCount> stock,
                Map<ResourceKey, HugeCount> emissions, Map<ResourceKey, HugeCount> missing,
                boolean cyclic, int unresolvedUnits) {
            this.root = root;
            this.entries = Collections.unmodifiableList(new ArrayList<>(entries));
            this.stock = stock;
            this.emissions = emissions;
            this.missing = missing;
            this.cyclic = cyclic;
            this.unresolvedUnits = unresolvedUnits;
        }
    }

    public static final class Entry {
        public final int executionIndex;
        public final ICraftingPatternDetails pattern;
        public final ResourceKey output;
        public final HugeCount calls;
        public final List<Requirement> requirements;

        private Entry(int executionIndex, ICraftingPatternDetails pattern, ResourceKey output, HugeCount calls,
                List<Requirement> requirements) {
            this.executionIndex = executionIndex;
            this.pattern = pattern;
            this.output = output;
            this.calls = calls;
            this.requirements = requirements;
        }
    }

    public static final class Demand {
        public final ResourceKey key;
        public final HugeCount amount;
        public final int producerIndex;

        private Demand(ResourceKey key, HugeCount amount, int producerIndex) {
            this.key = key;
            this.amount = amount;
            this.producerIndex = producerIndex;
        }
    }

    public static final class Requirement {
        public final ResourceKey key;
        public final HugeCount amount;
        public final int producerIndex;

        private Requirement(ResourceKey key, HugeCount amount, int producerIndex) {
            this.key = key;
            this.amount = amount;
            this.producerIndex = producerIndex;
        }
    }

    public static final class LegacyAmount {
        public final long value;
        public final boolean overflow;

        private LegacyAmount(long value, boolean overflow) {
            this.value = value;
            this.overflow = overflow;
        }
    }
}

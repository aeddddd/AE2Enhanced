package com.github.aeddddd.ae2enhanced.specialcrafting;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

/** 角色化配方图分析；只读，不作为删除配方、边或资源的证明。 */
public final class RecipeCycleAnalysis {
    private RecipeCycleAnalysis() {
    }

    public static Summary analyze(NetworkPatternIndex index) {
        List<ICraftingPatternDetails> patterns = patterns(index);
        List<Edge> edges = new ArrayList<>();
        Map<ICraftingPatternDetails, List<Edge>> byPattern = new IdentityHashMap<>();
        for (ICraftingPatternDetails pattern : patterns) {
            List<Edge> patternEdges = new ArrayList<>();
            Map<IAEItemStack, Long> net = netAmounts(pattern);
            List<Output> outputs = outputs(pattern);
            for (IAEItemStack input : pattern.getCondensedInputs()) {
                if (input == null || input.getStackSize() <= 0) {
                    continue;
                }
                for (Output output : outputs) {
                    patternEdges.add(new Edge(pattern, output.key, RecursiveCraftingHelper.canon(input),
                            output.role, InputRole.ENCODED, net));
                }
            }
            if (pattern.isCraftable() && pattern.canSubstitute()) {
                IAEItemStack[] slots = pattern.getInputs();
                for (int slot = 0; slot < slots.length; slot++) {
                    IAEItemStack encoded = slots[slot];
                    if (encoded == null || encoded.getStackSize() <= 0) {
                        continue;
                    }
                    IAEItemStack encodedKey = RecursiveCraftingHelper.canon(encoded);
                    List<IAEItemStack> candidates = pattern.getSubstituteInputs(slot);
                    if (candidates == null) {
                        continue;
                    }
                    for (IAEItemStack candidate : candidates) {
                        if (candidate == null) {
                            continue;
                        }
                        IAEItemStack candidateKey = RecursiveCraftingHelper.canon(candidate);
                        if (candidateKey.equals(encodedKey)) {
                            continue;
                        }
                        for (Output output : outputs) {
                            patternEdges.add(new Edge(pattern, output.key, candidateKey, output.role,
                                    InputRole.SUBSTITUTE, net));
                        }
                    }
                }
            }
            edges.addAll(patternEdges);
            byPattern.put(pattern, patternEdges);
        }
        return new Summary(index, patterns, edges, byPattern);
    }

    private static List<ICraftingPatternDetails> patterns(NetworkPatternIndex index) {
        Set<ICraftingPatternDetails> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (IAEItemStack key : index.keyGraphKeys()) {
            seen.addAll(index.patternsFor(key));
            seen.addAll(index.byproductMap().getOrDefault(key, Collections.emptyList()));
        }
        return StableOrder.sortedPatterns(seen);
    }

    private static List<Output> outputs(ICraftingPatternDetails pattern) {
        IAEItemStack primary = pattern.getPrimaryOutput();
        IAEItemStack primaryKey = primary == null ? null : RecursiveCraftingHelper.canon(primary);
        List<Output> result = new ArrayList<>();
        for (IAEItemStack output : pattern.getCondensedOutputs()) {
            if (output != null) {
                IAEItemStack key = RecursiveCraftingHelper.canon(output);
                result.add(new Output(key, key.equals(primaryKey) ? OutputRole.PRIMARY : OutputRole.BYPRODUCT));
            }
        }
        Set<IAEItemStack> inputs = new HashSet<>();
        for (IAEItemStack input : pattern.getCondensedInputs()) {
            if (input != null) {
                inputs.add(RecursiveCraftingHelper.canon(input));
            }
        }
        for (IAEItemStack returned : RecipeMathematics.returnsPerCraft(pattern).keySet()) {
            IAEItemStack key = RecursiveCraftingHelper.canon(returned);
            result.add(new Output(key, inputs.contains(key) ? OutputRole.RETURN_INPUT : OutputRole.RETURN_CONTAINER));
        }
        return result;
    }

    private static Map<IAEItemStack, Long> netAmounts(ICraftingPatternDetails pattern) {
        Map<IAEItemStack, Long> result = new HashMap<>();
        for (Map.Entry<IAEItemStack, Long> input : RecipeMathematics
                .condensedInputs(pattern, Collections.emptyMap()).entrySet()) {
            result.merge(input.getKey(), -input.getValue(), Long::sum);
        }
        for (IAEItemStack output : pattern.getCondensedOutputs()) {
            if (output != null) {
                result.merge(RecursiveCraftingHelper.canon(output), output.getStackSize(), Long::sum);
            }
        }
        for (Map.Entry<IAEItemStack, Long> returned : RecipeMathematics.returnsPerCraft(pattern).entrySet()) {
            result.merge(returned.getKey(), returned.getValue(), Long::sum);
        }
        return result;
    }

    private static Map<IAEItemStack, Set<IAEItemStack>> graph(List<Edge> edges, Filter filter) {
        Map<IAEItemStack, Set<IAEItemStack>> mutable = new HashMap<>();
        for (Edge edge : edges) {
            if (filter.accept(edge)) {
                mutable.computeIfAbsent(edge.output, ignored -> new LinkedHashSet<>()).add(edge.input);
            }
        }
        Map<IAEItemStack, Set<IAEItemStack>> ordered = new LinkedHashMap<>();
        for (IAEItemStack key : StableOrder.sortedKeys(mutable.keySet())) {
            ordered.put(key, new LinkedHashSet<>(StableOrder.sortedKeys(mutable.get(key))));
        }
        return ordered;
    }

    private static int largestComponent(Map<IAEItemStack, Set<IAEItemStack>> graph) {
        Map<Integer, Integer> sizes = new HashMap<>();
        for (int id : NetworkPatternIndex.tarjanScc(graph).values()) {
            sizes.merge(id, 1, Integer::sum);
        }
        int largest = 0;
        for (int size : sizes.values()) {
            largest = Math.max(largest, size);
        }
        return largest;
    }

    public enum OutputRole { PRIMARY, BYPRODUCT, RETURN_INPUT, RETURN_CONTAINER }

    public enum InputRole { ENCODED, SUBSTITUTE }

    public enum CycleRole {
        PRIMARY, BYPRODUCT, RETURN_INPUT, RETURN_CONTAINER, SUBSTITUTE,
        SELF_GAIN, SELF_PRESERVING, SELF_CONSUMING, SELF_SUBSTITUTE,
        SHARED_OUTPUT
    }

    private interface Filter {
        boolean accept(Edge edge);
    }

    private static final class Edge {
        final ICraftingPatternDetails pattern;
        final IAEItemStack output;
        final IAEItemStack input;
        final OutputRole outputRole;
        final InputRole inputRole;
        final CycleRole selfRole;

        Edge(ICraftingPatternDetails pattern, IAEItemStack output, IAEItemStack input, OutputRole outputRole,
                InputRole inputRole, Map<IAEItemStack, Long> net) {
            this.pattern = pattern;
            this.output = output;
            this.input = input;
            this.outputRole = outputRole;
            this.inputRole = inputRole;
            if (!output.equals(input)) {
                this.selfRole = null;
            } else if (inputRole == InputRole.SUBSTITUTE) {
                this.selfRole = CycleRole.SELF_SUBSTITUTE;
            } else {
                long amount = net.getOrDefault(input, 0L);
                this.selfRole = amount > 0 ? CycleRole.SELF_GAIN
                        : amount < 0 ? CycleRole.SELF_CONSUMING : CycleRole.SELF_PRESERVING;
            }
        }
    }

    private static final class Output {
        final IAEItemStack key;
        final OutputRole role;

        Output(IAEItemStack key, OutputRole role) {
            this.key = key;
            this.role = role;
        }
    }

    public static final class PatternClass {
        public final EnumSet<CycleRole> roles;
        public final int sccSize;
        public final int unitSize;
        final Integer sccId;
        final boolean selfOnly;

        PatternClass(EnumSet<CycleRole> roles, Integer sccId, int sccSize, int unitSize, boolean selfOnly) {
            this.roles = roles;
            this.sccId = sccId;
            this.sccSize = sccSize;
            this.unitSize = unitSize;
            this.selfOnly = selfOnly;
        }

        public boolean has(CycleRole role) {
            return this.roles.contains(role);
        }

        public boolean isCyclic() {
            for (CycleRole role : this.roles) {
                if (role != CycleRole.SHARED_OUTPUT) {
                    return true;
                }
            }
            return false;
        }

        public boolean isReducibleSelfOnly() {
            return this.selfOnly && !has(CycleRole.SELF_GAIN) && !has(CycleRole.SELF_SUBSTITUTE);
        }
    }

    public static final class ComponentSummary {
        public final int sccId;
        public final int size;
        public final int unitSize;
        public final int primaryEdges;
        public final int byproductEdges;
        public final int returnInputEdges;
        public final int returnContainerEdges;
        public final int substituteEdges;
        public final int selfGain;
        public final int selfPreserving;
        public final int selfConsuming;
        public final int selfSubstitute;

        ComponentSummary(int sccId, int size, int unitSize, int primaryEdges, int byproductEdges,
                int returnInputEdges, int returnContainerEdges, int substituteEdges, int selfGain,
                int selfPreserving, int selfConsuming, int selfSubstitute) {
            this.sccId = sccId;
            this.size = size;
            this.unitSize = unitSize;
            this.primaryEdges = primaryEdges;
            this.byproductEdges = byproductEdges;
            this.returnInputEdges = returnInputEdges;
            this.returnContainerEdges = returnContainerEdges;
            this.substituteEdges = substituteEdges;
            this.selfGain = selfGain;
            this.selfPreserving = selfPreserving;
            this.selfConsuming = selfConsuming;
            this.selfSubstitute = selfSubstitute;
        }
    }

    public static final class Summary {
        public final int patternCount;
        public final int nodeCount;
        public final int edgeCount;
        public final int largestScc;
        public final int largestUnit;
        public final int primaryBaseLargest;
        public final int coproductBaseLargest;
        public final int returnBaseLargest;
        public final int fullLargest;
        public final Map<CycleRole, Integer> patternRoles;
        public final List<ComponentSummary> components;
        private final Map<ICraftingPatternDetails, PatternClass> classes;

        Summary(NetworkPatternIndex index, List<ICraftingPatternDetails> patterns, List<Edge> edges,
                Map<ICraftingPatternDetails, List<Edge>> byPattern) {
            Map<IAEItemStack, Set<IAEItemStack>> fullGraph = graph(edges, edge -> true);
            Map<IAEItemStack, Integer> fullScc = NetworkPatternIndex.tarjanScc(fullGraph);
            this.patternCount = patterns.size();
            this.nodeCount = index.keyGraphKeys().size();
            int edgeCount = 0;
            for (Set<IAEItemStack> targets : fullGraph.values()) {
                edgeCount += targets.size();
            }
            this.edgeCount = edgeCount;
            this.primaryBaseLargest = largestComponent(graph(edges,
                    edge -> edge.outputRole == OutputRole.PRIMARY && edge.inputRole == InputRole.ENCODED));
            this.coproductBaseLargest = largestComponent(graph(edges,
                    edge -> (edge.outputRole == OutputRole.PRIMARY || edge.outputRole == OutputRole.BYPRODUCT)
                            && edge.inputRole == InputRole.ENCODED));
            this.returnBaseLargest = largestComponent(graph(edges, edge -> edge.inputRole == InputRole.ENCODED));
            this.fullLargest = largestComponent(fullGraph);
            this.largestScc = this.fullLargest;
            Map<CycleRole, Integer> patternRoles = new EnumMap<>(CycleRole.class);
            this.classes = new IdentityHashMap<>();
            RecipeUnitPartition partition = index.unitPartition();
            int largestUnit = 0;
            for (ICraftingPatternDetails pattern : patterns) {
                EnumSet<CycleRole> roles = EnumSet.noneOf(CycleRole.class);
                boolean sawInternal = false;
                boolean selfOnly = true;
                for (Edge edge : byPattern.get(pattern)) {
                    Integer outputScc = fullScc.get(edge.output);
                    if (outputScc != null && outputScc.equals(fullScc.get(edge.input))) {
                        sawInternal = true;
                        selfOnly &= edge.output.equals(edge.input);
                        roles.add(CycleRole.valueOf(edge.outputRole.name()));
                        if (edge.inputRole == InputRole.SUBSTITUTE) {
                            roles.add(CycleRole.SUBSTITUTE);
                        }
                        if (edge.selfRole != null) {
                            roles.add(edge.selfRole);
                        }
                    }
                }
                if (NetworkPatternIndex.graphOutputs(pattern).size() > 1) {
                    roles.add(CycleRole.SHARED_OUTPUT);
                }
                IAEItemStack primary = pattern.getPrimaryOutput();
                IAEItemStack primaryKey = primary == null ? null : RecursiveCraftingHelper.canon(primary);
                Integer sccId = primaryKey == null ? null : fullScc.get(primaryKey);
                int sccSize = primaryKey == null ? 0 : index.sccSizeOf(primaryKey);
                int unitSize = primaryKey == null ? 1 : partition.members(partition.find(primaryKey)).size();
                PatternClass classification = new PatternClass(roles, sccId, sccSize, unitSize,
                        sawInternal && selfOnly);
                this.classes.put(pattern, classification);
                for (CycleRole role : roles) {
                    patternRoles.merge(role, 1, Integer::sum);
                }
                largestUnit = Math.max(largestUnit, unitSize);
            }
            this.largestUnit = largestUnit;
            this.patternRoles = Collections.unmodifiableMap(patternRoles);
            this.components = components(fullScc, edges, partition);
        }

        private static List<ComponentSummary> components(Map<IAEItemStack, Integer> fullScc, List<Edge> edges,
                RecipeUnitPartition partition) {
            Map<Integer, Integer> sizes = new HashMap<>();
            Map<Integer, IAEItemStack> representatives = new HashMap<>();
            for (Map.Entry<IAEItemStack, Integer> entry : fullScc.entrySet()) {
                sizes.merge(entry.getValue(), 1, Integer::sum);
                representatives.merge(entry.getValue(), entry.getKey(),
                        (left, right) -> StableOrder.KEY_COMPARATOR.compare(left, right) <= 0 ? left : right);
            }
            Map<Integer, int[]> counts = new HashMap<>();
            for (Edge edge : edges) {
                Integer id = fullScc.get(edge.output);
                if (id == null || !id.equals(fullScc.get(edge.input))) {
                    continue;
                }
                int[] count = counts.computeIfAbsent(id, ignored -> new int[9]);
                if (edge.outputRole == OutputRole.PRIMARY) {
                    count[0]++;
                } else if (edge.outputRole == OutputRole.BYPRODUCT) {
                    count[1]++;
                } else if (edge.outputRole == OutputRole.RETURN_INPUT) {
                    count[2]++;
                } else {
                    count[3]++;
                }
                if (edge.inputRole == InputRole.SUBSTITUTE) {
                    count[4]++;
                }
                if (edge.selfRole == CycleRole.SELF_GAIN) {
                    count[5]++;
                } else if (edge.selfRole == CycleRole.SELF_PRESERVING) {
                    count[6]++;
                } else if (edge.selfRole == CycleRole.SELF_CONSUMING) {
                    count[7]++;
                } else if (edge.selfRole == CycleRole.SELF_SUBSTITUTE) {
                    count[8]++;
                }
            }
            List<ComponentSummary> result = new ArrayList<>();
            for (Map.Entry<Integer, int[]> entry : counts.entrySet()) {
                int id = entry.getKey();
                int[] count = entry.getValue();
                IAEItemStack representative = representatives.get(id);
                int unitSize = partition.members(partition.find(representative)).size();
                result.add(new ComponentSummary(id, sizes.get(id), unitSize, count[0], count[1], count[2], count[3],
                        count[4], count[5], count[6], count[7], count[8]));
            }
            result.sort((left, right) -> {
                int order = Integer.compare(right.size, left.size);
                return order != 0 ? order : Integer.compare(left.sccId, right.sccId);
            });
            return Collections.unmodifiableList(result);
        }

        public PatternClass classify(ICraftingPatternDetails pattern) {
            return this.classes.get(pattern);
        }

        public String report(int componentLimit) {
            StringBuilder out = new StringBuilder();
            out.append("[CYCLE-SUMMARY] patterns=").append(this.patternCount).append(" nodes=").append(this.nodeCount)
                    .append(" edges=").append(this.edgeCount).append(" largestScc=").append(this.largestScc)
                    .append(" largestUnit=").append(this.largestUnit).append(" projections(primary/coproduct/returns/full)=")
                    .append(this.primaryBaseLargest).append('/').append(this.coproductBaseLargest).append('/')
                    .append(this.returnBaseLargest).append('/').append(this.fullLargest).append(" roles=")
                    .append(this.patternRoles).append('\n');
            int limit = Math.min(Math.max(0, componentLimit), this.components.size());
            for (int index = 0; index < limit; index++) {
                ComponentSummary component = this.components.get(index);
                out.append("[CYCLE-COMPONENT] scc=").append(component.sccId).append(" size=").append(component.size)
                        .append(" unit=").append(component.unitSize).append(" primary=")
                        .append(component.primaryEdges).append(" byproduct=").append(component.byproductEdges)
                        .append(" return(input/container)=").append(component.returnInputEdges).append('/')
                        .append(component.returnContainerEdges).append(" substitute=")
                        .append(component.substituteEdges).append(" self(gain/preserve/consume/substitute)=")
                        .append(component.selfGain).append('/').append(component.selfPreserving).append('/')
                        .append(component.selfConsuming).append('/').append(component.selfSubstitute).append('\n');
            }
            return out.toString();
        }
    }
}

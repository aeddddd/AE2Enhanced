package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecipeMathematics;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

import java.math.BigInteger;
import java.util.*;

/** 从原始配方构造 Leontief 主活动、产出链接、库存来源和一次性种子激活。 */
public final class IntegerModelBuilder {
    private IntegerModelBuilder() {
    }

    public static IntegerModel build(NetworkPatternIndex index, List<IAEItemStack> keys,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> demands) {
        return build(index, keys, stock, demands, Collections.emptySet());
    }

    /**
     * 显式排除以给定键为主产物的样板：局部核把上游中间物建成资源行时，上游生产者不得进入本核。
     * {@code excludedPrimaryKeys} 为空时行为与原 {@link #build} 完全一致。
     */
    public static IntegerModel build(NetworkPatternIndex index, List<IAEItemStack> keys,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> demands,
            Set<IAEItemStack> excludedPrimaryKeys) {
        return build(index, keys, stock, demands, excludedPrimaryKeys,
                index.primaryDemandClosure(demands.keySet()));
    }

    static IntegerModel build(NetworkPatternIndex index, List<IAEItemStack> keys,
            Map<IAEItemStack, BigInteger> stock, Map<IAEItemStack, BigInteger> demands,
            Set<IAEItemStack> excludedPrimaryKeys, Set<ICraftingPatternDetails> eligible) {
        keys = StableOrder.sortedKeys(keys);
        Map<IAEItemStack, Integer> rowOf = new LinkedHashMap<>();
        for (int row = 0; row < keys.size(); row++) {
            rowOf.put(keys.get(row), row);
        }
        Set<ICraftingPatternDetails> patternSet = Collections.newSetFromMap(new IdentityHashMap<>());
        List<ICraftingPatternDetails> patterns = new ArrayList<>();
        for (IAEItemStack key : keys) {
            for (ICraftingPatternDetails pattern : index.patternsFor(key)) {
                if (!eligible.contains(pattern) || !patternSet.add(pattern)) {
                    continue;
                }
                IAEItemStack primary = pattern.getPrimaryOutput();
                if (primary != null && excludedPrimaryKeys.contains(RecursiveCraftingHelper.canon(primary))) {
                    continue;
                }
                patterns.add(pattern);
            }
        }
        patterns = StableOrder.sortedPatterns(patterns);
        Map<ICraftingPatternDetails, List<Map<IAEItemStack, Long>>> variantsByPattern = new IdentityHashMap<>();
        Set<IAEItemStack> internalRaw = new java.util.LinkedHashSet<>();
        for (ICraftingPatternDetails pattern : patterns) {
            List<Map<IAEItemStack, Long>> variants = RecipeMathematics.expandVariants(pattern);
            variantsByPattern.put(pattern, variants);
            for (Map<IAEItemStack, Long> variant : variants) {
                for (IAEItemStack key : RecipeMathematics.condensedInputs(pattern, variant).keySet()) {
                    if (!rowOf.containsKey(key) && !index.canEmit(key) && !hasProducer(index, key)
                            && consumersAllInUnit(index, key, patternSet)) {
                        internalRaw.add(key);
                    }
                }
            }
        }
        List<IAEItemStack> allKeys = new ArrayList<>(keys);
        for (IAEItemStack raw : StableOrder.sortedKeys(internalRaw)) {
            rowOf.put(raw, allKeys.size());
            allKeys.add(raw);
        }
        boolean[] infiniteSupply = new boolean[allKeys.size()];
        for (int row = 0; row < allKeys.size(); row++) {
            infiniteSupply[row] = index.canEmit(allKeys.get(row));
        }

        List<IntegerModel.Variable> variables = new ArrayList<>();
        List<IntegerModel.ActivityKind> kinds = new ArrayList<>();
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        List<IntegerModel.ActivityLink> links = new ArrayList<>();
        List<IntegerModel.SeedActivation> seeds = new ArrayList<>();
        List<IntegerModel.CoverRow> auxiliary = new ArrayList<>();
        List<BigInteger> lower = new ArrayList<>();
        List<BigInteger> upper = new ArrayList<>();
        List<Integer> executionColumns = new ArrayList<>();
        for (int rank = 0; rank < patterns.size(); rank++) {
            ICraftingPatternDetails pattern = patterns.get(rank);
            for (Map<IAEItemStack, Long> variant : variantsByPattern.get(pattern)) {
                int execution = columns.size();
                executionColumns.add(execution);
                Map<IAEItemStack, Long> inputs = RecipeMathematics.condensedInputs(pattern, variant);
                Map<IAEItemStack, BigInteger> produced = new LinkedHashMap<>();
                IAEItemStack primary = pattern.getPrimaryOutput();
                IAEItemStack primaryKey = primary == null ? null : RecursiveCraftingHelper.canon(primary);
                BigInteger primaryAmount = BigInteger.ZERO;
                Map<Integer, BigInteger> linkedOutputs = new TreeMap<>();
                for (IAEItemStack output : pattern.getCondensedOutputs()) {
                    if (output == null) {
                        continue;
                    }
                    IAEItemStack key = RecursiveCraftingHelper.canon(output);
                    BigInteger amount = BigInteger.valueOf(output.getStackSize());
                    produced.merge(key, amount, BigInteger::add);
                    Integer row = rowOf.get(key);
                    if (row == null) {
                        continue;
                    }
                    if (key.equals(primaryKey)) {
                        primaryAmount = primaryAmount.add(amount);
                    } else {
                        merge(linkedOutputs, row, amount);
                    }
                }
                for (Map.Entry<IAEItemStack, Long> returned : RecipeMathematics.returnsPerCraft(pattern).entrySet()) {
                    IAEItemStack key = returned.getKey();
                    BigInteger amount = BigInteger.valueOf(returned.getValue());
                    produced.merge(key, amount, BigInteger::add);
                    Integer row = rowOf.get(key);
                    if (row == null) {
                        continue;
                    }
                    if (key.equals(primaryKey)) {
                        primaryAmount = primaryAmount.add(amount);
                    } else {
                        merge(linkedOutputs, row, amount);
                    }
                }
                if (primaryKey != null && rowOf.containsKey(primaryKey) && primaryAmount.signum() <= 0) {
                    throw new ArithmeticException("IM 主活动没有可请求主产物");
                }

                Map<Integer, BigInteger> main = new TreeMap<>();
                Map<IAEItemStack, BigInteger> external = new LinkedHashMap<>();
                Map<IAEItemStack, BigInteger> externalSeeds = new LinkedHashMap<>();
                List<SeedRequirement> internalSeeds = new ArrayList<>();
                for (Map.Entry<IAEItemStack, Long> input : inputs.entrySet()) {
                    IAEItemStack key = input.getKey();
                    BigInteger amount = BigInteger.valueOf(input.getValue());
                    BigInteger gain = produced.getOrDefault(key, BigInteger.ZERO).subtract(amount);
                    Integer row = rowOf.get(key);
                    if (gain.signum() >= 0 && row != null && !infiniteSupply[row]
                            && produced.containsKey(key)) {
                        // 净零催化剂（消耗 N、返还 N）也必须先有 N 才能启动首次执行；
                        // 否则调度器会报“缺少可启动调度”而 missing 为空。
                        internalSeeds.add(new SeedRequirement(row, amount));
                    } else if (gain.signum() > 0) {
                        externalSeeds.put(key, amount);
                    }
                    if (row != null) {
                        merge(main, row, amount.negate());
                    } else {
                        merge(external, key, amount);
                    }
                }
                if (primaryKey != null) {
                    Integer row = rowOf.get(primaryKey);
                    if (row != null && !infiniteSupply[row]) {
                        merge(main, row, primaryAmount);
                    }
                }
                main.values().removeIf(value -> value.signum() == 0);
                external.values().removeIf(value -> value.signum() == 0);
                variables.add(new IntegerModel.Variable(pattern, variant, null, external, rank, externalSeeds));
                columns.add(main);
                kinds.add(IntegerModel.ActivityKind.EXECUTION);
                lower.add(BigInteger.ZERO);
                upper.add(null);

                for (Map.Entry<Integer, BigInteger> output : linkedOutputs.entrySet()) {
                    int row = output.getKey();
                    if (infiniteSupply[row]) {
                        continue;
                    }
                    int link = columns.size();
                    Map<Integer, BigInteger> column = new TreeMap<>();
                    column.put(row, output.getValue());
                    columns.add(column);
                    kinds.add(IntegerModel.ActivityKind.LINKED_OUTPUT);
                    lower.add(BigInteger.ZERO);
                    upper.add(null);
                    links.add(new IntegerModel.ActivityLink(execution, link));
                    auxiliary.add(equality(execution, link));
                }
                for (SeedRequirement seed : internalSeeds) {
                    int activation = columns.size();
                    Map<Integer, BigInteger> column = new TreeMap<>();
                    columns.add(column);
                    kinds.add(IntegerModel.ActivityKind.SEED_ACTIVATION);
                    lower.add(BigInteger.ZERO);
                    upper.add(BigInteger.ONE);
                    seeds.add(new IntegerModel.SeedActivation(execution, activation, seed.row, seed.amount));
                    auxiliary.add(lowerLink(execution, activation));
                }
            }
        }
        int oldColumnCount = columns.size();
        int[] columnMap = new int[oldColumnCount];
        java.util.Arrays.fill(columnMap, -1);
        List<Map<Integer, BigInteger>> packedColumns = new ArrayList<>(oldColumnCount);
        List<IntegerModel.ActivityKind> packedKinds = new ArrayList<>(oldColumnCount);
        List<BigInteger> packedLower = new ArrayList<>(oldColumnCount);
        List<BigInteger> packedUpper = new ArrayList<>(oldColumnCount);
        for (int execution : executionColumns) {
            columnMap[execution] = packedColumns.size();
            packedColumns.add(columns.get(execution));
            packedKinds.add(IntegerModel.ActivityKind.EXECUTION);
            packedLower.add(lower.get(execution));
            packedUpper.add(upper.get(execution));
        }
        for (int col = 0; col < oldColumnCount; col++) {
            if (columnMap[col] >= 0) {
                continue;
            }
            columnMap[col] = packedColumns.size();
            packedColumns.add(columns.get(col));
            packedKinds.add(kinds.get(col));
            packedLower.add(lower.get(col));
            packedUpper.add(upper.get(col));
        }
        List<IntegerModel.ActivityLink> packedLinks = new ArrayList<>(links.size());
        for (IntegerModel.ActivityLink link : links) {
            packedLinks.add(new IntegerModel.ActivityLink(columnMap[link.executionColumn],
                    columnMap[link.outputColumn]));
        }
        List<IntegerModel.SeedActivation> packedSeeds = new ArrayList<>(seeds.size());
        for (IntegerModel.SeedActivation seed : seeds) {
            packedSeeds.add(new IntegerModel.SeedActivation(columnMap[seed.executionColumn],
                    columnMap[seed.activationColumn], seed.resourceRow, seed.amount));
        }
        List<IntegerModel.CoverRow> packedAuxiliary = new ArrayList<>(auxiliary.size());
        for (IntegerModel.CoverRow row : auxiliary) {
            packedAuxiliary.add(new IntegerModel.CoverRow(remapColumns(row.coefficients, columnMap), row.rhs,
                    remapColumns(row.reverseCoefficients, columnMap)));
        }
        columns = packedColumns;
        kinds = packedKinds;
        lower = packedLower;
        upper = packedUpper;
        links = packedLinks;
        seeds = packedSeeds;
        auxiliary = packedAuxiliary;
        int[] sourceColumns = new int[allKeys.size()];
        for (int row = 0; row < allKeys.size(); row++) {
            sourceColumns[row] = -1;
            if (infiniteSupply[row]) {
                continue;
            }
            IAEItemStack key = allKeys.get(row);
            BigInteger limit = stock.getOrDefault(key, BigInteger.ZERO).max(BigInteger.ZERO);
            if (limit.signum() == 0) {
                continue;
            }
            sourceColumns[row] = columns.size();
            Map<Integer, BigInteger> source = new TreeMap<>();
            source.put(row, BigInteger.ONE);
            columns.add(source);
            kinds.add(IntegerModel.ActivityKind.INVENTORY_SOURCE);
            lower.add(BigInteger.ZERO);
            upper.add(limit);
        }
        for (IntegerModel.SeedActivation seed : seeds) {
            if (sourceColumns[seed.resourceRow] < 0) {
                upper.set(seed.activationColumn, BigInteger.ZERO);
                continue;
            }
            Map<Integer, BigInteger> stockLink = new TreeMap<>();
            stockLink.put(sourceColumns[seed.resourceRow], BigInteger.ONE);
            stockLink.put(seed.activationColumn, seed.amount.negate());
            auxiliary.add(new IntegerModel.CoverRow(stockLink, BigInteger.ZERO));
        }
        int structural = columns.size();
        IntegerModel.ActivityKind[] kindArray = kinds.toArray(new IntegerModel.ActivityKind[0]);
        BigInteger[] b = new BigInteger[allKeys.size()];
        int[] deficitCol = new int[allKeys.size()];
        for (int row = 0; row < allKeys.size(); row++) {
            IAEItemStack key = allKeys.get(row);
            b[row] = infiniteSupply[row] ? BigInteger.ZERO : demands.getOrDefault(key, BigInteger.ZERO);
            deficitCol[row] = columns.size();
            Map<Integer, BigInteger> deficit = new TreeMap<>();
            if (!infiniteSupply[row]) {
                deficit.put(row, BigInteger.ONE);
            }
            columns.add(deficit);
            lower.add(BigInteger.ZERO);
            upper.add(infiniteSupply[row] ? BigInteger.ZERO : null);
        }
        Map<ResourceKey, Integer> depth = depths(patterns, variantsByPattern, demands.keySet());
        int maxDepth = 0;
        for (int value : depth.values()) {
            maxDepth = Math.max(maxDepth, value);
        }
        BigInteger[] cost = new BigInteger[columns.size()];
        java.util.Arrays.fill(cost, BigInteger.ZERO);
        for (int row = 0; row < deficitCol.length; row++) {
            if (!infiniteSupply[row]) {
                ResourceKey key = ResourceKey.from(allKeys.get(row));
                int value = key == null ? maxDepth : depth.getOrDefault(key, maxDepth);
                int weight = maxDepth - value + 1;
                cost[deficitCol[row]] = BigInteger.valueOf(Math.max(1, weight));
            }
        }
        return new IntegerModel(IntegerModel.resourceSnapshots(allKeys), allKeys, variables, structural, kindArray,
                columns, links, seeds, auxiliary, b, cost, lower.toArray(new BigInteger[0]),
                upper.toArray(new BigInteger[0]), deficitCol, sourceColumns, infiniteSupply, internalRaw.size());
    }

    /** 资源到根需求的最短样板深度；缺料越接近根，权重越大。 */
    private static Map<ResourceKey, Integer> depths(List<ICraftingPatternDetails> patterns,
            Map<ICraftingPatternDetails, List<Map<IAEItemStack, Long>>> variantsByPattern,
            Set<IAEItemStack> roots) {
        Map<ResourceKey, Set<ResourceKey>> edges = new HashMap<>();
        for (ICraftingPatternDetails pattern : patterns) {
            IAEItemStack[] outputs = pattern.getCondensedOutputs();
            if (outputs == null) continue;
            for (Map<IAEItemStack, Long> variant : variantsByPattern.getOrDefault(pattern,
                    Collections.<Map<IAEItemStack, Long>>emptyList())) {
                for (IAEItemStack input : RecipeMathematics.condensedInputs(pattern, variant).keySet()) {
                    ResourceKey from = ResourceKey.from(input);
                    if (from == null) continue;
                    for (IAEItemStack output : outputs) {
                        ResourceKey to = ResourceKey.from(output);
                        if (to != null) {
                            edges.computeIfAbsent(to, ignored -> new java.util.LinkedHashSet<>()).add(from);
                        }
                    }
                }
            }
        }
        Map<ResourceKey, Integer> depth = new LinkedHashMap<>();
        ArrayDeque<ResourceKey> queue = new ArrayDeque<>();
        for (IAEItemStack root : roots) {
            ResourceKey key = ResourceKey.from(root);
            if (key != null && !depth.containsKey(key)) {
                depth.put(key, 0);
                queue.add(key);
            }
        }
        while (!queue.isEmpty()) {
            ResourceKey current = queue.removeFirst();
            int next = depth.get(current) + 1;
            for (ResourceKey child : edges.getOrDefault(current, Collections.<ResourceKey>emptySet())) {
                if (!depth.containsKey(child)) {
                    depth.put(child, next);
                    queue.addLast(child);
                }
            }
        }
        return depth;
    }

    private static Map<Integer, BigInteger> remapColumns(Map<Integer, BigInteger> source, int[] columnMap) {
        Map<Integer, BigInteger> result = new TreeMap<>();
        for (Map.Entry<Integer, BigInteger> entry : source.entrySet()) {
            result.put(columnMap[entry.getKey()], entry.getValue());
        }
        return result;
    }

    private static IntegerModel.CoverRow equality(int execution, int output) {
        Map<Integer, BigInteger> forward = new TreeMap<>();
        forward.put(execution, BigInteger.ONE);
        forward.put(output, BigInteger.ONE.negate());
        Map<Integer, BigInteger> reverse = new TreeMap<>();
        reverse.put(execution, BigInteger.ONE.negate());
        reverse.put(output, BigInteger.ONE);
        return new IntegerModel.CoverRow(forward, BigInteger.ZERO, reverse);
    }

    private static IntegerModel.CoverRow lowerLink(int execution, int activation) {
        Map<Integer, BigInteger> row = new TreeMap<>();
        row.put(execution, BigInteger.ONE);
        row.put(activation, BigInteger.ONE.negate());
        return new IntegerModel.CoverRow(row, BigInteger.ZERO);
    }

    private static boolean hasProducer(NetworkPatternIndex index, IAEItemStack key) {
        return !index.patternsFor(key).isEmpty();
    }

    private static boolean consumersAllInUnit(NetworkPatternIndex index, IAEItemStack key,
            Set<ICraftingPatternDetails> unitPatterns) {
        for (ICraftingPatternDetails consumer : index.consumersOf(key)) {
            if (!unitPatterns.contains(consumer)) {
                return false;
            }
        }
        return true;
    }

    private static void merge(Map<Integer, BigInteger> map, int key, BigInteger value) {
        map.merge(key, value, BigInteger::add);
    }

    private static void merge(Map<IAEItemStack, BigInteger> map, IAEItemStack key, BigInteger value) {
        map.merge(key, value, BigInteger::add);
    }

    private static final class SeedRequirement {
        final int row;
        final BigInteger amount;

        SeedRequirement(int row, BigInteger amount) {
            this.row = row;
            this.amount = amount;
        }
    }
}

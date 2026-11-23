package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

/** 按生产活动及辅助链接拆分独立资源分量；库存来源不制造分量间连接。 */
final class IntegerModelComponents {
    private IntegerModelComponents() {
    }

    static Decomposition decompose(IntegerModel model) {
        int rows = model.keys.size();
        boolean[] fixedZero = ActivityDominance.fixedZeroColumns(model);
        int[] deficitColumns = model.deficitCol();
        for (int row = 0; row < rows; row++) {
            Map<Integer, BigInteger> deficit = model.columns.get(deficitColumns[row]);
            for (Map.Entry<Integer, BigInteger> entry : deficit.entrySet()) {
                if (entry.getKey() != row || !entry.getValue().equals(BigInteger.ONE)) {
                    return Decomposition.original(model);
                }
            }
        }
        BigInteger[] rhs = model.b();
        boolean[] infinite = model.infiniteSupply();
        int[] sources = model.sourceCol();
        boolean[] eliminated = new boolean[rows];
        int eliminatedCount = 0;
        int fixedZeroCount = 0;
        for (boolean fixed : fixedZero) {
            if (fixed) {
                fixedZeroCount++;
            }
        }
        for (int row = 0; row < rows; row++) {
            if (infinite[row]) {
                eliminated[row] = true;
                eliminatedCount++;
                continue;
            }
            boolean hasActivity = false;
            boolean positive = false;
            boolean negative = false;
            for (int col = 0; col < model.structuralColumns; col++) {
                if (col < fixedZero.length && fixedZero[col] || col == sources[row]
                        || model.kind(col) == IntegerModel.ActivityKind.INVENTORY_SOURCE) {
                    continue;
                }
                BigInteger value = model.columns.get(col).get(row);
                if (value == null) {
                    continue;
                }
                hasActivity = true;
                positive |= value.signum() > 0;
                negative |= value.signum() < 0;
            }
            if (!hasActivity || rhs[row].signum() == 0 && !negative) {
                eliminated[row] = true;
                eliminatedCount++;
            }
        }
        int[] parent = new int[rows];
        for (int row = 0; row < rows; row++) {
            parent[row] = row;
        }
        boolean[] usedColumns = new boolean[model.structuralColumns];
        for (int col = 0; col < model.structuralColumns; col++) {
            if (col < fixedZero.length && fixedZero[col]
                    || model.kind(col) == IntegerModel.ActivityKind.INVENTORY_SOURCE) {
                continue;
            }
            int first = -1;
            for (int row : model.columns.get(col).keySet()) {
                if (eliminated[row]) {
                    continue;
                }
                usedColumns[col] = true;
                if (first < 0) {
                    first = row;
                } else {
                    union(parent, first, row);
                }
            }
        }
        for (int row = 0; row < rows; row++) {
            if (!eliminated[row] && sources[row] >= 0) {
                usedColumns[sources[row]] = true;
            }
        }
        for (IntegerModel.CoverRow constraint : model.auxiliaryRows) {
            int first = -1;
            for (int col : constraint.coefficients.keySet()) {
                for (int row : model.columns.get(col).keySet()) {
                    if (eliminated[row]) {
                        continue;
                    }
                    if (first < 0) {
                        first = row;
                    } else {
                        union(parent, first, row);
                    }
                }
            }
        }
        Map<Integer, List<Integer>> grouped = new HashMap<>();
        for (int row = 0; row < rows; row++) {
            if (!eliminated[row]) {
                grouped.computeIfAbsent(root(parent, row), ignored -> new ArrayList<>()).add(row);
            }
        }
        List<List<Integer>> groups = new ArrayList<>(grouped.values());
        groups.sort(Comparator.comparingInt(group -> group.get(0)));
        boolean allUsed = true;
        for (boolean used : usedColumns) {
            allUsed &= used;
        }
        if (eliminatedCount == 0 && groups.size() <= 1 && allUsed) {
            return Decomposition.original(model);
        }
        BigInteger[] lower = model.lower();
        BigInteger[] upper = model.upper();
        List<Part> result = new ArrayList<>();
        for (List<Integer> group : groups) {
            result.add(part(model, group, deficitColumns, rhs, lower, upper, infinite, fixedZero));
        }
        return new Decomposition(result, eliminated, eliminatedCount + fixedZeroCount);
    }

    private static Part part(IntegerModel source, List<Integer> group, int[] sourceDeficitColumns,
            BigInteger[] rhs, BigInteger[] lower, BigInteger[] upper, boolean[] infinite, boolean[] fixedZero) {
        java.util.Set<Integer> groupRows = new java.util.HashSet<>(group);
        boolean[] active = new boolean[source.structuralColumns];
        for (int col = 0; col < source.structuralColumns; col++) {
            if (col < fixedZero.length && fixedZero[col]) {
                continue;
            }
            for (int row : source.columns.get(col).keySet()) {
                if (groupRows.contains(row)) {
                    active[col] = true;
                    break;
                }
            }
        }
        for (IntegerModel.CoverRow row : source.auxiliaryRows) {
            boolean touches = false;
            for (int col : row.coefficients.keySet()) {
                touches |= active[col];
            }
            if (touches) {
                for (int col : row.coefficients.keySet()) {
                    active[col] = true;
                }
            }
        }
        for (IntegerModel.SeedActivation seed : source.seedActivations) {
            if ((active[seed.executionColumn] || active[seed.activationColumn]) && !group.contains(seed.resourceRow)) {
                group.add(seed.resourceRow);
            }
        }
        java.util.Collections.sort(group);
        int[] rowMap = new int[source.keys.size()];
        Arrays.fill(rowMap, -1);
        List<ResourceKey> resources = new ArrayList<>();
        List<IAEItemStack> keys = new ArrayList<>();
        int rawRows = 0;
        for (int localRow = 0; localRow < group.size(); localRow++) {
            int sourceRow = group.get(localRow);
            rowMap[sourceRow] = localRow;
            resources.add(source.resources.get(sourceRow));
            keys.add(source.keys.get(sourceRow));
            if (sourceRow >= source.keys.size() - source.rawRows) {
                rawRows++;
            }
        }
        int[] columnMap = new int[source.structuralColumns];
        Arrays.fill(columnMap, -1);
        List<IntegerModel.Variable> variables = new ArrayList<>();
        List<IntegerModel.ActivityKind> kinds = new ArrayList<>();
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        List<BigInteger> localLower = new ArrayList<>();
        List<BigInteger> localUpper = new ArrayList<>();
        List<BigInteger> localCost = new ArrayList<>();
        List<Integer> sourceColumns = new ArrayList<>();
        BigInteger[] sourceCost = source.cost();
        int[] sources = source.sourceCol();
        for (int sourceCol = 0; sourceCol < source.structuralColumns; sourceCol++) {
            boolean retained = source.kind(sourceCol) == IntegerModel.ActivityKind.INVENTORY_SOURCE;
            if (retained) {
                retained = false;
                for (int row : group) {
                    if (sources[row] == sourceCol) {
                        retained = true;
                        break;
                    }
                }
            } else {
                retained = active[sourceCol];
            }
            if (!retained) {
                continue;
            }
            columnMap[sourceCol] = columns.size();
            if (sourceCol < source.variables.size()) {
                variables.add(source.variables.get(sourceCol));
            }
            kinds.add(source.kind(sourceCol));
            columns.add(localColumn(source.columns.get(sourceCol), rowMap));
            localLower.add(lower[sourceCol]);
            localUpper.add(upper[sourceCol]);
            localCost.add(sourceCost[sourceCol]);
            sourceColumns.add(sourceCol);
        }
        int structural = columns.size();
        List<IntegerModel.ActivityLink> links = new ArrayList<>();
        for (IntegerModel.ActivityLink link : source.activityLinks) {
            if (columnMap[link.executionColumn] >= 0 && columnMap[link.outputColumn] >= 0) {
                links.add(new IntegerModel.ActivityLink(columnMap[link.executionColumn], columnMap[link.outputColumn]));
            }
        }
        List<IntegerModel.SeedActivation> seeds = new ArrayList<>();
        for (IntegerModel.SeedActivation seed : source.seedActivations) {
            if (columnMap[seed.executionColumn] >= 0 && columnMap[seed.activationColumn] >= 0) {
                seeds.add(new IntegerModel.SeedActivation(columnMap[seed.executionColumn],
                        columnMap[seed.activationColumn], rowMap[seed.resourceRow], seed.amount));
            }
        }
        List<IntegerModel.CoverRow> auxiliary = new ArrayList<>();
        for (IntegerModel.CoverRow row : source.auxiliaryRows) {
            boolean included = true;
            for (int col : row.coefficients.keySet()) {
                included &= columnMap[col] >= 0;
            }
            if (included && !row.coefficients.isEmpty()) {
                auxiliary.add(new IntegerModel.CoverRow(localColumn(row.coefficients, columnMap), row.rhs,
                        localColumn(row.reverseCoefficients, columnMap)));
            }
        }
        int[] localDeficitColumns = new int[group.size()];
        int[] localSources = new int[group.size()];
        BigInteger[] localB = new BigInteger[group.size()];
        boolean[] localInfinite = new boolean[group.size()];
        int[] sourceRows = new int[group.size()];
        int[] sourceDeficits = new int[group.size()];
        for (int localRow = 0; localRow < group.size(); localRow++) {
            int sourceRow = group.get(localRow);
            localSources[localRow] = sources[sourceRow] < 0 ? -1 : columnMap[sources[sourceRow]];
            localDeficitColumns[localRow] = columns.size();
            columns.add(localColumn(source.columns.get(sourceDeficitColumns[sourceRow]), rowMap));
            localLower.add(BigInteger.ZERO);
            localUpper.add(infinite[sourceRow] ? BigInteger.ZERO : null);
            localCost.add(sourceCost[sourceDeficitColumns[sourceRow]]);
            localB[localRow] = rhs[sourceRow];
            localInfinite[localRow] = infinite[sourceRow];
            sourceRows[localRow] = sourceRow;
            sourceDeficits[localRow] = sourceDeficitColumns[sourceRow];
        }
        IntegerModel model = new IntegerModel(resources, keys, variables, structural,
                kinds.toArray(new IntegerModel.ActivityKind[0]), columns, links, seeds, auxiliary, localB,
                localCost.toArray(new BigInteger[0]), localLower.toArray(new BigInteger[0]),
                localUpper.toArray(new BigInteger[0]), localDeficitColumns, localSources, localInfinite, rawRows);
        return new Part(model, sourceRows, sourceColumns.stream().mapToInt(Integer::intValue).toArray(),
                sourceDeficits);
    }

    private static Map<Integer, BigInteger> localColumn(Map<Integer, BigInteger> source, int[] rowMap) {
        Map<Integer, BigInteger> result = new TreeMap<>();
        for (Map.Entry<Integer, BigInteger> entry : source.entrySet()) {
            int localRow = rowMap[entry.getKey()];
            if (localRow >= 0) {
                result.put(localRow, entry.getValue());
            }
        }
        return result;
    }

    private static int root(int[] parent, int value) {
        while (parent[value] != value) {
            parent[value] = parent[parent[value]];
            value = parent[value];
        }
        return value;
    }

    private static void union(int[] parent, int a, int b) {
        int rootA = root(parent, a);
        int rootB = root(parent, b);
        if (rootA != rootB) {
            parent[Math.max(rootA, rootB)] = Math.min(rootA, rootB);
        }
    }

    static final class Decomposition {
        final List<Part> parts;
        final boolean[] eliminatedRows;
        final int eliminatedCount;

        Decomposition(List<Part> parts, boolean[] eliminatedRows, int eliminatedCount) {
            this.parts = parts;
            this.eliminatedRows = eliminatedRows;
            this.eliminatedCount = eliminatedCount;
        }

        static Decomposition original(IntegerModel model) {
            return new Decomposition(java.util.Collections.singletonList(Part.original(model)),
                    new boolean[model.keys.size()], 0);
        }
    }

    static final class Part {
        final IntegerModel model;
        final int[] sourceRows;
        final int[] sourceColumns;
        final int[] sourceDeficitColumns;

        Part(IntegerModel model, int[] sourceRows, int[] sourceColumns, int[] sourceDeficitColumns) {
            this.model = model;
            this.sourceRows = sourceRows;
            this.sourceColumns = sourceColumns;
            this.sourceDeficitColumns = sourceDeficitColumns;
        }

        static Part original(IntegerModel model) {
            int[] rows = new int[model.keys.size()];
            for (int row = 0; row < rows.length; row++) {
                rows[row] = row;
            }
            int[] columns = new int[model.structuralColumns];
            for (int col = 0; col < columns.length; col++) {
                columns[col] = col;
            }
            return new Part(model, rows, columns, model.deficitCol());
        }
    }
}

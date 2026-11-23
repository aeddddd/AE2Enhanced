package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

/** 分隔资源及其相邻活动；条件分量保留主活动对资源行右端的全部影响。 */
final class SeparatorModel {
    private static final int MAX_STEPS = 5;
    private static final int MAX_PART_ROWS = 96;
    private static final int MAX_CANDIDATES = 32;
    private static final int EARLY_ABORT_ROWS = 256;
    private static final int MAX_AUXILIARY_ROWS = 32;

    final IntegerModel model;
    final Part master;
    final List<Part> parts;
    final List<String> separatorKeys;
    final int largestPartRows;

    private SeparatorModel(IntegerModel model, Part master, List<Part> parts, List<String> separatorKeys,
            int largestPartRows) {
        this.model = model;
        this.master = master;
        this.parts = parts;
        this.separatorKeys = separatorKeys;
        this.largestPartRows = largestPartRows;
    }

    static SeparatorModel create(IntegerModel model, List<Integer> demandRows, SearchBudget budget)
            throws InterruptedException {
        if (model.keys.size() > EARLY_ABORT_ROWS && model.auxiliaryRows.size() > MAX_AUXILIARY_ROWS) {
            return null;
        }
        List<Set<Integer>> outgoing = new ArrayList<>();
        List<Set<Integer>> incoming = new ArrayList<>();
        for (int row = 0; row < model.keys.size(); row++) {
            outgoing.add(new TreeSet<>());
            incoming.add(new TreeSet<>());
        }
        for (int col = 0; col < model.variables.size(); col++) {
            for (Map.Entry<Integer, BigInteger> output : model.columns.get(col).entrySet()) {
                if (output.getValue().signum() <= 0) {
                    continue;
                }
                for (Map.Entry<Integer, BigInteger> input : model.columns.get(col).entrySet()) {
                    if (input.getValue().signum() < 0) {
                        outgoing.get(output.getKey()).add(input.getKey());
                        incoming.get(input.getKey()).add(output.getKey());
                    }
                }
            }
        }
        Set<Integer> separators = selectSeparators(model, outgoing, incoming, budget);
        if (separators.isEmpty()) {
            return null;
        }
        Set<Integer> masterRows = new TreeSet<>(separators);
        Set<Integer> masterColumns = closeMaster(model, masterRows);
        Part master = slice(model, demandRows, masterRows, masterColumns);
        List<Part> parts = decomposedParts(model, demandRows, masterRows, masterColumns);
        int largest = maxPartRows(parts);
        if (master.model.variables.size() > MAX_PART_ROWS || parts.size() > 512 || largest > MAX_PART_ROWS) {
            return null;
        }
        List<String> keys = new ArrayList<>();
        for (int row : separators) {
            keys.add(StableOrder.keyOf(model.keys.get(row)));
        }
        return new SeparatorModel(model, master, Collections.unmodifiableList(parts), keys, largest);
    }

    private static Set<Integer> selectSeparators(IntegerModel model, List<Set<Integer>> outgoing,
            List<Set<Integer>> incoming, SearchBudget budget) throws InterruptedException {
        Set<Integer> removed = new TreeSet<>();
        int current = conditionalSize(model, removed)[0];
        int[] candidates = candidateRows(outgoing, incoming);
        for (int step = 0; step < MAX_STEPS && current > 64; step++) {
            int bestRow = -1;
            int[] best = null;
            for (int at = 0; at < candidates.length; at++) {
                int row = candidates[at];
                if ((at & 15) == 0) {
                    budget.check();
                }
                if (removed.contains(row)) {
                    continue;
                }
                removed.add(row);
                int[] sizes = conditionalSize(model, removed);
                removed.remove(row);
                if (best == null || sizes[0] < best[0]
                        || sizes[0] == best[0] && (sizes[1] < best[1] || sizes[1] == best[1] && row < bestRow)) {
                    bestRow = row;
                    best = sizes;
                }
            }
            if (bestRow < 0 || best[0] >= current) {
                break;
            }
            removed.add(bestRow);
            current = best[0];
            if (current > EARLY_ABORT_ROWS) {
                break;
            }
        }
        return current <= MAX_PART_ROWS ? removed : Collections.emptySet();
    }

    private static int[] candidateRows(List<Set<Integer>> outgoing, List<Set<Integer>> incoming) {
        List<Integer> rows = new ArrayList<>();
        for (int row = 0; row < outgoing.size(); row++) {
            int degree = outgoing.get(row).size() + incoming.get(row).size();
            if (degree >= 3) {
                rows.add(row);
            }
        }
        rows.sort((left, right) -> {
            int leftDegree = outgoing.get(left).size() + incoming.get(left).size();
            int rightDegree = outgoing.get(right).size() + incoming.get(right).size();
            return rightDegree == leftDegree ? Integer.compare(left, right) : Integer.compare(rightDegree, leftDegree);
        });
        return rows.stream().limit(MAX_CANDIDATES).mapToInt(Integer::intValue).toArray();
    }

    private static int[] conditionalSize(IntegerModel model, Set<Integer> removed) {
        Set<Integer> masterRows = new TreeSet<>(removed);
        Set<Integer> masterColumns = closeMaster(model, masterRows);
        int largest = 0;
        int second = 0;
        for (Set<Integer> group : groups(model, masterRows, masterColumns)) {
            int size = 0;
            for (int node : group) {
                if (node < model.keys.size()) {
                    size++;
                }
            }
            if (size >= largest) {
                second = largest;
                largest = size;
            } else if (size > second) {
                second = size;
            }
        }
        return new int[] { largest, second, 0 };
    }

    private static List<Part> decomposedParts(IntegerModel model, List<Integer> demandRows, Set<Integer> masterRows,
            Set<Integer> masterColumns) {
        Set<Integer> remainingRows = new TreeSet<>();
        for (int row = 0; row < model.keys.size(); row++) {
            if (!masterRows.contains(row)) {
                remainingRows.add(row);
            }
        }
        Set<Integer> remainingColumns = new TreeSet<>();
        for (int col = 0; col < model.structuralColumns; col++) {
            if (!masterColumns.contains(col)) {
                remainingColumns.add(col);
            }
        }
        Part remaining = slice(model, demandRows, remainingRows, remainingColumns);
        IntegerModelComponents.Decomposition decomposition = IntegerModelComponents.decompose(remaining.model);
        List<Part> result = new ArrayList<>();
        for (IntegerModelComponents.Part part : decomposition.parts) {
            int[] sourceRows = map(part.sourceRows, remaining.sourceRows);
            int[] sourceColumns = map(part.sourceColumns, remaining.sourceColumns);
            int[] sourceDeficits = map(part.sourceRows, remaining.sourceDeficits);
            int[] sourceVariables = map(part.sourceColumns, remaining.sourceColumns);
            List<Integer> localDemands = new ArrayList<>();
            for (int index = 0; index < sourceRows.length; index++) {
                if (demandRows.contains(sourceRows[index])) {
                    localDemands.add(index);
                }
            }
            result.add(new Part(part.model, sourceRows, sourceColumns, sourceDeficits, sourceVariables, localDemands));
        }
        for (int row = 0; row < decomposition.eliminatedRows.length; row++) {
            if (!decomposition.eliminatedRows[row] || remaining.model.infiniteSupply()[row]) {
                continue;
            }
            int sourceRow = remaining.sourceRows[row];
            boolean touched = false;
            for (int col : masterColumns) {
                if (model.columns.get(col).containsKey(sourceRow)) {
                    touched = true;
                    break;
                }
            }
            if (touched) {
                Set<Integer> columns = new TreeSet<>();
                int source = model.sourceCol()[sourceRow];
                if (source >= 0) {
                    columns.add(source);
                }
                result.add(slice(model, demandRows, java.util.Collections.singleton(sourceRow), columns));
            }
        }
        return result;
    }

    private static int maxPartRows(List<Part> parts) {
        int largest = 0;
        for (Part part : parts) {
            largest = Math.max(largest, part.model.keys.size());
        }
        return largest;
    }

    private static int[] map(int[] values, int[] mapping) {
        int[] result = new int[values.length];
        for (int index = 0; index < values.length; index++) {
            result[index] = mapping[values[index]];
        }
        return result;
    }

    private static Set<Integer> closeMaster(IntegerModel model, Set<Integer> masterRows) {
        Set<Integer> masterColumns = new TreeSet<>();
        for (int row : masterRows) {
            int source = model.sourceCol()[row];
            if (source >= 0) {
                masterColumns.add(source);
            }
        }
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int col = 0; col < model.structuralColumns; col++) {
                if (masterColumns.contains(col)) {
                    continue;
                }
                for (int row : model.columns.get(col).keySet()) {
                    if (masterRows.contains(row)) {
                        changed |= masterColumns.add(col);
                        break;
                    }
                }
            }
            for (IntegerModel.ActivityLink link : model.activityLinks) {
                if (masterColumns.contains(link.executionColumn) || masterColumns.contains(link.outputColumn)) {
                    changed |= masterColumns.add(link.executionColumn);
                    changed |= masterColumns.add(link.outputColumn);
                }
            }
            for (IntegerModel.SeedActivation seed : model.seedActivations) {
                if (masterColumns.contains(seed.executionColumn) || masterColumns.contains(seed.activationColumn)) {
                    changed |= masterColumns.add(seed.executionColumn);
                    changed |= masterColumns.add(seed.activationColumn);
                    if (masterRows.add(seed.resourceRow)) {
                        changed = true;
                        int source = model.sourceCol()[seed.resourceRow];
                        if (source >= 0) {
                            changed |= masterColumns.add(source);
                        }
                    }
                }
            }
            for (IntegerModel.CoverRow row : model.auxiliaryRows) {
                if (touches(masterColumns, row.coefficients) || touches(masterColumns, row.reverseCoefficients)) {
                    changed |= masterColumns.addAll(row.coefficients.keySet());
                    changed |= masterColumns.addAll(row.reverseCoefficients.keySet());
                }
            }
        }
        return masterColumns;
    }


    private static List<Set<Integer>> groups(IntegerModel model, Set<Integer> masterRows,
            Set<Integer> masterColumns) {
        int rows = model.keys.size();
        int[] parent = new int[rows + model.structuralColumns];
        for (int node = 0; node < parent.length; node++) {
            parent[node] = node;
        }
        for (int col = 0; col < model.structuralColumns; col++) {
            if (masterColumns.contains(col)) {
                continue;
            }
            int first = -1;
            for (int row : model.columns.get(col).keySet()) {
                if (!masterRows.contains(row)) {
                    if (first < 0) {
                        first = row;
                    } else {
                        union(parent, first, row);
                    }
                    union(parent, first, rows + col);
                }
            }
        }
        for (IntegerModel.ActivityLink link : model.activityLinks) {
            unionColumns(parent, rows, masterColumns, link.executionColumn, link.outputColumn);
        }
        for (IntegerModel.SeedActivation seed : model.seedActivations) {
            unionColumns(parent, rows, masterColumns, seed.executionColumn, seed.activationColumn);
            if (!masterColumns.contains(seed.executionColumn) && !masterRows.contains(seed.resourceRow)) {
                union(parent, rows + seed.executionColumn, seed.resourceRow);
            }
        }
        for (IntegerModel.CoverRow row : model.auxiliaryRows) {
            unionColumns(parent, rows, masterColumns, row.coefficients);
            unionColumns(parent, rows, masterColumns, row.reverseCoefficients);
        }
        Map<Integer, Set<Integer>> grouped = new TreeMap<>();
        for (int row = 0; row < rows; row++) {
            if (!masterRows.contains(row)) {
                grouped.computeIfAbsent(root(parent, row), ignored -> new TreeSet<>()).add(row);
            }
        }
        for (int col = 0; col < model.structuralColumns; col++) {
            if (!masterColumns.contains(col)) {
                grouped.computeIfAbsent(root(parent, rows + col), ignored -> new TreeSet<>()).add(rows + col);
            }
        }
        return new ArrayList<>(grouped.values());
    }

    private static void unionColumns(int[] parent, int rows, Set<Integer> master, Map<Integer, BigInteger> columns) {
        int first = -1;
        for (int col : columns.keySet()) {
            if (!master.contains(col)) {
                if (first < 0) {
                    first = col;
                } else {
                    union(parent, rows + first, rows + col);
                }
            }
        }
    }

    private static void unionColumns(int[] parent, int rows, Set<Integer> master, int first, int second) {
        if (!master.contains(first) && !master.contains(second)) {
            union(parent, rows + first, rows + second);
        }
    }

    private static int root(int[] parent, int node) {
        while (parent[node] != node) {
            parent[node] = parent[parent[node]];
            node = parent[node];
        }
        return node;
    }

    private static void union(int[] parent, int first, int second) {
        int a = root(parent, first);
        int b = root(parent, second);
        if (a != b) {
            parent[Math.max(a, b)] = Math.min(a, b);
        }
    }

    private static boolean touches(Set<Integer> master, Map<Integer, BigInteger> columns) {
        for (int col : columns.keySet()) {
            if (master.contains(col)) {
                return true;
            }
        }
        return false;
    }

    private static Part slice(IntegerModel source, List<Integer> demandRows, Set<Integer> selectedRows,
            Set<Integer> selectedColumns) {
        int[] rowMap = new int[source.keys.size()];
        Arrays.fill(rowMap, -1);
        List<ResourceKey> resources = new ArrayList<>();
        List<appeng.api.storage.data.IAEItemStack> keys = new ArrayList<>();
        List<Integer> sourceRows = new ArrayList<>();
        int rawRows = 0;
        for (int row : selectedRows) {
            rowMap[row] = keys.size();
            sourceRows.add(row);
            resources.add(source.resources.get(row));
            keys.add(source.keys.get(row));
            if (row >= source.keys.size() - source.rawRows) {
                rawRows++;
            }
        }
        int[] columnMap = new int[source.structuralColumns];
        Arrays.fill(columnMap, -1);
        List<IntegerModel.Variable> variables = new ArrayList<>();
        List<IntegerModel.ActivityKind> kinds = new ArrayList<>();
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        List<BigInteger> lower = new ArrayList<>();
        List<BigInteger> upper = new ArrayList<>();
        List<BigInteger> cost = new ArrayList<>();
        List<Integer> sourceColumns = new ArrayList<>();
        List<Integer> sourceVariables = new ArrayList<>();
        BigInteger[] sourceCost = source.cost();
        BigInteger[] sourceLower = source.lower();
        BigInteger[] sourceUpper = source.upper();
        for (int col : selectedColumns) {
            columnMap[col] = columns.size();
            if (col < source.variables.size()) {
                variables.add(source.variables.get(col));
                sourceVariables.add(col);
            }
            kinds.add(source.kind(col));
            columns.add(localColumn(source.columns.get(col), rowMap));
            lower.add(sourceLower[col]);
            upper.add(sourceUpper[col]);
            cost.add(sourceCost[col]);
            sourceColumns.add(col);
        }
        int structural = columns.size();
        List<IntegerModel.ActivityLink> links = new ArrayList<>();
        for (IntegerModel.ActivityLink link : source.activityLinks) {
            if (columnMap[link.executionColumn] >= 0 && columnMap[link.outputColumn] >= 0) {
                links.add(new IntegerModel.ActivityLink(columnMap[link.executionColumn],
                        columnMap[link.outputColumn]));
            }
        }
        List<IntegerModel.SeedActivation> seeds = new ArrayList<>();
        for (IntegerModel.SeedActivation seed : source.seedActivations) {
            if (columnMap[seed.executionColumn] >= 0 && columnMap[seed.activationColumn] >= 0
                    && rowMap[seed.resourceRow] >= 0) {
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
            for (int col : row.reverseCoefficients.keySet()) {
                included &= columnMap[col] >= 0;
            }
            if (included && !row.coefficients.isEmpty()) {
                auxiliary.add(new IntegerModel.CoverRow(localColumn(row.coefficients, columnMap), row.rhs,
                        localColumn(row.reverseCoefficients, columnMap)));
            }
        }
        int[] deficitColumns = new int[selectedRows.size()];
        int[] sources = new int[selectedRows.size()];
        int[] sourceDeficits = new int[selectedRows.size()];
        BigInteger[] b = new BigInteger[selectedRows.size()];
        boolean[] infinite = new boolean[selectedRows.size()];
        BigInteger[] sourceB = source.b();
        boolean[] sourceInfinite = source.infiniteSupply();
        int[] sourceStock = source.sourceCol();
        int[] sourceDeficit = source.deficitCol();
        for (int local = 0; local < selectedRows.size(); local++) {
            int row = sourceRows.get(local);
            sources[local] = sourceStock[row] < 0 ? -1 : columnMap[sourceStock[row]];
            deficitColumns[local] = columns.size();
            columns.add(localColumn(source.columns.get(sourceDeficit[row]), rowMap));
            lower.add(BigInteger.ZERO);
            infinite[local] = sourceInfinite[row];
            upper.add(infinite[local] ? BigInteger.ZERO : null);
            cost.add(sourceCost[sourceDeficit[row]]);
            b[local] = sourceB[row];
            sourceDeficits[local] = sourceDeficit[row];
        }
        IntegerModel model = new IntegerModel(resources, keys, variables, structural,
                kinds.toArray(new IntegerModel.ActivityKind[0]), columns, links, seeds, auxiliary, b,
                cost.toArray(new BigInteger[0]), lower.toArray(new BigInteger[0]), upper.toArray(new BigInteger[0]),
                deficitColumns, sources, infinite, rawRows);
        List<Integer> localDemands = new ArrayList<>();
        for (int row : demandRows) {
            if (rowMap[row] >= 0) {
                localDemands.add(rowMap[row]);
            }
        }
        return new Part(model, sourceRows.stream().mapToInt(Integer::intValue).toArray(),
                sourceColumns.stream().mapToInt(Integer::intValue).toArray(), sourceDeficits,
                sourceVariables.stream().mapToInt(Integer::intValue).toArray(), localDemands);
    }

    private static Map<Integer, BigInteger> localColumn(Map<Integer, BigInteger> source, int[] rowMap) {
        Map<Integer, BigInteger> result = new TreeMap<>();
        for (Map.Entry<Integer, BigInteger> entry : source.entrySet()) {
            int row = rowMap[entry.getKey()];
            if (row >= 0) {
                result.put(row, entry.getValue());
            }
        }
        return result;
    }

    static final class Part {
        final IntegerModel model;
        final int[] sourceRows;
        final int[] sourceColumns;
        final int[] sourceDeficits;
        final int[] sourceVariables;
        final List<Integer> demandRows;

        Part(IntegerModel model, int[] sourceRows, int[] sourceColumns, int[] sourceDeficits, int[] sourceVariables,
                List<Integer> demandRows) {
            this.model = model;
            this.sourceRows = sourceRows;
            this.sourceColumns = sourceColumns;
            this.sourceDeficits = sourceDeficits;
            this.sourceVariables = sourceVariables;
            this.demandRows = demandRows;
        }

        IntegerSolver.Problem conditionalProblem(SeparatorModel parent, Rational[] master) {
            IntegerSolver.Problem base = IntegerSolver.baseProblem(this.model);
            for (int index = 0; index < base.sourceRows.length; index++) {
                int localRow = base.sourceRows[index];
                if (localRow < 0) {
                    continue;
                }
                Rational adjustment = Rational.ZERO;
                int sourceRow = this.sourceRows[localRow];
                for (int col : parent.master.sourceColumns) {
                    BigInteger coefficient = parent.model.columns.get(col).get(sourceRow);
                    if (coefficient != null && master[col].signum() != 0) {
                        adjustment = adjustment.add(Rational.of(coefficient).multiply(master[col]));
                    }
                }
                base.rhs.set(index, base.rhs.get(index).subtract(adjustment));
            }
            return base;
        }

        Rational[] gradient(SeparatorModel parent, IntegerSolver.ContinuousStage stage) {
            Rational[] gradient = new Rational[parent.model.structuralColumns];
            Arrays.fill(gradient, Rational.ZERO);
            IntegerSolver.Problem base = IntegerSolver.baseProblem(this.model);
            Rational[] witness = stage.farkas != null ? stage.farkas : stage.dual;

            for (int index = 0; index < base.sourceRows.length; index++) {
                int localRow = base.sourceRows[index];
                if (localRow < 0 || witness[index].signum() == 0) {
                    continue;
                }
                int sourceRow = this.sourceRows[localRow];
                Rational dual = witness[index];
                for (int col : parent.master.sourceColumns) {
                    BigInteger coefficient = parent.model.columns.get(col).get(sourceRow);
                    if (coefficient != null) {
                        gradient[col] = gradient[col].subtract(dual.multiply(Rational.of(coefficient)));
                    }
                }
            }
            return gradient;
        }

        IntegerModel conditionalModel(SeparatorModel parent, BigInteger[] master) {
            BigInteger[] rhs = this.model.b();
            for (int localRow = 0; localRow < rhs.length; localRow++) {
                int sourceRow = this.sourceRows[localRow];
                for (int col : parent.master.sourceColumns) {
                    BigInteger coefficient = parent.model.columns.get(col).get(sourceRow);
                    if (coefficient != null && master[col].signum() != 0) {
                        rhs[localRow] = rhs[localRow].subtract(coefficient.multiply(master[col]));
                    }
                }
            }
            List<IntegerModel.ActivityKind> kinds = new ArrayList<>();
            for (int col = 0; col < this.model.structuralColumns; col++) {
                kinds.add(this.model.kind(col));
            }
            return new IntegerModel(this.model.resources, this.model.keys, this.model.variables,
                    this.model.structuralColumns, kinds.toArray(new IntegerModel.ActivityKind[0]), this.model.columns,
                    this.model.activityLinks, this.model.seedActivations, this.model.auxiliaryRows, rhs,
                    this.model.cost(), this.model.lower(), this.model.upper(), this.model.deficitCol(),
                    this.model.sourceCol(), this.model.infiniteSupply(), this.model.rawRows);
        }
    }
}

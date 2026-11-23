package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 普通库存来源可固定为上限；只有种子占用等共享约束才保留来源变量。 */
final class StockSourceElimination {
    private StockSourceElimination() {
    }

    static IntegerModel apply(IntegerModel model) {
        Set<Integer> seedRows = new HashSet<>();
        for (IntegerModel.SeedActivation seed : model.seedActivations) {
            seedRows.add(seed.resourceRow);
        }
        int[] oldSources = model.sourceCol();
        boolean[] eliminate = new boolean[model.structuralColumns];
        int eliminated = 0;
        for (int row = 0; row < oldSources.length; row++) {
            int source = oldSources[row];
            if (source >= 0 && !seedRows.contains(row)) {
                eliminate[source] = true;
                eliminated++;
            }
        }
        if (eliminated == 0) {
            return model;
        }
        int[] columnMap = new int[model.structuralColumns];
        Arrays.fill(columnMap, -1);
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        List<IntegerModel.ActivityKind> kinds = new ArrayList<>();
        List<BigInteger> lower = new ArrayList<>();
        List<BigInteger> upper = new ArrayList<>();
        BigInteger[] oldUpper = model.upper();
        BigInteger[] oldLower = model.lower();
        for (int col = 0; col < model.structuralColumns; col++) {
            if (eliminate[col]) {
                continue;
            }
            columnMap[col] = columns.size();
            columns.add(model.columns.get(col));
            kinds.add(model.kind(col));
            lower.add(oldLower[col]);
            upper.add(oldUpper[col]);
        }
        BigInteger[] rhs = model.b();
        int[] sources = new int[model.keys.size()];
        Arrays.fill(sources, -1);
        for (int row = 0; row < sources.length; row++) {
            int source = oldSources[row];
            if (source >= 0) {
                if (eliminate[source]) {
                    rhs[row] = rhs[row].subtract(model.stockLimit(row));
                } else {
                    sources[row] = columnMap[source];
                }
            }
        }
        int structural = columns.size();
        int[] deficitColumns = new int[model.keys.size()];
        BigInteger[] cost = new BigInteger[structural + model.keys.size()];
        BigInteger[] oldCost = model.cost();
        for (int col = 0; col < structural; col++) {
            cost[col] = oldCost[col];
        }
        for (int row = 0; row < model.keys.size(); row++) {
            deficitColumns[row] = columns.size();
            columns.add(new TreeMap<>(java.util.Collections.singletonMap(row, BigInteger.ONE)));
            lower.add(BigInteger.ZERO);
            upper.add(null);
            cost[deficitColumns[row]] = oldCost[model.deficitCol()[row]];
        }
        List<IntegerModel.ActivityLink> links = new ArrayList<>();
        for (IntegerModel.ActivityLink link : model.activityLinks) {
            links.add(new IntegerModel.ActivityLink(columnMap[link.executionColumn], columnMap[link.outputColumn]));
        }
        List<IntegerModel.SeedActivation> seeds = new ArrayList<>();
        for (IntegerModel.SeedActivation seed : model.seedActivations) {
            seeds.add(new IntegerModel.SeedActivation(columnMap[seed.executionColumn], columnMap[seed.activationColumn],
                    seed.resourceRow, seed.amount));
        }
        List<IntegerModel.CoverRow> auxiliary = new ArrayList<>();
        for (IntegerModel.CoverRow row : model.auxiliaryRows) {
            auxiliary.add(new IntegerModel.CoverRow(remap(row.coefficients, columnMap), row.rhs,
                    remap(row.reverseCoefficients, columnMap)));
        }
        return new IntegerModel(model.resources, model.keys, model.variables, structural,
                kinds.toArray(new IntegerModel.ActivityKind[0]), columns, links, seeds, auxiliary, rhs, cost,
                lower.toArray(new BigInteger[0]), upper.toArray(new BigInteger[0]), deficitColumns, sources,
                model.infiniteSupply(), model.rawRows);
    }

    private static Map<Integer, BigInteger> remap(Map<Integer, BigInteger> source, int[] columnMap) {
        Map<Integer, BigInteger> result = new TreeMap<>();
        for (Map.Entry<Integer, BigInteger> entry : source.entrySet()) {
            int mapped = columnMap[entry.getKey()];
            if (mapped < 0) {
                throw new IllegalArgumentException("库存消除遗漏共享约束: " + entry.getKey());
            }
            result.put(mapped, entry.getValue());
        }
        return result;
    }
}

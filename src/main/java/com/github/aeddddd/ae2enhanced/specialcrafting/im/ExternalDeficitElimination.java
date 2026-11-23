package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

/** 无库存、无需求的纯外部原料缺料可精确并入活动成本，不在 LP 中保留虚假自由度。 */
final class ExternalDeficitElimination {
    private ExternalDeficitElimination() {
    }

    static Transformation apply(IntegerModel model, List<Integer> demandRows, SearchBudget budget)
            throws InterruptedException {
        boolean[] demand = new boolean[model.keys.size()];
        for (int row : demandRows) {
            demand[row] = true;
        }
        boolean[] seeded = new boolean[model.keys.size()];
        for (IntegerModel.SeedActivation seed : model.seedActivations) {
            seeded[seed.resourceRow] = true;
        }
        boolean[] infinite = model.infiniteSupply();
        int[] sources = model.sourceCol();
        boolean[] eliminate = new boolean[model.keys.size()];
        int count = 0;
        for (int row = 0; row < model.keys.size(); row++) {
            if ((row & 63) == 0) {
                budget.check();
            }
            if (infinite[row] || sources[row] >= 0 || demand[row] || seeded[row] || model.rhs(row).signum() != 0) {
                continue;
            }
            boolean positive = false;
            for (int col = 0; col < model.structuralColumns; col++) {
                BigInteger coefficient = model.columns.get(col).get(row);
                if (coefficient != null && coefficient.signum() > 0) {
                    positive = true;
                    break;
                }
            }
            if (!positive) {
                eliminate[row] = true;
                count++;
            }
        }
        if (count == 0) {
            return null;
        }
        int[] rowMap = new int[model.keys.size()];
        Arrays.fill(rowMap, -1);
        List<ResourceKey> resources = new ArrayList<>();
        List<IAEItemStack> keys = new ArrayList<>();
        List<BigInteger> rhs = new ArrayList<>();
        boolean[] retainedInfinite = new boolean[model.keys.size() - count];
        int removedRaw = 0;
        for (int row = 0; row < model.keys.size(); row++) {
            if (eliminate[row]) {
                removedRaw += row >= model.keys.size() - model.rawRows ? 1 : 0;
                continue;
            }
            rowMap[row] = keys.size();
            resources.add(model.resources.get(row));
            keys.add(model.keys.get(row));
            rhs.add(model.rhs(row));
            retainedInfinite[rowMap[row]] = infinite[row];
        }
        BigInteger[] oldCost = model.cost();
        BigInteger[] cost = new BigInteger[model.columns.size() - count];
        Arrays.fill(cost, BigInteger.ZERO);
        int[] oldDeficits = model.deficitCol();
        for (int col = 0; col < model.structuralColumns; col++) {
            cost[col] = oldCost[col];
        }
        for (int row = 0; row < model.keys.size(); row++) {
            if (!eliminate[row]) {
                continue;
            }
            BigInteger weight = oldCost[oldDeficits[row]];
            for (int col = 0; col < model.structuralColumns; col++) {
                BigInteger coefficient = model.columns.get(col).get(row);
                if (coefficient != null && coefficient.signum() < 0) {
                    cost[col] = cost[col].add(coefficient.negate().multiply(weight));
                }
            }
        }
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        for (int col = 0; col < model.structuralColumns; col++) {
            columns.add(remap(model.columns.get(col), rowMap));
        }
        int structural = model.structuralColumns;
        List<BigInteger> lower = new ArrayList<>();
        List<BigInteger> upper = new ArrayList<>();
        BigInteger[] oldLower = model.lower();
        BigInteger[] oldUpper = model.upper();
        for (int col = 0; col < structural; col++) {
            lower.add(oldLower[col]);
            upper.add(oldUpper[col]);
        }
        int[] deficits = new int[keys.size()];
        int[] retainedSources = new int[keys.size()];
        for (int row = 0; row < model.keys.size(); row++) {
            if (eliminate[row]) {
                continue;
            }
            int local = rowMap[row];
            retainedSources[local] = sources[row];
            deficits[local] = columns.size();
            columns.add(new TreeMap<>(Collections.singletonMap(local, BigInteger.ONE)));
            lower.add(BigInteger.ZERO);
            upper.add(retainedInfinite[local] ? BigInteger.ZERO : null);
            cost[deficits[local]] = oldCost[oldDeficits[row]];
        }
        List<IntegerModel.SeedActivation> seeds = new ArrayList<>();
        for (IntegerModel.SeedActivation seed : model.seedActivations) {
            seeds.add(new IntegerModel.SeedActivation(seed.executionColumn, seed.activationColumn,
                    rowMap[seed.resourceRow], seed.amount));
        }
        return new Transformation(new IntegerModel(resources, keys, model.variables, structural,
                kinds(model), columns, model.activityLinks, seeds, model.auxiliaryRows,
                rhs.toArray(new BigInteger[0]), cost, lower.toArray(new BigInteger[0]),
                upper.toArray(new BigInteger[0]), deficits, retainedSources, retainedInfinite,
                model.rawRows - removedRaw), rowMap, count);
    }

    private static IntegerModel.ActivityKind[] kinds(IntegerModel model) {
        IntegerModel.ActivityKind[] result = new IntegerModel.ActivityKind[model.structuralColumns];
        for (int col = 0; col < result.length; col++) {
            result[col] = model.kind(col);
        }
        return result;
    }

    private static Map<Integer, BigInteger> remap(Map<Integer, BigInteger> source, int[] rowMap) {
        Map<Integer, BigInteger> result = new TreeMap<>();
        for (Map.Entry<Integer, BigInteger> entry : source.entrySet()) {
            if (rowMap[entry.getKey()] >= 0) {
                result.put(rowMap[entry.getKey()], entry.getValue());
            }
        }
        return result;
    }

    static final class Transformation {
        final IntegerModel model;
        final int eliminated;
        private final int[] rowMap;

        Transformation(IntegerModel model, int[] rowMap, int eliminated) {
            this.model = model;
            this.rowMap = rowMap;
            this.eliminated = eliminated;
        }

        List<Integer> demands(List<Integer> source) {
            List<Integer> result = new ArrayList<>();
            for (int row : source) {
                if (this.rowMap[row] < 0) {
                    throw new IllegalArgumentException("外部原料代入遗漏需求行: " + row);
                }
                result.add(this.rowMap[row]);
            }
            return result;
        }
    }
}

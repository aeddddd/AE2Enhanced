package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 将共产链接 y=x 精确代入主活动；原始模型仍负责恢复实际共产数量。 */
final class LinkedOutputElimination {
    private LinkedOutputElimination() {
    }

    static IntegerModel apply(IntegerModel model) {
        if (model.activityLinks.isEmpty()) {
            return model;
        }
        int[] producerOf = new int[model.structuralColumns];
        Arrays.fill(producerOf, -1);
        for (IntegerModel.ActivityLink link : model.activityLinks) {
            if (producerOf[link.outputColumn] >= 0) {
                return model;
            }
            producerOf[link.outputColumn] = link.executionColumn;
        }
        for (IntegerModel.CoverRow row : model.auxiliaryRows) {
            for (IntegerModel.ActivityLink link : model.activityLinks) {
                if (references(row, link.outputColumn) && !isEquality(row, link)) {
                    return model;
                }
            }
        }
        int[] mapping = new int[model.structuralColumns];
        Arrays.fill(mapping, -1);
        BigInteger[] oldLower = model.lower();
        BigInteger[] oldUpper = model.upper();
        BigInteger[] oldCost = model.cost();
        List<IntegerModel.Variable> variables = new ArrayList<>(model.variables);
        List<IntegerModel.ActivityKind> kinds = new ArrayList<>();
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        List<BigInteger> lower = new ArrayList<>();
        List<BigInteger> upper = new ArrayList<>();
        List<BigInteger> cost = new ArrayList<>();
        for (int col = 0; col < model.structuralColumns; col++) {
            if (model.kind(col) == IntegerModel.ActivityKind.LINKED_OUTPUT) {
                continue;
            }
            mapping[col] = columns.size();
            kinds.add(model.kind(col));
            columns.add(model.columns.get(col));
            lower.add(oldLower[col]);
            upper.add(oldUpper[col]);
            cost.add(oldCost[col]);
        }
        for (IntegerModel.ActivityLink link : model.activityLinks) {
            int execution = link.executionColumn;
            int output = link.outputColumn;
            columns.set(execution, merge(columns.get(execution), model.columns.get(output)));
            lower.set(execution, lower.get(execution).max(oldLower[output]));
            upper.set(execution, min(upper.get(execution), oldUpper[output]));
            cost.set(execution, cost.get(execution).add(oldCost[output]));
        }
        for (int col = 0; col < variables.size(); col++) {
            IntegerModel.Variable variable = variables.get(col);
            if (!java.util.Objects.equals(variable.upper, upper.get(col))) {
                variables.set(col, new IntegerModel.Variable(variable.pattern, variable.variantInputs, upper.get(col),
                        variable.externalInputs, variable.rank, variable.activationInputs));
            }
        }
        List<IntegerModel.SeedActivation> seeds = new ArrayList<>();
        for (IntegerModel.SeedActivation seed : model.seedActivations) {
            seeds.add(new IntegerModel.SeedActivation(mapping[seed.executionColumn], mapping[seed.activationColumn],
                    seed.resourceRow, seed.amount));
        }
        List<IntegerModel.CoverRow> auxiliary = new ArrayList<>();
        for (IntegerModel.CoverRow row : model.auxiliaryRows) {
            boolean linkEquality = false;
            for (IntegerModel.ActivityLink link : model.activityLinks) {
                if (isEquality(row, link)) {
                    linkEquality = true;
                    break;
                }
            }
            if (!linkEquality) {
                auxiliary.add(new IntegerModel.CoverRow(remap(row.coefficients, mapping), row.rhs,
                        remap(row.reverseCoefficients, mapping)));
            }
        }
        int structural = columns.size();
        int[] oldSources = model.sourceCol();
        int[] sources = new int[model.keys.size()];
        int[] oldDeficits = model.deficitCol();
        int[] deficits = new int[model.keys.size()];
        boolean[] infinite = model.infiniteSupply();
        for (int row = 0; row < model.keys.size(); row++) {
            sources[row] = oldSources[row] < 0 ? -1 : mapping[oldSources[row]];
            deficits[row] = columns.size();
            columns.add(model.columns.get(oldDeficits[row]));
            lower.add(BigInteger.ZERO);
            upper.add(infinite[row] ? BigInteger.ZERO : null);
            cost.add(oldCost[oldDeficits[row]]);
        }
        return new IntegerModel(model.resources, model.keys, variables, structural,
                kinds.toArray(new IntegerModel.ActivityKind[0]), columns, Collections.emptyList(), seeds, auxiliary,
                model.b(), cost.toArray(new BigInteger[0]), lower.toArray(new BigInteger[0]),
                upper.toArray(new BigInteger[0]), deficits, sources, infinite, model.rawRows);
    }

    private static boolean references(IntegerModel.CoverRow row, int column) {
        return row.coefficients.containsKey(column) || row.reverseCoefficients.containsKey(column);
    }

    private static boolean isEquality(IntegerModel.CoverRow row, IntegerModel.ActivityLink link) {
        return row.rhs.signum() == 0
                && row.coefficients.equals(equality(link.executionColumn, link.outputColumn, false))
                && row.reverseCoefficients.equals(equality(link.executionColumn, link.outputColumn, true));
    }

    private static Map<Integer, BigInteger> equality(int execution, int output, boolean reverse) {
        Map<Integer, BigInteger> result = new TreeMap<>();
        BigInteger sign = reverse ? BigInteger.ONE.negate() : BigInteger.ONE;
        result.put(execution, sign);
        result.put(output, sign.negate());
        return result;
    }

    private static Map<Integer, BigInteger> merge(Map<Integer, BigInteger> target, Map<Integer, BigInteger> output) {
        Map<Integer, BigInteger> result = new TreeMap<>(target);
        for (Map.Entry<Integer, BigInteger> entry : output.entrySet()) {
            result.merge(entry.getKey(), entry.getValue(), BigInteger::add);
        }
        result.values().removeIf(value -> value.signum() == 0);
        return result;
    }

    private static Map<Integer, BigInteger> remap(Map<Integer, BigInteger> source, int[] mapping) {
        Map<Integer, BigInteger> result = new TreeMap<>();
        for (Map.Entry<Integer, BigInteger> entry : source.entrySet()) {
            int mapped = mapping[entry.getKey()];
            if (mapped < 0) {
                throw new IllegalArgumentException("共产代入遗漏辅助约束: " + entry.getKey());
            }
            result.put(mapped, entry.getValue());
        }
        return result;
    }

    private static BigInteger min(BigInteger left, BigInteger right) {
        return left == null ? right : right == null ? left : left.min(right);
    }
}

package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 可证明的活动支配：同主产物且逐资源不更差，才允许把劣活动固定为零。 */
final class ActivityDominance {
    private ActivityDominance() {
    }

    static boolean[] fixedZeroColumns(IntegerModel model) {
        boolean[] fixed = new boolean[model.variables.size()];
        Map<Integer, BigInteger>[] effective = effectiveColumns(model);
        BigInteger[] cost = model.cost();
        Map<Map.Entry<Integer, BigInteger>, List<Integer>> groups = new HashMap<>();
        for (int col = 0; col < model.variables.size(); col++) {
            Map.Entry<Integer, BigInteger> primary = primary(model, col);
            if (primary != null) {
                groups.computeIfAbsent(primary, ignored -> new ArrayList<>()).add(col);
            }
        }
        for (List<Integer> group : groups.values()) {
            for (int leftIndex = 0; leftIndex < group.size(); leftIndex++) {
                for (int rightIndex = leftIndex + 1; rightIndex < group.size(); rightIndex++) {
                    int left = group.get(leftIndex);
                    int right = group.get(rightIndex);
                    boolean leftWins = dominates(model, left, right, effective, cost);
                    boolean rightWins = dominates(model, right, left, effective, cost);
                    if (leftWins) {
                        fixed[right] = true;
                    } else if (rightWins) {
                        fixed[left] = true;
                    }
                }
            }
        }
        return fixed;
    }

    private static boolean dominates(IntegerModel model, int better, int worse,
            Map<Integer, BigInteger>[] effective, BigInteger[] cost) {
        IntegerModel.Variable left = model.variables.get(better);
        IntegerModel.Variable right = model.variables.get(worse);
        if (cost[better].compareTo(cost[worse]) > 0 || left.rank > right.rank
                || !left.variantInputs.isEmpty() && right.variantInputs.isEmpty()) {
            return false;
        }
        if (left.upper != null && (right.upper == null || left.upper.compareTo(right.upper) < 0)) {
            return false;
        }
        if (!left.activationInputs.isEmpty() || !right.activationInputs.isEmpty()) {
            return false;
        }
        for (IntegerModel.SeedActivation seed : model.seedActivations) {
            if (seed.executionColumn == better || seed.executionColumn == worse) {
                return false;
            }
        }
        if (!externalNotWorse(left, right) || !onlyActivityLinkAuxiliary(model, better, worse)) {
            return false;
        }
        Set<Integer> rows = new HashSet<>();
        rows.addAll(effective[better].keySet());
        rows.addAll(effective[worse].keySet());
        for (int row : rows) {
            if (effective[better].getOrDefault(row, BigInteger.ZERO)
                    .compareTo(effective[worse].getOrDefault(row, BigInteger.ZERO)) < 0) {
                return false;
            }
        }
        return true;
    }

    private static Map.Entry<Integer, BigInteger> primary(IntegerModel model, int col) {
        appeng.api.storage.data.IAEItemStack primary = model.variables.get(col).pattern.getPrimaryOutput();
        if (primary != null) {
            appeng.api.storage.data.IAEItemStack canonical = com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper
                    .canon(primary);
            for (int row = 0; row < model.keys.size(); row++) {
                BigInteger amount = model.columns.get(col).get(row);
                if (model.keys.get(row).equals(canonical) && amount != null && amount.signum() > 0) {
                    return new AbstractMap.SimpleImmutableEntry<>(row, amount);
                }
            }
        }
        Map.Entry<Integer, BigInteger> result = null;
        for (Map.Entry<Integer, BigInteger> entry : model.columns.get(col).entrySet()) {
            if (entry.getValue().signum() > 0) {
                if (result != null) {
                    return null;
                }
                result = new AbstractMap.SimpleImmutableEntry<>(entry.getKey(), entry.getValue());
            }
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private static Map<Integer, BigInteger>[] effectiveColumns(IntegerModel model) {
        Map<Integer, BigInteger>[] result = new Map[model.variables.size()];
        for (int col = 0; col < model.variables.size(); col++) {
            result[col] = new HashMap<>(model.columns.get(col));
        }
        for (IntegerModel.ActivityLink link : model.activityLinks) {
            for (Map.Entry<Integer, BigInteger> entry : model.columns.get(link.outputColumn).entrySet()) {
                result[link.executionColumn].merge(entry.getKey(), entry.getValue(), BigInteger::add);
            }
        }
        return result;
    }

    private static boolean externalNotWorse(IntegerModel.Variable left, IntegerModel.Variable right) {
        Set<com.github.aeddddd.ae2enhanced.storage.ResourceKey> resources = new HashSet<>();
        resources.addAll(left.externalResources.keySet());
        resources.addAll(right.externalResources.keySet());
        for (com.github.aeddddd.ae2enhanced.storage.ResourceKey resource : resources) {
            BigInteger leftAmount = left.externalResources.getOrDefault(resource, BigInteger.ZERO);
            BigInteger rightAmount = right.externalResources.getOrDefault(resource, BigInteger.ZERO);
            if (leftAmount.compareTo(rightAmount) > 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean onlyActivityLinkAuxiliary(IntegerModel model, int better, int worse) {
        for (IntegerModel.CoverRow row : model.auxiliaryRows) {
            if (references(row, better) && !activityLinkConstraint(model, better)
                    || references(row, worse) && !activityLinkConstraint(model, worse)) {
                return false;
            }
        }
        return true;
    }

    private static boolean references(IntegerModel.CoverRow row, int col) {
        return row.coefficients.containsKey(col) || row.reverseCoefficients.containsKey(col);
    }

    private static boolean activityLinkConstraint(IntegerModel model, int col) {
        for (IntegerModel.ActivityLink link : model.activityLinks) {
            if (link.executionColumn == col) {
                return true;
            }
        }
        return false;
    }
}

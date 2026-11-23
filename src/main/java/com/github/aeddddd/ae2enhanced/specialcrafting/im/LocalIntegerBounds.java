package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;

/** 将每个结构活动归入唯一资源行，并以行内精确整数最小值形成全局下界。 */
final class LocalIntegerBounds {
    private final IntegerModel model;
    private final BigInteger[] cost;
    private final BigInteger[] modelUpper;
    private final int[] deficitColumns;
    private final int[] owner;
    private final List<Integer>[] owned;

    private LocalIntegerBounds(IntegerModel model) {
        this.model = model;
        this.cost = model.cost();
        this.modelUpper = model.upper();
        this.deficitColumns = model.deficitCol();
        this.owner = new int[model.structuralColumns];
        Arrays.fill(this.owner, -1);
        this.owned = new List[model.keys.size()];
        for (int row = 0; row < this.owned.length; row++) {
            this.owned[row] = new ArrayList<>();
        }
        for (int col = 0; col < model.variables.size(); col++) {
            int row = primaryRow(model, col);
            if (row >= 0) {
                this.owner[col] = row;
                this.owned[row].add(col);
            }
        }
    }

    static LocalIntegerBounds create(IntegerModel model) {
        return new LocalIntegerBounds(model);
    }

    BigInteger evaluate(IntegerSolver.Bounds bounds, SearchBudget budget) throws InterruptedException {
        BigInteger total = BigInteger.ZERO;
        for (int row = 0; row < this.owned.length; row++) {
            if ((row & 63) == 0) {
                budget.check();
            }
            total = total.add(evaluateRow(row, bounds));
        }
        return total;
    }

    private BigInteger evaluateRow(int row, IntegerSolver.Bounds bounds) {
        BigInteger constant = BigInteger.ZERO;
        for (int col : this.owned[row]) {
            constant = constant.add(this.cost[col].multiply(bounds.lower[col]));
        }
        if (this.owned[row].size() != 1) {
            return constant;
        }
        int variable = this.owned[row].get(0);
        BigInteger coefficient = this.model.columns.get(variable).get(row);
        if (coefficient == null || coefficient.signum() <= 0) {
            return constant;
        }
        BigInteger baseActivity = BigInteger.ZERO;
        BigInteger freeSupply = BigInteger.ZERO;
        for (int col = 0; col < this.model.structuralColumns; col++) {
            BigInteger value = this.model.columns.get(col).get(row);
            if (value == null) {
                continue;
            }
            if (col == variable) {
                baseActivity = baseActivity.add(value.multiply(bounds.lower[col]));
            } else if (value.signum() < 0) {
                baseActivity = baseActivity.add(value.multiply(bounds.lower[col]));
            } else if (value.signum() > 0) {
                BigInteger upper = bounds.upper[col] != null ? bounds.upper[col] : this.modelUpper[col];
                if (upper == null) {
                    return constant;
                }
                freeSupply = freeSupply.add(value.multiply(upper));
            }
        }
        BigInteger demand = this.model.rhs(row).subtract(baseActivity).subtract(freeSupply);
        BigInteger residualUpper = bounds.upper[variable] == null ? null
                : bounds.upper[variable].subtract(bounds.lower[variable]);
        TreeSet<BigInteger> candidates = new TreeSet<>();
        candidates.add(BigInteger.ZERO);
        if (residualUpper != null) {
            candidates.add(residualUpper);
        }
        if (demand.signum() > 0) {
            BigInteger[] qr = demand.divideAndRemainder(coefficient);
            candidates.add(qr[0]);
            if (qr[1].signum() != 0) {
                candidates.add(qr[0].add(BigInteger.ONE));
            }
        }
        candidates.removeIf(value -> value.signum() < 0 || residualUpper != null && value.compareTo(residualUpper) > 0);
        BigInteger best = null;
        BigInteger deficitCost = this.cost[this.deficitColumns[row]];
        for (BigInteger candidate : candidates) {
            BigInteger deficit = demand.subtract(coefficient.multiply(candidate)).max(BigInteger.ZERO);
            BigInteger objective = this.cost[variable].multiply(candidate).add(deficitCost.multiply(deficit));
            if (best == null || objective.compareTo(best) < 0) {
                best = objective;
            }
        }
        return constant.add(best == null ? BigInteger.ZERO : best);
    }

    private static int primaryRow(IntegerModel model, int col) {
        IntegerModel.Variable variable = model.variables.get(col);
        IAEItemStack primary = variable.pattern.getPrimaryOutput();
        if (primary != null) {
            IAEItemStack canonical = RecursiveCraftingHelper.canon(primary);
            for (int row = 0; row < model.keys.size(); row++) {
                BigInteger coefficient = model.columns.get(col).get(row);
                if (model.keys.get(row).equals(canonical) && coefficient != null && coefficient.signum() > 0) {
                    return row;
                }
            }
        }
        for (Map.Entry<Integer, BigInteger> entry : model.columns.get(col).entrySet()) {
            if (entry.getValue().signum() > 0) {
                return entry.getKey();
            }
        }
        for (Map.Entry<Integer, BigInteger> entry : model.columns.get(col).entrySet()) {
            if (entry.getValue().signum() < 0) {
                return entry.getKey();
            }
        }
        return -1;
    }
}

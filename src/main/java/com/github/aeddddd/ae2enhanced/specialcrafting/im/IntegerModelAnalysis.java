package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class IntegerModelAnalysis {
    private IntegerModelAnalysis() {
    }

    static Structure analyze(IntegerModel model, List<Integer> demandRows) {
        int rows = model.keys.size();
        int columns = model.structuralColumns;
        boolean[] includedRows = new boolean[rows];
        boolean[] relevantColumns = new boolean[columns];
        boolean[] supplyRows = new boolean[rows];
        ArrayDeque<Integer> pending = new ArrayDeque<>();
        for (int row : demandRows) {
            includedRows[row] = true;
            supplyRows[row] = true;
            pending.add(row);
        }
        while (!pending.isEmpty()) {
            int row = pending.poll();
            for (int col = 0; col < columns; col++) {
                BigInteger producer = model.columns.get(col).get(row);
                if (producer == null || producer.signum() <= 0 || relevantColumns[col]) {
                    continue;
                }
                relevantColumns[col] = true;
                for (java.util.Map.Entry<Integer, BigInteger> entry : model.columns.get(col).entrySet()) {
                    int touched = entry.getKey();
                    includedRows[touched] = true;
                    if (entry.getValue().signum() < 0 && !supplyRows[touched]) {
                        supplyRows[touched] = true;
                        pending.add(touched);
                    }
                }
            }
        }
        List<Set<Integer>> outgoing = new ArrayList<>();
        List<Set<Integer>> incoming = new ArrayList<>();
        for (int row = 0; row < rows; row++) {
            outgoing.add(new HashSet<>());
            incoming.add(new HashSet<>());
        }
        for (int col = 0; col < columns; col++) {
            for (java.util.Map.Entry<Integer, BigInteger> output : model.columns.get(col).entrySet()) {
                if (output.getValue().signum() <= 0) {
                    continue;
                }
                for (java.util.Map.Entry<Integer, BigInteger> input : model.columns.get(col).entrySet()) {
                    if (input.getValue().signum() < 0 && output.getKey().intValue() != input.getKey().intValue()) {
                        outgoing.get(output.getKey()).add(input.getKey());
                        incoming.get(input.getKey()).add(output.getKey());
                    }
                }
            }
        }
        int relevantRows = 0;
        int relevantColumnCount = 0;
        int rhsPositive = 0;
        int rhsZero = 0;
        int rhsNegative = 0;
        int variantColumns = 0;
        for (int row = 0; row < rows; row++) {
            if (includedRows[row]) {
                relevantRows++;
            }
            int sign = model.rhs(row).signum();
            if (sign > 0) {
                rhsPositive++;
            } else if (sign == 0) {
                rhsZero++;
            } else {
                rhsNegative++;
            }
        }
        for (int col = 0; col < columns; col++) {
            if (relevantColumns[col]) {
                relevantColumnCount++;
            }
            if (col < model.variables.size() && !model.variables.get(col).variantInputs.isEmpty()) {
                variantColumns++;
            }
        }
        return new Structure(relevantRows, relevantColumnCount, coreSize(rows, null, outgoing, incoming),
                coreSize(rows, includedRows, outgoing, incoming), rhsPositive, rhsZero, rhsNegative, variantColumns);
    }

    private static int coreSize(int rows, boolean[] included, List<Set<Integer>> outgoing,
            List<Set<Integer>> incoming) {
        int[] out = new int[rows];
        int[] in = new int[rows];
        boolean[] removed = new boolean[rows];
        ArrayDeque<Integer> pending = new ArrayDeque<>();
        for (int row = 0; row < rows; row++) {
            if (included != null && !included[row]) {
                removed[row] = true;
                continue;
            }
            for (int target : outgoing.get(row)) {
                if (included == null || included[target]) {
                    out[row]++;
                }
            }
            for (int source : incoming.get(row)) {
                if (included == null || included[source]) {
                    in[row]++;
                }
            }
            if (out[row] == 0 || in[row] == 0) {
                pending.add(row);
            }
        }
        int remaining = included == null ? rows : 0;
        if (included != null) {
            for (boolean value : included) {
                if (value) {
                    remaining++;
                }
            }
        }
        while (!pending.isEmpty()) {
            int row = pending.poll();
            if (removed[row]) {
                continue;
            }
            removed[row] = true;
            remaining--;
            for (int target : outgoing.get(row)) {
                if (!removed[target] && --in[target] == 0) {
                    pending.add(target);
                }
            }
            for (int source : incoming.get(row)) {
                if (!removed[source] && --out[source] == 0) {
                    pending.add(source);
                }
            }
        }
        return remaining;
    }

    static final class Structure {
        final int relevantRows;
        final int relevantColumns;
        final int coreRows;
        final int relevantCoreRows;
        final int rhsPositive;
        final int rhsZero;
        final int rhsNegative;
        final int variantColumns;

        Structure(int relevantRows, int relevantColumns, int coreRows, int relevantCoreRows, int rhsPositive,
                int rhsZero, int rhsNegative, int variantColumns) {
            this.relevantRows = relevantRows;
            this.relevantColumns = relevantColumns;
            this.coreRows = coreRows;
            this.relevantCoreRows = relevantCoreRows;
            this.rhsPositive = rhsPositive;
            this.rhsZero = rhsZero;
            this.rhsNegative = rhsNegative;
            this.variantColumns = variantColumns;
        }
    }
}

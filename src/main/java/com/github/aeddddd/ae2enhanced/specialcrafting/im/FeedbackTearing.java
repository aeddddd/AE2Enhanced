package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** 通用反馈撕裂：只选择待固定的主活动，不删除模型、库存或约束。 */
final class FeedbackTearing {
    private static final int MAX_TORN_COLUMNS = 32;

    private FeedbackTearing() {
    }

    static List<BigInteger[]> candidatesForTest(IntegerModel model, IntegerSolver.Bounds bounds, SearchBudget budget,
            ImProfile.Phase profile) throws InterruptedException {
        List<Integer> torn = selectColumns(model, budget);
        if (torn.isEmpty()) {
            return Collections.emptyList();
        }
        if (profile != null) {
            profile.tearingColumns = torn.size();
        }
        boolean[] fixed = new boolean[model.variables.size()];
        for (int col : torn) {
            fixed[col] = true;
        }
        List<BigInteger[]> result = new ArrayList<>();
        for (int mode = 0; mode < 4; mode++) {
            BigInteger[] fixedValues = new BigInteger[model.variables.size()];
            Arrays.fill(fixedValues, BigInteger.ZERO);
            boolean withinBounds = true;
            for (int col : torn) {
                BigInteger value = switchValue(model, col, mode);
                if (value == null || value.compareTo(bounds.lower[col]) < 0
                        || bounds.upper[col] != null && value.compareTo(bounds.upper[col]) > 0) {
                    withinBounds = false;
                    break;
                }
                fixedValues[col] = value;
            }
            if (!withinBounds) {
                continue;
            }
            TornDagEvaluator.Result evaluated = TornDagEvaluator.evaluate(model, fixed, fixedValues, budget);
            if (evaluated.reason == TornDagEvaluator.Reason.RESIDUAL_CYCLE
                    || evaluated.reason == TornDagEvaluator.Reason.OUTPUT_CONFLICT
                    || evaluated.reason == TornDagEvaluator.Reason.RESIDUAL_SEED) {
                if (profile != null) {
                    profile.tearingRejection = evaluated.reason.name() + ':' + evaluated.detail;
                }
                return result;
            }
            if (evaluated.accepted() && zeroDeficits(model, evaluated.vector) && withinBounds(evaluated.vector, bounds)) {
                result.add(evaluated.vector);
            } else if (profile != null && profile.tearingRejection.isEmpty()) {
                profile.tearingRejection = evaluated.accepted() ? "DEFICIT" : evaluated.reason.name();
            }
        }
        if (profile != null) {
            profile.tearingCandidates += result.size();
        }
        return result;
    }

    static List<Integer> selectColumns(IntegerModel model, SearchBudget budget) throws InterruptedException {
        int variables = model.variables.size();
        List<Set<Integer>> outgoing = adjacency(variables);
        List<Set<Integer>> incoming = adjacency(variables);
        int[] output = new int[variables];
        Arrays.fill(output, -1);
        for (int col = 0; col < variables; col++) {
            for (java.util.Map.Entry<Integer, BigInteger> entry : model.columns.get(col).entrySet()) {
                if (entry.getValue().signum() > 0) {
                    if (output[col] >= 0) {
                        return Collections.emptyList();
                    }
                    output[col] = entry.getKey();
                }
            }
        }
        for (int col = 0; col < variables; col++) {
            if (output[col] < 0) {
                continue;
            }
            for (java.util.Map.Entry<Integer, BigInteger> entry : model.columns.get(col).entrySet()) {
                if (entry.getValue().signum() >= 0) {
                    continue;
                }
                int input = entry.getKey();
                for (int producer = 0; producer < variables; producer++) {
                    if (output[producer] == input) {
                        outgoing.get(producer).add(col);
                        incoming.get(col).add(producer);
                    }
                }
            }
        }
        boolean[] active = new boolean[variables];
        Arrays.fill(active, true);
        List<Integer> torn = new ArrayList<>();
        while (hasCycle(outgoing, incoming, active)) {
            if (torn.size() >= MAX_TORN_COLUMNS) {
                return torn;
            }
            if ((torn.size() & 7) == 0) {
                budget.check();
            }
            int selected = -1;
            long bestScore = -1L;
            for (int col = 0; col < variables; col++) {
                if (!active[col]) {
                    continue;
                }
                long outDegree = degree(outgoing.get(col), active);
                long inDegree = degree(incoming.get(col), active);
                long score = (outDegree + 1L) * (inDegree + 1L);
                if (score > bestScore) {
                    bestScore = score;
                    selected = col;
                }
            }
            if (selected < 0) {
                return Collections.emptyList();
            }
            active[selected] = false;
            torn.add(selected);
        }
        return torn;
    }

    private static BigInteger switchValue(IntegerModel model, int col, int mode) {
        switch (mode) {
            case 0:
                return BigInteger.ZERO;
            case 1:
                return BigInteger.ONE;
            case 2:
                BigInteger stock = null;
                for (java.util.Map.Entry<Integer, BigInteger> entry : model.columns.get(col).entrySet()) {
                    if (entry.getValue().signum() >= 0) {
                        continue;
                    }
                    BigInteger limit = model.stockLimit(entry.getKey());
                    if (limit.signum() > 0 && (stock == null || limit.compareTo(stock) < 0)) {
                        stock = limit;
                    }
                }
                return stock;
            case 3:
                return model.variables.get(col).upper;
            default:
                throw new IllegalArgumentException("未知撕裂候选模式");
        }
    }

    private static boolean zeroDeficits(IntegerModel model, BigInteger[] candidate) {
        for (int deficit : model.deficitCol()) {
            if (candidate[deficit].signum() > 0) {
                return false;
            }
        }
        return true;
    }

    private static boolean withinBounds(BigInteger[] candidate, IntegerSolver.Bounds bounds) {
        for (int col = 0; col < candidate.length; col++) {
            if (candidate[col].compareTo(bounds.lower[col]) < 0
                    || bounds.upper[col] != null && candidate[col].compareTo(bounds.upper[col]) > 0) {
                return false;
            }
        }
        return true;
    }

    private static long degree(Set<Integer> edges, boolean[] active) {
        long result = 0;
        for (int target : edges) {
            if (active[target]) {
                result++;
            }
        }
        return result;
    }

    private static List<Set<Integer>> adjacency(int size) {
        List<Set<Integer>> result = new ArrayList<>(size);
        for (int index = 0; index < size; index++) {
            result.add(new TreeSet<>());
        }
        return result;
    }

    private static boolean hasCycle(List<Set<Integer>> outgoing, List<Set<Integer>> incoming, boolean[] active) {
        int variables = outgoing.size();
        int[] order = new int[variables];
        int orderSize = 0;
        boolean[] seen = new boolean[variables];
        for (int start = 0; start < variables; start++) {
            if (!active[start] || seen[start]) {
                continue;
            }
            ArrayDeque<int[]> work = new ArrayDeque<>();
            work.push(new int[] { start, 0 });
            seen[start] = true;
            while (!work.isEmpty()) {
                int[] frame = work.peek();
                int node = frame[0];
                if (frame[1] < outgoing.get(node).size()) {
                    int index = frame[1]++;
                    int next = -1;
                    for (int candidate : outgoing.get(node)) {
                        if (active[candidate] && index-- == 0) {
                            next = candidate;
                            break;
                        }
                    }
                    if (next >= 0 && !seen[next]) {
                        seen[next] = true;
                        work.push(new int[] { next, 0 });
                    }
                } else {
                    order[orderSize++] = node;
                    work.pop();
                }
            }
        }
        int[] component = new int[variables];
        Arrays.fill(component, -1);
        int components = 0;
        for (int index = orderSize - 1; index >= 0; index--) {
            int start = order[index];
            if (component[start] >= 0) {
                continue;
            }
            int id = components++;
            int size = 0;
            ArrayDeque<Integer> pending = new ArrayDeque<>();
            pending.push(start);
            component[start] = id;
            while (!pending.isEmpty()) {
                int node = pending.pop();
                size++;
                for (int next : incoming.get(node)) {
                    if (active[next] && component[next] < 0) {
                        component[next] = id;
                        pending.push(next);
                    }
                }
            }
            if (size > 1) {
                return true;
            }
            if (outgoing.get(start).contains(start)) {
                return true;
            }
        }
        return false;
    }
}

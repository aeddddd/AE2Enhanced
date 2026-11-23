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

/** 全输出枢纽划分；只有剩余 DAG 且角色冲突均已清理时才可用于主问题。 */
final class HubStructure {
    private static final int MAX_HUBS = 96;

    final List<Integer> hubs;
    final boolean residualCycle;
    final int outputConflicts;
    final int residualSeeds;
    final int largestResidualComponent;

    private HubStructure(List<Integer> hubs, boolean residualCycle, int outputConflicts, int residualSeeds,
            int largestResidualComponent) {
        this.hubs = Collections.unmodifiableList(new ArrayList<>(hubs));
        this.residualCycle = residualCycle;
        this.outputConflicts = outputConflicts;
        this.residualSeeds = residualSeeds;
        this.largestResidualComponent = largestResidualComponent;
    }

    boolean usable() {
        return !this.hubs.isEmpty() && this.hubs.size() <= MAX_HUBS && !this.residualCycle
                && this.outputConflicts == 0 && this.residualSeeds == 0;
    }

    boolean[] fixedColumns(int variables) {
        boolean[] fixed = new boolean[variables];
        for (int col : this.hubs) {
            fixed[col] = true;
        }
        return fixed;
    }

    static HubStructure analyze(IntegerModel model, SearchBudget budget) throws InterruptedException {
        int variables = model.variables.size();
        Map<Integer, Map<Integer, BigInteger>> outputs = effectiveOutputs(model);
        List<Set<Integer>> outgoing = adjacency(variables);
        List<Set<Integer>> incoming = adjacency(variables);
        for (int col = 0; col < variables; col++) {
            for (Map.Entry<Integer, BigInteger> entry : model.columns.get(col).entrySet()) {
                if (entry.getValue().signum() >= 0) {
                    continue;
                }
                int input = entry.getKey();
                for (int producer = 0; producer < variables; producer++) {
                    if (outputs.get(producer).containsKey(input)) {
                        outgoing.get(producer).add(col);
                        incoming.get(col).add(producer);
                    }
                }
            }
        }
        boolean[] active = new boolean[variables];
        Arrays.fill(active, true);
        List<Integer> hubs = new ArrayList<>();
        while (true) {
            Set<Integer> cyclic = cyclicNodes(outgoing, incoming, active);
            if (cyclic.isEmpty()) {
                break;
            }
            if (hubs.size() >= MAX_HUBS) {
                return new HubStructure(hubs, true, 0, 0, cyclic.size());
            }
            if ((hubs.size() & 7) == 0) {
                budget.check();
            }
            int selected = -1;
            long bestScore = -1L;
            for (int col : cyclic) {
                long score = (degree(outgoing.get(col), active) + 1L) * (degree(incoming.get(col), active) + 1L);
                if (score > bestScore) {
                    bestScore = score;
                    selected = col;
                }
            }
            active[selected] = false;
            hubs.add(selected);
        }
        Map<Integer, List<Integer>> producers = new TreeMap<>();
        for (int col = 0; col < variables; col++) {
            if (!active[col]) {
                continue;
            }
            for (int row : outputs.get(col).keySet()) {
                producers.computeIfAbsent(row, ignored -> new ArrayList<>()).add(col);
            }
        }
        for (List<Integer> rowProducers : producers.values()) {
            if (rowProducers.size() <= 1) {
                continue;
            }
            for (int index = 1; index < rowProducers.size(); index++) {
                int col = rowProducers.get(index);
                active[col] = false;
                hubs.add(col);
            }
        }
        int residualSeeds = 0;
        for (IntegerModel.SeedActivation seed : model.seedActivations) {
            if (active[seed.executionColumn]) {
                active[seed.executionColumn] = false;
                hubs.add(seed.executionColumn);
            }
        }
        int conflicts = 0;
        Map<Integer, Integer> unique = new TreeMap<>();
        for (int col = 0; col < variables; col++) {
            if (!active[col]) {
                continue;
            }
            for (int row : outputs.get(col).keySet()) {
                if (unique.put(row, col) != null) {
                    conflicts++;
                }
            }
        }
        Set<Integer> residual = cyclicNodes(outgoing, incoming, active);
        return new HubStructure(hubs, !residual.isEmpty(), conflicts, residualSeeds, residual.size());
    }

    private static Map<Integer, Map<Integer, BigInteger>> effectiveOutputs(IntegerModel model) {
        Map<Integer, Map<Integer, BigInteger>> result = new TreeMap<>();
        for (int col = 0; col < model.variables.size(); col++) {
            Map<Integer, BigInteger> outputs = new TreeMap<>();
            for (Map.Entry<Integer, BigInteger> entry : model.columns.get(col).entrySet()) {
                if (entry.getValue().signum() > 0) {
                    outputs.merge(entry.getKey(), entry.getValue(), BigInteger::add);
                }
            }
            result.put(col, outputs);
        }
        for (IntegerModel.ActivityLink link : model.activityLinks) {
            for (Map.Entry<Integer, BigInteger> entry : model.columns.get(link.outputColumn).entrySet()) {
                if (entry.getValue().signum() > 0) {
                    result.get(link.executionColumn).merge(entry.getKey(), entry.getValue(), BigInteger::add);
                }
            }
        }
        return result;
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

    private static Set<Integer> cyclicNodes(List<Set<Integer>> outgoing, List<Set<Integer>> incoming,
            boolean[] active) {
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
        int[] sizes = new int[variables];
        int components = 0;
        for (int index = orderSize - 1; index >= 0; index--) {
            int start = order[index];
            if (component[start] >= 0) {
                continue;
            }
            int id = components++;
            ArrayDeque<Integer> pending = new ArrayDeque<>();
            pending.push(start);
            component[start] = id;
            while (!pending.isEmpty()) {
                int node = pending.pop();
                sizes[id]++;
                for (int next : incoming.get(node)) {
                    if (active[next] && component[next] < 0) {
                        component[next] = id;
                        pending.push(next);
                    }
                }
            }
        }
        Set<Integer> result = new TreeSet<>();
        for (int col = 0; col < variables; col++) {
            if (active[col] && sizes[component[col]] > 1 || active[col] && outgoing.get(col).contains(col)) {
                result.add(col);
            }
        }
        return result;
    }
}

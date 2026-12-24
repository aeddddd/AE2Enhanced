package com.github.aeddddd.ae2enhanced.im;

import java.math.BigInteger;
import java.util.*;

/** 只为候选选择路线。环外投入仍按实际执行次数计费，绝不把互转当成免费资源。 */
final class ExchangeRoutes {
    private ExchangeRoutes() {
    }

    /** 保守地把选中路线的上游作为一个整体撤回。不独立分配共享库存或复制返还。 */
    static boolean reopen(IntegerModel model, int failed, List<List<Integer>> producers, int[] owners, int[] exchange,
            BigInteger[] counts, Map<Integer, List<Integer>> links, BigInteger[] remaining,
            SearchBudget budget) throws InterruptedException {
        Set<Integer> affected = new TreeSet<>();
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        queue.add(failed);
        while (!queue.isEmpty()) {
            if (budget != null) budget.check();
            int row = queue.removeFirst();
            if (owners[row] < 0 || !affected.add(row)) continue;
            for (Map.Entry<Integer, BigInteger> term : model.columns.get(owners[row]).entrySet()) {
                if (term.getValue().signum() < 0) queue.add(term.getKey());
            }
        }
        int replacement = -1;
        int producer = -1;
        for (int row : affected) {
            if (exchange[row] >= 0) continue;
            for (int col : producers.get(row)) {
                Map<Integer, BigInteger> column = model.columns.get(col);
                if (col == owners[row] || column.getOrDefault(row, BigInteger.ZERO).signum() <= 0) continue;
                if (column.entrySet().stream().noneMatch(e -> e.getValue().signum() < 0 && affected.contains(e.getKey()))) {
                    replacement = row;
                    producer = col;
                    break;
                }
            }
            if (replacement >= 0) break;
        }
        if (replacement < 0) return false;
        for (int row : affected) {
            int col = owners[row];
            BigInteger count = counts[col];
            if (count.signum() == 0) continue;
            counts[col] = BigInteger.ZERO;
            model.columns.get(col).forEach((r, n) -> remaining[r] = remaining[r].add(n.multiply(count)));
            List<Integer> linked = links.get(col);
            if (linked != null) {
                for (int other : linked) {
                    model.columns.get(other).forEach((r, n) -> remaining[r] = remaining[r].add(n.multiply(count)));
                }
            }
        }
        owners[replacement] = producer;
        return true;
    }

    static int[] select(IntegerModel model, int[] owners, List<List<Integer>> producers,
            Map<Integer, List<Integer>> links, SearchBudget budget) throws InterruptedException {
        int[] next = new int[owners.length];
        int[] exchange = new int[owners.length];
        Arrays.fill(next, -1);
        Arrays.fill(exchange, -1);
        boolean[] seeded = new boolean[model.variables.size()];
        for (IntegerModel.SeedActivation seed : model.seedActivations) {
            seeded[seed.executionColumn] = true;
        }
        for (int row = 0; row < owners.length; row++) {
            int col = owners[row];
            if (col < 0 || seeded[col] || links.containsKey(col) || !model.variables.get(col).activationInputs.isEmpty()) {
                continue;
            }
            Map<Integer, BigInteger> column = model.columns.get(col);
            if (column.size() == 2) {
                for (Map.Entry<Integer, BigInteger> term : column.entrySet()) {
                    if (term.getValue().signum() < 0) {
                        next[row] = term.getKey();
                    }
                }
            }
        }

        // 每行只有一个选中的环内输入，迭代走一次即可找到任意长度的简单环。
        int[] seen = new int[next.length];
        List<Integer> path = new ArrayList<>();
        for (int start = 0; start < next.length; start++) {
            if (next[start] < 0 || seen[start] != 0) {
                continue;
            }
            if (budget != null) {
                budget.check();
            }
            path.clear();
            int cursor = start;
            while (cursor >= 0 && seen[cursor] == 0) {
                seen[cursor] = start + 1;
                path.add(cursor);
                cursor = next[cursor];
            }
            if (cursor < 0 || seen[cursor] != start + 1) {
                continue;
            }
            List<Integer> cycle = path.subList(path.indexOf(cursor), path.size());
            BigInteger input = BigInteger.ONE;
            BigInteger output = BigInteger.ONE;
            for (int row : cycle) {
                if (budget != null) {
                    budget.check();
                }
                Map<Integer, BigInteger> column = model.columns.get(owners[row]);
                input = input.multiply(column.get(next[row]).negate());
                output = output.multiply(column.get(row));
            }
            // 整圈有增益时不能限制为库存兑换。等比与有损环都无法自给。
            if (output.compareTo(input) > 0) {
                continue;
            }
            boolean opened = false;
            for (int row : cycle) {
                for (int col : producers.get(row)) {
                    Map<Integer, BigInteger> column = model.columns.get(col);
                    if (col == owners[row] || column.getOrDefault(row, BigInteger.ZERO).signum() <= 0) {
                        continue;
                    }
                    if (cycle.stream().noneMatch(r -> column.getOrDefault(r, BigInteger.ZERO).signum() < 0)) {
                        owners[row] = col;
                        opened = true;
                        break;
                    }
                }
            }
            if (!opened) {
                for (int row : cycle) {
                    exchange[row] = next[row];
                }
            }
        }
        return exchange;
    }

    /** 从最远结余逐边扣掉已预留的需求，再加本行库存；每一步整批换算，禁止目标给自身垫资。 */
    static BigInteger availableBatches(IntegerModel model, int[] owners, int[] exchange, BigInteger[] remaining,
            int row) {
        List<Integer> path = new ArrayList<>();
        int cursor = row;
        do {
            path.add(cursor);
            cursor = exchange[cursor];
        } while (exchange[cursor] != row);
        BigInteger supply = BigInteger.ZERO;
        for (int i = path.size() - 1; i >= 0; i--) {
            int producer = path.get(i);
            int input = exchange[producer];
            Map<Integer, BigInteger> column = model.columns.get(owners[producer]);
            BigInteger batches = supply.subtract(remaining[input]).max(BigInteger.ZERO)
                    .divide(column.get(input).negate());
            if (i == 0) return batches;
            supply = batches.multiply(column.get(producer));
        }
        return BigInteger.ZERO;
    }
}

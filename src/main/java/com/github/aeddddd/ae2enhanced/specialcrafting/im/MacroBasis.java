package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.TreeSet;
import java.util.List;
import java.util.Set;

import com.github.aeddddd.ae2enhanced.specialcrafting.im.RevisedDual.FactorRow;

/** 基图的块三角分解；单例块和简单环直接求解，复杂块使用局部精确 LU。 */
final class MacroBasis {
    private final FactorRow[] rows;
    private final int[] matchRow;
    private final int[] matchCol;
    private final int[] rowBlock;
    private final int[][] blockRows;
    private final int[] forwardOrder;
    private final int[] backwardOrder;
    private final Block[] blocks;
    private final int[] columnStart;
    private final int[] rowIndex;
    private final Rational[] coefficients;
    private final Stats stats;

    private MacroBasis(FactorRow[] rows, int[] matchRow, int[] matchCol, int[] rowBlock, int[][] blockRows,
            int[] forwardOrder, int[] backwardOrder, Block[] blocks, int[] columnStart, int[] rowIndex,
            Rational[] coefficients, Stats stats) {
        this.rows = rows;
        this.matchRow = matchRow;
        this.matchCol = matchCol;
        this.rowBlock = rowBlock;
        this.blockRows = blockRows;
        this.forwardOrder = forwardOrder;
        this.backwardOrder = backwardOrder;
        this.blocks = blocks;
        this.columnStart = columnStart;
        this.rowIndex = rowIndex;
        this.coefficients = coefficients;
        this.stats = stats;
    }

    static MacroBasis create(FactorRow[] rows, SearchBudget budget, SparseLUFactor.Metrics metrics)
            throws InterruptedException {
        int m = rows.length;
        if (m < 4) {
            return null;
        }
        int[][] matching = matching(rows, budget);
        if (matching == null) {
            return null;
        }
        int[] matchRow = matching[0];
        int[] matchCol = matching[1];
        Components components = components(rows, matchRow);
        int[] forwardOrder = new int[components.count];
        int[] backwardOrder = topologicalOrder(rows, matchRow, components, forwardOrder);
        int[] cycleSizes = new int[components.count];
        FactorRow[][] locals = new FactorRow[components.count][];
        int edgeRows = 0;
        int cycleRows = 0;
        int generalBlocks = 0;
        int largest = 0;
        for (int block = 0; block < components.count; block++) {
            int size = components.rows[block].length;
            largest = Math.max(largest, size);
            if (size == 1) {
                edgeRows++;
            } else {
                locals[block] = localRows(rows, components, block, matchRow, matchCol);
                SimpleCycle cycle = SimpleCycle.create(locals[block]);
                if (cycle != null) {
                    cycleSizes[block] = size;
                    cycleRows += size;
                } else {
                    generalBlocks++;
                }
            }
        }
        if (components.count == 1 && generalBlocks == 1) {
            return null;
        }
        Block[] blocks = new Block[components.count];
        int factorNonzeros = 0;
        int cycleBlocks = 0;
        for (int block = 0; block < components.count; block++) {
            FactorRow[] local = locals[block] != null ? locals[block]
                    : localRows(rows, components, block, matchRow, matchCol);
            if (cycleSizes[block] > 0) {
                FactorRow[] transposed = transpose(local);
                SimpleCycle forward = SimpleCycle.create(local);
                SimpleCycle backward = SimpleCycle.create(transposed);
                verifyCycle(local, forward, budget);
                verifyCycle(transposed, backward, budget);
                blocks[block] = new Block(forward, backward, null, null, local.length * 2);
                cycleBlocks++;
            } else if (local.length == 1 && local[0].get(0).signum() != 0) {
                blocks[block] = new Block(null, null, null, local[0].get(0), 1);
            } else {
                SparseLUFactor factor = SparseLUFactor.factor(local, budget, metrics);
                if (factor == null) {
                    throw new ArithmeticException("宏块局部基奇异");
                }
                blocks[block] = new Block(null, null, factor, null, factor.nonzeros());
            }
            factorNonzeros += blocks[block].nonzeros;
        }
        Csc csc = csc(rows);
        Stats stats = new Stats(components.count, components.count - cycleBlocks - generalBlocks, cycleBlocks,
                generalBlocks, edgeRows, cycleRows, largest, factorNonzeros);
        MacroBasis result = new MacroBasis(rows, matchRow, matchCol, components.rowBlock, components.rows,
                forwardOrder, backwardOrder, blocks, csc.start, csc.rows, csc.values, stats);
        result.verify(budget);
        return result;
    }

    private static void verifyCycle(FactorRow[] matrix, SimpleCycle cycle, SearchBudget budget)
            throws InterruptedException {
        if (cycle == null) {
            throw new ArithmeticException("宏环结构失效");
        }
        Rational[] expected = new Rational[matrix.length];
        Arrays.fill(expected, Rational.ZERO);
        expected[0] = Rational.ONE;
        Rational[] rhs = multiply(matrix, expected);
        assertSame(expected, cycle.solve(rhs, budget));
    }

    private static void verifyProduct(FactorRow[] matrix, Rational[] vector, Rational[] expected) {
        assertSame(expected, multiply(matrix, vector));
    }

    private static Rational[] multiply(FactorRow[] matrix, Rational[] vector) {
        Rational[] result = new Rational[matrix.length];
        for (int row = 0; row < matrix.length; row++) {
            Rational.Accumulator sum = new Rational.Accumulator(Rational.ZERO);
            for (int at = 0; at < matrix[row].size; at++) {
                int col = matrix[row].columns[at];
                if (vector[col].signum() != 0) {
                    sum.addProduct(matrix[row].values[at], vector[col]);
                }
            }
            result[row] = sum.value();
        }
        return result;
    }

    private static void assertSame(Rational[] expected, Rational[] actual) {
        if (expected.length != actual.length) {
            throw new ArithmeticException("宏块复核维度不一致");
        }
        for (int index = 0; index < expected.length; index++) {
            if (expected[index].compareTo(actual[index]) != 0) {
                throw new ArithmeticException("宏块复核不相等: " + index);
            }
        }
    }

    private static int[][] matching(FactorRow[] rows, SearchBudget budget) throws InterruptedException {
        int m = rows.length;
        int[] matchRow = new int[m];
        int[] matchCol = new int[m];
        Arrays.fill(matchRow, -1);
        Arrays.fill(matchCol, -1);
        int[] parentRow = new int[m];
        int[] parentCol = new int[m];
        for (int start = 0; start < m; start++) {
            if ((start & 15) == 0) {
                budget.check();
            }
            if (matchCol[start] >= 0) {
                continue;
            }
            Arrays.fill(parentRow, -2);
            Arrays.fill(parentCol, -1);
            parentRow[start] = -1;
            ArrayDeque<Integer> pending = new ArrayDeque<>();
            pending.add(start);
            int found = -1;
            while (!pending.isEmpty() && found < 0) {
                int row = pending.removeFirst();
                for (int at = 0; at < rows[row].size; at++) {
                    int col = rows[row].columns[at];
                    if (parentCol[col] >= 0) {
                        continue;
                    }
                    parentCol[col] = row;
                    if (matchRow[col] < 0) {
                        found = col;
                        break;
                    }
                    int next = matchRow[col];
                    if (parentRow[next] == -2) {
                        parentRow[next] = col;
                        pending.addLast(next);
                    }
                }
            }
            if (found < 0) {
                return null;
            }
            int col = found;
            while (col >= 0) {
                int row = parentCol[col];
                int previous = matchCol[row];
                matchCol[row] = col;
                matchRow[col] = row;
                col = parentRow[row];
                if (previous >= 0 && col != previous) {
                    throw new ArithmeticException("宏块匹配恢复不一致");
                }
            }
        }
        return new int[][] { matchRow, matchCol };
    }

    private static Components components(FactorRow[] rows, int[] matchRow) {
        int m = rows.length;
        int[][] outgoing = new int[m][];
        int[][] incoming = new int[m][];
        for (int row = 0; row < m; row++) {
            for (int at = 0; at < rows[row].size; at++) {
                int target = matchRow[rows[row].columns[at]];
                outgoing[row] = append(outgoing[row], target);
                incoming[target] = append(incoming[target], row);
            }
        }
        boolean[] seen = new boolean[m];
        int[] finish = new int[m];
        int finished = 0;
        int[] stackNode = new int[m];
        int[] stackAt = new int[m];
        for (int start = 0; start < m; start++) {
            if (seen[start]) {
                continue;
            }
            int top = 0;
            stackNode[0] = start;
            seen[start] = true;
            while (top >= 0) {
                int node = stackNode[top];
                if (stackAt[top] < outgoing[node].length) {
                    int target = outgoing[node][stackAt[top]++];
                    if (!seen[target]) {
                        seen[target] = true;
                        top++;
                        stackNode[top] = target;
                        stackAt[top] = 0;
                    }
                } else {
                    finish[finished++] = node;
                    top--;
                }
            }
        }
        int[] rowBlock = new int[m];
        Arrays.fill(rowBlock, -1);
        List<int[]> blocks = new ArrayList<>();
        for (int index = m - 1; index >= 0; index--) {
            int start = finish[index];
            if (rowBlock[start] >= 0) {
                continue;
            }
            int block = blocks.size();
            List<Integer> members = new ArrayList<>();
            ArrayDeque<Integer> pending = new ArrayDeque<>();
            pending.add(start);
            rowBlock[start] = block;
            while (!pending.isEmpty()) {
                int node = pending.removeFirst();
                members.add(node);
                for (int target : incoming[node]) {
                    if (rowBlock[target] < 0) {
                        rowBlock[target] = block;
                        pending.addLast(target);
                    }
                }
            }
            int[] memberRows = new int[members.size()];
            for (int at = 0; at < members.size(); at++) {
                memberRows[at] = members.get(at);
            }
            Arrays.sort(memberRows);
            blocks.add(memberRows);
        }
        return new Components(blocks.toArray(new int[0][]), rowBlock);
    }

    private static int[] topologicalOrder(FactorRow[] rows, int[] matchRow, Components components,
            int[] forwardOrder) {
        int count = components.count;
        List<Set<Integer>> outgoing = new ArrayList<>();
        int[] indegree = new int[count];
        for (int block = 0; block < count; block++) {
            outgoing.add(new TreeSet<>());
        }
        for (int row = 0; row < rows.length; row++) {
            int source = components.rowBlock[row];
            for (int at = 0; at < rows[row].size; at++) {
                int target = components.rowBlock[matchRow[rows[row].columns[at]]];
                if (source != target && outgoing.get(source).add(target)) {
                    indegree[target]++;
                }
            }
        }
        ArrayDeque<Integer> pending = new ArrayDeque<>();
        for (int block = 0; block < count; block++) {
            if (indegree[block] == 0) {
                pending.add(block);
            }
        }
        int[] order = new int[count];
        int size = 0;
        while (!pending.isEmpty()) {
            int block = pending.removeFirst();
            order[size++] = block;
            for (int target : outgoing.get(block)) {
                if (--indegree[target] == 0) {
                    pending.addLast(target);
                }
            }
        }
        if (size != count) {
            throw new ArithmeticException("宏块冷凝图不是 DAG");
        }
        for (int index = 0; index < count; index++) {
            forwardOrder[index] = order[count - index - 1];
        }
        return order;
    }

    private static FactorRow[] localRows(FactorRow[] rows, Components components, int block,
            int[] matchRow, int[] matchCol) {
        int[] globalRows = components.rows[block];
        FactorRow[] local = new FactorRow[globalRows.length];
        int[] localColumns = new int[rows.length];
        Arrays.fill(localColumns, -1);
        for (int row = 0; row < globalRows.length; row++) {
            localColumns[matchCol[globalRows[row]]] = row;
        }
        for (int localRow = 0; localRow < globalRows.length; localRow++) {
            local[localRow] = new FactorRow();
            int row = globalRows[localRow];
            for (int at = 0; at < rows[row].size; at++) {
                int col = rows[row].columns[at];
                if (components.rowBlock[matchRow[col]] == block) {
                    local[localRow].set(localColumns[col], rows[row].values[at]);
                }
            }
        }
        return local;
    }

    private static FactorRow[] transpose(FactorRow[] matrix) {
        int m = matrix.length;
        FactorRow[] result = new FactorRow[m];
        for (int row = 0; row < m; row++) {
            result[row] = new FactorRow();
        }
        for (int row = 0; row < m; row++) {
            for (int at = 0; at < matrix[row].size; at++) {
                result[matrix[row].columns[at]].set(row, matrix[row].values[at]);
            }
        }
        return result;
    }

    private static Csc csc(FactorRow[] matrix) {
        int m = matrix.length;
        int[] start = new int[m + 1];
        for (int row = 0; row < m; row++) {
            for (int at = 0; at < matrix[row].size; at++) {
                start[matrix[row].columns[at] + 1]++;
            }
        }
        for (int col = 0; col < m; col++) {
            start[col + 1] += start[col];
        }
        int[] rowIndex = new int[start[m]];
        Rational[] values = new Rational[start[m]];
        int[] next = Arrays.copyOf(start, m);
        for (int row = 0; row < m; row++) {
            for (int at = 0; at < matrix[row].size; at++) {
                int col = matrix[row].columns[at];
                int target = next[col]++;
                rowIndex[target] = row;
                values[target] = matrix[row].values[at];
            }
        }
        return new Csc(start, rowIndex, values);
    }

    private static int[] append(int[] values, int value) {
        if (values == null) {
            return new int[] { value };
        }
        values = Arrays.copyOf(values, values.length + 1);
        values[values.length - 1] = value;
        return values;
    }

    Stats stats() {
        return this.stats;
    }

    Rational[] solve(Rational[] input, boolean transpose, SearchBudget budget) throws InterruptedException {
        int m = this.rows.length;
        Rational[] value = new Rational[m];
        Arrays.fill(value, Rational.ZERO);
        boolean[] complete = new boolean[this.blocks.length];
        int[] order = transpose ? this.backwardOrder : this.forwardOrder;
        for (int block : order) {
            budget.check();
            int[] localRows = this.blockRows[block];
            Block blockData = this.blocks[block];
            if (blockData.singleton != null) {
                int row = localRows[0];
                value[row] = rightHandSide(input, row, block, transpose, value, complete)
                        .divide(blockData.singleton);
                complete[block] = true;
                continue;
            }
            Rational[] rhs = new Rational[localRows.length];
            for (int local = 0; local < localRows.length; local++) {
                rhs[local] = rightHandSide(input, localRows[local], block, transpose, value, complete);
            }
            Rational[] solution = blockData.solve(rhs, transpose, budget);
            for (int local = 0; local < localRows.length; local++) {
                value[localRows[local]] = solution[local];
            }
            complete[block] = true;
        }
        if (transpose) {
            return value;
        }
        boolean[] visited = new boolean[m];
        for (int start = 0; start < m; start++) {
            if (visited[start]) {
                continue;
            }
            int current = start;
            Rational pending = value[current];
            do {
                int target = this.matchCol[current];
                Rational next = value[target];
                value[target] = pending;
                pending = next;
                visited[current] = true;
                current = target;
            } while (current != start);
        }
        return value;
    }

    private Rational rightHandSide(Rational[] input, int row, int block, boolean transpose, Rational[] value,
            boolean[] complete) {
        if (!transpose) {
            Rational.Accumulator sum = new Rational.Accumulator(input[row]);
            for (int at = 0; at < this.rows[row].size; at++) {
                int col = this.rows[row].columns[at];
                int target = this.matchRow[col];
                int other = this.rowBlock[target];
                if (other == block) {
                    continue;
                }
                if (!complete[other]) {
                    throw new ArithmeticException("宏块正向依赖顺序错误");
                }
                if (value[target].signum() != 0) {
                    sum.subtractProduct(this.rows[row].values[at], value[target]);
                }
            }
            return sum.value();
        }
        int col = this.matchCol[row];
        Rational.Accumulator sum = new Rational.Accumulator(input[col]);
        for (int at = this.columnStart[col]; at < this.columnStart[col + 1]; at++) {
            int source = this.rowIndex[at];
            int other = this.rowBlock[source];
            if (other == block) {
                continue;
            }
            if (!complete[other]) {
                throw new ArithmeticException("宏块转置依赖顺序错误");
            }
            if (value[source].signum() != 0) {
                sum.subtractProduct(this.coefficients[at], value[source]);
            }
        }
        return sum.value();
    }

    private void verify(SearchBudget budget) throws InterruptedException {
        int m = this.rows.length;
        FactorRow[] transposed = transpose(this.rows);
        int[] probes = { 0, m - 1 };
        for (int col : probes) {
            Rational[] unit = new Rational[m];
            Arrays.fill(unit, Rational.ZERO);
            unit[col] = Rational.ONE;
            verifyProduct(this.rows, solve(unit, false, budget), unit);
            verifyProduct(transposed, solve(unit, true, budget), unit);
        }
    }

    private static final class Csc {
        final int[] start;
        final int[] rows;
        final Rational[] values;

        Csc(int[] start, int[] rows, Rational[] values) {
            this.start = start;
            this.rows = rows;
            this.values = values;
        }
    }

    static final class Stats {
        final int blocks;
        final int edgeBlocks;
        final int cycleBlocks;
        final int generalBlocks;
        final int edgeRows;
        final int cycleRows;
        final int largestBlock;
        final int factorNonzeros;

        Stats(int blocks, int edgeBlocks, int cycleBlocks, int generalBlocks, int edgeRows, int cycleRows,
                int largestBlock, int factorNonzeros) {
            this.blocks = blocks;
            this.edgeBlocks = edgeBlocks;
            this.cycleBlocks = cycleBlocks;
            this.generalBlocks = generalBlocks;
            this.edgeRows = edgeRows;
            this.cycleRows = cycleRows;
            this.largestBlock = largestBlock;
            this.factorNonzeros = factorNonzeros;
        }
    }

    private static final class Components {
        final int[][] rows;
        final int[] rowBlock;
        final int count;

        Components(int[][] rows, int[] rowBlock) {
            this.rows = rows;
            this.rowBlock = rowBlock;
            this.count = rows.length;
        }
    }

    private static final class Block {
        final SimpleCycle forward;
        final SimpleCycle backward;
        final SparseLUFactor factor;
        final Rational singleton;
        final int nonzeros;

        Block(SimpleCycle forward, SimpleCycle backward, SparseLUFactor factor, Rational singleton, int nonzeros) {
            this.forward = forward;
            this.backward = backward;
            this.factor = factor;
            this.singleton = singleton;
            this.nonzeros = nonzeros;
        }

        Rational[] solve(Rational[] rhs, boolean transpose, SearchBudget budget) throws InterruptedException {
            if (this.singleton != null) {
                return new Rational[] { rhs[0].divide(this.singleton) };
            }
            if (this.factor != null) {
                return this.factor.solve(rhs, transpose, budget);
            }
            return (transpose ? this.backward : this.forward).solve(rhs, budget);
        }
    }

    private static final class SimpleCycle {
        final int[] order;
        final Rational[] diagonal;
        final Rational[] chain;

        SimpleCycle(int[] order, Rational[] diagonal, Rational[] chain) {
            this.order = order;
            this.diagonal = diagonal;
            this.chain = chain;
        }

        static SimpleCycle create(FactorRow[] matrix) {
            int m = matrix.length;
            if (m < 2) {
                return null;
            }
            int[] next = new int[m];
            int[] columnCounts = new int[m];
            Rational[] diagonal = new Rational[m];
            Rational[] chain = new Rational[m];
            for (int row = 0; row < m; row++) {
                if (matrix[row].size != 2 || matrix[row].get(row).signum() == 0) {
                    return null;
                }
                diagonal[row] = matrix[row].get(row);
                next[row] = -1;
                for (int at = 0; at < matrix[row].size; at++) {
                    int col = matrix[row].columns[at];
                    columnCounts[col]++;
                    if (col != row) {
                        next[row] = col;
                        chain[row] = matrix[row].values[at];
                    }
                }
                if (next[row] < 0) {
                    return null;
                }
            }
            for (int count : columnCounts) {
                if (count != 2) {
                    return null;
                }
            }
            int[] order = new int[m];
            boolean[] visited = new boolean[m];
            int current = 0;
            for (int step = 0; step < m; step++) {
                if (visited[current]) {
                    return null;
                }
                visited[current] = true;
                order[step] = current;
                current = next[current];
            }
            if (current != 0) {
                return null;
            }
            return new SimpleCycle(order, diagonal, chain);
        }

        Rational[] solve(Rational[] rhs, SearchBudget budget) throws InterruptedException {
            int m = rhs.length;
            Rational[] base = new Rational[m];
            Rational[] scale = new Rational[m];
            Rational[] alpha = new Rational[m];
            Rational[] beta = new Rational[m];
            alpha[0] = Rational.ZERO;
            beta[0] = Rational.ONE;
            for (int position = 0; position < m; position++) {
                if ((position & 15) == 0) {
                    budget.check();
                }
                int row = this.order[position];
                base[position] = rhs[row].divide(this.chain[row]);
                scale[position] = this.diagonal[row].divide(this.chain[row]);
                if (position + 1 < m) {
                    alpha[position + 1] = base[position].subtract(scale[position].multiply(alpha[position]));
                    beta[position + 1] = scale[position].multiply(beta[position]).negate();
                }
            }
            int last = this.order[m - 1];
            Rational coefficient = this.diagonal[last].multiply(beta[m - 1]).add(this.chain[last]);
            Rational constant = rhs[last].subtract(this.diagonal[last].multiply(alpha[m - 1]));
            Rational[] ordered = new Rational[m];
            ordered[0] = constant.divide(coefficient);
            for (int position = 0; position + 1 < m; position++) {
                ordered[position + 1] = base[position].subtract(scale[position].multiply(ordered[position]));
            }
            Rational[] result = new Rational[m];
            for (int position = 0; position < m; position++) {
                result[this.order[position]] = ordered[position];
            }
            return result;
        }
    }
}

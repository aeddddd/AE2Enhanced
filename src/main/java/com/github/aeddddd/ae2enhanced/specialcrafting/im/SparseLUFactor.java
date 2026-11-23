package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.util.Arrays;

import com.github.aeddddd.ae2enhanced.specialcrafting.im.RevisedDual.FactorRow;

/** 局部稀疏精确 LU；调用方保留原矩阵并负责最终方程与 LP 证书。 */
final class SparseLUFactor {
    private final int m;
    private final SparseView lByRow;
    private final SparseView lByColumn;
    private final SparseView uByRow;
    private final SparseView uByColumn;
    private final Rational[] uDiagonal;
    private final int[] permutation;
    private final int nonzeros;
    private final Metrics metrics;
    private SparseLUFactor(FactorRow[] left, Metrics metrics, Factors factors) {
        this.m = left.length;
        this.metrics = metrics;
        this.permutation = factors.permutation;
        this.lByRow = factors.lowerRows;
        this.lByColumn = factors.lowerColumns;
        this.uByRow = factors.upperRows;
        this.uByColumn = factors.upperColumns;
        this.uDiagonal = factors.diagonal;
        this.nonzeros = this.lByRow.indices.length + this.uByRow.indices.length + m;
    }

    static SparseLUFactor factor(FactorRow[] left, SearchBudget budget, Metrics metrics)
            throws InterruptedException {
        int m = left.length;
        int[] pivotColumns = new int[m];
        Rational[] pivotValues = new Rational[m];
        int[] permutation = new int[m];
        int[] rowWeights = new int[m];
        for (int row = 0; row < m; row++) {
            permutation[row] = row;
            rowWeights[row] = left[row].size;
        }
        GcdTrace.region("lu");
        for (int col = 0; col < m; col++) {
            budget.check();
            int pivotRow = -1;
            int pivotWeight = Integer.MAX_VALUE;
            for (int row = col; row < m; row++) {
                if (left[row].get(col).signum() != 0) {
                    int weight = rowWeights[row] - 1;
                    if (weight < pivotWeight) {
                        pivotRow = row;
                        pivotWeight = weight;
                    }
                }
            }
            if (pivotRow < 0) {
                return null;
            }
            swap(left, rowWeights, permutation, col, pivotRow);
            FactorRow pivotRowData = left[col];
            Rational pivot = pivotRowData.get(col);
            rowWeights[col]--;
            int pivotCount = 0;
            for (int at = 0; at < pivotRowData.size; at++) {
                int j = pivotRowData.columns[at];
                if (j > col) {
                    pivotColumns[pivotCount] = j;
                    pivotValues[pivotCount] = pivotRowData.values[at];
                    pivotCount++;
                }
            }
            if (pivotCount != pivotWeight) {
                throw new ArithmeticException("LU 行非零缓存与主元行不一致");
            }
            for (int row = col + 1; row < m; row++) {
                if ((row & 15) == 0) {
                    budget.check();
                }
                FactorRow target = left[row];
                Rational coefficient = target.get(col);
                if (coefficient.signum() == 0) {
                    continue;
                }
                GcdTrace.locate(row, col);
                rowWeights[row]--;
                Rational factor = coefficient.divide(pivot);
                target.set(col, factor);
                metrics.observe(factor);
                for (int at = 0; at < pivotCount; at++) {
                    int j = pivotColumns[at];
                    Rational previous = target.get(j);
                    Rational updated = subtractProduct(previous, factor, pivotValues[at]);
                    target.set(j, updated);
                    metrics.observe(updated);
                    if (previous.signum() == 0) {
                        if (updated.signum() != 0) {
                            rowWeights[row]++;
                        }
                    } else if (updated.signum() == 0) {
                        rowWeights[row]--;
                    }
                }
            }
        }
        Factors factors = sparseFactors(left, permutation);
        return new SparseLUFactor(left, metrics, factors);
    }

    private static Rational subtractProduct(Rational initial, Rational left, Rational right) {
        Rational.Accumulator sum = new Rational.Accumulator(initial);
        sum.subtractProduct(left, right);
        return sum.value();
    }

    private static void swap(FactorRow[] left, int[] rowWeights, int[] permutation, int first, int second) {
        FactorRow row = left[first];
        left[first] = left[second];
        left[second] = row;
        int weight = rowWeights[first];
        rowWeights[first] = rowWeights[second];
        rowWeights[second] = weight;
        int index = permutation[first];
        permutation[first] = permutation[second];
        permutation[second] = index;
    }

    private static Factors sparseFactors(FactorRow[] dense, int[] permutation) {
        int m = dense.length;
        SparseViewBuilder lowerRows = new SparseViewBuilder(m);
        SparseViewBuilder lowerColumns = new SparseViewBuilder(m);
        SparseViewBuilder upperRows = new SparseViewBuilder(m);
        SparseViewBuilder upperColumns = new SparseViewBuilder(m);
        Rational[] diagonal = new Rational[m];
        for (int row = 0; row < m; row++) {
            for (int at = 0; at < dense[row].size; at++) {
                int col = dense[row].columns[at];
                if (row < col) {
                    upperRows.count(row);
                    upperColumns.count(col);
                } else if (row > col) {
                    lowerRows.count(row);
                    lowerColumns.count(col);
                } else {
                    diagonal[row] = dense[row].values[at];
                }
            }
        }
        lowerRows.allocate();
        lowerColumns.allocate();
        upperRows.allocate();
        upperColumns.allocate();
        for (int row = 0; row < m; row++) {
            for (int at = 0; at < dense[row].size; at++) {
                int col = dense[row].columns[at];
                Rational value = dense[row].values[at];
                if (row < col) {
                    upperRows.add(row, col, value);
                    upperColumns.add(col, row, value);
                } else if (row > col) {
                    lowerRows.add(row, col, value);
                    lowerColumns.add(col, row, value);
                }
            }
        }
        return new Factors(lowerRows.build(), lowerColumns.build(), upperRows.build(), upperColumns.build(),
                diagonal, permutation);
    }

    int nonzeros() {
        return this.nonzeros;
    }

    Rational[] solve(Rational[] input, boolean transpose, SearchBudget budget) throws InterruptedException {
        Rational[] result = new Rational[m];
        Arrays.fill(result, Rational.ZERO);
        if (!transpose) {
            Rational[] work = new Rational[m];
            Arrays.fill(work, Rational.ZERO);
            for (int row = 0; row < m; row++) {
                work[row] = input[permutation[row]];
            }
            for (int row = 0; row < m; row++) {
                if ((row & 15) == 0) {
                    budget.check();
                }
                work[row] = subtractProducts(work[row], lByRow, row, work);
                metrics.observe(work[row]);
            }
            for (int row = m - 1; row >= 0; row--) {
                if ((row & 15) == 0) {
                    budget.check();
                }
                Rational value = subtractProducts(work[row], uByRow, row, result);
                metrics.diagonalDivision();
                result[row] = value.divide(uDiagonal[row]);
                metrics.observe(result[row]);
            }
        } else {
            Rational[] work = new Rational[m];
            Arrays.fill(work, Rational.ZERO);
            for (int row = 0; row < m; row++) {
                if ((row & 15) == 0) {
                    budget.check();
                }
                Rational value = subtractProducts(input[row], uByColumn, row, work);
                metrics.diagonalDivision();
                work[row] = value.divide(uDiagonal[row]);
                metrics.observe(work[row]);
            }
            Rational[] z = new Rational[m];
            Arrays.fill(z, Rational.ZERO);
            for (int row = m - 1; row >= 0; row--) {
                if ((row & 15) == 0) {
                    budget.check();
                }
                z[row] = subtractProducts(work[row], lByColumn, row, z);
                metrics.observe(z[row]);
            }
            for (int row = 0; row < m; row++) {
                result[permutation[row]] = z[row];
            }
        }
        return result;
    }

    private Rational subtractProducts(Rational initial, SparseView factors, int outer, Rational[] vector) {
        GcdTrace.region("inverse");
        GcdTrace.locate(outer, -1);
        Rational.Accumulator sum = new Rational.Accumulator(initial);
        for (int at = factors.offsets[outer]; at < factors.offsets[outer + 1]; at++) {
            metrics.indexVisit();
            Rational other = vector[factors.indices[at]];
            if (other.signum() != 0) {
                metrics.arithmeticTerm();
                sum.subtractProduct(factors.values[at], other);
            }
        }
        return sum.value();
    }

    interface Metrics {
        void observe(Rational value);
        void indexVisit();
        void arithmeticTerm();
        void diagonalDivision();
    }

    private static final class Factors {
        final SparseView lowerRows;
        final SparseView lowerColumns;
        final SparseView upperRows;
        final SparseView upperColumns;
        final Rational[] diagonal;
        final int[] permutation;

        Factors(SparseView lowerRows, SparseView lowerColumns, SparseView upperRows, SparseView upperColumns,
                Rational[] diagonal, int[] permutation) {
            this.lowerRows = lowerRows;
            this.lowerColumns = lowerColumns;
            this.upperRows = upperRows;
            this.upperColumns = upperColumns;
            this.diagonal = diagonal;
            this.permutation = permutation;
        }
    }

    private static final class SparseView {
        final int[] offsets;
        final int[] indices;
        final Rational[] values;

        SparseView(int[] offsets, int[] indices, Rational[] values) {
            this.offsets = offsets;
            this.indices = indices;
            this.values = values;
        }
    }

    private static final class SparseViewBuilder {
        final int[] offsets;
        int[] indices;
        int[] next;
        Rational[] values;

        SparseViewBuilder(int m) {
            this.offsets = new int[m + 1];
        }

        void count(int outer) {
            offsets[outer + 1]++;
        }

        void allocate() {
            for (int outer = 0; outer < offsets.length - 1; outer++) {
                offsets[outer + 1] += offsets[outer];
            }
            int size = offsets[offsets.length - 1];
            indices = new int[size];
            values = new Rational[size];
            next = Arrays.copyOf(offsets, offsets.length - 1);
        }

        void add(int outer, int inner, Rational value) {
            int at = next[outer]++;
            indices[at] = inner;
            values[at] = value;
        }

        SparseView build() {
            return new SparseView(offsets, indices, values);
        }
    }
}

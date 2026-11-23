package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Random;

import org.junit.jupiter.api.Test;

import com.github.aeddddd.ae2enhanced.specialcrafting.im.RevisedDual.FactorRow;

public class MacroBasisTest {
    private static void assertSolutions(Rational[][] matrix, MacroBasis macro) throws Exception {
        int size = matrix.length;
        Rational[] expected = new Rational[size];
        Rational[] dual = new Rational[size];
        for (int index = 0; index < size; index++) {
            expected[index] = r(index * index - 3 * index + 1);
            dual[index] = r(2 * index - 5);
        }
        assertSame(expected, macro.solve(multiply(matrix, expected), false, budget()));
        assertSame(dual, macro.solve(multiply(transpose(matrix), dual), true, budget()));
    }

    private static Rational[][] permute(Rational[][] source, int rowSeed, int colSeed) {
        int size = source.length;
        int[] rows = permutation(size, rowSeed);
        int[] cols = permutation(size, colSeed);
        Rational[][] result = zero(size);
        for (int row = 0; row < size; row++) {
            for (int col = 0; col < size; col++) {
                result[row][col] = source[rows[row]][cols[col]];
            }
        }
        return result;
    }

    private static int[] permutation(int size, int seed) {
        int[] result = new int[size];
        for (int index = 0; index < size; index++) {
            result[index] = index;
        }
        Random random = new Random(seed);
        for (int index = size - 1; index > 0; index--) {
            int other = random.nextInt(index + 1);
            int swap = result[index];
            result[index] = result[other];
            result[other] = swap;
        }
        return result;
    }

    private static Rational[][] zero(int size) {
        Rational[][] matrix = new Rational[size][size];
        for (int row = 0; row < size; row++) {
            Arrays.fill(matrix[row], Rational.ZERO);
        }
        return matrix;
    }

    private static Rational[][] transpose(Rational[][] matrix) {
        Rational[][] result = zero(matrix.length);
        for (int row = 0; row < matrix.length; row++) {
            for (int col = 0; col < matrix.length; col++) {
                result[col][row] = matrix[row][col];
            }
        }
        return result;
    }

    private static Rational[] multiply(Rational[][] matrix, Rational[] vector) {
        Rational[] result = new Rational[matrix.length];
        for (int row = 0; row < matrix.length; row++) {
            Rational.Accumulator sum = new Rational.Accumulator(Rational.ZERO);
            for (int col = 0; col < matrix.length; col++) {
                sum.addProduct(matrix[row][col], vector[col]);
            }
            result[row] = sum.value();
        }
        return result;
    }

    private static FactorRow[] rows(Rational[][] matrix) {
        FactorRow[] rows = new FactorRow[matrix.length];
        for (int row = 0; row < matrix.length; row++) {
            rows[row] = new FactorRow();
            for (int col = 0; col < matrix.length; col++) {
                rows[row].set(col, matrix[row][col]);
            }
        }
        return rows;
    }

    private static void assertSame(Rational[] expected, Rational[] actual) {
        assertEquals(expected.length, actual.length);
        for (int index = 0; index < expected.length; index++) {
            assertTrue(expected[index].compareTo(actual[index]) == 0, "index=" + index);
        }
    }

    private static SearchBudget budget() {
        return new SearchBudget(1000, 10000, 1000000, System.nanoTime() + 30000000000L);
    }

    private static SparseLUFactor.Metrics metrics() {
        return new SparseLUFactor.Metrics() {
            @Override
            public void observe(Rational value) {
            }

            @Override
            public void indexVisit() {
            }

            @Override
            public void arithmeticTerm() {
            }

            @Override
            public void diagonalDivision() {
            }
        };
    }

    private static Rational r(long value) {
        return Rational.of(BigInteger.valueOf(value));
    }

    @Test
    public void permutedSimpleCycleMatchesForwardAndTranspose() throws Exception {
        int size = 6;
        Rational[][] matrix = new Rational[size][size];
        for (int row = 0; row < size; row++) {
            Arrays.fill(matrix[row], Rational.ZERO);
            matrix[row][row] = r(2);
            matrix[row][(row + 1) % size] = Rational.ONE;
        }
        matrix = permute(matrix, 11, 19);
        MacroBasis macro = MacroBasis.create(rows(matrix), budget(), metrics());
        assertNotNull(macro);
        assertEquals(size, macro.stats().cycleRows);
        assertEquals(size, macro.stats().largestBlock);
        assertSolutions(matrix, macro);
    }

    @Test
    public void singletonBlocksRecoverAcrossSimpleCycle() throws Exception {
        int size = 8;
        Rational[][] matrix = zero(size);
        for (int row = 0; row < 4; row++) {
            matrix[row][row] = r(2);
            matrix[row][(row + 1) % 4] = Rational.ONE;
        }
        matrix[4][4] = r(3);
        matrix[4][0] = r(5);
        matrix[5][5] = Rational.ONE;
        matrix[5][4] = r(-2);
        matrix[5][1] = r(7);
        matrix[6][6] = Rational.ONE;
        matrix[6][5] = r(3);
        matrix[7][7] = Rational.ONE;
        MacroBasis macro = MacroBasis.create(rows(matrix), budget(), metrics());
        assertNotNull(macro);
        assertEquals(4, macro.stats().edgeRows);
        assertEquals(4, macro.stats().cycleRows);
        assertEquals(4, macro.stats().largestBlock);
        assertEquals(5, macro.stats().blocks);
        assertSolutions(matrix, macro);
    }

    @Test
    public void generalBlockUsesLocalExactLu() throws Exception {
        int size = 5;
        Rational[][] matrix = zero(size);
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                matrix[row][col] = row == col ? r(4) : Rational.ONE;
            }
        }
        matrix[3][3] = Rational.ONE;
        matrix[3][0] = r(3);
        matrix[4][4] = r(2);
        MacroBasis macro = MacroBasis.create(rows(matrix), budget(), metrics());
        assertNotNull(macro);
        assertEquals(1, macro.stats().generalBlocks);
        assertEquals(2, macro.stats().edgeRows);
        assertEquals(3, macro.stats().largestBlock);
        assertSolutions(matrix, macro);
    }

    @Test
    public void randomTriangularBasesMatchBothDirections() throws Exception {
        Random random = new Random(712367);
        for (int size = 4; size <= 11; size++) {
            Rational[][] matrix = zero(size);
            for (int row = 0; row < size; row++) {
                matrix[row][row] = r(1 + random.nextInt(3));
                for (int col = 0; col < row; col++) {
                    if (random.nextBoolean()) {
                        matrix[row][col] = r(random.nextInt(5) - 2);
                    }
                }
            }
            matrix = permute(matrix, 100 + size, 200 + size);
            MacroBasis macro = MacroBasis.create(rows(matrix), budget(), metrics());
            assertNotNull(macro, "size=" + size);
            assertSolutions(matrix, macro);
        }
    }

    @Test
    public void singularBasisIsRejected() throws Exception {
        Rational[][] matrix = zero(4);
        matrix[0][0] = Rational.ONE;
        matrix[1][1] = Rational.ONE;
        matrix[2][2] = Rational.ONE;
        assertNull(MacroBasis.create(rows(matrix), budget(), metrics()));
    }
}

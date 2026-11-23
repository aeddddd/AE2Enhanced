package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.Arrays;

/** 61 位 Montgomery 模基求解；只在恢复原系统精确解后返回。 */
final class ModularLinearSolver {
    private static final long PRIME = (1L << 61) - 1;
    private static final BigInteger PRIME_VALUE = BigInteger.valueOf(PRIME);
    private static final int MAX_LIFTS = 192;
    private static final int MAX_BASIS = 320;

    private ModularLinearSolver() {
    }

    static boolean supports(RevisedDual.FactorRow[] basis) {
        if (basis.length < 64 || basis.length > MAX_BASIS) {
            return false;
        }
        int nonzeros = 0;
        for (RevisedDual.FactorRow row : basis) {
            for (int at = 0; at < row.size; at++) {
                Rational value = row.values[at];
                if (!value.denominator.equals(BigInteger.ONE)) {
                    return false;
                }
                if (value.signum() != 0) {
                    nonzeros++;
                }
            }
        }
        return nonzeros >= basis.length * 4 && nonzeros * 4 <= basis.length * basis.length;
    }

    static Basis create(RevisedDual.FactorRow[] basis) {
        int n = basis.length;
        BigInteger[][] matrix = new BigInteger[n][n];
        for (int row = 0; row < n; row++) {
            Arrays.fill(matrix[row], BigInteger.ZERO);
            for (int at = 0; at < basis[row].size; at++) {
                matrix[row][basis[row].columns[at]] = basis[row].values[at].numerator;
            }
        }
        return new Basis(matrix);
    }

    private static long inverseNegated(long prime) {
        long inverse = 1L;
        for (int iteration = 0; iteration < 6; iteration++) {
            inverse *= 2L - prime * inverse;
        }
        return -inverse;
    }

    private static long mulMont(long left, long right) {
        if (Long.compareUnsigned(left, PRIME) >= 0 || Long.compareUnsigned(right, PRIME) >= 0) {
            throw new IllegalArgumentException("Montgomery 操作数未归约");
        }
        long low = left * right;
        long high = multiplyHighUnsigned(left, right);
        long m = low * inverseNegated(PRIME);
        long mpLow = m * PRIME;
        long mpHigh = multiplyHighUnsigned(m, PRIME);
        long sumLow = low + mpLow;
        long sumHigh = high + mpHigh;
        if (Long.compareUnsigned(sumLow, low) < 0) {
            sumHigh++;
        }
        if (Long.compareUnsigned(sumHigh, high) < 0) {
            sumHigh -= PRIME;
        }
        if (Long.compareUnsigned(sumHigh, PRIME) >= 0) {
            sumHigh -= PRIME;
        }
        return sumHigh;
    }

    private static long redc(long value) {
        return montgomery(value, 1L);
    }

    private static long montgomery(long left, long right) {
        long low = left * right;
        long high = multiplyHighUnsigned(left, right);
        long m = low * inverseNegated(PRIME);
        long mpLow = m * PRIME;
        long mpHigh = multiplyHighUnsigned(m, PRIME);
        long sumLow = low + mpLow;
        long sumHigh = high + mpHigh;
        if (Long.compareUnsigned(sumLow, low) < 0) {
            sumHigh++;
        }
        if (Long.compareUnsigned(sumHigh, high) < 0) {
            sumHigh -= PRIME;
        }
        if (Long.compareUnsigned(sumHigh, PRIME) >= 0) {
            sumHigh -= PRIME;
        }
        return sumHigh;
    }

    private static long sub(long left, long right) {
        long value = left - right;
        return value < 0 ? value + PRIME : value;
    }

    private static long multiplyHighUnsigned(long left, long right) {
        long left0 = left & 0xffffffffL;
        long left1 = left >>> 32;
        long right0 = right & 0xffffffffL;
        long right1 = right >>> 32;
        long w0 = left0 * right0;
        long t = left1 * right0 + (w0 >>> 32);
        long w1 = t & 0xffffffffL;
        long w2 = t >>> 32;
        w1 += left0 * right1;
        return left1 * right1 + w2 + (w1 >>> 32);
    }

    private static Rational reconstruct(BigInteger residue, BigInteger modulus, BigInteger scale,
            BigInteger bound, SearchBudget budget) throws InterruptedException {
        check(budget);
        if (residue.signum() == 0) {
            return Rational.ZERO;
        }
        BigInteger r0 = modulus;
        BigInteger r1 = residue.mod(modulus);
        BigInteger t0 = BigInteger.ZERO;
        BigInteger t1 = BigInteger.ONE;
        int iteration = 0;
        while (r1.abs().compareTo(bound) > 0) {
            if ((iteration++ & 7) == 0) {
                check(budget);
            }
            if (r1.signum() == 0) {
                return null;
            }
            BigInteger quotient = r0.divide(r1);
            BigInteger r2 = r0.subtract(quotient.multiply(r1));
            BigInteger t2 = t0.subtract(quotient.multiply(t1));
            r0 = r1;
            r1 = r2;
            t0 = t1;
            t1 = t2;
        }
        if (r1.signum() == 0 || t1.signum() == 0 || t1.abs().compareTo(bound) > 0
                || !r1.gcd(t1).equals(BigInteger.ONE)
                || r1.subtract(residue.multiply(t1)).mod(modulus).signum() != 0) {
            return null;
        }
        return Rational.of(r1, t1.multiply(scale));
    }

    private static BigInteger integerSqrt(BigInteger value, SearchBudget budget) throws InterruptedException {
        if (value.signum() <= 0) {
            return BigInteger.ZERO;
        }
        BigInteger estimate = BigInteger.ONE.shiftLeft((value.bitLength() + 1) / 2);
        int iteration = 0;
        while (true) {
            if ((iteration++ & 7) == 0) {
                check(budget);
            }
            BigInteger next = estimate.add(value.divide(estimate)).shiftRight(1);
            if (next.compareTo(estimate) >= 0) {
                return estimate;
            }
            estimate = next;
        }
    }

    private static BigInteger lcm(BigInteger left, BigInteger right) {
        return left.multiply(right).divide(left.gcd(right));
    }

    private static void check(SearchBudget budget) throws InterruptedException {
        if (budget != null) {
            budget.check();
        }
    }

    static final class Basis {
        private final BigInteger[][] matrix;
        private final BigInteger[][] transposed;
        private ModLu forward;
        private ModLu backward;

        Basis(BigInteger[][] matrix) {
            this.matrix = matrix;
            this.transposed = new BigInteger[matrix.length][matrix.length];
            for (int row = 0; row < matrix.length; row++) {
                for (int col = 0; col < matrix.length; col++) {
                    this.transposed[col][row] = matrix[row][col];
                }
            }
        }

        private static boolean same(Rational[] left, Rational[] right) {
            if (left == null || right == null || left.length != right.length) {
                return false;
            }
            for (int index = 0; index < left.length; index++) {
                if (left[index].compareTo(right[index]) != 0) {
                    return false;
                }
            }
            return true;
        }

        private static boolean verify(BigInteger[][] system, BigInteger[] rhs, Rational[] candidate,
                BigInteger scale, SearchBudget budget) throws InterruptedException {
            for (int row = 0; row < rhs.length; row++) {
                if ((row & 15) == 0) {
                    check(budget);
                }
                Rational.Accumulator sum = new Rational.Accumulator(Rational.ZERO);
                for (int col = 0; col < rhs.length; col++) {
                    if (system[row][col].signum() != 0 && candidate[col].signum() != 0) {
                        sum.addProduct(Rational.of(system[row][col]), candidate[col]);
                    }
                }
                if (sum.value().compareTo(Rational.of(rhs[row]).divide(Rational.of(scale))) != 0) {
                    return false;
                }
            }
            return true;
        }

        Rational[] solve(Rational[] input, boolean transpose) throws InterruptedException {
            return solve(input, transpose, null);
        }

        Rational[] solve(Rational[] input, boolean transpose, SearchBudget budget) throws InterruptedException {
            check(budget);
            BigInteger scale = BigInteger.ONE;
            for (int row = 0; row < input.length; row++) {
                if ((row & 15) == 0) {
                    check(budget);
                }
                scale = lcm(scale, input[row].denominator);
            }
            BigInteger[] rhs = new BigInteger[input.length];
            for (int row = 0; row < input.length; row++) {
                if ((row & 15) == 0) {
                    check(budget);
                }
                rhs[row] = input[row].numerator.multiply(scale).divide(input[row].denominator);
            }
            BigInteger[][] system = transpose ? this.transposed : this.matrix;
            BigInteger[] lifted = new BigInteger[input.length];
            Arrays.fill(lifted, BigInteger.ZERO);
            BigInteger[] residual = rhs.clone();
            BigInteger power = BigInteger.ONE;
            Rational[] previous = null;
            int stable = 0;
            ModLu lu = transpose ? this.backward : this.forward;
            if (lu == null) {
                lu = new ModLu(system, budget);
                if (transpose) {
                    this.backward = lu;
                } else {
                    this.forward = lu;
                }
            }
            for (int step = 0; step < MAX_LIFTS; step++) {
                check(budget);
                long[] digit = lu.solve(residual, budget);
                for (int row = 0; row < residual.length; row++) {
                    if ((row & 15) == 0) {
                        check(budget);
                    }
                    lifted[row] = lifted[row].add(power.multiply(BigInteger.valueOf(digit[row])));
                    BigInteger numerator = residual[row];
                    for (int col = 0; col < residual.length; col++) {
                        if (digit[col] != 0 && system[row][col].signum() != 0) {
                            numerator = numerator.subtract(system[row][col].multiply(BigInteger.valueOf(digit[col])));
                        }
                    }
                    BigInteger[] division = numerator.divideAndRemainder(PRIME_VALUE);
                    if (division[1].signum() != 0) {
                        throw new ArithmeticException("模基提升残差不可整除");
                    }
                    residual[row] = division[0];
                }
                BigInteger nextPower = power.multiply(PRIME_VALUE);
                if (previous == null && (step & step - 1) != 0) {
                    power = nextPower;
                    continue;
                }
                BigInteger reconstructionBound = integerSqrt(nextPower.shiftRight(1), budget);
                Rational[] candidate = new Rational[input.length];
                boolean complete = true;
                for (int col = 0; col < candidate.length; col++) {
                    if ((col & 15) == 0) {
                        check(budget);
                    }
                    candidate[col] = reconstruct(lifted[col], nextPower, scale, reconstructionBound, budget);
                    complete &= candidate[col] != null;
                }
                if (complete) {
                    stable = same(candidate, previous) ? stable + 1 : 1;
                    previous = candidate;
                    if (stable >= 2 && verify(system, rhs, candidate, scale, budget)) {
                        return candidate;
                    }
                }
                power = nextPower;
            }
            throw new ArithmeticException("模基提升未闭合");
        }
    }

    /** 部分主元 LU，Montgomery 域中保存分解和主元逆元。 */
    private static final class ModLu {
        final long[][] lu;
        final int[] permutation;
        final long[] inverses;
        final long r3;

        ModLu(BigInteger[][] matrix, SearchBudget budget) throws InterruptedException {
            int n = matrix.length;
            this.lu = new long[n][n];
            this.permutation = new int[n];
            this.inverses = new long[n];
            this.r3 = BigInteger.ONE.shiftLeft(128).mod(PRIME_VALUE).longValue();
            for (int row = 0; row < n; row++) {
                if ((row & 15) == 0) {
                    check(budget);
                }
                for (int col = 0; col < n; col++) {
                    this.lu[row][col] = toMontgomery(matrix[row][col].mod(PRIME_VALUE).longValue());
                }
            }
            for (int col = 0; col < n; col++) {
                if ((col & 15) == 0) {
                    check(budget);
                }
                int pivot = col;
                while (pivot < n && this.lu[pivot][col] == 0) {
                    pivot++;
                }
                if (pivot == n) {
                    throw new ArithmeticException("模基奇异");
                }
                if (pivot != col) {
                    long[] swap = this.lu[col];
                    this.lu[col] = this.lu[pivot];
                    this.lu[pivot] = swap;
                }
                this.permutation[col] = pivot;
                long normal = redc(this.lu[col][col]);
                long inverseNormal = BigInteger.valueOf(normal).modInverse(PRIME_VALUE).longValue();
                long inverse = mulMont(inverseNormal, this.r3);
                this.inverses[col] = inverse;
                for (int row = col + 1; row < n; row++) {
                    if (this.lu[row][col] == 0) {
                        continue;
                    }
                    long factor = mulMont(this.lu[row][col], inverse);
                    this.lu[row][col] = factor;
                    for (int j = col + 1; j < n; j++) {
                        if (this.lu[col][j] != 0) {
                            this.lu[row][j] = sub(this.lu[row][j], mulMont(factor, this.lu[col][j]));
                        }
                    }
                }
            }
        }

        long[] solve(BigInteger[] rhs, SearchBudget budget) throws InterruptedException {
            int n = this.lu.length;
            long[] value = new long[n];
            for (int row = 0; row < n; row++) {
                if ((row & 15) == 0) {
                    check(budget);
                }
                value[row] = toMontgomery(rhs[row].mod(PRIME_VALUE).longValue());
            }
            for (int col = 0; col < n; col++) {
                int pivot = this.permutation[col];
                if (pivot != col) {
                    long swap = value[col];
                    value[col] = value[pivot];
                    value[pivot] = swap;
                }
            }
            for (int row = 1; row < n; row++) {
                if ((row & 15) == 0) {
                    check(budget);
                }
                for (int col = 0; col < row; col++) {
                    if (this.lu[row][col] != 0 && value[col] != 0) {
                        value[row] = sub(value[row], mulMont(this.lu[row][col], value[col]));
                    }
                }
            }
            for (int row = n - 1; row >= 0; row--) {
                if ((row & 15) == 0) {
                    check(budget);
                }
                for (int col = row + 1; col < n; col++) {
                    if (this.lu[row][col] != 0 && value[col] != 0) {
                        value[row] = sub(value[row], mulMont(this.lu[row][col], value[col]));
                    }
                }
                value[row] = mulMont(value[row], this.inverses[row]);
            }
            for (int row = 0; row < n; row++) {
                value[row] = redc(value[row]);
            }
            return value;
        }

        private long toMontgomery(long value) {
            return mulMont(value, this.r3);
        }
    }
}

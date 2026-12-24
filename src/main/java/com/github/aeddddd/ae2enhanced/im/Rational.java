package com.github.aeddddd.ae2enhanced.im;

import java.math.BigInteger;

/** 精确有理数；位增长超过显式预算时失败，不用浮点近似替代。 */
final class Rational implements Comparable<Rational> {
    static final Rational ZERO = new Rational(BigInteger.ZERO, BigInteger.ONE, false);
    static final Rational ONE = new Rational(BigInteger.ONE, BigInteger.ONE, false);
    private static final Rational NEGATIVE_ONE = new Rational(BigInteger.ONE.negate(), BigInteger.ONE, false);
    private static final int MAX_BITS = 8192;
    private static final int CACHE_RADIUS = 256;
    private static final int CACHE_WIDTH = 2 * CACHE_RADIUS + 1;
    private static final int CACHE_DENOMINATORS = 64;
    private static final Rational[] CACHE = initCache();

    final BigInteger numerator;
    final BigInteger denominator;
    // 两个 30 位分数相加时，交叉乘积之和也落在有符号 long 范围内。
    private final long smallNum, smallDen;
    private final boolean small;

    private Rational(BigInteger numerator, BigInteger denominator, boolean reduce) {
        if (denominator.signum() == 0) {
            throw new ArithmeticException("零分母");
        }
        if (denominator.signum() < 0) {
            numerator = numerator.negate();
            denominator = denominator.negate();
        }
        if (numerator.signum() == 0) {
            denominator = BigInteger.ONE;
        } else if (reduce && !denominator.equals(BigInteger.ONE)) {
            BigInteger gcd = gcd(numerator, denominator);
            numerator = numerator.divide(gcd);
            denominator = denominator.divide(gcd);
        }
        if (numerator.bitLength() > MAX_BITS || denominator.bitLength() > MAX_BITS) {
            throw new ArithmeticException("有理数位数超过 " + MAX_BITS);
        }
        this.numerator = numerator;
        this.denominator = denominator;
        this.small = numerator.bitLength() <= 30 && denominator.bitLength() <= 30;
        this.smallNum = small ? numerator.longValue() : 0;
        this.smallDen = small ? denominator.longValue() : 0;
    }

    static Rational of(BigInteger value) {
        if (value.signum() == 0) {
            return ZERO;
        }
        if (value.equals(BigInteger.ONE)) {
            return ONE;
        }
        return new Rational(value, BigInteger.ONE, false);
    }

    static Rational of(BigInteger numerator, BigInteger denominator) {
        if (denominator.signum() == 0) {
            throw new ArithmeticException("零分母");
        }
        return numerator.signum() == 0 ? ZERO : new Rational(numerator, denominator, true);
    }

    private static Rational[] initCache() {
        Rational[] cache = new Rational[CACHE_WIDTH * (CACHE_DENOMINATORS + 1)];
        for (int j = 1; j <= CACHE_DENOMINATORS; j++) {
            for (int i = -CACHE_RADIUS; i <= CACHE_RADIUS; i++) {
                if (i == 0 || gcd(Math.abs(i), j) != 1) continue;
                cache[j * CACHE_WIDTH + i + CACHE_RADIUS] = j == 1 && Math.abs(i) == 1
                        ? (i == 1 ? ONE : NEGATIVE_ONE)
                        : new Rational(BigInteger.valueOf(i), BigInteger.valueOf(j), false);
            }
        }
        return cache;
    }

    private static long gcd(long x, long y) {
        while (y != 0) {
            long z = x % y;
            x = y;
            y = z;
        }
        return x;
    }

    private static Rational ofSmall(long x, long y) {
        if (y == 0) throw new ArithmeticException("零分母");
        if (x == 0) return ZERO;
        if (y < 0) {
            x = -x;
            y = -y;
        }
        if (y != 1) {
            long g = gcd(Math.abs(x), y);
            x /= g;
            y /= g;
        }
        if (Math.abs(x) <= CACHE_RADIUS && y <= CACHE_DENOMINATORS) {
            return CACHE[(int) y * CACHE_WIDTH + (int) x + CACHE_RADIUS];
        }
        return new Rational(BigInteger.valueOf(x), BigInteger.valueOf(y), false);
    }

    private static BigInteger gcd(BigInteger left, BigInteger right) {
        if (left.equals(BigInteger.ONE) || right.equals(BigInteger.ONE)
                || left.equals(NEGATIVE_ONE.numerator) || right.equals(NEGATIVE_ONE.numerator)) {
            return BigInteger.ONE;
        }
        if (left.equals(right)) {
            return left.abs();
        }
        return left.gcd(right);
    }

    int signum() {
        return this.numerator.signum();
    }

    boolean isInteger() {
        return this.denominator.equals(BigInteger.ONE);
    }

    Rational add(Rational other) {
        return add(other, false);
    }

    Rational subtract(Rational other) {
        return add(other, true);
    }

    private Rational add(Rational other, boolean negateOther) {
        if (other.signum() == 0) {
            return this;
        }
        if (this.signum() == 0) {
            return negateOther ? other.negate() : other;
        }
        if (small && other.small) {
            long term = other.smallNum * smallDen;
            return ofSmall(smallNum * other.smallDen + (negateOther ? -term : term), smallDen * other.smallDen);
        }
        BigInteger otherNumerator = negateOther ? other.numerator.negate() : other.numerator;
        if (this.denominator.equals(other.denominator)) {
            return new Rational(this.numerator.add(otherNumerator), this.denominator, true);
        }
        if (this.isInteger()) {
            return new Rational(this.numerator.multiply(other.denominator).add(otherNumerator), other.denominator,
                    false);
        }
        if (other.isInteger()) {
            return new Rational(this.numerator.add(otherNumerator.multiply(this.denominator)), this.denominator, false);
        }
        BigInteger commonDenominator = gcd(this.denominator, other.denominator);
        BigInteger thisFactor = other.denominator.divide(commonDenominator);
        BigInteger otherFactor = this.denominator.divide(commonDenominator);
        BigInteger numerator = this.numerator.multiply(thisFactor).add(otherNumerator.multiply(otherFactor));
        if (numerator.signum() == 0) {
            return ZERO;
        }
        BigInteger common = gcd(numerator, commonDenominator);
        return new Rational(numerator.divide(common), this.denominator.divide(common).multiply(thisFactor), false);
    }

    Rational multiply(Rational other) {
        if (this == ONE) {
            return other;
        }
        if (other == ONE) {
            return this;
        }
        if (small && other.small) return ofSmall(smallNum * other.smallNum, smallDen * other.smallDen);
        return multiply(other.numerator, other.denominator);
    }

    Rational divide(Rational other) {
        if (other.signum() == 0) {
            throw new ArithmeticException("除零");
        }
        if (small && other.small) return ofSmall(smallNum * other.smallDen, smallDen * other.smallNum);
        return multiply(other.denominator, other.numerator);
    }

    private Rational multiply(BigInteger otherNumerator, BigInteger otherDenominator) {
        if (otherDenominator.signum() == 0) {
            throw new ArithmeticException("零分母");
        }
        if (this.signum() == 0 || otherNumerator.signum() == 0) {
            return ZERO;
        }
        if (otherNumerator.equals(BigInteger.ONE) && otherDenominator.equals(BigInteger.ONE)) {
            return this;
        }
        if (otherNumerator.equals(NEGATIVE_ONE.numerator) && otherDenominator.equals(BigInteger.ONE)) {
            return negate();
        }
        if (otherDenominator.signum() < 0) {
            otherNumerator = otherNumerator.negate();
            otherDenominator = otherDenominator.negate();
        }
        BigInteger numerator = this.numerator;
        BigInteger denominator = this.denominator;
        if (denominator.equals(BigInteger.ONE) && otherDenominator.equals(BigInteger.ONE)) {
            return of(numerator.multiply(otherNumerator));
        }
        BigInteger common = gcd(numerator, otherDenominator);
        numerator = numerator.divide(common);
        otherDenominator = otherDenominator.divide(common);
        common = gcd(otherNumerator, denominator);
        otherNumerator = otherNumerator.divide(common);
        denominator = denominator.divide(common);
        return new Rational(numerator.multiply(otherNumerator), denominator.multiply(otherDenominator), false);
    }

    Rational negate() {
        if (signum() == 0) {
            return ZERO;
        }
        if (this == ONE) {
            return NEGATIVE_ONE;
        }
        if (this == NEGATIVE_ONE) {
            return ONE;
        }
        if (small) return ofSmall(-smallNum, smallDen);
        return new Rational(this.numerator.negate(), this.denominator, false);
    }

    BigInteger floor() {
        BigInteger[] qr = this.numerator.divideAndRemainder(this.denominator);
        return qr[1].signum() < 0 ? qr[0].subtract(BigInteger.ONE) : qr[0];
    }

    BigInteger ceil() {
        BigInteger[] qr = this.numerator.divideAndRemainder(this.denominator);
        return qr[1].signum() > 0 ? qr[0].add(BigInteger.ONE) : qr[0];
    }

    BigInteger integerExact() {
        if (!isInteger()) {
            throw new ArithmeticException("不是整数: " + this);
        }
        return this.numerator;
    }

    @Override
    public int compareTo(Rational other) {
        if (small && other.small) return Long.compare(smallNum * other.smallDen, other.smallNum * smallDen);
        return this.numerator.multiply(other.denominator).compareTo(other.numerator.multiply(this.denominator));
    }

    @Override
    public String toString() {
        return isInteger() ? this.numerator.toString() : this.numerator + "/" + this.denominator;
    }

    /** 局部点积工作区；BigInteger 数值不可变，仅复用累加状态并延迟规范化。 */
    static final class Accumulator {
        private BigInteger numerator;
        private BigInteger denominator;
        private Rational normalized;
        private Rational current;

        Accumulator(Rational initial) {
            current = initial;
        }

        void addProduct(Rational left, Rational right) {
            addProduct(left, right, false);
        }

        void subtractProduct(Rational left, Rational right) {
            addProduct(left, right, true);
        }

        private void addProduct(Rational left, Rational right, boolean negate) {
            if (left.signum() == 0 || right.signum() == 0) {
                return;
            }
            if (current != null) {
                Rational x = current;
                if (x.small && left.small && right.small) {
                    long u = left.smallNum * right.smallNum, v = left.smallDen * right.smallDen;
                    if ((Math.abs(u) | v) < (1L << 31)) {
                        current = ofSmall(x.smallNum * v + (negate ? -u : u) * x.smallDen, x.smallDen * v);
                        return;
                    }
                }
                this.numerator = x.numerator;
                this.denominator = x.denominator;
                current = null;
            }
            this.normalized = null;
            BigInteger termNumerator = left.numerator.multiply(right.numerator);
            BigInteger termDenominator = left.denominator.multiply(right.denominator);
            if (negate) {
                termNumerator = termNumerator.negate();
            }
            if (this.numerator.signum() == 0) {
                this.numerator = termNumerator;
                this.denominator = termDenominator;
            } else if (this.denominator.equals(termDenominator)) {
                this.numerator = this.numerator.add(termNumerator);
            } else if (this.denominator.equals(BigInteger.ONE)) {
                this.numerator = this.numerator.multiply(termDenominator).add(termNumerator);
                this.denominator = termDenominator;
            } else if (termDenominator.equals(BigInteger.ONE)) {
                this.numerator = this.numerator.add(termNumerator.multiply(this.denominator));
            } else {
                BigInteger common = gcd(this.denominator, termDenominator);
                BigInteger termFactor = termDenominator.divide(common);
                BigInteger thisFactor = this.denominator.divide(common);
                this.numerator = this.numerator.multiply(termFactor).add(termNumerator.multiply(thisFactor));
                this.denominator = this.denominator.multiply(termFactor);
            }
            if (this.numerator.signum() == 0) {
                this.denominator = BigInteger.ONE;
            } else if (this.numerator.bitLength() > MAX_BITS || this.denominator.bitLength() > MAX_BITS) {
                this.normalized = Rational.of(this.numerator, this.denominator);
                this.numerator = this.normalized.numerator;
                this.denominator = this.normalized.denominator;
            }
        }

        Rational value() {
            if (current != null) return current;
            if (this.normalized == null) {
                this.normalized = Rational.of(this.numerator, this.denominator);
            }
            return this.normalized;
        }
    }
}

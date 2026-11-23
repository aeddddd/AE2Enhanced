package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;

/** 精确有理数；位增长超过显式预算时失败，不用浮点近似替代。 */
final class Rational implements Comparable<Rational> {
    static final Rational ZERO = new Rational(BigInteger.ZERO, BigInteger.ONE, false);
    static final Rational ONE = new Rational(BigInteger.ONE, BigInteger.ONE, false);
    private static final Rational NEGATIVE_ONE = new Rational(BigInteger.ONE.negate(), BigInteger.ONE, false);
    private static final int MAX_BITS = 8192;

    final BigInteger numerator;
    final BigInteger denominator;

    private Rational(BigInteger numerator, BigInteger denominator, boolean reduce) {
        ArithmeticProfile.record(ArithmeticProfile.Kind.RATIONAL, ArithmeticProfile.Op.ALLOCATE);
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

    private static BigInteger gcd(BigInteger left, BigInteger right) {
        if (left.equals(BigInteger.ONE) || right.equals(BigInteger.ONE)
                || left.equals(NEGATIVE_ONE.numerator) || right.equals(NEGATIVE_ONE.numerator)) {
            return BigInteger.ONE;
        }
        if (left.equals(right)) {
            return left.abs();
        }
        ArithmeticProfile.record(ArithmeticProfile.Kind.BIGINTEGER, ArithmeticProfile.Op.GCD);
        GcdTrace.record("rational", left, right);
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
        return multiply(other.numerator, other.denominator);
    }

    Rational divide(Rational other) {
        if (other.signum() == 0) {
            throw new ArithmeticException("除零");
        }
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
        return this.numerator.multiply(other.denominator).compareTo(other.numerator.multiply(this.denominator));
    }

    @Override
    public String toString() {
        return isInteger() ? this.numerator.toString() : this.numerator + "/" + this.denominator;
    }

    /** 局部点积工作区；BigInteger 数值不可变，仅复用累加状态并延迟规范化。 */
    static final class Accumulator {
        private final Rational initial;
        private BigInteger numerator;
        private BigInteger denominator;
        private boolean dirty;
        private Rational normalized;

        Accumulator(Rational initial) {
            this.initial = initial;
            this.numerator = initial.numerator;
            this.denominator = initial.denominator;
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
            this.normalized = null;
            this.dirty = true;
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
            if (!this.dirty) {
                return this.initial;
            }
            if (this.normalized == null) {
                this.normalized = Rational.of(this.numerator, this.denominator);
            }
            return this.normalized;
        }
    }
}

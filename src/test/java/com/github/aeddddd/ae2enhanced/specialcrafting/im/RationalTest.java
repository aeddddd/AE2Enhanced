package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.Random;

import org.junit.jupiter.api.Test;

public class RationalTest {
    private static Rational randomRational(Random random, int bits) {
        BigInteger numerator = new BigInteger(bits, random);
        BigInteger denominator = new BigInteger(bits, random);
        if (numerator.signum() == 0) {
            numerator = BigInteger.ONE;
        }
        if (random.nextBoolean()) {
            numerator = numerator.negate();
        }
        if (denominator.signum() == 0) {
            denominator = BigInteger.ONE;
        }
        if (random.nextBoolean()) {
            denominator = denominator.negate();
        }
        return Rational.of(numerator, denominator);
    }

    private static void assertValue(Rational actual, BigInteger numerator, BigInteger denominator) {
        if (denominator.signum() < 0) {
            numerator = numerator.negate();
            denominator = denominator.negate();
        }
        BigInteger common = numerator.gcd(denominator);
        assertEquals(numerator.divide(common), actual.numerator);
        assertEquals(denominator.divide(common), actual.denominator);
    }

    private static void assertCanonical(Rational value) {
        assertTrue(value.denominator.signum() > 0);
        assertEquals(BigInteger.ONE, value.numerator.gcd(value.denominator));
    }

    @Test
    public void optimizedOperationsMatchDirectBigIntegerFormulasAtArbitraryScale() {
        Random random = new Random(20261125L);
        for (int test = 0; test < 256; test++) {
            int bits = test < 128 ? 24 : 256;
            Rational a = randomRational(random, bits);
            Rational b = randomRational(random, bits);
            BigInteger an = a.numerator;
            BigInteger ad = a.denominator;
            BigInteger bn = b.numerator;
            BigInteger bd = b.denominator;
            assertValue(a.add(b), an.multiply(bd).add(bn.multiply(ad)), ad.multiply(bd));
            assertValue(a.subtract(b), an.multiply(bd).subtract(bn.multiply(ad)), ad.multiply(bd));
            assertValue(a.multiply(b), an.multiply(bn), ad.multiply(bd));
            assertValue(a.divide(b), an.multiply(bd), ad.multiply(bn));
            assertCanonical(a.add(b));
            assertCanonical(a.subtract(b));
            assertCanonical(a.multiply(b));
            assertCanonical(a.divide(b));
        }
    }

    @Test
    public void integerAndZeroShortcutsRemainCanonical() {
        Rational integer = Rational.of(BigInteger.valueOf(123456789));
        Rational fraction = Rational.of(BigInteger.valueOf(22), BigInteger.valueOf(17));
        assertValue(integer.add(fraction), BigInteger.valueOf(123456789L * 17L + 22L), BigInteger.valueOf(17));
        assertValue(fraction.subtract(fraction), BigInteger.ZERO, BigInteger.ONE);
        assertTrue(Rational.ZERO.multiply(fraction) == Rational.ZERO);
        assertTrue(Rational.ONE.multiply(fraction) == fraction);
        assertTrue(Rational.ONE.negate().negate() == Rational.ONE);
        org.junit.jupiter.api.Assertions.assertThrows(ArithmeticException.class,
                () -> Rational.of(BigInteger.ZERO, BigInteger.ZERO));
    }

    @Test
    public void delayedProductsMatchCanonicalArithmeticAtArbitraryScale() {
        Random random = new Random(20261126L);
        for (int test = 0; test < 128; test++) {
            int bits = test < 64 ? 24 : 256;
            Rational initial = randomRational(random, bits);
            Rational expected = initial;
            Rational.Accumulator actual = new Rational.Accumulator(initial);
            for (int term = 0; term < 8; term++) {
                Rational left = randomRational(random, bits);
                Rational right = randomRational(random, bits);
                if ((term & 1) == 0) {
                    expected = expected.add(left.multiply(right));
                    actual.addProduct(left, right);
                } else {
                    expected = expected.subtract(left.multiply(right));
                    actual.subtractProduct(left, right);
                }
            }
            assertEquals(0, expected.compareTo(actual.value()), "case=" + test);
            assertCanonical(actual.value());
        }
    }

    @Test
    public void unitDenominatorAdditionSkipsGcd() {
        Rational left = Rational.of(BigInteger.valueOf(2));
        Rational right = Rational.of(BigInteger.valueOf(3));
        ArithmeticProfile profile = new ArithmeticProfile();
        try (ArithmeticProfile.Scope ignored = ArithmeticProfile.enter(profile)) {
            assertEquals(0, Rational.of(BigInteger.valueOf(5)).compareTo(left.add(right)));
            BigInteger large = BigInteger.ONE.shiftLeft(257).add(BigInteger.valueOf(123));
            Rational reciprocal = Rational.of(BigInteger.ONE, large);
            assertEquals(BigInteger.ONE, reciprocal.numerator);
            assertEquals(large, reciprocal.denominator);
            assertEquals(0, Rational.ONE.compareTo(Rational.of(large, large)));
        }
        assertEquals(0L, profile.get(ArithmeticProfile.Kind.BIGINTEGER, ArithmeticProfile.Op.GCD));
    }
}

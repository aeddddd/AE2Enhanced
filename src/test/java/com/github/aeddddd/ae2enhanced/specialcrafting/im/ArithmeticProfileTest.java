package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

public class ArithmeticProfileTest {
    @Test
    public void scopesRestorePreviousProfileAndDoNotLeakAcrossThreads() throws InterruptedException {
        ArithmeticProfile outer = new ArithmeticProfile();
        ArithmeticProfile nested = new ArithmeticProfile();
        ArithmeticProfile otherThread = new ArithmeticProfile();
        ArithmeticProfile.record(ArithmeticProfile.Kind.RATIONAL, ArithmeticProfile.Op.ADD);
        assertEquals(0L, outer.get(ArithmeticProfile.Kind.RATIONAL, ArithmeticProfile.Op.ADD));

        AtomicLong otherThreadAdds = new AtomicLong();
        try (ArithmeticProfile.Scope ignored = ArithmeticProfile.enter(outer)) {
            ArithmeticProfile.record(ArithmeticProfile.Kind.RATIONAL, ArithmeticProfile.Op.ADD);
            ArithmeticProfile.record(ArithmeticProfile.Kind.BIGINTEGER, ArithmeticProfile.Op.GCD);
            try (ArithmeticProfile.Scope nestedScope = ArithmeticProfile.enter(nested)) {
                ArithmeticProfile.record(ArithmeticProfile.Kind.RATIONAL, ArithmeticProfile.Op.ADD);
            }
            ArithmeticProfile.record(ArithmeticProfile.Kind.RATIONAL, ArithmeticProfile.Op.ADD);
            Thread thread = new Thread(() -> {
                ArithmeticProfile.record(ArithmeticProfile.Kind.RATIONAL, ArithmeticProfile.Op.ADD);
                try (ArithmeticProfile.Scope ignoredThread = ArithmeticProfile.enter(otherThread)) {
                    ArithmeticProfile.record(ArithmeticProfile.Kind.RATIONAL, ArithmeticProfile.Op.ADD);
                }
                otherThreadAdds.set(otherThread.get(ArithmeticProfile.Kind.RATIONAL, ArithmeticProfile.Op.ADD));
            });
            thread.start();
            thread.join();
        }
        ArithmeticProfile.record(ArithmeticProfile.Kind.RATIONAL, ArithmeticProfile.Op.ADD);

        assertEquals(2L, outer.get(ArithmeticProfile.Kind.RATIONAL, ArithmeticProfile.Op.ADD));
        assertEquals(1L, outer.get(ArithmeticProfile.Kind.BIGINTEGER, ArithmeticProfile.Op.GCD));
        assertEquals(1L, nested.get(ArithmeticProfile.Kind.RATIONAL, ArithmeticProfile.Op.ADD));
        assertEquals(1L, otherThreadAdds.get());
        assertEquals(1L, otherThread.get(ArithmeticProfile.Kind.RATIONAL, ArithmeticProfile.Op.ADD));
    }

    @Test
    public void gcdTraceIsScopedAndReportsUnitAndRegion() {
        Rational left = Rational.of(BigInteger.valueOf(6), BigInteger.valueOf(35));
        Rational right = Rational.of(BigInteger.valueOf(14), BigInteger.valueOf(15));
        GcdTrace trace = new GcdTrace();
        try (GcdTrace.Scope ignored = GcdTrace.enter(trace)) {
            GcdTrace.unit("unit-a");
            GcdTrace.region("test");
            GcdTrace.locate(-1, -1);
            left.multiply(right);
        }
        left.multiply(right);
        String report = trace.report();
        org.junit.jupiter.api.Assertions.assertTrue(report.contains("[GCD-TRACE] calls=2"));
        org.junit.jupiter.api.Assertions.assertTrue(report.contains("[GCD-UNIT] count=2 key=unit-a"));
        org.junit.jupiter.api.Assertions.assertTrue(report.contains("[GCD-REGION] count=2 site=test/rational"));
    }
}

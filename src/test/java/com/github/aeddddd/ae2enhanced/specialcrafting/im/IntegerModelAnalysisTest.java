package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigInteger;
import java.util.Collections;

import org.junit.jupiter.api.Test;

public class IntegerModelAnalysisTest {
    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    @Test
    public void cycleAndIsolatedRowHaveDistinctRelevanceAndCoreSizes() {
        BigInteger zero = BigInteger.ZERO;
        BigInteger one = BigInteger.ONE;
        IntegerModel model = IntegerSolverTest.model(new BigInteger[][] {
                { one, one.negate(), zero }, { one.negate(), one, zero }, { zero, zero, zero }
        }, new BigInteger[] { one, zero, zero }, new boolean[] { true, false, false }, null);
        IntegerModelAnalysis.Structure structure = IntegerModelAnalysis.analyze(model,
                Collections.singletonList(0));
        assertEquals(2, structure.relevantRows);
        assertEquals(2, structure.relevantColumns);
        assertEquals(2, structure.coreRows);
        assertEquals(2, structure.relevantCoreRows);
        assertEquals(1, structure.rhsPositive);
        assertEquals(2, structure.rhsZero);
        assertEquals(0, structure.rhsNegative);
        assertEquals(0, structure.variantColumns);
    }
}

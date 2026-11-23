package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;

import org.junit.jupiter.api.Test;

public class RowGenerationTest {
    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    @Test
    public void violatedConsumptionRowIsAddedBeforeFullKktCertificate() throws Exception {
        IntegerModel model = IntegerSolverTest.model(new BigInteger[][] {
                { BigInteger.valueOf(4) }, { BigInteger.ONE.negate() }
        }, new BigInteger[] { BigInteger.valueOf(4), BigInteger.ZERO }, new boolean[] { true, false }, null);
        RowGeneration.Outcome outcome = RowGeneration.solve(model,
                new SearchBudget(100, 1000, 100000, System.nanoTime() + 3000000000L));
        assertEquals(ExactRelaxation.Status.OPTIMAL, outcome.status, outcome.reason);
        assertEquals("1", outcome.objective.toString());
        assertEquals(2, outcome.finalRows);
        assertEquals(2, outcome.rounds.size());
        assertEquals(1, outcome.rounds.get(0).violations);
        assertTrue(outcome.rounds.get(0).lowerBound.compareTo(outcome.rounds.get(1).lowerBound) <= 0);
        assertEquals(2, outcome.dual.length);
    }
}

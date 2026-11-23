package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;

import org.junit.jupiter.api.Test;

public class ExactRelaxationTest {
    private static Rational r(long value) {
        return Rational.of(BigInteger.valueOf(value));
    }

    @Test
    public void fractionalOptimumHasZeroDualPriceAndValidCertificate() throws Exception {
        Rational[][] cover = { { r(2), r(1) } };
        ExactRelaxation.Result result = ExactRelaxation.minimize(cover,
                new Rational[] { r(5) }, new Rational[] { Rational.ZERO, Rational.ONE }, 1,
                new SearchBudget(100, 1000, 10000, System.nanoTime() + 3000000000L), null);
        assertEquals(ExactRelaxation.Status.OPTIMAL, result.status, result.reason);
        assertEquals("5/2", result.vector[0].toString());
        assertEquals("0", result.objective.toString());
        assertEquals("0", result.dual[0].toString());
        assertEquals(1, result.basic.length);
    }

    @Test
    public void consumptionRowsPropagateExactDualPrices() throws Exception {
        Rational[][] cover = {
                { r(1), Rational.ZERO, Rational.ZERO },
                { r(-1), Rational.ZERO, r(1) }
        };
        ExactRelaxation.Result result = ExactRelaxation.minimize(cover,
                new Rational[] { r(5), Rational.ZERO }, new Rational[] { Rational.ZERO, Rational.ONE, Rational.ONE }, 1,
                new SearchBudget(100, 1000, 10000, System.nanoTime() + 3000000000L), null);
        assertEquals(ExactRelaxation.Status.OPTIMAL, result.status, result.reason);
        assertEquals("5", result.vector[0].toString());
        assertEquals("0", result.vector[1].toString());
        assertEquals("5", result.vector[2].toString());
        assertEquals("5", result.objective.toString());
        assertEquals("1", result.dual[0].toString());
        assertEquals("1", result.dual[1].toString());
        assertTrue(result.basic[0] < 3);
    }

    @Test
    public void infeasibleRowProducesIndependentFarkasCertificate() throws Exception {
        ExactRelaxation.Result result = ExactRelaxation.minimize(new Rational[][] { { r(-1) } },
                new Rational[] { r(1) }, new Rational[] { Rational.ZERO }, 1,
                new SearchBudget(100, 1000, 10000, System.nanoTime() + 3000000000L), null);
        assertEquals(ExactRelaxation.Status.INFEASIBLE, result.status, result.reason);
        assertEquals("1", result.farkas[0].toString());
    }

    @Test
    public void periodicLuRefactorKeepsExactCertificate() throws Exception {
        int size = 12;
        Rational[][] cover = new Rational[size][size];
        Rational[] rhs = new Rational[size];
        Rational[] cost = new Rational[size];
        for (int row = 0; row < size; row++) {
            for (int col = 0; col < size; col++) {
                cover[row][col] = Rational.ZERO;
            }
            cover[row][row] = Rational.ONE;
            cover[row][(row + 1) % size] = Rational.ONE;
            rhs[row] = Rational.ONE;
            cost[row] = Rational.ONE;
        }
        SearchBudget budget = new SearchBudget(100, 1000, 100000, System.nanoTime() + 3000000000L);
        ExactRelaxation.Result result = ExactRelaxation.minimize(cover, rhs, cost, size, budget, null);
        assertEquals(ExactRelaxation.Status.OPTIMAL, result.status, result.reason);
        assertEquals("6", result.objective.toString());
        assertTrue(budget.pivots() > 8);
    }

    @Test
    public void fixedObjectiveAndBranchBoundsKeepCertificates() throws Exception {
        Rational[][] rootRows = {
                { r(2), r(1), r(1), Rational.ZERO },
                { r(-3), r(-1), Rational.ZERO, r(1) },
                { Rational.ZERO, Rational.ZERO, r(1), r(1) },
                { Rational.ZERO, Rational.ZERO, r(-1), r(-1) }
        };
        Rational[] rootRhs = { r(1), r(-2), Rational.ZERO, Rational.ZERO };
        Rational[] cost = { r(1), r(1), Rational.ZERO, Rational.ZERO };
        ExactRelaxation.Result root = ExactRelaxation.minimize(rootRows, rootRhs, cost, 2,
                new SearchBudget(100, 1000, 10000, System.nanoTime() + 3000000000L), null);
        assertEquals(ExactRelaxation.Status.OPTIMAL, root.status, root.reason);
        assertEquals("1/2", root.objective.toString());

        Rational[] downBound = { r(-1), Rational.ZERO, Rational.ZERO, Rational.ZERO };
        ExactRelaxation.Result down = ExactRelaxation.reoptimize(root.reoptimization,
                new Rational[][] { downBound }, new Rational[] { Rational.ZERO },
                new SearchBudget(100, 1000, 10000, System.nanoTime() + 3000000000L), null);
        assertEquals(ExactRelaxation.Status.OPTIMAL, down.status, down.reason);
        assertEquals("1", down.objective.toString());

        Rational[] upBound = { r(1), Rational.ZERO, Rational.ZERO, Rational.ZERO };
        ExactRelaxation.Result up = ExactRelaxation.reoptimize(root.reoptimization,
                new Rational[][] { upBound }, new Rational[] { r(1) },
                new SearchBudget(100, 1000, 10000, System.nanoTime() + 3000000000L), null);
        assertEquals(ExactRelaxation.Status.INFEASIBLE, up.status, up.reason);
    }

    @Test
    public void repeatedAppendsFlattenDeepBasis() throws Exception {
        ExactRelaxation.Result result = ExactRelaxation.minimize(new Rational[][] { { Rational.ONE } },
                new Rational[] { Rational.ZERO }, new Rational[] { Rational.ONE }, 1,
                new SearchBudget(100, 1000, 10000, System.nanoTime() + 3000000000L), null);
        for (int index = 0; index < 33; index++) {
            result = ExactRelaxation.reoptimize(result.reoptimization, new Rational[][] { { Rational.ONE } },
                    new Rational[] { Rational.ZERO },
                    new SearchBudget(100, 1000, 10000, System.nanoTime() + 3000000000L), null);
        }
        assertEquals(ExactRelaxation.Status.OPTIMAL, result.status, result.reason);
        assertEquals("0", result.objective.toString());
    }
}

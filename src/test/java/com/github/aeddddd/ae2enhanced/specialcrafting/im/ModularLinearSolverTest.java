package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

public class ModularLinearSolverTest {
    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static void assertSameValues(Rational[] expected, Rational[] actual) {
        assertEquals(expected.length, actual.length);
        for (int index = 0; index < expected.length; index++) {
            assertEquals(0, expected[index].compareTo(actual[index]), "index=" + index);
        }
    }

    private static void assertIdentityPlan(int n) throws Exception {
        ImProfile.Phase profile = new ImProfile.Phase(0, 0, 0, 0);
        ExactRelaxation.Result result = solveIdentity(n, profile);
        assertEquals(ExactRelaxation.Status.OPTIMAL, result.status, result.reason);
        assertFalse(profile.modularSolves > 0);
        assertEquals(0, Rational.of(BigInteger.valueOf(n)).compareTo(result.objective));
    }

    private static void assertCoupledPlan(int n) throws Exception {
        Rational[][] cover = coupledCover(n);
        Rational[] rhs = new Rational[n];
        Rational[] cost = new Rational[n];
        Arrays.fill(rhs, Rational.ONE);
        Arrays.fill(cost, Rational.ONE);
        RevisedDual exact = new RevisedDual(cover, rhs, cost, n,
                new SearchBudget(1000, 10000, 1000000, System.nanoTime() + 30000000000L),
                new ImProfile.Phase(0, 0, 0, 0), RevisedDual.ExperimentalBasis.CERTIFIED);
        ExactRelaxation.Result expected = exact.solve();
        assertEquals(ExactRelaxation.Status.OPTIMAL, expected.status, expected.reason);
        ImProfile.Phase profile = new ImProfile.Phase(0, 0, 0, 0);
        ExactRelaxation.Result result = new RevisedDual(cover, rhs, cost, n,
                new SearchBudget(1000, 10000, 1000000, System.nanoTime() + 30000000000L), profile,
                RevisedDual.ExperimentalBasis.MODULAR).solve();
        assertEquals(ExactRelaxation.Status.OPTIMAL, result.status, result.reason);
        assertTrue(profile.modularSolves > 0);
        assertEquals(0, expected.objective.compareTo(result.objective));
        for (int row = 0; row < n; row++) {
            Rational activity = Rational.ZERO;
            for (int col = 0; col < n; col++) {
                activity = activity.add(cover[row][col].multiply(result.vector[col]));
            }
            assertTrue(activity.compareTo(rhs[row]) >= 0, "row=" + row);
        }
    }

    private static ExactRelaxation.Result solveIdentity(int n, ImProfile.Phase profile) throws Exception {
        Rational[] rhs = new Rational[n];
        Rational[] cost = new Rational[n];
        Arrays.fill(rhs, Rational.ONE);
        Arrays.fill(cost, Rational.ONE);
        return ExactRelaxation.minimize(identity(n), rhs, cost, n,
                new SearchBudget(1000, 10000, 1000000, System.nanoTime() + 30000000000L), profile);
    }

    private static Rational[][] identity(int n) {
        Rational[][] cover = new Rational[n][n];
        for (int row = 0; row < n; row++) {
            cover[row] = new Rational[n];
            Arrays.fill(cover[row], Rational.ZERO);
            cover[row][row] = Rational.ONE;
        }
        return cover;
    }

    private static Rational[][] coupledCover(int n) {
        Rational[][] cover = identity(n);
        for (int row = 0; row < n; row++) {
            for (int offset = 1; offset <= 4 && row + offset < n; offset++) {
                cover[row][row + offset] = (offset & 1) == 0 ? Rational.ONE.negate() : Rational.ONE;
            }
        }
        return cover;
    }

    private static long coupledBackendTime(Rational[][] cover, RevisedDual.ExperimentalBasis backend,
            ImProfile.Phase profile) throws Exception {
        int n = cover.length;
        Rational[] rhs = new Rational[n];
        Rational[] cost = new Rational[n];
        Arrays.fill(rhs, Rational.ONE);
        Arrays.fill(cost, Rational.ONE);
        long started = System.nanoTime();
        RevisedDual solver = new RevisedDual(cover, rhs, cost, n,
                new SearchBudget(1000, 10000, 1000000, System.nanoTime() + 30000000000L),
                profile, backend);
        ExactRelaxation.Result result = solver.solve();
        assertEquals(ExactRelaxation.Status.OPTIMAL, result.status, result.reason);
        return System.nanoTime() - started;
    }

    private static Fixture readFixture() throws Exception {
        List<String> lines;
        try (InputStream input = ModularLinearSolverTest.class.getResourceAsStream("/im/real-basis.tsv")) {
            if (input == null) {
                throw new IllegalStateException("missing test fixture /im/real-basis.tsv");
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                lines = reader.lines().collect(Collectors.toList());
            }
        }
        int at = 0;
        while (lines.get(at).startsWith("#")) {
            at++;
        }
        int n = Integer.parseInt(lines.get(at++).split(" ")[1]);
        BigInteger[][] matrix = new BigInteger[n][n];
        for (int row = 0; row < n; row++) {
            String[] values = lines.get(at++).split("\\s+");
            for (int col = 0; col < n; col++) {
                matrix[row][col] = integer(values[col]);
            }
        }
        if (!lines.get(at++).equals("X")) {
            throw new IllegalArgumentException("fixture X missing");
        }
        Rational[] expected = new Rational[n];
        for (int row = 0; row < n; row++) {
            expected[row] = rational(lines.get(at++));
        }
        if (!lines.get(at++).equals("R")) {
            throw new IllegalArgumentException("fixture R missing");
        }
        Rational[] rhs = new Rational[n];
        for (int row = 0; row < n; row++) {
            rhs[row] = rational(lines.get(at++));
        }
        return new Fixture(matrix, rhs, expected);
    }

    private static BigInteger integer(String value) {
        return new BigInteger(value.split("/")[0]);
    }

    private static Rational rational(String value) {
        String[] parts = value.split("/");
        return Rational.of(new BigInteger(parts[0]), new BigInteger(parts[1]));
    }

    @Test
    public void smallSystemMatchesExactSolution() throws Exception {
        BigInteger[][] matrix = { { BigInteger.valueOf(2), BigInteger.ONE },
                { BigInteger.ONE, BigInteger.valueOf(3) } };
        Rational[] rhs = { Rational.ONE, Rational.of(BigInteger.valueOf(2)) };
        ModularLinearSolver.Basis basis = new ModularLinearSolver.Basis(matrix);
        Rational[] result = basis.solve(rhs, false);
        Rational[] expected = { Rational.of(BigInteger.ONE, BigInteger.valueOf(5)),
                Rational.of(BigInteger.valueOf(3), BigInteger.valueOf(5)) };
        assertSameValues(expected, result);
        SearchBudget expired = new SearchBudget(1, 1, 1, System.nanoTime() - 1);
        org.junit.jupiter.api.Assertions.assertThrows(SearchBudget.BudgetException.class,
                () -> basis.solve(rhs, false, expired));
    }

    @Test
    public void realBasisMatchesForwardAndTransposeSolutions() throws Exception {
        Fixture fixture = readFixture();
        ModularLinearSolver.Basis basis = new ModularLinearSolver.Basis(fixture.matrix);
        Rational[] forward = basis.solve(fixture.rhs, false);
        assertSameValues(fixture.expected, forward);
        Rational[] transposedRhs = new Rational[fixture.expected.length];
        for (int row = 0; row < transposedRhs.length; row++) {
            transposedRhs[row] = Rational.ZERO;
            for (int col = 0; col < transposedRhs.length; col++) {
                if (fixture.matrix[col][row].signum() != 0 && fixture.expected[col].signum() != 0) {
                    transposedRhs[row] = transposedRhs[row].add(Rational.of(fixture.matrix[col][row])
                            .multiply(fixture.expected[col]));
                }
            }
        }
        assertSameValues(fixture.expected, basis.solve(transposedRhs, true));
    }

    @Test
    public void exactBackendIsPreferredForIdentityBasis() throws Exception {
        assertIdentityPlan(64);
    }

    @Test
    public void modularBackendSupportsMediumBasis() throws Exception {
        assertCoupledPlan(256);
    }

    @Test
    public void modularFailureFallsBackToCertifiedBasis() throws Exception {
        int n = 64;
        Rational[][] cover = coupledCover(n);
        cover[0][0] = Rational.of(BigInteger.valueOf((1L << 61) - 1));
        Rational[] rhs = new Rational[n];
        Rational[] cost = new Rational[n];
        Arrays.fill(rhs, Rational.ONE);
        Arrays.fill(cost, Rational.ONE);
        ImProfile.Phase profile = new ImProfile.Phase(0, 0, 0, 0);
        ExactRelaxation.Result result = new RevisedDual(cover, rhs, cost, n,
                new SearchBudget(1000, 10000, 1000000, System.nanoTime() + 30000000000L), profile,
                RevisedDual.ExperimentalBasis.MODULAR).solve();
        assertEquals(ExactRelaxation.Status.OPTIMAL, result.status, result.reason);
        assertTrue(profile.modularFallbacks > 0);
        for (int row = 0; row < n; row++) {
            Rational activity = Rational.ZERO;
            for (int col = 0; col < n; col++) {
                activity = activity.add(cover[row][col].multiply(result.vector[col]));
            }
            assertTrue(activity.compareTo(rhs[row]) >= 0, "row=" + row);
        }
    }

    @org.junit.jupiter.api.Tag("benchmark")
    @Test
    public void compareMediumBasisBackendCosts() throws Exception {
        Rational[][] cover = coupledCover(256);
        for (int repeat = 0; repeat < 3; repeat++) {
            ImProfile.Phase profile = new ImProfile.Phase(0, 0, 0, 0);
            long exact = coupledBackendTime(cover, RevisedDual.ExperimentalBasis.CERTIFIED, null);
            long modular = coupledBackendTime(cover, RevisedDual.ExperimentalBasis.MODULAR, profile);
            assertTrue(profile.modularSolves > 0);
            System.out.println("[MODULAR-COMPARE] repeat=" + repeat + " exactUs=" + exact / 1000 + " modularUs="
                    + modular / 1000 + " solves=" + profile.modularSolves + " fallbacks=" + profile.modularFallbacks);
        }
    }

    private static final class Fixture {
        final BigInteger[][] matrix;
        final Rational[] rhs;
        final Rational[] expected;

        Fixture(BigInteger[][] matrix, Rational[] rhs, Rational[] expected) {
            this.matrix = matrix;
            this.rhs = rhs;
            this.expected = expected;
        }
    }
}

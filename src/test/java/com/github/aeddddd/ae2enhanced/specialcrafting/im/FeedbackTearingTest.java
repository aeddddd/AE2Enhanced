package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.ImTestSupport;

public class FeedbackTearingTest {
    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    @Test
    public void generatedSmallMotifsMatchExhaustiveOracle() throws Exception {
        int cases = 0;
        for (int motifs = 1; motifs <= 2; motifs++) {
            for (int chain = 1; chain <= 2; chain++) {
                for (int joint = 0; joint <= 1; joint++) {
                    for (long stock : new long[] { 0L, 2L }) {
                        for (long demand : new long[] { 1L, 2L }) {
                            FeedbackMotifFixtures fixture = FeedbackMotifFixtures.create(motifs, chain, joint, stock,
                                    BigInteger.valueOf(demand), BigInteger.valueOf(2));
                            IntegerSolver.Result result = IntegerSolver.solve(fixture.model, fixture.demandRows,
                                    budget());
                            assertEquals(IntegerSolver.Status.OPTIMAL, result.status,
                                    fixture.description + " reason=" + result.reason);
                            assertEquals(exhaustive(fixture), result.objectives, fixture.description);
                            cases++;
                        }
                    }
                }
            }
        }
        assertEquals(32, cases);
    }

    @Test
    public void finiteHubDomainsExhaustivelyMatchOriginalObjectives() throws Exception {
        for (int motifs = 1; motifs <= 2; motifs++) {
            for (int chain = 1; chain <= 2; chain++) {
                for (int joint = 0; joint <= 1; joint++) {
                    for (long stock : new long[] { 0L, 2L }) {
                        for (long demand : new long[] { 1L, 2L }) {
                            FeedbackMotifFixtures fixture = FeedbackMotifFixtures.create(motifs, chain, joint, stock,
                                    BigInteger.valueOf(demand), BigInteger.valueOf(2));
                            HubCandidateMaster.Result result = HubCandidateMaster.solve(fixture.model,
                                    fixture.demandRows, budget(), null);
                            assertTrue(result.exhausted, fixture.description);
                            assertNotNull(result.vector, fixture.description);
                            fixture.model.verify(result.vector);
                            assertEquals(exhaustive(fixture), result.objectives, fixture.description);
                        }
                    }
                }
            }
        }
    }

    @Test
    public void unboundedHubDomainIsCandidateNotExhaustiveProof() throws Exception {
        FeedbackMotifFixtures fixture = FeedbackMotifFixtures.create(2, 3, 0, 0, BigInteger.ONE, null);
        HubCandidateMaster.Result result = HubCandidateMaster.solve(fixture.model, fixture.demandRows, budget(), null);
        assertFalse(result.exhausted);
        assertNotNull(result.vector);
        fixture.model.verify(result.vector);
    }

    @Test
    public void freeStockSourceEliminationMatchesOriginalOracle() throws Exception {
        FeedbackMotifFixtures fixture = FeedbackMotifFixtures.create(1, 1, 1, 2, BigInteger.valueOf(2),
                BigInteger.valueOf(2));
        IntegerModel reduced = StockSourceElimination.apply(fixture.model);
        assertTrue(reduced != fixture.model);
        assertTrue(reduced.structuralColumns < fixture.model.structuralColumns);
        IntegerSolver.Result result = IntegerSolver.solve(fixture.model, fixture.demandRows, budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertEquals(exhaustive(fixture), result.objectives);
        fixture.model.verify(result.vector);
    }

    @Test
    public void generatedMotifFamiliesRemainExactAndDeterministic() throws Exception {
        java.util.Random random = new java.util.Random(20261127L);
        for (int test = 0; test < 48; test++) {
            int motifs = 1 + random.nextInt(3);
            int chain = 1 + random.nextInt(4);
            int joint = random.nextInt(3);
            long stock = random.nextInt(5);
            long demand = 1 + random.nextInt(3);
            FeedbackMotifFixtures fixture = FeedbackMotifFixtures.create(motifs, chain, joint, stock,
                    BigInteger.valueOf(demand), BigInteger.valueOf(3));
            IntegerSolver.Result first = IntegerSolver.solve(fixture.model, fixture.demandRows, budget());
            IntegerSolver.Result second = IntegerSolver.solve(fixture.model, fixture.demandRows, budget());
            assertEquals(IntegerSolver.Status.OPTIMAL, first.status,
                    "case=" + test + ' ' + fixture.description + " reason=" + first.reason);
            assertEquals(first.status, second.status, fixture.description);
            assertEquals(first.reason, second.reason, fixture.description);
            assertArrayEquals(first.executions, second.executions, fixture.description);
            assertEquals(first.objectives, second.objectives, fixture.description);
            fixture.model.verify(first.vector);
            assertEquals(IntegerSolver.evaluateObjectives(fixture.model, demandFlags(fixture), first.vector),
                    first.objectives, fixture.description);
        }
    }

    @Test
    public void tearingCandidatesAreCompleteZeroDeficitVectors() throws Exception {
        for (int motifs = 1; motifs <= 3; motifs++) {
            for (int chain = 1; chain <= 4; chain++) {
                FeedbackMotifFixtures fixture = FeedbackMotifFixtures.create(motifs, chain, 0, 0, BigInteger.ONE,
                        BigInteger.valueOf(4));
                SearchBudget budget = budget();
                List<BigInteger[]> candidates = FeedbackTearing.candidatesForTest(fixture.model,
                        IntegerSolver.rootBounds(fixture.model, fixture.model.columns.size()), budget, null);
                assertFalse(candidates.isEmpty(), fixture.description);
                for (BigInteger[] candidate : candidates) {
                    fixture.model.verify(candidate);
                    for (int deficit : fixture.model.deficitCol()) {
                        assertEquals(BigInteger.ZERO, candidate[deficit], fixture.description);
                    }
                }
            }
        }
    }

    @Test
    public void evaluatorReturnsPreciseDeficitsWithoutCallingThemOptimal() throws Exception {
        FeedbackMotifFixtures fixture = FeedbackMotifFixtures.create(1, 1, 1, 0, BigInteger.ONE,
                BigInteger.valueOf(2));
        TornDagEvaluator.Result result = TornDagEvaluator.evaluate(fixture.model,
                new boolean[] { true, false, false },
                new BigInteger[] { BigInteger.ZERO, BigInteger.ZERO, BigInteger.ZERO }, budget());
        assertEquals(TornDagEvaluator.Reason.NONE, result.reason);
        fixture.model.verify(result.vector);
        assertEquals(BigInteger.ONE, result.vector[fixture.model.deficitCol()[1]]);
        assertEquals(BigInteger.ZERO, result.vector[fixture.model.deficitCol()[0]]);
    }

    @Test
    public void evaluatorRejectsPrimaryAndLinkedOutputConflict() throws Exception {
        List<IAEItemStack> keys = new ArrayList<>();
        for (int index = 0; index < 3; index++) {
            keys.add(RecursiveCraftingHelper.canon(ImTestSupport.key(index)));
        }
        List<IntegerModel.Variable> variables = new ArrayList<>();
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        for (int col = 0; col < 3; col++) {
            variables.add(new IntegerModel.Variable(Mockito.mock(ICraftingPatternDetails.class), Collections.emptyMap(),
                    null, Collections.emptyMap(), col));
        }
        columns.add(Collections.singletonMap(1, BigInteger.ONE));
        columns.add(Collections.singletonMap(0, BigInteger.ONE));
        columns.add(map(2, BigInteger.ONE, 0, BigInteger.ONE.negate()));
        columns.add(Collections.singletonMap(0, BigInteger.ONE));
        int structural = columns.size();
        for (int row = 0; row < 3; row++) {
            columns.add(Collections.singletonMap(row, BigInteger.ONE));
        }
        IntegerModel.ActivityKind[] kinds = { IntegerModel.ActivityKind.EXECUTION,
                IntegerModel.ActivityKind.EXECUTION, IntegerModel.ActivityKind.EXECUTION,
                IntegerModel.ActivityKind.LINKED_OUTPUT };
        BigInteger[] lower = new BigInteger[7];
        BigInteger[] upper = new BigInteger[7];
        Arrays.fill(lower, BigInteger.ZERO);
        BigInteger[] cost = new BigInteger[7];
        Arrays.fill(cost, BigInteger.ZERO);
        cost[4] = cost[5] = cost[6] = BigInteger.ONE;
        IntegerModel model = new IntegerModel(IntegerModel.resourceSnapshots(keys), keys, variables, structural, kinds,
                columns, Collections.singletonList(new IntegerModel.ActivityLink(0, 3)), Collections.emptyList(),
                Collections.emptyList(), new BigInteger[] { BigInteger.ZERO, BigInteger.ZERO, BigInteger.ZERO }, cost,
                lower, upper, new int[] { 4, 5, 6 },
                new int[] { -1, -1, -1 }, new boolean[3], 0);
        HubStructure structure = HubStructure.analyze(model, budget());
        assertTrue(structure.usable());
        assertEquals(0, structure.outputConflicts);
        assertTrue(structure.hubs.contains(1));
        TornDagEvaluator.Result result = TornDagEvaluator.evaluate(model, new boolean[3], new BigInteger[3], budget());
        assertEquals(TornDagEvaluator.Reason.OUTPUT_CONFLICT, result.reason);
        assertEquals(0, result.detail);
    }

    @Test
    public void objectiveSievePreservesDeficitAlternative() throws Exception {
        IntegerModel model = IntegerSolverTest.model(new BigInteger[][] {
                { BigInteger.valueOf(2), BigInteger.ONE },
                { BigInteger.valueOf(-3), BigInteger.ONE.negate() } },
                new BigInteger[] { BigInteger.ONE, BigInteger.ZERO }, new boolean[] { true, false }, null);
        ImProfile.Solve profile = new ImProfile.Solve();
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(0), budget(), profile);
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertEquals(Arrays.asList(BigInteger.ONE, BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO),
                result.objectives);
        assertTrue(profile.phases.get(0).objectiveCutoffRows > 0);
        model.verify(result.vector);
        Rational[] fractional = new Rational[model.columns.size()];
        Arrays.fill(fractional, Rational.ZERO);
        fractional[0] = fractional[1] = Rational.of(BigInteger.ONE, BigInteger.valueOf(2));
        assertEquals(0, IntegerSolver.fractionalDecision(model, fractional, null));
        assertEquals(1, IntegerSolver.fractionalDecision(model, fractional, Collections.singletonList(1)));
    }

    @Test
    public void objectiveSieveMatchesExhaustiveNegativeSurplusOracle() throws Exception {
        IntegerModel model = IntegerSolverTest.model(new BigInteger[][] {
                { BigInteger.valueOf(2), BigInteger.ONE },
                { BigInteger.valueOf(-3), BigInteger.ONE.negate() } },
                new BigInteger[] { BigInteger.ONE, BigInteger.valueOf(-2) }, new boolean[] { true, false }, null);
        List<BigInteger> optimum = null;
        for (int first = 0; first <= 2; first++) {
            for (int second = 0; second <= 2; second++) {
                List<BigInteger> objectives = IntegerSolver.evaluateObjectives(model, new boolean[] { true, false },
                        model.complete(new BigInteger[] { BigInteger.valueOf(first), BigInteger.valueOf(second) }));
                if (optimum == null || compare(objectives, optimum) < 0) {
                    optimum = objectives;
                }
            }
        }
        assertEquals(Arrays.asList(BigInteger.ZERO, BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO),
                optimum);
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(0), budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertEquals(optimum, result.objectives);
        model.verify(result.vector);
    }

    @Test
    public void dominatedActivityIsFixedZeroWithoutChangingOriginalObjectives() throws Exception {
        IntegerModel model = IntegerSolverTest.model(new BigInteger[][] {
                { BigInteger.ONE, BigInteger.ONE },
                { BigInteger.ONE.negate(), BigInteger.valueOf(-2) } },
                new BigInteger[] { BigInteger.ONE, BigInteger.ZERO }, new boolean[] { true, false }, null);
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(0), budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertArrayEquals(new BigInteger[] { BigInteger.ONE, BigInteger.ZERO }, result.executions);
        assertEquals(Arrays.asList(BigInteger.ONE, BigInteger.ZERO, BigInteger.ONE, BigInteger.ZERO, BigInteger.ZERO),
                result.objectives);
        model.verify(result.vector);
    }

    @Test
    public void resourceDominanceCannotOverrideRankObjective() throws Exception {
        IntegerModel model = withRanks(IntegerSolverTest.model(new BigInteger[][] {
                { BigInteger.ONE, BigInteger.ONE },
                { BigInteger.valueOf(2), BigInteger.ONE } },
                new BigInteger[] { BigInteger.ONE, BigInteger.ZERO }, new boolean[] { true, false }, null), 1, 0);
        IntegerSolver.Result result = IntegerSolver.solve(model, Collections.singletonList(0), budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        assertArrayEquals(new BigInteger[] { BigInteger.ZERO, BigInteger.ONE }, result.executions);
        assertEquals(BigInteger.ZERO, result.objectives.get(0));
        assertEquals(BigInteger.ZERO, result.objectives.get(3));
        model.verify(result.vector);
    }

    @org.junit.jupiter.api.Tag("benchmark")
    @Test
    public void generatedMotifBenchmarkReportsStructureAndSearchCost() throws Exception {
        java.util.Random random = new java.util.Random(20261128L);
        int closed = 0;
        int baselineClosed = 0;
        for (int test = 0; test < 16; test++) {
            int motifs = 2 + random.nextInt(4);
            int chain = 2 + random.nextInt(6);
            int joint = random.nextInt(3);
            long stock = random.nextInt(3);
            long demand = 1 + random.nextInt(4);
            FeedbackMotifFixtures fixture = FeedbackMotifFixtures.create(motifs, chain, joint, stock,
                    BigInteger.valueOf(demand), BigInteger.valueOf(3));
            long baselineStarted = System.nanoTime();
            IntegerSolver.Result baseline = IntegerSolver.solve(fixture.model, fixture.demandRows, budget(), null,
                    false);
            long baselineMicros = (System.nanoTime() - baselineStarted) / 1000L;
            ImProfile.Solve profile = new ImProfile.Solve();
            long started = System.nanoTime();
            IntegerSolver.Result result = IntegerSolver.solve(fixture.model, fixture.demandRows, budget(), profile);
            long wallMicros = (System.nanoTime() - started) / 1000L;
            if (baseline.status == IntegerSolver.Status.OPTIMAL) {
                baselineClosed++;
            }
            if (baseline.status == IntegerSolver.Status.OPTIMAL && result.status == IntegerSolver.Status.OPTIMAL) {
                assertEquals(baseline.objectives, result.objectives, "A/B 目标不一致: " + fixture.description);
            }
            if (result.status == IntegerSolver.Status.OPTIMAL) {
                fixture.model.verify(result.vector);
                closed++;
            } else {
                assertEquals(IntegerSolver.Status.UNRESOLVED, result.status,
                        "case=" + test + ' ' + fixture.description + " reason=" + result.reason);
            }
            int hubColumns = 0;
            int hubCandidates = 0;
            int hubEvaluations = 0;
            boolean hubExact = false;
            for (ImProfile.Phase phase : profile.phases) {
                hubColumns += phase.hubColumns;
                hubCandidates += phase.hubCandidates;
                hubEvaluations += phase.hubEvaluations;
                hubExact |= phase.hubExact;
            }
            System.out.println("[MOTIF-BENCH] case=" + test + ' ' + fixture.description + " variables="
                    + fixture.model.variables.size() + " status=" + result.status + " hub=" + hubColumns + '/'
                    + hubCandidates + '/' + hubEvaluations + '/' + hubExact + " nodes=" + result.nodes + " pivots=" + result.pivots
                    + " wallMicros=" + wallMicros + " baseline=" + baseline.status + '/' + baseline.nodes + '/'
                    + baseline.pivots + '/' + baselineMicros);
        }
        System.out.println("[MOTIF-BENCH] closed=" + closed + "/16 baselineClosed=" + baselineClosed + "/16");
    }

    @Test
    public void arbitraryScaleMotifDemandStaysExact() throws Exception {
        BigInteger demand = BigInteger.ONE.shiftLeft(80).add(BigInteger.valueOf(17));
        FeedbackMotifFixtures fixture = FeedbackMotifFixtures.create(2, 3, 0, 0, demand, null);
        IntegerSolver.Result result = IntegerSolver.solve(fixture.model, fixture.demandRows, budget());
        assertEquals(IntegerSolver.Status.OPTIMAL, result.status, result.reason);
        fixture.model.verify(result.vector);
        assertEquals(BigInteger.ZERO, result.deficits[0]);
        assertEquals(IntegerSolver.evaluateObjectives(fixture.model, demandFlags(fixture), result.vector),
                result.objectives);
    }

    @Test
    public void tornDagPreservesSeedAndLinkedOutput() throws Exception {
        List<IAEItemStack> keys = new ArrayList<>();
        for (int index = 0; index < 3; index++) {
            keys.add(RecursiveCraftingHelper.canon(ImTestSupport.key(index)));
        }
        List<IntegerModel.Variable> variables = new ArrayList<>();
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        variables.add(new IntegerModel.Variable(Mockito.mock(ICraftingPatternDetails.class), Collections.emptyMap(),
                null, Collections.emptyMap(), 0));
        columns.add(map(0, BigInteger.valueOf(2), 0, BigInteger.ONE.negate()));
        variables.add(new IntegerModel.Variable(Mockito.mock(ICraftingPatternDetails.class), Collections.emptyMap(),
                null, Collections.emptyMap(), 1));
        columns.add(map(2, BigInteger.ONE, 1, BigInteger.ONE.negate()));
        columns.add(Collections.singletonMap(1, BigInteger.ONE));
        columns.add(Collections.emptyMap());
        columns.add(Collections.singletonMap(0, BigInteger.ONE));
        int structural = columns.size();
        for (int row = 0; row < keys.size(); row++) {
            columns.add(Collections.singletonMap(row, BigInteger.ONE));
        }
        IntegerModel.ActivityKind[] kinds = { IntegerModel.ActivityKind.EXECUTION,
                IntegerModel.ActivityKind.EXECUTION, IntegerModel.ActivityKind.LINKED_OUTPUT,
                IntegerModel.ActivityKind.SEED_ACTIVATION, IntegerModel.ActivityKind.INVENTORY_SOURCE };
        BigInteger[] lower = new BigInteger[8];
        BigInteger[] upper = new BigInteger[8];
        Arrays.fill(lower, BigInteger.ZERO);
        upper[3] = BigInteger.ONE;
        upper[4] = BigInteger.ONE;
        int[] deficitColumns = { 5, 6, 7 };
        BigInteger[] cost = new BigInteger[lower.length];
        Arrays.fill(cost, BigInteger.ZERO);
        cost[5] = cost[6] = cost[7] = BigInteger.ONE;
        BigInteger[] rhs = { BigInteger.ZERO, BigInteger.ZERO, BigInteger.ONE };
        Map<Integer, BigInteger> seedLink = new TreeMap<>();
        seedLink.put(0, BigInteger.ONE);
        seedLink.put(3, BigInteger.ONE.negate());
        IntegerModel model = new IntegerModel(IntegerModel.resourceSnapshots(keys), keys, variables, structural, kinds,
                columns, Collections.singletonList(new IntegerModel.ActivityLink(0, 2)),
                Collections.singletonList(new IntegerModel.SeedActivation(0, 3, 0, BigInteger.ONE)),
                Collections.singletonList(new IntegerModel.CoverRow(seedLink, BigInteger.ZERO)), rhs, cost, lower, upper,
                deficitColumns, new int[] { 4, -1, -1 }, new boolean[3], 0);
        assertTrue(StockSourceElimination.apply(model) == model);
        HubStructure seedStructure = HubStructure.analyze(model, budget());
        assertTrue(seedStructure.usable());
        assertTrue(seedStructure.hubs.contains(0));
        TornDagEvaluator.Result evaluated = TornDagEvaluator.evaluate(model, new boolean[] { true, false },
                new BigInteger[] { BigInteger.ONE, BigInteger.ZERO }, budget());
        assertEquals(TornDagEvaluator.Reason.NONE, evaluated.reason);
        BigInteger[] candidate = evaluated.vector;
        assertNotNull(candidate);
        assertNotNull(LeontiefDag.solveTorn(model, new boolean[] { true, false },
                new BigInteger[] { BigInteger.ONE, BigInteger.ZERO }, budget()));
        TornDagEvaluator.Result residualSeed = TornDagEvaluator.evaluate(model, new boolean[2],
                new BigInteger[2], budget());
        assertEquals(TornDagEvaluator.Reason.RESIDUAL_SEED, residualSeed.reason);
        model.verify(candidate);
        Rational[] fractional = new Rational[model.columns.size()];
        Arrays.fill(fractional, Rational.ZERO);
        fractional[0] = fractional[3] = Rational.of(BigInteger.ONE, BigInteger.valueOf(2));
        assertEquals(0, IntegerSolver.fractionalDecision(model, fractional, null));
        assertEquals(3, IntegerSolver.fractionalDecision(model, fractional, Collections.emptyList()));
        assertEquals(BigInteger.ONE, candidate[3]);
        assertEquals(BigInteger.ONE, candidate[4]);
        for (int deficit : deficitColumns) {
            assertEquals(BigInteger.ZERO, candidate[deficit]);
        }
    }

    private static IntegerModel withRanks(IntegerModel source, int firstRank, int secondRank) {
        List<IntegerModel.Variable> variables = new ArrayList<>();
        int[] ranks = { firstRank, secondRank };
        for (int col = 0; col < source.variables.size(); col++) {
            IntegerModel.Variable variable = source.variables.get(col);
            variables.add(new IntegerModel.Variable(variable.pattern, variable.variantInputs, variable.upper,
                    variable.externalInputs, ranks[col], variable.activationInputs));
        }
        IntegerModel.ActivityKind[] kinds = new IntegerModel.ActivityKind[source.structuralColumns];
        for (int col = 0; col < kinds.length; col++) {
            kinds[col] = source.kind(col);
        }
        return new IntegerModel(source.resources, source.keys, variables, source.structuralColumns, kinds,
                source.columns, source.activityLinks, source.seedActivations, source.auxiliaryRows, source.b(),
                source.cost(), source.lower(), source.upper(), source.deficitCol(), source.sourceCol(),
                source.infiniteSupply(), source.rawRows);
    }

    private static Map<Integer, BigInteger> map(int firstRow, BigInteger first, int secondRow, BigInteger second) {
        Map<Integer, BigInteger> result = new TreeMap<>();
        result.put(firstRow, first);
        result.merge(secondRow, second, BigInteger::add);
        return result;
    }

    private static boolean[] demandFlags(FeedbackMotifFixtures fixture) {
        boolean[] result = new boolean[fixture.model.keys.size()];
        for (int row : fixture.demandRows) {
            result[row] = true;
        }
        return result;
    }

    private static List<BigInteger> exhaustive(FeedbackMotifFixtures fixture) {
        int variables = fixture.model.variables.size();
        int[] digits = new int[variables];
        List<BigInteger> best = null;
        while (true) {
            BigInteger[] executions = new BigInteger[variables];
            for (int col = 0; col < variables; col++) {
                executions[col] = BigInteger.valueOf(digits[col]);
            }
            BigInteger[] vector = fixture.model.complete(executions);
            List<BigInteger> candidate = IntegerSolver.evaluateObjectives(fixture.model, demandFlags(fixture), vector);
            if (best == null || compare(candidate, best) < 0) {
                best = candidate;
            }
            int at = variables - 1;
            while (at >= 0) {
                digits[at]++;
                if (digits[at] <= 2) {
                    break;
                }
                digits[at] = 0;
                at--;
            }
            if (at < 0) {
                return best;
            }
        }
    }

    private static int compare(List<BigInteger> first, List<BigInteger> second) {
        for (int index = 0; index < first.size(); index++) {
            int comparison = first.get(index).compareTo(second.get(index));
            if (comparison != 0) {
                return comparison;
            }
        }
        return 0;
    }

    private static SearchBudget budget() {
        return new SearchBudget(50000, 500000, 4000000, System.nanoTime() + 10000000000L);
    }
}

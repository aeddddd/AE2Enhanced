package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.io.File;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import net.minecraft.item.Item;

import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RequestConfigSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;
import com.github.aeddddd.ae2enhanced.test.lp.PlannerBenchmarkTest;
import com.github.aeddddd.ae2enhanced.test.lp.SnapshotPlanSupport;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

/** 只读取真实回放的可选结构诊断，不替代计划正确性与闭合验收。 */
@Tag("benchmark")
public class RealModelStructureTest {
    @Test
    public void inspectZeroDeficitRelaxation() throws Exception {
        String configured = System.getProperty("ae2e.planreplay");
        File file = new File(configured == null ? "research/plansnapshot/plansnapshot-20260915-211027.json" : configured);
        org.junit.jupiter.api.Assertions.assertTrue(file.isFile(), "缺少真实计划快照: " + file.getPath()
                + "；请把开发实例 logs/ae2enhanced/ 下的 plansnapshot-*.json 复制到 research/plansnapshot/，"
                + "或设置 -Dae2e.planreplay=<快照路径>，再运行 "
                + "./gradlew test --tests '*RealModelStructureTest*' -PtestIncludeTags=benchmark");
        PlanSnapshot snapshot = PlanSnapshot.load(file);
        Map<String, Item> items = new HashMap<>();
        SimulationEnv env = SnapshotPlanSupport.envOf(snapshot, items);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        IAEItemStack root = SnapshotPlanSupport.toAe(snapshot.root, items);
        if (Boolean.getBoolean("ae2e.imKernelProbe")) {
            probeKernels(snapshot, env, index, root, items);
            return;
        }
        Map<IAEItemStack, BigInteger> stock = PlannerBenchmarkTest.stockOf(snapshot, env, index, items, root, true);
        long deadline = Long.getLong("ae2e.benchDeadlineMs", 1000L);
        long planningDeadline = Long.getLong("ae2e.imPlanningDeadlineMs", 1000L);
        RequestConfigSnapshot config = RequestConfigSnapshot.capture();
        ImProfile profile = new ImProfile();
        IntegerCraftingPlanner.solve(index, root, BigInteger.ONE, stock,
                new SearchBudget(config.imNodeBudget, config.imPivotBudget, config.imTableauCellBudget,
                        System.nanoTime() + planningDeadline * 1000000L), profile);
        if (Boolean.getBoolean("ae2e.imModelKernelProbe")) {
            int largest = 0;
            for (ImProfile.Unit unit : profile.units) {
                if (unit.model != null) {
                    largest = Math.max(largest, unit.model.variables.size());
                }
            }
            System.out.println("[REAL-MODEL-KERNEL] units=" + profile.units.size() + " largest=" + largest);
        }
        for (ImProfile.Unit unit : profile.units) {
            if (unit.model == null || unit.model.variables.size() < 100) {
                continue;
            }
            if (Boolean.getBoolean("ae2e.imModelKernelProbe")) {
                probeModelKernel("raw", unit.model);
            }
            SearchBudget budget = new SearchBudget(10000, 1000000, 8000000, System.nanoTime() + deadline * 1000000L);
            ExternalDeficitElimination.Transformation external = ExternalDeficitElimination.apply(unit.model,
                    unit.modelDemandRows, budget);
            IntegerModel externalModel = external == null ? unit.model : external.model;
            ZeroDeficitSubstitution.Transformation substitution = ZeroDeficitSubstitution.apply(externalModel, budget);
            IntegerModel model = StockSourceElimination.apply(substitution == null ? externalModel : substitution.model);
            model = LinkedOutputElimination.apply(model);
            List<Integer> modelDemands = external == null ? unit.modelDemandRows : external.demands(unit.modelDemandRows);
            ExternalDeficitElimination.Transformation secondExternal = ExternalDeficitElimination.apply(model,
                    modelDemands, budget);
            if (secondExternal != null) {
                model = secondExternal.model;
                modelDemands = secondExternal.demands(modelDemands);
            }
            if (Boolean.getBoolean("ae2e.imModelKernelProbe")) {
                probeModelKernel("reduced", model);
                return;
            }
            IntegerModelComponents.Decomposition decomposition = IntegerModelComponents.decompose(model);
            for (IntegerModelComponents.Part part : decomposition.parts) {
                if (part.model.variables.size() < 100) {
                    continue;
                }
                IntegerSolver.Problem partBase = IntegerSolver.baseProblem(part.model);
                System.out.println("[REAL-COMPONENT] rows=" + part.model.keys.size() + " main="
                        + part.model.variables.size() + " variables=" + part.model.columns.size() + " baseRows="
                        + partBase.rows.size() + " structural=" + part.model.structuralColumns + " cells="
                        + (long) (partBase.rows.size() + 2) * (part.model.columns.size() + 2) + " eliminated="
                        + decomposition.eliminatedCount);
                if (Boolean.getBoolean("ae2e.imPartRootProbe")) {
                    List<Integer> partDemands = new ArrayList<>();
                    int negativeRhs = 0;
                    for (int row = 0; row < part.sourceRows.length; row++) {
                        if (modelDemands.contains(part.sourceRows[row])) {
                            partDemands.add(row);
                        }
                        if (part.model.rhs(row).signum() < 0) {
                            negativeRhs++;
                        }
                    }
                    BigInteger[] partIntegerCost = IntegerSolver.stageCost(part.model, partDemands, 0);
                    Rational[] partCost = new Rational[partIntegerCost.length];
                    for (int col = 0; col < partCost.length; col++) {
                        partCost[col] = Rational.of(partIntegerCost[col]);
                    }
                    IntegerSolver.ContinuousStage partRoot = IntegerSolver.solveContinuousStage(partBase, partCost,
                            new ArrayList<>(), new ArrayList<>(), new ArrayList<>(),
                            IntegerSolver.rootBounds(part.model, partCost.length), budget, null);
                    System.out.println("[REAL-PART-ROOT] form=FULL status=" + partRoot.status + " objective="
                            + partRoot.objective + " rows=" + partBase.rows.size() + " variables=" + partCost.length
                            + " demands=" + partDemands.size() + " negativeRhs=" + negativeRhs);
                }
            }
            IntegerSolver.Problem base = IntegerSolver.baseProblem(model);
            BigInteger[] integerCost = IntegerSolver.stageCost(model, modelDemands, 0);
            Rational[] cost = new Rational[integerCost.length];
            for (int col = 0; col < cost.length; col++) {
                cost[col] = Rational.of(integerCost[col]);
            }
            IntegerSolver.ContinuousStage relaxed = IntegerSolver.solveContinuousStage(base, cost,
                    new ArrayList<>(), new ArrayList<>(), new ArrayList<>(),
                    IntegerSolver.rootBounds(model, cost.length), budget, null);
            System.out.println("[REAL-STRUCTURE] unit=" + unit.sequence + ' ' + unit.representativeKey
                    + " status=" + relaxed.status + " objective=" + relaxed.objective + " rows=" + base.rows.size()
                    + " variables=" + cost.length + " stockAfter=" + model.structuralColumns + " zeroSub="
                    + (substitution == null ? 0 : substitution.eliminated) + " externalFold="
                    + (external == null ? 0 : external.eliminated) + " secondExternal="
                    + (secondExternal == null ? 0 : secondExternal.eliminated) + " main=" + model.variables.size());
            if (relaxed.status != ExactRelaxation.Status.OPTIMAL) {
                continue;
            }
            int fractionals = 0;
            int positives = 0;
            int fractionalSeeds = 0;
            for (int col = 0; col < model.variables.size(); col++) {
                Rational value = relaxed.vector[col];
                if (value.signum() != 0) {
                    positives++;
                    if (!value.isInteger() && fractionals++ < 24) {
                        System.out.println("[REAL-FRACTION] col=" + col + " rank=" + model.variables.get(col).rank
                                + " value=" + value + " column=" + describe(model, model.columns.get(col)));
                    }
                }
            }
            for (IntegerModel.SeedActivation seed : model.seedActivations) {
                if (!relaxed.vector[seed.activationColumn].isInteger()) {
                    fractionalSeeds++;
                    System.out.println("[REAL-SEED] execution=" + seed.executionColumn + " x="
                            + relaxed.vector[seed.executionColumn] + " z=" + relaxed.vector[seed.activationColumn]
                            + " resource=" + StableOrder.keyOf(model.keys.get(seed.resourceRow))
                            + " amount=" + seed.amount + " stock=" + model.stockLimit(seed.resourceRow));
                }
            }
            System.out.println("[REAL-FRACTION] positive=" + positives + " fractional=" + fractionals
                    + " fractionalSeeds=" + fractionalSeeds);
            if (Boolean.getBoolean("ae2e.imSeparatorProbe")) {
                probeSeparator(model, modelDemands, deadline);
            }
            if (Boolean.getBoolean("ae2e.imBranchAb")) {
                compareStructuralBranching(unit, deadline);
            }
        }
    }

    private static void probeSeparator(IntegerModel model, List<Integer> demands, long deadline) throws Exception {
        SearchBudget budget = new SearchBudget(20000, 100000, 1000000, System.nanoTime() + deadline * 1000000L);
        ImProfile.Solve profile = new ImProfile.Solve();
        long started = System.nanoTime();
        IntegerSolver.Result result = SeparatorSolver.trySolveForTest(model, demands, budget, profile);
        System.out.println("[REAL-SEPARATOR] result=" + (result == null ? "NOT_APPLICABLE" : result.status)
                + " kind=" + profile.kind + " millis=" + (System.nanoTime() - started) / 1000000L + " nodes="
                + budget.nodes() + " pivots=" + budget.pivots() + " reason=" + (result == null ? "" : result.reason));
        if (result != null && result.status == IntegerSolver.Status.OPTIMAL) {
            model.verify(result.vector);
            System.out.println("[REAL-SEPARATOR] objectives=" + result.objectives);
        }
    }

    private static void probeKernels(PlanSnapshot snapshot, SimulationEnv env, NetworkPatternIndex index,
            IAEItemStack root, Map<String, Item> items) throws Exception {
        Map<IAEItemStack, BigInteger> stock = PlannerBenchmarkTest.stockOf(snapshot, env, index, items, root, false);
        List<CycleKernel> ready = new ArrayList<>();
        int limit = Integer.getInteger("ae2e.imKernelMax", 3);
        int maxActivities = Integer.getInteger("ae2e.imKernelMaxActivities", 2);
        for (IAEItemStack key : StableOrder.sortedKeys(index.keyGraphKeys())) {
            CycleKernel candidate = CycleKernel.createSmallForTest(index, key, stock, BigInteger.ONE, maxActivities);
            if (candidate.status != CycleKernel.Status.READY) {
                continue;
            }
            long started = System.nanoTime();
            KernelValue value = candidate.evaluate(new SearchBudget(20000, 100000, 1000000,
                    System.nanoTime() + 1000000000L), null);
            System.out.println("[REAL-KERNEL] root=" + StableOrder.keyOf(key) + " status=" + value.status
                    + " objectives=" + value.objectives + " witness=" + value.hasWitnessForTest() + " millis="
                    + (System.nanoTime() - started) / 1000000L + " reason=" + value.reason);
            ready.add(candidate);
            if (ready.size() >= limit) {
                break;
            }
        }
        System.out.println("[REAL-KERNEL] ready=" + ready.size());
        if (ready.size() >= 2) {
            List<KernelValue> values = new ArrayList<>();
            for (CycleKernel kernel : ready) {
                values.add(kernel.evaluate(new SearchBudget(20000, 100000, 1000000,
                        System.nanoTime() + 1000000000L), null));
            }
            KernelComposition merged = KernelComposition.composeAllForTest(values);
            System.out.println("[REAL-KERNEL] compose=" + merged.status + " objectives=" + merged.objectives
                    + " reason=" + merged.reason + " gap=" + merged.gap);
        }
    }

    private static void probeModelKernel(String label, IntegerModel model) throws Exception {
        List<List<Integer>> components = ModelCycleKernel.activityComponents(model);
        Map<Integer, Integer> sizes = new TreeMap<>();
        int candidates = 0;
        int ready = 0;
        int externallyConsumed = 0;
        for (List<Integer> component : components) {
            sizes.put(component.size(), sizes.getOrDefault(component.size(), 0) + 1);
            if (component.size() < 2 || component.size() > 4) {
                continue;
            }
            candidates++;
            ModelCycleKernel kernel = ModelCycleKernel.create(model, 4, component);
            ready += kernel.status == ModelCycleKernel.Status.READY ? 1 : 0;
            Boundary boundary = boundary(model, component);
            externallyConsumed += boundary.consumers.isEmpty() ? 0 : 1;
            System.out.println("[REAL-MODEL-KERNEL] model=" + label + " status=" + kernel.status + " activities="
                    + kernel.activities + " consumers=" + boundary.consumers.size() + " producers="
                    + boundary.producers.size() + " consumerKeys=" + boundary.consumerKeys.size() + " producerKeys="
                    + boundary.producerKeys.size() + " reason=" + kernel.reason);
            if (kernel.status == ModelCycleKernel.Status.READY) {
                Map<IAEItemStack, BigInteger> demands = new LinkedHashMap<>();
                for (int local = 0; local < kernel.sourceRowsForTest().size(); local++) {
                    BigInteger rhs = model.rhs(kernel.sourceRowsForTest().get(local));
                    if (rhs.signum() > 0) {
                        demands.put(kernel.keys.get(local), rhs);
                    }
                }
                int demandedRow = kernel.sourceRowsForTest().get(0);
                if (!boundary.consumerKeys.isEmpty()) {
                    demandedRow = boundary.consumerKeys.iterator().next();
                }
                IAEItemStack demanded = model.keys.get(demandedRow);
                demands.put(demanded, model.rhs(demandedRow).max(BigInteger.ZERO)
                        .add(model.stockLimit(demandedRow)).add(BigInteger.ONE));
                ModelCycleKernel delivered = ModelCycleKernel.create(model, 4, component, demands);
                if (delivered.status != ModelCycleKernel.Status.READY) {
                    System.out.println("[REAL-MODEL-KERNEL] model=" + label + " activities=" + kernel.activities
                            + " demand=" + StableOrder.keyOf(demanded) + " status=" + delivered.status + " reason="
                            + delivered.reason);
                    continue;
                }
                KernelValue value = delivered.evaluate(new SearchBudget(20000, 100000, 1000000,
                        System.nanoTime() + 1000000000L), null);
                System.out.println("[REAL-MODEL-KERNEL] model=" + label + " activities=" + kernel.activities
                        + " demand=" + StableOrder.keyOf(demanded) + " value=" + value.status + " objectives="
                        + value.objectives + " deficits=" + value.deficits + " witness=" + value.hasWitnessForTest()
                        + " failure=" + value.witnessFailure);
            }
        }
        System.out.println("[REAL-MODEL-KERNEL] model=" + label + " rows=" + model.keys.size() + " activities="
                + model.variables.size() + " componentSizes=" + sizes + " candidates=" + candidates + " ready=" + ready
                + " externallyConsumed=" + externallyConsumed);
    }

    private static Boundary boundary(IntegerModel model, List<Integer> component) {
        Set<Integer> members = new java.util.HashSet<>(component);
        Set<Integer> consumed = new TreeSet<>();
        Set<Integer> produced = new TreeSet<>();
        for (int column : component) {
            for (Map.Entry<Integer, BigInteger> entry : model.columns.get(column).entrySet()) {
                if (entry.getValue().signum() < 0) {
                    consumed.add(entry.getKey());
                } else if (entry.getValue().signum() > 0) {
                    produced.add(entry.getKey());
                }
            }
        }
        Boundary result = new Boundary();
        for (int column = 0; column < model.variables.size(); column++) {
            if (members.contains(column)) {
                continue;
            }
            for (Map.Entry<Integer, BigInteger> entry : model.columns.get(column).entrySet()) {
                if (entry.getValue().signum() < 0 && produced.contains(entry.getKey())) {
                    result.consumers.add(column);
                    result.consumerKeys.add(entry.getKey());
                }
                if (entry.getValue().signum() > 0 && consumed.contains(entry.getKey())) {
                    result.producers.add(column);
                    result.producerKeys.add(entry.getKey());
                }
            }
        }
        return result;
    }

    private static final class Boundary {
        private final Set<Integer> consumers = new TreeSet<>();
        private final Set<Integer> producers = new TreeSet<>();
        private final Set<Integer> consumerKeys = new TreeSet<>();
        private final Set<Integer> producerKeys = new TreeSet<>();
    }

    private static void compareStructuralBranching(ImProfile.Unit unit, long deadline) throws Exception {
        List<BigInteger> optimal = null;
        int nodeLimit = Integer.getInteger("ae2e.imBranchNodes", 1000000);
        for (boolean enabled : new boolean[] { false, true }) {
            ImProfile.Solve profile = new ImProfile.Solve();
            long started = System.nanoTime();
            IntegerSolver.Result result = IntegerSolver.solve(unit.model, unit.modelDemandRows,
                    new SearchBudget(nodeLimit, 10000000, 8000000, System.nanoTime() + deadline * 1000000L), profile,
                    true, enabled);
            int prunes = 0;
            String incumbent = "";
            for (ImProfile.Phase phase : profile.phases) {
                prunes += phase.boundPrunes;
                incumbent = phase.incumbentObjective;
            }
            System.out.println("[REAL-BRANCH-AB] enabled=" + enabled + " status=" + result.status + " nodes="
                    + result.nodes + " pivots=" + result.pivots + " millis=" + (System.nanoTime() - started) / 1000000L
                    + " prunes=" + prunes + " incumbent=" + incumbent);
            if (result.status == IntegerSolver.Status.OPTIMAL) {
                unit.model.verify(result.vector);
                if (optimal != null) {
                    org.junit.jupiter.api.Assertions.assertEquals(optimal, result.objectives);
                }
                optimal = result.objectives;
                System.out.println("[REAL-BRANCH-AB] objectives=" + result.objectives);
            }
        }
    }

    private static String describe(IntegerModel model, Map<Integer, BigInteger> column) {
        List<String> result = new ArrayList<>();
        for (Map.Entry<Integer, BigInteger> entry : column.entrySet()) {
            result.add(StableOrder.keyOf(model.keys.get(entry.getKey())) + "=" + entry.getValue());
        }
        return result.toString();
    }
}

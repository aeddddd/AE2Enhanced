package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import net.minecraft.item.Item;

import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RequestConfigSnapshot;
import com.github.aeddddd.ae2enhanced.test.lp.SnapshotPlanSupport;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

@Tag("benchmark")
public class RevisionModelDumpTest {
    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static void writeMetadata(File output, IntegerModel model) throws Exception {
        try (PrintWriter writer = new PrintWriter(new OutputStreamWriter(new FileOutputStream(output), "UTF-8"))) {
            boolean[] infinite = model.infiniteSupply();
            int[] sources = model.sourceCol();
            for (int row = 0; row < model.keys.size(); row++) {
                writer.println("K " + row + " " + encode(model.keys.get(row)) + " " + model.rhs(row) + " "
                        + model.stockLimit(row) + " " + sources[row] + " " + infinite[row]);
            }
            BigInteger[] upper = model.upper();
            for (int col = 0; col < model.structuralColumns; col++) {
                writer.println("V " + col + " " + model.kind(col) + " " + upper[col]);
                if (col >= model.variables.size()) {
                    continue;
                }
                IntegerModel.Variable variable = model.variables.get(col);
                writer.println("P " + col + " " + variable.rank + " " + encode(variable.pattern));
                for (Map.Entry<IAEItemStack, Long> entry : com.github.aeddddd.ae2enhanced.specialcrafting.RecipeMathematics
                        .condensedInputs(variable.pattern, variable.variantInputs).entrySet()) {
                    writer.println("I " + col + " " + encode(entry.getKey()) + " " + entry.getValue());
                }
                for (IAEItemStack entry : variable.pattern.getCondensedOutputs()) {
                    if (entry != null) {
                        writer.println("O " + col + " " + encode(entry) + " " + entry.getStackSize());
                    }
                }
                for (Map.Entry<IAEItemStack, Long> entry : com.github.aeddddd.ae2enhanced.specialcrafting.RecipeMathematics
                        .returnsPerCraft(variable.pattern).entrySet()) {
                    writer.println("O " + col + " " + encode(entry.getKey()) + " " + entry.getValue());
                }
            }
            for (IntegerModel.ActivityLink link : model.activityLinks) {
                writer.println("L " + link.executionColumn + " " + link.outputColumn);
            }
            for (IntegerModel.SeedActivation seed : model.seedActivations) {
                writer.println("S " + seed.executionColumn + " " + seed.activationColumn + " " + seed.resourceRow
                        + " " + seed.amount);
            }
        }
    }

    private static String encode(IAEItemStack key) {
        return java.util.Base64.getEncoder().encodeToString(com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder
                .keyOf(key).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static String encode(appeng.api.networking.crafting.ICraftingPatternDetails pattern) {
        return java.util.Base64.getEncoder().encodeToString(com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder
                .signatureOf(pattern).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static void writeCover(PrintWriter writer, int row, BigInteger rhs,
            java.util.Map<Integer, BigInteger> coefficients) {
        StringBuilder line = new StringBuilder("R ").append(row).append(' ').append(rhs);
        for (java.util.Map.Entry<Integer, BigInteger> entry : coefficients.entrySet()) {
            line.append(' ').append(entry.getKey()).append(':').append(entry.getValue());
        }
        writer.println(line);
    }

    @Test
    public void dumpLargestRealUnit() throws Exception {
        String path = System.getProperty("ae2e.planreplay");
        org.junit.jupiter.api.Assertions.assertTrue(path != null && new File(path).isFile(),
                "缺少 -Dae2e.planreplay 指定的计划快照（当前值: " + path + "）；请设置 "
                        + "-Dae2e.planreplay=research/plansnapshot/plansnapshot-20260915-211027.json，"
                        + "再运行 ./gradlew test --tests '*RevisionModelDumpTest*' -PtestIncludeTags=benchmark");
        PlanSnapshot snapshot = PlanSnapshot.load(new File(path));
        com.github.aeddddd.ae2enhanced.diag.DiagSwitch.setOverride(
                com.github.aeddddd.ae2enhanced.diag.DiagSwitch.SPECIAL_CRAFTING, false);
        Map<String, Item> items = new HashMap<>();
        SimulationEnv env = SnapshotPlanSupport.envOf(snapshot, items);
        IAEItemStack root = SnapshotPlanSupport.toAe(snapshot.root, items);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> stock = com.github.aeddddd.ae2enhanced.test.lp.PlannerBenchmarkTest.stockOf(
                snapshot, env, index, items, root, Boolean.getBoolean("ae2e.benchInfiniteStock"));
        RequestConfigSnapshot config = RequestConfigSnapshot.capture();
        ImProfile profile = new ImProfile();
        IntegerCraftingPlanner.solve(index, root, BigInteger.valueOf(Math.max(1L, snapshot.root.count)), stock,
                new SearchBudget(config.imNodeBudget, config.imPivotBudget, config.imTableauCellBudget,
                        System.nanoTime() + 3000000000L), profile);
        ImProfile.Unit largest = null;
        for (ImProfile.Unit unit : profile.units) {
            if (largest == null || unit.rows > largest.rows) {
                largest = unit;
            }
        }
        org.junit.jupiter.api.Assertions.assertNotNull(largest);
        if (Boolean.getBoolean("ae2e.imIndustrialCompare")) {
            long deadline = Math.max(1L, Long.getLong("ae2e.benchDeadlineMs", 3000L));
            long started = System.nanoTime();
            IntegerSolver.Result result = IntegerSolver.solve(largest.model, largest.modelDemandRows,
                    new SearchBudget(config.imNodeBudget, config.imPivotBudget, config.imTableauCellBudget,
                            System.nanoTime() + deadline * 1000000L));
            System.out.println("[REVISION-IM] status=" + result.status + " nodes=" + result.nodes + " pivots="
                    + result.pivots + " time=" + (System.nanoTime() - started) / 1000000L + "ms objectives="
                    + result.objectives + " reason=" + result.reason);
        }
        File output = new File(System.getProperty("ae2e.revisionDump", "build/revision-dump/real-leontief.lp.tsv"));
        File parent = output.getParentFile();
        if (parent != null) {
            parent.mkdirs();
        }
        try (PrintWriter writer = new PrintWriter(new OutputStreamWriter(new FileOutputStream(output), "UTF-8"))) {
            IntegerModel model = largest.model;
            writer.println("M " + (model.keys.size() + model.auxiliaryRows.size()) + " "
                    + model.columns.size() + " " + model.structuralColumns);
            BigInteger[] cost = model.cost();
            for (int col = 0; col < cost.length; col++) {
                if (cost[col].signum() != 0) {
                    writer.println("C " + col + ":" + cost[col]);
                }
            }
            boolean[] infinite = model.infiniteSupply();
            int[] deficitColumns = model.deficitCol();
            for (int row = 0; row < model.keys.size(); row++) {
                if (infinite[row]) {
                    continue;
                }
                StringBuilder line = new StringBuilder("R ").append(row).append(' ').append(model.rhs(row));
                for (int col = 0; col < model.structuralColumns; col++) {
                    BigInteger value = model.columns.get(col).get(row);
                    if (value != null && value.signum() != 0) {
                        line.append(' ').append(col).append(':').append(value);
                    }
                }
                line.append(' ').append(deficitColumns[row]).append(":1");
                writer.println(line);
            }
            int auxiliaryRow = 0;
            for (IntegerModel.CoverRow constraint : model.auxiliaryRows) {
                writeCover(writer, -2 - auxiliaryRow++, constraint.rhs, constraint.coefficients);
                if (!constraint.reverseCoefficients.isEmpty()) {
                    writeCover(writer, -2 - auxiliaryRow++, constraint.rhs, constraint.reverseCoefficients);
                }
            }
            BigInteger[] upper = model.upper();
            for (int col = 0; col < upper.length; col++) {
                if (upper[col] != null) {
                    writer.println("R -1 " + upper[col].negate() + " " + col + ":-1");
                }
            }
        }
        IntegerModel model = largest.model;
        BigInteger[] idle = new BigInteger[model.variables.size()];
        java.util.Arrays.fill(idle, BigInteger.ZERO);
        BigInteger[] idleVector = model.complete(idle);
        boolean[] demands = new boolean[model.keys.size()];
        for (int row : largest.modelDemandRows) {
            demands[row] = true;
        }
        System.out.println("[REVISION-ZERO] objectives=" + IntegerSolver.evaluateObjectives(model, demands, idleVector));
        writeMetadata(new File(output.getPath() + ".meta.tsv"), model);
        System.out.println("[REVISION-DUMP] unit=#" + largest.sequence + " rows=" + largest.rows + " structural="
                + largest.structuralVariables + " file=" + output.getAbsolutePath());
    }
}

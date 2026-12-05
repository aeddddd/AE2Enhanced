package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.io.File;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import net.minecraft.item.Item;

import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.RequestConfigSnapshot;
import com.github.aeddddd.ae2enhanced.test.lp.SnapshotPlanSupport;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

@Tag("benchmark")
public class RowGenerationProbeTest {
    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static SearchBudget budget(RequestConfigSnapshot config, long deadlineMs) {
        return new SearchBudget(config.imNodeBudget, config.imPivotBudget, config.imTableauCellBudget,
                System.nanoTime() + deadlineMs * 1000000L);
    }

    @Test
    public void probeLargestRealUnit() throws Exception {
        String path = System.getProperty("ae2e.planreplay");
        org.junit.jupiter.api.Assertions.assertTrue(path != null && new File(path).isFile(),
                "缺少 -Dae2e.planreplay 指定的计划快照（当前值: " + path + "）；请设置 "
                        + "-Dae2e.planreplay=research/plansnapshot/plansnapshot-20260915-211027.json，"
                        + "再运行 ./gradlew test --tests '*RowGenerationProbeTest*' -PtestIncludeTags=benchmark");
        PlanSnapshot snapshot = PlanSnapshot.load(new File(path));
        com.github.aeddddd.ae2enhanced.diag.DiagSwitch.setOverride(
                com.github.aeddddd.ae2enhanced.diag.DiagSwitch.SPECIAL_CRAFTING, false);
        Map<String, Item> items = new HashMap<>();
        SimulationEnv env = SnapshotPlanSupport.envOf(snapshot, items);
        IAEItemStack root = SnapshotPlanSupport.toAe(snapshot.root, items);
        NetworkPatternIndex index = NetworkPatternIndex.of(env.craftingGrid());
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        for (IAEItemStack stack : env.networkStorage()) {
            if (stack.getStackSize() > 0) {
                stock.merge(RecursiveCraftingHelper.canon(stack), BigInteger.valueOf(stack.getStackSize()),
                        BigInteger::add);
            }
        }
        RequestConfigSnapshot config = RequestConfigSnapshot.capture();
        long deadlineMs = Math.max(1L, Long.getLong("ae2e.benchDeadlineMs", 3000L));
        ImProfile profile = new ImProfile();
        long started = System.nanoTime();
        IntegerPlan captured = IntegerCraftingPlanner.solve(index, root,
                BigInteger.valueOf(Math.max(1L, snapshot.root.count)), stock, budget(config, deadlineMs), profile);
        System.out.println("[ROW-CAPTURE] status=" + captured.status + " units=" + captured.units + " pivots="
                + captured.pivots + " time=" + (System.nanoTime() - started) / 1000000L + "ms");
        ImProfile.Unit largest = null;
        for (ImProfile.Unit unit : profile.units) {
            if (largest == null || unit.rows > largest.rows) {
                largest = unit;
            }
        }
        org.junit.jupiter.api.Assertions.assertNotNull(largest);
        org.junit.jupiter.api.Assertions.assertNotNull(largest.model);
        System.out.println("[ROW-MODEL] unit=#" + largest.sequence + " rows=" + largest.rows + " structural="
                + largest.structuralVariables + " demands=" + largest.demandRows);
        started = System.nanoTime();
        RowGeneration.Outcome outcome = RowGeneration.solve(largest.model, budget(config, deadlineMs));
        int round = 0;
        for (RowGeneration.Round value : outcome.rounds) {
            System.out.println("[ROW-ROUND] #" + (++round) + " rows=" + value.rows + " violations=" + value.violations
                    + " pivots=" + value.pivots + " time=" + value.nanos / 1000000L + "ms lower="
                    + value.lowerBound + " k=" + value.profile.lastBasicStructural + " bits="
                    + value.profile.lastMaxNumeratorBits + "/" + value.profile.lastMaxDenominatorBits
                    + " basis=" + value.profile.maxBasisRows + "x" + value.profile.maxBasisColumns
                    + " btran=" + value.profile.btranNanos / 1000000L + "ms ftran="
                    + value.profile.ftranNanos / 1000000L + "ms pricing="
                    + value.profile.pricingNanos / 1000000L + "ms cert="
                    + value.profile.certificateNanos / 1000000L + "ms");
        }
        System.out.println("[ROW-FINAL] status=" + outcome.status + " rows=" + outcome.finalRows + "/"
                + outcome.totalRows + " rounds=" + outcome.rounds.size() + " objective=" + outcome.objective
                + " reason=" + outcome.reason + " time=" + (System.nanoTime() - started) / 1000000L + "ms");
    }
}

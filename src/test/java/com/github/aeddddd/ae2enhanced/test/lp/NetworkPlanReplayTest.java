package com.github.aeddddd.ae2enhanced.test.lp;

import java.io.File;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.JsonToNBT;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;

import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;

import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob;
import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.RequestConfigSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;
import com.github.aeddddd.ae2enhanced.specialcrafting.im.IntegerCraftingPlanner;
import com.github.aeddddd.ae2enhanced.specialcrafting.im.IntegerPlan;
import com.github.aeddddd.ae2enhanced.test.support.PlanView;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

public class NetworkPlanReplayTest {
    private static File snapshotFile;

    @BeforeAll
    public static void locate() {
        String path = System.getProperty("ae2e.planreplay");
        snapshotFile = path != null ? new File(path) : SnapshotGraph.latestSnapshot();
    }

    private static IntegerPlan solve(SimulationEnv env, IAEItemStack root, long target) throws Exception {
        return IntegerCraftingPlanner.solve(NetworkPatternIndex.of(env.craftingGrid()), root,
                BigInteger.valueOf(target), stock(env), RequestConfigSnapshot.capture().newSearchBudget());
    }

    private static Map<IAEItemStack, BigInteger> stock(SimulationEnv env) {
        Map<IAEItemStack, BigInteger> result = new HashMap<>();
        for (IAEItemStack stack : env.networkStorage()) {
            if (stack.getStackSize() > 0) {
                result.merge(RecursiveCraftingHelper.canon(stack), BigInteger.valueOf(stack.getStackSize()),
                        BigInteger::add);
            }
        }
        return result;
    }

    private static Map<IAEItemStack, Long> longStock(Map<IAEItemStack, BigInteger> stock) {
        Map<IAEItemStack, Long> result = new HashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : stock.entrySet()) {
            result.put(entry.getKey(), entry.getValue().longValueExact());
        }
        return result;
    }

    private static String digest(IntegerPlan plan) {
        StringBuilder result = new StringBuilder(plan.status.toString()).append('|').append(plan.reason);
        for (IntegerPlan.Execution execution : plan.executions) {
            result.append('|').append(StableOrder.signatureOf(execution.pattern)).append('@')
                    .append(execution.variantInputs).append('=').append(execution.count);
        }
        return result.append("|missing=").append(plan.missing).toString();
    }

    @Tag("replay")
    @Test
    public void replay() throws Exception {
        org.junit.jupiter.api.Assertions.assertTrue(snapshotFile != null && snapshotFile.isFile(),
                "缺少计划快照（当前路径: "
                        + (snapshotFile == null ? "无 -Dae2e.planreplay 且 research/plansnapshot/ 下无 plansnapshot-*.json"
                                : snapshotFile.getPath())
                        + "）；请设置 -Dae2e.planreplay=research/plansnapshot/plansnapshot-20260915-211027.json，"
                        + "再运行 ./gradlew test --tests '*NetworkPlanReplayTest.replay' -PtestIncludeTags=replay");
        System.out.println("[REPLAY] 快照 " + snapshotFile.getAbsolutePath() + " | 模型 IM");
        PlanSnapshot snapshot = PlanSnapshot.load(snapshotFile);
        com.github.aeddddd.ae2enhanced.diag.DiagSwitch.setOverride(
                com.github.aeddddd.ae2enhanced.diag.DiagSwitch.SPECIAL_CRAFTING,
                Boolean.parseBoolean(System.getProperty("ae2e.replayDump", "true")));
        SimulationEnv env = new SimulationEnv();
        Map<String, Item> items = new HashMap<>();
        for (PlanSnapshot.StackRef ref : snapshot.stock) {
            IAEItemStack stack = SnapshotPlanSupport.toAe(ref, items);
            if (stack != null && ref.count > 0) {
                IAEItemStack stored = stack.copy();
                stored.setStackSize(ref.count);
                env.addStoredItem(stored);
            }
        }
        for (PlanSnapshot.PatternEntry entry : snapshot.patterns) {
            env.addPattern(new SnapshotPlanSupport.SnapshotPattern(entry, items));
        }
        IAEItemStack root = SnapshotPlanSupport.toAe(snapshot.root, items);
        org.junit.jupiter.api.Assertions.assertNotNull(root,
                "快照根请求无法重建: " + snapshotFile.getPath()
                        + "；请检查快照 root 字段，或设置有效的 -Dae2e.planreplay=<快照路径> 后重跑");
        long target = Math.max(1L, snapshot.root.count);
        if (!Boolean.getBoolean("ae2e.replayJobOnly")) {
            IntegerPlan plan = solve(env, root, target);
            System.out.println("[REPLAY] IM 状态=" + plan.status + " 单元=" + plan.units + " 执行="
                    + plan.executions.size() + " 缺料=" + plan.missing + " 节点=" + plan.nodes + " 主元="
                    + plan.pivots + " 耗时=" + plan.wallMs + "ms 原因=" + plan.reason);
        }
        int repeats = Integer.getInteger("ae2e.jobRepeat", 1);
        Map<IAEItemStack, Long> expectedMissing = null;
        for (int repeat = 0; repeat < repeats; repeat++) {
            IAEItemStack jobRoot = root.copy();
            jobRoot.setStackSize(target);
            long started = System.nanoTime();
            ImCraftingJob job = (ImCraftingJob) env.runIm(jobRoot);
            long wall = (System.nanoTime() - started) / 1000000L;
            PlanView view = PlanView.of(job);
            if (expectedMissing == null) {
                expectedMissing = view.missingItems();
            } else {
                org.junit.jupiter.api.Assertions.assertEquals(expectedMissing, view.missingItems());
            }
            IntegerPlan plan = job.integerPlanForTest();
            System.out.println("[REPLAY] Job#" + (repeat + 1) + " 状态=" + (plan == null ? "UNRESOLVED" : plan.status)
                    + " 未解决=" + job.unresolvedUnits() + " 原因=" + job.unresolvedReasonForTest() + " 缺料="
                    + view.missingItems() + " 耗时=" + wall + "ms");
        }
    }

    @Test
    public void roundTripSelfTest() throws Exception {
        SimulationEnv env = new SimulationEnv();
        Map<String, Item> items = new HashMap<>();
        IAEItemStack fluidA = nbtItem("test:fluid_a", "{fluid:\"a\"}");
        IAEItemStack fluidB = nbtItem("test:fluid_b", "{fluid:\"b\"}");
        IAEItemStack metal = nbtItem("test:metal", null);
        env.addPattern(new com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder(
                SimulationEnv.mult(fluidA, 4)).addPreciseInput(1, fluidA).build());
        env.addPattern(new com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder(fluidB)
                .addPreciseInput(2, fluidA).build());
        IAEItemStack output = nbtItem("test:out", null);
        env.addPattern(new com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder(output, fluidB)
                .addPreciseInput(1, fluidB).addPreciseInput(1, metal).build());
        env.addStoredItem(SimulationEnv.mult(fluidA, 3));
        env.addStoredItem(SimulationEnv.mult(metal, 1000000));
        Map<IAEItemStack, BigInteger> stock = stock(env);
        com.github.aeddddd.ae2enhanced.observation.PlanSnapshotObservation observation =
                com.github.aeddddd.ae2enhanced.specialcrafting.PlanSnapshotFactory.capture(env.craftingGrid(),
                        NetworkPatternIndex.of(env.craftingGrid()), output, longStock(stock));
        File temporary = File.createTempFile("im-plansnapshot-roundtrip", ".json");
        PlanSnapshot.save(observation, temporary);
        PlanSnapshot loaded = PlanSnapshot.load(temporary);

        SimulationEnv replayEnv = new SimulationEnv();
        Map<String, Item> replayItems = new HashMap<>();
        for (PlanSnapshot.StackRef ref : loaded.stock) {
            IAEItemStack stack = SnapshotPlanSupport.toAe(ref, replayItems);
            if (stack != null && ref.count > 0) {
                IAEItemStack stored = stack.copy();
                stored.setStackSize(ref.count);
                replayEnv.addStoredItem(stored);
            }
        }
        for (PlanSnapshot.PatternEntry entry : loaded.patterns) {
            replayEnv.addPattern(new SnapshotPlanSupport.SnapshotPattern(entry, replayItems));
        }
        IAEItemStack replayRoot = SnapshotPlanSupport.toAe(loaded.root, replayItems);
        IntegerPlan direct = solve(env, output, 16);
        IntegerPlan replayed = solve(replayEnv, replayRoot, 16);
        org.junit.jupiter.api.Assertions.assertEquals(digest(direct), digest(replayed));
        temporary.delete();
    }

    private static IAEItemStack nbtItem(String id, String snbt) {
        Item item = new Item();
        item.setRegistryName(new ResourceLocation(id));
        NBTTagCompound nbt = null;
        if (snbt != null) {
            try {
                nbt = JsonToNBT.getTagFromJson(snbt);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
        return AEItemStack.fromItemStack(new ItemStack(item, 1, 0, nbt));
    }
}

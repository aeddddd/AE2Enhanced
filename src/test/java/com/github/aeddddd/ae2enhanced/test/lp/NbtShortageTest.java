package com.github.aeddddd.ae2enhanced.test.lp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;

import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;
import com.github.aeddddd.ae2enhanced.specialcrafting.im.IntegerPlan;
import com.github.aeddddd.ae2enhanced.test.support.PlanView;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

public class NbtShortageTest {
    @BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static void verifyShortage(int missing) {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack root = tagged(Blocks.STONE, "result", true);
        IAEItemStack intermediate = tagged(Blocks.COBBLESTONE, "water", true);
        IAEItemStack water = tagged(Blocks.GRAVEL, "water", false);
        IAEItemStack lava = tagged(Blocks.GRAVEL, "lava", false);
        IAEItemStack waterKey = RecursiveCraftingHelper.canon(water);
        ICraftingPatternDetails makeIntermediate = env.addPattern(new ProcessingPatternBuilder(intermediate)
                .addPreciseInput(1, water).build());
        ICraftingPatternDetails rootOnce = env.addPattern(new ProcessingPatternBuilder(root)
                .addPreciseInput(1, intermediate).addPreciseInput(1, lava).build());
        ICraftingPatternDetails rootTwice = env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(root, 2))
                .addPreciseInput(2, intermediate).addPreciseInput(1, lava).build());
        int available = 100 - missing;
        env.addStoredItem(SimulationEnv.mult(water, available));
        env.addStoredItem(SimulationEnv.mult(lava, 100));

        ImCraftingJob job = (ImCraftingJob) env.runIm(SimulationEnv.mult(root, 100));
        assertEquals(IntegerPlan.Status.INFEASIBLE, job.integerPlanForTest().status);
        assertEquals(missing, job.resolvedPlan().missing().getOrDefault(waterKey, 0L));
        PlanView plan = PlanView.of(job);
        assertTrue(plan.simulation());
        assertEquals(1, plan.missingItems().size());
        assertEquals(missing, plan.missingItems().getOrDefault(waterKey, 0L));
        Map<ICraftingPatternDetails, Long> times = plan.patternTimes();
        assertEquals(100, times.getOrDefault(makeIntermediate, 0L));
        assertEquals(100, times.getOrDefault(rootOnce, 0L) + 2 * times.getOrDefault(rootTwice, 0L));
        assertEquals(available + missing, plan.usedItems().getOrDefault(waterKey, 0L));
    }

    @Test
    public void twentyToEightyPercentShortagesMatchIntegerOracle() {
        for (int missing : new int[] { 20, 50, 80 }) {
            verifyShortage(missing);
        }
    }

    @Test
    public void nbtItemMapPreservesPayloadAndRejectsInvalidInput() {
        SnapshotPlanSupport.NbtItemMap map = new SnapshotPlanSupport.NbtItemMap();
        PlanSnapshot.StackRef first = ref("{z:1,a:{list:[\"first\",\"second\"],arr:[I;1,2]},payload:\"xxxx\"}");
        PlanSnapshot.StackRef same = ref("{z:1,a:{list:[\"first\",\"second\"],arr:[I;1,2]},payload:\"xxxx\"}");
        PlanSnapshot.StackRef changed = ref("{z:1,a:{list:[\"second\",\"first\"],arr:[I;1,2]},payload:\"xxxx\"}");
        NBTTagCompound firstTag = map.get(first);
        assertSame(firstTag, map.get(same));
        assertNotEquals(StableOrder.canonicalNbt(firstTag), StableOrder.canonicalNbt(map.get(changed)));
        assertEquals(2, map.size());
        assertEquals(1, map.hits);
        assertEquals(2, map.parses);
        assertThrows(IllegalArgumentException.class, () -> map.get(ref("{broken:")));
    }

    @Test
    public void snapshotRefRestoresOrdinaryNbtInsteadOfCapabilities() {
        Map<String, net.minecraft.item.Item> items = new java.util.HashMap<>();
        SnapshotPlanSupport.NbtItemMap map = new SnapshotPlanSupport.NbtItemMap();
        IAEItemStack water = SnapshotPlanSupport.toAe(ref("{Fluid:\"water\"}"), items, map);
        IAEItemStack lava = SnapshotPlanSupport.toAe(ref("{Fluid:\"lava\"}"), items, map);
        assertTrue(water.hasTagCompound());
        assertEquals("water", water.getDefinition().getTagCompound().getString("Fluid"));
        assertNotEquals(StableOrder.keyOf(water), StableOrder.keyOf(lava));
        assertEquals(StableOrder.canonicalNbt(map.get(ref("{Fluid:\"water\"}"))),
                StableOrder.canonicalNbt(water.getDefinition().getTagCompound()));
    }

    private static IAEItemStack tagged(net.minecraft.block.Block block, String fluid, boolean complex) {
        NBTTagCompound tag = new NBTTagCompound();
        NBTTagCompound fluidTag = new NBTTagCompound();
        fluidTag.setString("type", fluid);
        fluidTag.setInteger("amount", 1000);
        tag.setTag("fluid", fluidTag);
        tag.setIntArray("ids", new int[] { 1, 2, 3 });
        NBTTagList list = new NBTTagList();
        list.appendTag(new NBTTagString("first"));
        list.appendTag(new NBTTagString("second"));
        tag.setTag("list", list);
        if (complex) {
            NBTTagCompound nested = new NBTTagCompound();
            nested.setBoolean("cyclic", true);
            nested.setByteArray("bytes", new byte[] { 4, 3, 2, 1 });
            char[] payload = new char[4096];
            Arrays.fill(payload, 'x');
            nested.setString("payload", new String(payload));
            tag.setTag("nested", nested);
        }
        ItemStack definition = new ItemStack(block);
        definition.setTagCompound(tag);
        return AEItemStack.fromItemStack(definition);
    }

    private static PlanSnapshot.StackRef ref(String nbt) {
        PlanSnapshot.StackRef ref = new PlanSnapshot.StackRef();
        ref.id = "minecraft:paper";
        ref.count = 1;
        ref.nbt = nbt;
        return ref;
    }
}

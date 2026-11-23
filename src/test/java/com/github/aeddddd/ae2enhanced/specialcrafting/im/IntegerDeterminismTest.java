package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;

import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.NetworkPatternIndex;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

public class IntegerDeterminismTest {
    private static String solveDigest(Long permutationSeed) throws Exception {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack root = SimulationEnv.block(Blocks.STONE);
        IAEItemStack middle = SimulationEnv.block(Blocks.COBBLESTONE);
        IAEItemStack a = SimulationEnv.block(Blocks.DIRT);
        IAEItemStack b = SimulationEnv.block(Blocks.SAND);
        List<ICraftingPatternDetails> patterns = new ArrayList<>();
        patterns.add(new ProcessingPatternBuilder(root).addPreciseInput(1, middle).build());
        patterns.add(new ProcessingPatternBuilder(middle).addPreciseInput(1, a).withPriority(1).build());
        patterns.add(new ProcessingPatternBuilder(middle).addPreciseInput(1, b).withPriority(0).build());
        if (permutationSeed != null) {
            Collections.shuffle(patterns, new Random(permutationSeed));
        }
        for (ICraftingPatternDetails pattern : patterns) {
            env.addPattern(pattern);
        }
        List<IAEItemStack> stockKeys = new ArrayList<>();
        stockKeys.add(RecursiveCraftingHelper.canon(a));
        stockKeys.add(RecursiveCraftingHelper.canon(b));
        if (permutationSeed != null) {
            Collections.shuffle(stockKeys, new Random(permutationSeed + 1));
        }
        Map<IAEItemStack, BigInteger> stock = new LinkedHashMap<>();
        for (IAEItemStack key : stockKeys) {
            stock.put(key, BigInteger.valueOf(20));
        }
        IntegerPlan plan = IntegerCraftingPlanner.solve(NetworkPatternIndex.of(env.craftingGrid()), root,
                BigInteger.valueOf(50), stock, budget());
        StringBuilder digest = new StringBuilder(plan.status.toString()).append('|').append(plan.reason);
        List<String> executions = new ArrayList<>();
        for (IntegerPlan.Execution execution : plan.executions) {
            executions.add(StableOrder.signatureOf(execution.pattern) + execution.variantInputs + "="
                    + execution.count);
        }
        Collections.sort(executions);
        digest.append(executions).append("|missing=").append(plan.missing);
        if (plan.witness != null) {
            digest.append("|steps=");
            for (ScheduleWitness.Step step : plan.witness.steps) {
                digest.append(StableOrder.signatureOf(step.execution.pattern)).append(':').append(step.count)
                        .append(';');
            }
        }
        return digest.toString();
    }

    private static SearchBudget budget() {
        return new SearchBudget(20000, 200000, 1000000, System.nanoTime() + 10000000000L);
    }

    @Test
    public void repeatsAndInputPermutationsProduceSamePlanAndWitness() throws Exception {
        String expected = solveDigest(null);
        for (int repeat = 0; repeat < 4; repeat++) {
            assertEquals(expected, solveDigest(null));
        }
        assertEquals(expected, solveDigest(42L));
        assertEquals(expected, solveDigest(9876L));
    }

    @Test
    public void canonicalNbtRetainsTypesListsAndArrayContents() {
        NBTTagCompound first = new NBTTagCompound();
        first.setInteger("z", 7);
        first.setString("a", "x");
        NBTTagList list = new NBTTagList();
        list.appendTag(new NBTTagString("first"));
        list.appendTag(new NBTTagString("second"));
        first.setTag("list", list);
        first.setByteArray("array", new byte[] { 1, 2 });
        NBTTagCompound second = new NBTTagCompound();
        second.setByteArray("array", new byte[] { 1, 2 });
        second.setTag("list", list.copy());
        second.setString("a", "x");
        second.setInteger("z", 7);
        assertEquals(StableOrder.canonicalNbt(first), StableOrder.canonicalNbt(second));
        NBTTagCompound changed = second.copy();
        changed.setByteArray("array", new byte[] { 2, 1 });
        assertNotEquals(StableOrder.canonicalNbt(first), StableOrder.canonicalNbt(changed));
    }
}

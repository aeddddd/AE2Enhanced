package com.github.aeddddd.ae2enhanced.crafting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;


import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import appeng.api.config.Actionable;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.craftingapi.SeedSpace;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecipeMathematics;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;

import net.minecraft.init.Blocks;

public class CraftingSeedSpaceTest {
    @org.junit.jupiter.api.BeforeAll
    public static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    private static Map<IAEItemStack, Long> outputs(ICraftingPatternDetails pattern) {
        Map<IAEItemStack, Long> result = new LinkedHashMap<>();
        for (IAEItemStack output : pattern.getCondensedOutputs()) {
            if (output != null) {
                result.merge(RecursiveCraftingHelper.canon(output), output.getStackSize(), Long::sum);
            }
        }
        return result;
    }

    @Test
    public void firstExtractionInitializesSeedAndLaterCallsReduceInputs() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = SimulationEnv.block(Blocks.STONE);
        IAEItemStack b = SimulationEnv.block(Blocks.DIRT);
        ICraftingPatternDetails pattern = new ProcessingPatternBuilder(SimulationEnv.mult(a, 3))
                .addPreciseInput(1, a).addPreciseInput(2, b).build();
        AtomicInteger extractions = new AtomicInteger();
        IMEInventory<IAEItemStack> inventory = Mockito.mock(IMEInventory.class);
        Mockito.when(inventory.extractItems(any(), eq(Actionable.MODULATE), any())).thenAnswer(invocation -> {
            extractions.incrementAndGet();
            return ((IAEItemStack) invocation.getArgument(0)).copy();
        });
        CraftingCpuExecutionContext context = new CraftingCpuExecutionContext();
        Map<IAEItemStack, Long> inputs = RecipeMathematics.condensedInputs(pattern, Collections.emptyMap());
        Map<IAEItemStack, Long> outputs = outputs(pattern);

        assertTrue(context.seedSpaceForTest().ensureSeedsForTest(inventory, Mockito.mock(IActionSource.class), pattern,
                Collections.emptyMap(), inputs, outputs, Collections.emptyMap()));
        Map<IAEItemStack, Long> reduced = context.seedSpaceForTest().reducedInputsForTest(pattern, Collections.emptyMap(), inputs,
                outputs, Collections.emptyMap());
        assertEquals(1, reduced.size());
        assertEquals(2L, reduced.get(RecursiveCraftingHelper.canon(b)).longValue());
        assertTrue(context.seedSpaceForTest().contains(pattern, Collections.emptyMap(), a, 1));
        assertEquals(1, context.seedSpaceForTest().snapshot().size());
        assertTrue(context.seedSpaceForTest().ensureSeedsForTest(inventory, Mockito.mock(IActionSource.class), pattern,
                Collections.emptyMap(), inputs, outputs, Collections.emptyMap()));
        assertEquals(1, extractions.get());
    }

    @Test
    public void seedFailureRollsBackAndDifferentPatternsDoNotShareSeeds() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = SimulationEnv.block(Blocks.STONE);
        IAEItemStack b = SimulationEnv.block(Blocks.DIRT);
        ICraftingPatternDetails first = new ProcessingPatternBuilder(SimulationEnv.mult(a, 3))
                .addPreciseInput(1, a).addPreciseInput(2, b).build();
        ICraftingPatternDetails second = new ProcessingPatternBuilder(SimulationEnv.mult(a, 4))
                .addPreciseInput(1, a).addPreciseInput(2, b).build();
        SeedSpace space = new SeedSpace();
        IMEInventory<IAEItemStack> inventory = Mockito.mock(IMEInventory.class);
        Map<IAEItemStack, Long> inputs = RecipeMathematics.condensedInputs(first, Collections.emptyMap());
        Map<IAEItemStack, Long> outputs = outputs(first);
        Mockito.when(inventory.extractItems(any(), eq(Actionable.MODULATE), any()))
                .thenAnswer(invocation -> ((IAEItemStack) invocation.getArgument(0)).copy());
        assertTrue(space.ensureSeedsForTest(inventory, Mockito.mock(IActionSource.class), first, Collections.emptyMap(),
                inputs, outputs, Collections.emptyMap()));
        Map<IAEItemStack, Long> secondInputs = RecipeMathematics.condensedInputs(second, Collections.emptyMap());
        assertFalse(space.contains(second, Collections.emptyMap(), a, 1));
        assertEquals(inputs, space.reducedInputsForTest(second, Collections.emptyMap(), secondInputs, outputs(second),
                Collections.emptyMap()));

        SeedSpace incomplete = new SeedSpace();
        IMEInventory<IAEItemStack> empty = Mockito.mock(IMEInventory.class);
        Mockito.when(empty.extractItems(any(), eq(Actionable.MODULATE), any())).thenReturn(null);
        assertFalse(incomplete.ensureSeedsForTest(empty, Mockito.mock(IActionSource.class), first, Collections.emptyMap(),
                inputs, outputs, Collections.emptyMap()));
        assertTrue(incomplete.snapshot().isEmpty());
        assertEquals(inputs, incomplete.reducedInputsForTest(first, Collections.emptyMap(), inputs, outputs,
                Collections.emptyMap()));
    }

    @Test
    public void partialSeedSetIsRolledBackAtomically() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = SimulationEnv.block(Blocks.STONE);
        IAEItemStack b = SimulationEnv.block(Blocks.DIRT);
        ICraftingPatternDetails pattern = new ProcessingPatternBuilder(SimulationEnv.mult(a, 3),
                SimulationEnv.mult(b, 3)).addPreciseInput(1, a).addPreciseInput(1, b).build();
        SeedSpace space = new SeedSpace();
        IMEInventory<IAEItemStack> inventory = Mockito.mock(IMEInventory.class);
        AtomicInteger calls = new AtomicInteger();
        Mockito.when(inventory.extractItems(any(), eq(Actionable.MODULATE), any())).thenAnswer(invocation -> {
            if (calls.getAndIncrement() == 0) {
                return ((IAEItemStack) invocation.getArgument(0)).copy();
            }
            return null;
        });
        Map<IAEItemStack, Long> inputs = RecipeMathematics.condensedInputs(pattern, Collections.emptyMap());
        assertFalse(space.ensureSeedsForTest(inventory, Mockito.mock(IActionSource.class), pattern, Collections.emptyMap(),
                inputs, outputs(pattern), Collections.emptyMap()));
        assertTrue(space.snapshot().isEmpty());
        Mockito.verify(inventory).injectItems(any(), eq(Actionable.MODULATE), any());
    }

    @Test
    public void rejectedSeedRollbackFailsClosed() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = SimulationEnv.block(Blocks.STONE);
        IAEItemStack b = SimulationEnv.block(Blocks.DIRT);
        ICraftingPatternDetails pattern = new ProcessingPatternBuilder(SimulationEnv.mult(a, 3),
                SimulationEnv.mult(b, 3)).addPreciseInput(1, a).addPreciseInput(1, b).build();
        SeedSpace space = new SeedSpace();
        IMEInventory<IAEItemStack> inventory = Mockito.mock(IMEInventory.class);
        AtomicInteger calls = new AtomicInteger();
        Mockito.when(inventory.extractItems(any(), eq(Actionable.MODULATE), any())).thenAnswer(invocation -> {
            if (calls.getAndIncrement() == 0) {
                return ((IAEItemStack) invocation.getArgument(0)).copy();
            }
            return null;
        });
        Mockito.when(inventory.injectItems(any(), eq(Actionable.MODULATE), any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
        Map<IAEItemStack, Long> inputs = RecipeMathematics.condensedInputs(pattern, Collections.emptyMap());
        Map<IAEItemStack, Long> outputs = outputs(pattern);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> space.ensureSeedsForTest(inventory, Mockito.mock(IActionSource.class), pattern,
                        Collections.emptyMap(), inputs, outputs, Collections.emptyMap()));
        assertTrue(space.isFailedForTest());
        assertTrue(space.snapshot().isEmpty());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> space.reducedInputsForTest(pattern, Collections.emptyMap(), inputs, outputs, Collections.emptyMap()));
    }
}

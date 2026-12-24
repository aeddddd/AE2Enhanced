package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.storage.IMEInventory;
import appeng.api.networking.crafting.ICraftingMedium;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.util.IConfigManager;
import appeng.container.ContainerNull;
import appeng.crafting.MECraftingInventory;
import appeng.helpers.DualityInterface;
import com.github.aeddddd.ae2enhanced.crafting.smartpattern.SmartPatternSubDetails;
import com.github.aeddddd.ae2enhanced.crafting.smartpattern.SmartRecipe;
import com.github.aeddddd.ae2enhanced.config.AE2EnhancedConfig;
import com.github.aeddddd.ae2enhanced.config.ServerConfig;
import com.github.aeddddd.ae2enhanced.runtime.RuntimeScopes;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AggregateDispatchTest {
    private final CraftingCpuExecutionContext context = new CraftingCpuExecutionContext();
    private final List<Integer> offers = new ArrayList<>();
    private ISpecialCpuAccess access;
    private DualityInterface medium;
    private ICraftingPatternDetails pattern;
    private IAEItemStack ingredient, product, jar;
    private long pending;
    private IEnergyGrid energy;

    @BeforeEach
    void init() {
        AE2TestBootstrap.boot();
        access = mock(ISpecialCpuAccess.class);
        ingredient = SimulationEnv.block(Blocks.STONE);
        product = SimulationEnv.block(Blocks.DIRT);
        jar = SimulationEnv.block(Blocks.GLASS);
        pattern = new SmartPatternSubDetails(ItemStack.EMPTY, new SmartRecipe(new IAEItemStack[]{ingredient},
                new IAEItemStack[]{product}, false, Collections.singletonMap(jar, 2L)));
        Object task = new Object();
        when(access.ae2e$tasks()).thenReturn(Collections.singletonMap(pattern, task));
        when(access.ae2e$taskValue(task)).thenAnswer(inv -> pending);
        doAnswer(inv -> { pending = inv.getArgument(1); return null; }).when(access).ae2e$setTaskValue(eq(task), anyLong());
        when(access.ae2e$remainingOperations()).thenReturn(99);
        medium = mock(DualityInterface.class);
        when(medium.getConfigManager()).thenReturn(mock(IConfigManager.class));
    }

    private boolean offer(int sets, int capacity) {
        pending = sets;
        MECraftingInventory inventory = new MECraftingInventory();
        IAEItemStack supply = SimulationEnv.mult(ingredient, sets);
        inventory.injectItems(supply.copy(), Actionable.MODULATE, null);
        IAEItemStack first = inventory.extractItems(ingredient.copy(), Actionable.MODULATE, null);
        InventoryCrafting table = new InventoryCrafting(new ContainerNull(), 3, 3);
        table.setInventorySlotContents(0, first.createItemStack());
        when(access.ae2e$inventory()).thenReturn(inventory);
        MECraftingInventory waiting = new MECraftingInventory();
        when(access.ae2e$waitingFor()).thenReturn(waiting.getItemList());
        AggregateCraftingService.PushCall push = (target, details, input) -> {
            int count = input.getStackInSlot(0).getCount();
            offers.add(count);
            return count <= capacity;
        };
        boolean ok = AggregateCraftingService.dispatch(new CraftingCpuAdapter(access, context), false,
                medium, pattern, table, energy, grid -> false, push, push, push);
        long sent = ok ? offers.get(offers.size() - 1) : 0;
        IAEItemStack left = inventory.extractItems(supply, Actionable.SIMULATE, null);
        assertEquals(sets - Math.max(sent, 1), left == null ? 0 : left.getStackSize());
        assertEquals(sets - Math.max(0, sent - 1), pending);
        assertEquals(1, table.getStackInSlot(0).getCount());
        assertEquals(1, ingredient.getStackSize());
        IAEItemStack returned = waiting.getItemList().findPrecise(jar);
        IAEItemStack extra = waiting.getItemList().findPrecise(product);
        assertEquals(2 * sent, returned == null ? 0 : returned.getStackSize());
        assertEquals(Math.max(0, sent - 1), extra == null ? 0 : extra.getStackSize());
        return ok;
    }

    @Test
    void firstSetAlreadyInTableCountsAndOnlyExtrasAreDebited() {
        for (int n : new int[]{1, 2, 3, 8, 20}) assertTrue(offer(n, n));
        assertEquals(Arrays.asList(1, 2, 3, 8, 20), offers);
    }

    @Test
    void rejectionRefundsExtrasAndSingleSuccessAllowsRecovery() {
        for (int i = 0; i < 4; i++) assertFalse(offer(20, 1));
        for (int i = 0; i < 3; i++) assertTrue(offer(20, 20));
        assertEquals(Arrays.asList(20, 10, 5, 2, 1, 2, 4), offers);
    }

    @Test
    void availablePowerPaysOnlyForAcceptedExtras() {
        energy = mock(IEnergyGrid.class);
        when(energy.extractAEPower(7, Actionable.SIMULATE, PowerMultiplier.CONFIG)).thenReturn(2.0);
        when(energy.extractAEPower(2, Actionable.MODULATE, PowerMultiplier.CONFIG)).thenReturn(2.0);
        assertTrue(offer(8, 3));
        assertFalse(offer(8, 1));
        assertEquals(Arrays.asList(3, 3), offers);
        verify(energy, times(2)).extractAEPower(2, Actionable.MODULATE, PowerMultiplier.CONFIG);
        verify(energy).injectPower(PowerMultiplier.CONFIG.multiply(2), Actionable.MODULATE);
    }

    @Test
    void shortPowerExtractionRefundsTheDebitAndOnlyPushesThePrepaidSet() {
        energy = mock(IEnergyGrid.class);
        when(energy.extractAEPower(7, Actionable.SIMULATE, PowerMultiplier.CONFIG)).thenReturn(7.0);
        when(energy.extractAEPower(7, Actionable.MODULATE, PowerMultiplier.CONFIG)).thenReturn(1.5);
        assertTrue(offer(8, 8));
        assertEquals(Collections.singletonList(1), offers);
        verify(energy).injectPower(PowerMultiplier.CONFIG.multiply(1.5), Actionable.MODULATE);
    }

    @Test
    @SuppressWarnings("unchecked")
    void shortExtractionRefundsWhatWasActuallyTakenAndSendsTheFirstSet() {
        pending = 8;
        IMEInventory<IAEItemStack> inventory = mock(IMEInventory.class);
        when(access.ae2e$inventory()).thenReturn(inventory);
        IAEItemStack partial = SimulationEnv.mult(ingredient, 3);
        when(inventory.extractItems(any(), eq(Actionable.SIMULATE), any())).thenReturn(SimulationEnv.mult(ingredient, 7));
        when(inventory.extractItems(any(), eq(Actionable.MODULATE), any())).thenReturn(partial);
        InventoryCrafting table = new InventoryCrafting(new ContainerNull(), 3, 3);
        table.setInventorySlotContents(0, ingredient.createItemStack());
        MECraftingInventory waiting = new MECraftingInventory();
        when(access.ae2e$waitingFor()).thenReturn(waiting.getItemList());
        AggregateCraftingService.PushCall unexpected = (target, details, input) -> fail("未走短取回退");
        assertTrue(AggregateCraftingService.dispatch(new CraftingCpuAdapter(access, context), false,
                medium, pattern, table, null, null, unexpected, (m, d, input) -> input == table, unexpected));
        verify(inventory).injectItems(same(partial), eq(Actionable.MODULATE), any());
        assertEquals(8, pending);
        assertEquals(2, waiting.getItemList().findPrecise(jar).getStackSize());
    }

    @Test
    void virtualBatchOnlyAddsReturnsForTheExtraSets() {
        pending = 5;
        VirtualBatchCraftingHandler handler = mock(VirtualBatchCraftingHandler.class);
        when(handler.getLastVirtualBatchSize()).thenReturn(3L);
        MECraftingInventory waiting = new MECraftingInventory();
        when(access.ae2e$waitingFor()).thenReturn(waiting.getItemList());
        CraftingCpuAdapter cpu = new CraftingCpuAdapter(access, context);
        assertTrue(VirtualBatchCraftingService.dispatch(cpu, handler, pattern, () -> {
            AggregateCraftingService.expectProcessingReturns(cpu, pattern, 1);
            return true;
        }));
        assertEquals(3, pending);
        assertEquals(6L, waiting.getItemList().findPrecise(jar).getStackSize());
        assertEquals(2L, waiting.getItemList().findPrecise(product).getStackSize());
        ICraftingPatternDetails large = new SmartPatternSubDetails(ItemStack.EMPTY, new SmartRecipe(
                new IAEItemStack[]{ingredient}, new IAEItemStack[]{product}, false,
                Collections.singletonMap(jar, Long.MAX_VALUE / 2 + 1)));
        Object progress = access.ae2e$tasks().get(pattern);
        when(access.ae2e$tasks()).thenReturn(Collections.singletonMap(large, progress));
        assertFalse(VirtualBatchCraftingService.dispatch(cpu, handler, large, () -> false));
        verify(handler).setNextVirtualBatchLimit(1L);
        assertEquals(3, pending);
    }

    @Test
    void secondMediumCannotSpendTheSameRoundQuota() {
        ICraftingPatternDetails refill = new SmartPatternSubDetails(ItemStack.EMPTY, new SmartRecipe(
                new IAEItemStack[]{jar}, new IAEItemStack[]{ingredient}, false));
        Map<ICraftingPatternDetails, Long> counts = new LinkedHashMap<>();
        counts.put(pattern, 8L);
        counts.put(refill, 8L);
        context.specialMarked(true);
        context.specialTotals(counts);
        context.remainingSnapshot(counts);
        when(access.ae2e$finalOutput()).thenReturn(product);
        assertTrue(offer(8, 8));
        assertEquals(Collections.singletonList(1), offers);
        AggregateCraftingService.PushCall unexpected = (target, details, input) -> fail("重复发配");
        assertFalse(AggregateCraftingService.dispatch(new CraftingCpuAdapter(access, context), false,
                mock(DualityInterface.class), pattern, new InventoryCrafting(new ContainerNull(), 3, 3),
                null, null, unexpected, unexpected, unexpected));
    }

    @Test
    void virtualDispatchUsesTheRemainingQuotaAndCountsOnlyAcceptedSetsInBothModes() {
        String mode = AE2EnhancedConfig.server.cpu.dispatchMode;
        try {
            RuntimeScopes.startServer();
            for (String dispatch : Arrays.asList("BATCHED", "VANILLA")) {
                AE2EnhancedConfig.server.cpu.dispatchMode = dispatch;
                ServerConfig.publish();
                for (boolean outerVirtual : new boolean[]{true, false}) checkVirtualQuota(outerVirtual);
            }
        } finally {
            AE2EnhancedConfig.server.cpu.dispatchMode = mode;
            RuntimeScopes.currentServer().ifPresent(scope -> {
                scope.close();
                RuntimeScopes.releaseServer();
            });
        }
    }

    private void checkVirtualQuota(boolean outerVirtual) {
        pending = 12;
        ICraftingPatternDetails refill = new SmartPatternSubDetails(ItemStack.EMPTY, new SmartRecipe(
                new IAEItemStack[]{jar}, new IAEItemStack[]{ingredient}, false));
        Map<ICraftingPatternDetails, Long> counts = new LinkedHashMap<>();
        counts.put(pattern, 12L);
        counts.put(refill, 4L);
        context.beginExecute();
        context.specialMarked(true);
        context.specialTotals(counts);
        context.remainingSnapshot(counts);
        when(access.ae2e$finalOutput()).thenReturn(product);
        MECraftingInventory waiting = new MECraftingInventory();
        when(access.ae2e$waitingFor()).thenReturn(waiting.getItemList());
        CraftingCpuAdapter cpu = new CraftingCpuAdapter(access, context);
        VirtualBatchCraftingHandler handler = mock(VirtualBatchCraftingHandler.class);
        ICraftingMedium target = mock(ICraftingMedium.class);
        InventoryCrafting table = new InventoryCrafting(new ContainerNull(), 3, 3);
        long[] limit = {0};
        doAnswer(inv -> { limit[0] = inv.getArgument(0); return null; }).when(handler).setNextVirtualBatchLimit(anyLong());
        when(handler.getLastVirtualBatchSize()).thenAnswer(inv -> Math.min(2, limit[0]));
        List<Long> sent = new ArrayList<>();
        AggregateCraftingService.PushCall offer = (m, d, input) -> { sent.add(limit[0]); return sent.size() > 1; };
        AggregateCraftingService.PushCall wrapped = (m, d, input) -> VirtualBatchCraftingService.dispatch(cpu,
                handler, d, () -> offer.call(m, d, input));
        VirtualBatchCraftingService.PushCall push = outerVirtual
                ? () -> VirtualBatchCraftingService.dispatch(cpu, handler, pattern, () -> AggregateCraftingService
                        .dispatch(cpu, false, target, pattern, table, null, null, offer, offer, offer))
                : () -> AggregateCraftingService.dispatch(cpu, false, target, pattern, table, null, null, wrapped, wrapped, wrapped);
        assertFalse(push.call());
        assertNull(waiting.getItemList().findPrecise(jar));
        assertTrue(push.call());
        assertEquals(2L, context.quotaPushedThisTick().get(pattern).longValue());
        assertTrue(push.call());
        assertFalse(push.call());
        assertEquals(Arrays.asList(3L, 3L, 1L), sent);
        assertEquals(3L, context.quotaPushedThisTick().get(pattern).longValue());
        assertEquals(6L, waiting.getItemList().findPrecise(jar).getStackSize());
        assertEquals(11L, pending);
    }

    @Test
    void repeatedTwoSetRejectionsBackOff() {
        for (int i = 0; i < 8; i++) offer(2, 1);
        assertEquals(Arrays.asList(2, 1, 2, 1, 1, 2, 1, 1), offers);
    }
}

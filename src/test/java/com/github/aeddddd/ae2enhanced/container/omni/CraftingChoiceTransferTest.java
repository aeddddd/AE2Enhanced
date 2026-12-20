package com.github.aeddddd.ae2enhanced.container.omni;

import com.github.aeddddd.ae2enhanced.storage.OmniTerminalInventory;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class CraftingChoiceTransferTest {
    private final InventoryBasic bag = new InventoryBasic("bag", false, 5);
    private final OmniTerminalInventory grid = new OmniTerminalInventory(9);
    private final Map<Integer, List<ItemStack>> choices = new TreeMap<>();
    private final int[] stock = new int[6];
    private final CraftingChoiceTransfer transfer = new CraftingChoiceTransfer(bag, 4,
            stack -> stock[stack.getMetadata()], stack -> {
                int meta = stack.getMetadata();
                assertTrue(stock[meta] >= stack.getCount());
                stock[meta] -= stack.getCount();
                return stack;
            }, stack -> stock[stack.getMetadata()] += stack.getCount());

    @BeforeAll
    static void boot() { AE2TestBootstrap.boot(); }

    private static ItemStack planks(int meta) { return new ItemStack(Blocks.PLANKS, 1, meta); }

    @Test
    void prefersNetworkEvenWhenBagHasDisplayedStackAndReturnsPreviousGrid() {
        grid.setStackInSlot(8, planks(3));
        choices.put(0, Arrays.asList(planks(0), planks(2), planks(3)));
        bag.setInventorySlotContents(1, planks(0));
        stock[2] = 1;
        transfer.replace(grid, choices);
        assertEquals(2, grid.getStackInSlot(0).getMetadata());
        assertTrue(grid.getStackInSlot(8).isEmpty());
        assertEquals(1, bag.getStackInSlot(1).getCount());
        assertEquals(0, stock[2]);
        assertEquals(1, stock[3]);
        stock[0] = 1;
        transfer.replace(grid, choices);
        assertEquals(0, grid.getStackInSlot(0).getMetadata());
        assertEquals(1, stock[2]);
    }

    @Test
    void maximizesFilledSlotsBeforeTakingPreferredStackAndNeverReusesStock() {
        stock[0] = 1;
        stock[1] = 1;
        bag.setInventorySlotContents(0, planks(2));
        choices.put(0, Arrays.asList(planks(0), planks(1)));
        choices.put(1, Arrays.asList(planks(1), planks(2)));
        choices.put(3, Collections.singletonList(planks(0)));
        choices.put(5, Collections.singletonList(planks(4)));
        transfer.replace(grid, choices);
        assertEquals(1, grid.getStackInSlot(0).getMetadata());
        assertEquals(2, grid.getStackInSlot(1).getMetadata());
        assertTrue(ItemStack.areItemStacksEqual(planks(0), grid.getStackInSlot(3)));
        assertTrue(grid.getStackInSlot(5).isEmpty());
        assertEquals(0, stock[0] + stock[1]);
        assertTrue(bag.isEmpty());
    }

    @Test
    void splitStackUsesOnlyExactBagMatchesAndSkipsTheLockedTerminal() {
        ItemStack wanted = new ItemStack(Items.STICK, 3).setStackDisplayName("A");
        choices.put(2, Collections.singletonList(wanted));
        bag.setInventorySlotContents(0, new ItemStack(Items.STICK).setStackDisplayName("B"));
        bag.setInventorySlotContents(1, new ItemStack(Items.STICK).setStackDisplayName("A"));
        bag.setInventorySlotContents(4, wanted.copy());
        stock[0] = 1;
        transfer.replace(grid, choices);
        assertTrue(grid.getStackInSlot(2).isEmpty());
        assertEquals(1, stock[0]);
        bag.setInventorySlotContents(2, new ItemStack(Items.STICK).setStackDisplayName("A"));
        transfer.replace(grid, choices);
        assertTrue(ItemStack.areItemStacksEqual(wanted, grid.getStackInSlot(2)));
        assertEquals(0, stock[0]);
        assertEquals(3, bag.getStackInSlot(4).getCount());
        assertEquals("B", bag.getStackInSlot(0).getDisplayName());
        assertTrue(bag.getStackInSlot(1).isEmpty() && bag.getStackInSlot(2).isEmpty());
    }

    @Test
    void shortExtractionRefundsOnlyTheActualAmount() {
        List<ItemStack> refunds = new ArrayList<>();
        choices.put(0, Collections.singletonList(new ItemStack(Items.STICK, 3)));
        new CraftingChoiceTransfer(bag, -1, request -> 3, request -> new ItemStack(Items.STICK, 2),
                refunds::add).replace(grid, choices);
        assertTrue(grid.getStackInSlot(0).isEmpty());
        assertEquals(1, refunds.size());
        assertEquals(2, refunds.get(0).getCount());
    }
}

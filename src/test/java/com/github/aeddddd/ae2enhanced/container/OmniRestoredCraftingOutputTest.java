package com.github.aeddddd.ae2enhanced.container;

import appeng.container.slot.SlotCraftingTerm;
import appeng.container.slot.SlotRestrictedInput;
import appeng.items.misc.ItemEncodedPattern;
import appeng.tile.inventory.AppEngInternalInventory;
import com.github.aeddddd.ae2enhanced.storage.OmniTerminalInventory;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.world.World;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OmniRestoredCraftingOutputTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    private static void set(ContainerOmniTerm container, String name, Object value) throws Exception {
        Field field = ContainerOmniTerm.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(container, value);
    }

    @Test
    void realChoicesUseBackpackAlternativesAndRecomputeOutputWithoutChangingEncoding() throws Exception {
        ContainerOmniTerm container = mock(ContainerOmniTerm.class, CALLS_REAL_METHODS);
        EntityPlayer player = mock(EntityPlayer.class);
        player.world = mock(World.class);
        InventoryPlayer bag = new InventoryPlayer(player);
        bag.setInventorySlotContents(1, new ItemStack(Blocks.PLANKS, 2, 2));
        doReturn(bag).when(container).getPlayerInv();
        doReturn(null).when(container).getCellInventory();
        doReturn(null).when(container).getNetworkNode();
        doReturn(null).when(container).getPowerSource();
        doNothing().when(container).detectAndSendChanges();
        OmniTerminalInventory grid = new OmniTerminalInventory(9);
        AppEngInternalInventory output = new AppEngInternalInventory(container, 1);
        set(container, "craftingInv", grid);
        set(container, "craftingOutput", output);
        set(container, "craftOutputSlot", mock(SlotCraftingTerm.class));
        container.patternCraftingInv = new OmniTerminalInventory(81);
        container.patternCraftingInv.setStackInSlot(0, new ItemStack(Items.APPLE));
        Map<Integer, List<ItemStack>> choices = new LinkedHashMap<>();
        choices.put(0, Arrays.asList(new ItemStack(Blocks.PLANKS), new ItemStack(Blocks.PLANKS, 1, 2)));
        choices.put(3, choices.get(0));
        container.loadCraftingChoices(choices);
        assertThat(bag.getStackInSlot(1).isEmpty()).isTrue();
        assertThat(grid.getStackInSlot(0).getMetadata()).isEqualTo(2);
        assertThat(grid.getStackInSlot(3).getMetadata()).isEqualTo(2);
        assertThat(output.getStackInSlot(0).getItem()).isEqualTo(Items.STICK);
        assertThat(output.getStackInSlot(0).getCount()).isEqualTo(4);
        assertThat(container.patternCraftingInv.getStackInSlot(0).getItem()).isEqualTo(Items.APPLE);
        verify(container).detectAndSendChanges();
    }

    @Test
    void restoredGridsRecomputeBothCraftingOutputs() throws Exception {
        ContainerOmniTerm container = mock(ContainerOmniTerm.class, CALLS_REAL_METHODS);
        InventoryPlayer playerInv = mock(InventoryPlayer.class);
        EntityPlayer player = mock(EntityPlayer.class);
        World world = mock(World.class);
        player.world = world;
        playerInv.player = player;
        doReturn(playerInv).when(container).getPlayerInv();

        OmniTerminalInventory craftingInv = new OmniTerminalInventory(9);
        craftingInv.setStackInSlot(0, new ItemStack(Blocks.PLANKS, 1));
        craftingInv.setStackInSlot(3, new ItemStack(Blocks.PLANKS, 1));
        AppEngInternalInventory craftingOutput = new AppEngInternalInventory(container, 1);
        SlotCraftingTerm craftOutputSlot = mock(SlotCraftingTerm.class);

        OmniTerminalInventory patternInv = new OmniTerminalInventory(81);
        patternInv.setStackInSlot(0, new ItemStack(Blocks.PLANKS, 3));
        patternInv.setStackInSlot(3, new ItemStack(Blocks.PLANKS, 2));
        AppEngInternalInventory patternOut = new AppEngInternalInventory(null, 1);

        IRecipe recipe = mock(IRecipe.class);
        when(recipe.matches(any(InventoryCrafting.class), any(World.class))).thenReturn(true);
        when(recipe.getCraftingResult(any(InventoryCrafting.class))).thenReturn(new ItemStack(Items.STICK, 4));
        IRecipe patternRecipe = mock(IRecipe.class);
        when(patternRecipe.matches(any(InventoryCrafting.class), any(World.class))).thenReturn(true);
        when(patternRecipe.getCraftingResult(any(InventoryCrafting.class)))
                .thenReturn(new ItemStack(Items.STICK, 8));

        set(container, "craftingInv", craftingInv);
        set(container, "craftingOutput", craftingOutput);
        set(container, "craftOutputSlot", craftOutputSlot);
        set(container, "currentRecipe", recipe);
        set(container, "patternCraftingInv", patternInv);
        set(container, "cOut", patternOut);
        set(container, "currentPatternRecipe", patternRecipe);
        set(container, "patternCraftMode", true);

        container.refreshRestoredCraftingOutputs();

        verify(craftOutputSlot).putStack(any(ItemStack.class));
        assertThat(craftingOutput.getStackInSlot(0).getItem()).isEqualTo(Items.STICK);
        assertThat(craftingOutput.getStackInSlot(0).getCount()).isEqualTo(4);
        assertThat(patternOut.getStackInSlot(0).getItem()).isEqualTo(Items.STICK);
        assertThat(patternOut.getStackInSlot(0).getCount()).isEqualTo(8);
        assertThat(patternInv.getStackInSlot(0).getCount()).isEqualTo(1);
        assertThat(patternInv.getStackInSlot(3).getCount()).isEqualTo(1);

        SlotRestrictedInput outputSlot = mock(SlotRestrictedInput.class);
        ItemStack encoded = new ItemStack(new ItemEncodedPattern());
        when(outputSlot.getStack()).thenReturn(encoded);
        when(player.isSneaking()).thenReturn(true);
        set(container, "patternSlotOUT", outputSlot);
        doNothing().when(container).detectAndSendChanges();
        container.encode();
        verify(outputSlot).putStack(encoded);
        assertThat(encoded.getTagCompound().getBoolean("crafting")).isTrue();
        assertThat(encoded.getTagCompound().getTagList("in", 10).tagCount()).isEqualTo(9);
        assertThat(encoded.getTagCompound().getTagList("out", 10).tagCount()).isEqualTo(1);
    }
}

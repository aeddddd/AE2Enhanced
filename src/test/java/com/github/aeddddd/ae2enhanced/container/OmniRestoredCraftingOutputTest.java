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

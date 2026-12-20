package com.github.aeddddd.ae2enhanced.integration.jei;

import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import mezz.jei.api.gui.IGuiIngredient;
import mezz.jei.api.gui.IGuiItemStackGroup;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.gui.ingredients.GuiIngredient;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.Test;

import java.awt.Rectangle;
import java.util.Arrays;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** JEI [+] 的目标选择：Ctrl = 直接合成/侧边存储，直接点击 = 编码。 */
class OmniTermRecipeTransferHandlerTest {

    @Test
    void plainClickEncodes() {
        assertEquals(1, OmniTermRecipeTransferHandler.resolveMode(false, false, true, true, true));
        assertEquals(1, OmniTermRecipeTransferHandler.resolveMode(false, false, false, true, true));
    }

    @Test
    void ctrlCraftsOrPullsToStorage() {
        assertEquals(2, OmniTermRecipeTransferHandler.resolveMode(true, false, true, true, true));
        assertEquals(2, OmniTermRecipeTransferHandler.resolveMode(true, false, false, true, true));
    }

    @Test
    void altKeepsLegacyCraftingOnlyEntry() {
        assertEquals(2, OmniTermRecipeTransferHandler.resolveMode(false, true, true, true, true));
        assertEquals(2, OmniTermRecipeTransferHandler.resolveMode(false, true, false, true, true));
    }

    @Test
    void productionModeStillFallsBackToTheVisibleWorkspace() {
        assertEquals(1, OmniTermRecipeTransferHandler.resolveMode(true, false, true, true, false));
        assertEquals(2, OmniTermRecipeTransferHandler.resolveMode(false, false, true, false, true));
    }

    @Test
    void craftingCategoryDetectionCoversModdedCraftingPages() {
        assertTrue(OmniTermRecipeTransferHandler.isCraftingCategory("minecraft.crafting"));
        assertTrue(OmniTermRecipeTransferHandler.isCraftingCategory("craftingstation.crafting"));
        assertTrue(OmniTermRecipeTransferHandler.isCraftingCategory("jei.ec.table_crafting_3x3"));
        assertFalse(OmniTermRecipeTransferHandler.isCraftingCategory("minecraft.fuel"));
        assertFalse(OmniTermRecipeTransferHandler.isCraftingCategory("some.uncrafting"));
    }

    @Test
    void shapedGridUsesGuiCoordinatesInsteadOfSequentialKeys() {
        IRecipeLayout layout = mock(IRecipeLayout.class);
        IGuiItemStackGroup group = mock(IGuiItemStackGroup.class);
        when(layout.getItemStacks()).thenReturn(group);
        Map<Integer, IGuiIngredient<ItemStack>> ingredients = new HashMap<>();
        int[][] positions = {{0, 0}, {18, 0}, {0, 18}, {18, 18}, {0, 36}, {18, 36}};
        for (int index = 0; index < positions.length; index++) {
            ingredients.put(index + 1, ingredient(positions[index][0], positions[index][1]));
        }
        doReturn(ingredients).when(group).getGuiIngredients();

        OmniTermRecipeTransferHandler.GridInputs mapped =
                OmniTermRecipeTransferHandler.mapInputsByPosition(layout, true, 3);
        assertNotNull(mapped);
        assertEquals(3, mapped.gridSize);
        assertEquals(6, mapped.inputs.size());
        for (int slot : new int[] {0, 1, 3, 4, 6, 7}) {
            assertTrue(mapped.inputs.containsKey(slot), "缺少槽位 " + slot);
        }
    }

    @Test
    void positionedChoicesKeepDisplayedFirstAndPreserveTheCompleteSlotList() {
        AE2TestBootstrap.boot();
        IRecipeLayout layout = mock(IRecipeLayout.class);
        IGuiItemStackGroup group = mock(IGuiItemStackGroup.class);
        when(layout.getItemStacks()).thenReturn(group);
        Map<Integer, IGuiIngredient<ItemStack>> ingredients = new HashMap<>();
        ItemStack oak = new ItemStack(Blocks.PLANKS);
        ItemStack birch = new ItemStack(Blocks.PLANKS, 1, 2);
        GuiIngredient<ItemStack> top = ingredient(18, 0);
        GuiIngredient<ItemStack> bottom = ingredient(18, 18);
        when(top.getDisplayedIngredient()).thenReturn(oak);
        when(bottom.getDisplayedIngredient()).thenReturn(birch);
        when(bottom.getAllIngredients()).thenReturn(Arrays.asList(ItemStack.EMPTY, oak, birch, oak.copy()));
        ingredients.put(1, top);
        ingredients.put(2, bottom);
        doReturn(ingredients).when(group).getGuiIngredients();
        OmniTermRecipeTransferHandler.GridInputs mapped = OmniTermRecipeTransferHandler.mapInputsByPosition(layout, true, 3);
        Map<Integer, List<ItemStack>> choices = OmniTermRecipeTransferHandler.craftingChoices(mapped.inputs, mapped.sources);
        assertEquals(1, choices.get(0).size());
        assertEquals(2, choices.get(3).size());
        assertEquals(2, choices.get(3).get(0).getMetadata());
        assertEquals(0, choices.get(3).get(1).getMetadata());
        assertEquals(2, mapped.inputs.get(3).getMetadata());
    }

    @Test
    void nonRectangularLayoutFallsBackToKeys() {
        IRecipeLayout layout = mock(IRecipeLayout.class);
        IGuiItemStackGroup group = mock(IGuiItemStackGroup.class);
        when(layout.getItemStacks()).thenReturn(group);
        Map<Integer, IGuiIngredient<ItemStack>> ingredients = new HashMap<>();
        ingredients.put(1, ingredient(0, 0));
        ingredients.put(2, ingredient(18, 0));
        ingredients.put(3, ingredient(36, 18));
        doReturn(ingredients).when(group).getGuiIngredients();

        assertNull(OmniTermRecipeTransferHandler.mapInputsByPosition(layout, true, 3));
    }

    @SuppressWarnings("unchecked")
    private static GuiIngredient<ItemStack> ingredient(int x, int y) {
        ItemStack stack = mock(ItemStack.class);
        when(stack.isEmpty()).thenReturn(false);
        when(stack.copy()).thenReturn(stack);
        GuiIngredient<ItemStack> ingredient = mock(GuiIngredient.class);
        when(ingredient.isInput()).thenReturn(true);
        when(ingredient.getDisplayedIngredient()).thenReturn(stack);
        when(ingredient.getRect()).thenReturn(new Rectangle(x, y, 18, 18));
        return ingredient;
    }
}

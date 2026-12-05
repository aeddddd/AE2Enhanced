package com.github.aeddddd.ae2enhanced.craftingapi;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.container.ContainerNull;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.util.NonNullList;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 返还表的中性读取口：ReturnsProvider → PatternHelper 的 getRemainingItems →
 * ae2fc 流体样板的 remainingInputs 反射。计划与执行侧共用，避免各自复制口径。
 */
public final class PatternReturns {

    private PatternReturns() {
    }

    public static Map<IAEItemStack, Long> perCraft(ICraftingPatternDetails pattern) {
        if (pattern == null) {
            return Collections.emptyMap();
        }
        if (pattern instanceof ReturnsProvider) {
            Map<IAEItemStack, Long> provided = ((ReturnsProvider) pattern).returnsPerCraft();
            return provided == null ? Collections.emptyMap() : provided;
        }
        Map<IAEItemStack, Long> helper = fromPatternHelper(pattern);
        if (!helper.isEmpty()) {
            return helper;
        }
        return fromAe2fc(pattern);
    }

    private static Map<IAEItemStack, Long> fromPatternHelper(ICraftingPatternDetails pattern) {
        if (!(pattern instanceof PatternHelperAccess)) {
            return Collections.emptyMap();
        }
        PatternHelperAccess access = (PatternHelperAccess) pattern;
        IRecipe recipe = access.ae2enhanced$standardRecipe();
        InventoryCrafting template = access.ae2enhanced$craftingTemplate();
        if (recipe == null || template == null) {
            return Collections.emptyMap();
        }
        InventoryCrafting copy = new InventoryCrafting(new ContainerNull(), 3, 3);
        for (int i = 0; i < template.getSizeInventory() && i < copy.getSizeInventory(); i++) {
            ItemStack stack = template.getStackInSlot(i);
            copy.setInventorySlotContents(i, stack.isEmpty() ? ItemStack.EMPTY : stack.copy());
        }
        NonNullList<ItemStack> remaining;
        try {
            remaining = recipe.getRemainingItems(copy);
        } catch (Throwable failure) {
            return Collections.emptyMap();
        }
        Map<IAEItemStack, Long> result = new LinkedHashMap<>();
        for (int i = 0; i < remaining.size() && i < copy.getSizeInventory(); i++) {
            ItemStack stack = remaining.get(i);
            if (stack.isEmpty()) {
                continue;
            }
            IAEItemStack key = appeng.util.item.AEItemStack.fromItemStack(stack);
            if (key != null && key.getStackSize() > 0L) {
                result.merge(key, key.getStackSize(), Long::sum);
            }
        }
        return result;
    }

    private static Map<IAEItemStack, Long> fromAe2fc(ICraftingPatternDetails pattern) {
        if (!"com.glodblock.github.util.FluidCraftingPatternDetails"
                .equals(pattern.getClass().getName())) {
            return Collections.emptyMap();
        }
        try {
            Field field = pattern.getClass().getDeclaredField("remainingInputs");
            field.setAccessible(true);
            Object value = field.get(pattern);
            if (!(value instanceof Object[])) {
                return Collections.emptyMap();
            }
            Map<IAEItemStack, Long> result = new LinkedHashMap<>();
            for (Object element : (Object[]) value) {
                if (!(element instanceof IAEItemStack)) {
                    continue;
                }
                IAEItemStack stack = (IAEItemStack) element;
                if (stack.getStackSize() > 0L) {
                    result.merge(stack, stack.getStackSize(), Long::sum);
                }
            }
            return result;
        } catch (Throwable failure) {
            return Collections.emptyMap();
        }
    }
}

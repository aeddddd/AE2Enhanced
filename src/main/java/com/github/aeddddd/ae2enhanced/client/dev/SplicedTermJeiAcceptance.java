package com.github.aeddddd.ae2enhanced.client.dev;

import com.github.aeddddd.ae2enhanced.client.JEISearchKeyHandler;
import com.github.aeddddd.ae2enhanced.container.dev.SplicedTermTestHarness;
import mezz.jei.api.IJeiRuntime;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.gui.recipes.RecipesGui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.item.ItemStack;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** 将验收所需的 JEI 类型限制在独立类加载边界内。 */
final class SplicedTermJeiAcceptance {
    private SplicedTermJeiAcceptance() {
    }

    static void showRecipes(ItemStack output) {
        IJeiRuntime runtime = JEISearchKeyHandler.getJeiRuntime();
        if (runtime == null || output == null) {
            return;
        }
        IFocus<ItemStack> focus = new IFocus<ItemStack>() {
            @Override
            public ItemStack getValue() {
                return output.copy();
            }

            @Override
            public Mode getMode() {
                return Mode.OUTPUT;
            }
        };
        runtime.getRecipesGui().show(focus);
    }

    static boolean isRecipesGui(Minecraft mc) {
        return mc.currentScreen instanceof RecipesGui;
    }

    static ClickResult clickTransferButton(Minecraft mc, boolean ctrl,
            boolean preferStocked, boolean nonCraftingOnly, Predicate<ItemStack> networkStocked) {
        if (!isRecipesGui(mc)) {
            return ClickResult.failure("screen is not RecipesGui");
        }
        try {
            Field field = RecipesGui.class.getDeclaredField("recipeLayouts");
            field.setAccessible(true);
            Object value = field.get(mc.currentScreen);
            if (!(value instanceof List)) {
                return ClickResult.failure("recipeLayouts unavailable");
            }
            Object chosen = null;
            GuiButton chosenButton = null;
            ItemStack chosenInput = ItemStack.EMPTY;
            for (Object layout : (List<?>) value) {
                Method getButton = layout.getClass().getMethod("getRecipeTransferButton");
                Object raw = getButton.invoke(layout);
                if (!(raw instanceof GuiButton)) {
                    continue;
                }
                GuiButton button = (GuiButton) raw;
                if (!button.enabled || !button.visible) {
                    continue;
                }
                if (nonCraftingOnly && "minecraft.crafting".equals(
                        ((IRecipeLayout) layout).getRecipeCategory().getUid())) {
                    continue;
                }
                ItemStack input = layoutFirstInput(layout);
                if (chosen == null || preferStocked && networkStocked.test(input)) {
                    chosen = layout;
                    chosenButton = button;
                    chosenInput = input;
                }
                if (preferStocked && networkStocked.test(input)) {
                    break;
                }
            }
            if (chosenButton == null) {
                return ClickResult.failure("no enabled transfer button");
            }
            int x = chosenButton.x + chosenButton.width / 2;
            int y = chosenButton.y + chosenButton.height / 2;
            Method click = findDeclaredMethod(mc.currentScreen.getClass(),
                    "mouseClicked", int.class, int.class, int.class);
            if (click == null) {
                return ClickResult.failure("mouseClicked unavailable");
            }
            SplicedTermTestHarness.setCtrlOverride(ctrl);
            try {
                click.setAccessible(true);
                click.invoke(mc.currentScreen, x, y, 0);
            } finally {
                SplicedTermTestHarness.setCtrlOverride(null);
            }
            return new ClickResult(true, chosenInput, "clicked transfer button @" + x + "," + y
                    + " size=" + chosenButton.width + "x" + chosenButton.height);
        } catch (Throwable throwable) {
            return ClickResult.failure("transfer button click failed: " + throwable);
        }
    }

    private static ItemStack layoutFirstInput(Object layout) {
        try {
            Method items = layout.getClass().getMethod("getItemStacks");
            Object group = items.invoke(layout);
            Method gui = group.getClass().getMethod("getGuiIngredients");
            Map<?, ?> ingredients = (Map<?, ?>) gui.invoke(group);
            for (Map.Entry<?, ?> entry : ingredients.entrySet()) {
                Object ingredient = entry.getValue();
                Method isInput = ingredient.getClass().getMethod("isInput");
                if (!Boolean.TRUE.equals(isInput.invoke(ingredient))) {
                    continue;
                }
                Method all = ingredient.getClass().getMethod("getAllIngredients");
                List<?> stacks = (List<?>) all.invoke(ingredient);
                if (stacks == null) {
                    continue;
                }
                for (Object stack : stacks) {
                    if (stack instanceof ItemStack && !((ItemStack) stack).isEmpty()) {
                        return (ItemStack) stack;
                    }
                }
            }
        } catch (ReflectiveOperationException ignored) {
        }
        return ItemStack.EMPTY;
    }

    private static Method findDeclaredMethod(Class<?> type, String name, Class<?>... parameters) {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                return current.getDeclaredMethod(name, parameters);
            } catch (NoSuchMethodException ignored) {
            }
        }
        return null;
    }

    static final class ClickResult {
        final boolean clicked;
        final ItemStack input;
        final String detail;

        ClickResult(boolean clicked, ItemStack input, String detail) {
            this.clicked = clicked;
            this.input = input;
            this.detail = detail;
        }

        static ClickResult failure(String detail) {
            return new ClickResult(false, ItemStack.EMPTY, detail);
        }
    }
}

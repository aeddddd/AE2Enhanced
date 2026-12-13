package com.github.aeddddd.ae2enhanced.centralinterface.handler.avaritia;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import com.github.aeddddd.ae2enhanced.centralinterface.VirtualCraftingTableHandler;
import com.github.aeddddd.ae2enhanced.centralinterface.recipe.IngredientMatcher;
import com.github.aeddddd.ae2enhanced.centralinterface.recipe.RecipeCosts;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Avaritia 终焉工作台(Extreme Crafting Table, 9x9)虚拟合成处理器.
 *
 * <p>机制与 ExtendedCrafting 工作台 handler 完全一致：始终将样板按<strong>处理样板</strong>
 * 处理——不查原版工作台配方、不信任样板声明的输入/输出、输入成本按 Avaritia 配方每个非空
 * ingredient 槽固定 1 个物品计算，产物以 Avaritia 配方的输出为准。</p>
 *
 * <p>所有 Avaritia 类均通过反射访问({@code morph.avaritia.tile.TileDireCraftingTable} /
 * {@code morph.avaritia.recipe.AvaritiaRecipeManager#EXTREME_RECIPES} /
 * {@code morph.avaritia.recipe.extreme.IExtremeRecipe})，Avaritia 未安装时本类不会被加载。</p>
 */
public class ExtremeCraftingTableHandler extends VirtualCraftingTableHandler {

    private static final String[] TABLE_IDS = {
        "avaritia:extreme_crafting_table"
    };

    // 反射缓存
    private static Class<?> CLASS_DIRE_TABLE;
    private static Method METHOD_GET_RECIPE_OUTPUT;
    private static Method METHOD_GET_INGREDIENTS;
    private static Map<?, ?> EXTREME_RECIPES;
    private static boolean reflectionReady = false;

    private static void initReflection() {
        if (reflectionReady) return;
        try {
            CLASS_DIRE_TABLE = Class.forName("morph.avaritia.tile.TileDireCraftingTable");
            Class<?> recipeManagerClass = Class.forName("morph.avaritia.recipe.AvaritiaRecipeManager");
            Field recipesField = recipeManagerClass.getField("EXTREME_RECIPES");
            EXTREME_RECIPES = (Map<?, ?>) recipesField.get(null);
            Class<?> extremeRecipeClass = Class.forName("morph.avaritia.recipe.extreme.IExtremeRecipe");
            METHOD_GET_RECIPE_OUTPUT = extremeRecipeClass.getMethod("getRecipeOutput");
            METHOD_GET_INGREDIENTS = extremeRecipeClass.getMethod("getIngredients");
            reflectionReady = true;
        } catch (Exception e) {
            throw new RuntimeException("[AE2E] ExtremeCraftingTable reflection init failed", e);
        }
    }

    @Override
    public boolean canHandle(String blockId) {
        for (String id : TABLE_IDS) {
            if (id.equals(blockId)) return true;
        }
        return false;
    }

    @Override
    public boolean isValidTarget(World world, BlockPos pos) {
        initReflection();
        TileEntity te = world.getTileEntity(pos);
        return CLASS_DIRE_TABLE.isInstance(te);
    }

    private static com.github.aeddddd.ae2enhanced.centralinterface.recipe.RecipeBinding bind(
            Object recipe, IAEItemStack[] expectedOutputs) {
        return recipe == null ? null : com.github.aeddddd.ae2enhanced.centralinterface.recipe.RecipeBinding.of(
                recipe, expectedOutputs, getRecipeOutput(recipe));
    }

    @Override
    public boolean canCraftVirtually(World world, BlockPos pos, InventoryCrafting ingredients,
                                     IAEItemStack[] outputs, ICraftingPatternDetails details) {
        Object recipe = findRecipe(world, pos, outputs);
        return bind(recipe, outputs) != null
                && IngredientMatcher.matches(ingredients, getIngredients(recipe));
    }

    @Override
    public List<IAEStack> getVirtualCost(World world, BlockPos pos, InventoryCrafting ingredients,
                                         IAEItemStack[] outputs, long count, ICraftingPatternDetails details) {
        Object recipe = findRecipe(world, pos, outputs);
        if (bind(recipe, outputs) == null
                || !IngredientMatcher.matches(ingredients, getIngredients(recipe))) return null;
        return RecipeCosts.fromIngredients(getIngredients(recipe), count);
    }

    // ---- 配方查找与成本/产物计算 ----

    @Override
    public List<ItemStack> virtualCraftBatch(World world, BlockPos pos, InventoryCrafting ingredients,
                                             IAEItemStack[] outputs, long count, IActionSource source,
                                             ICraftingPatternDetails details) {
        Object recipe = findRecipe(world, pos, outputs);
        com.github.aeddddd.ae2enhanced.centralinterface.recipe.RecipeBinding binding = bind(recipe, outputs);
        if (binding == null || !IngredientMatcher.matches(ingredients, getIngredients(recipe))) {
            return Collections.emptyList();
        }
        return scaleOutputsByCount(binding.getOutputs(), count);
    }

    private static Object findRecipe(World world, BlockPos pos, IAEItemStack[] outputs) {
        initReflection();
        TileEntity te = world.getTileEntity(pos);
        if (!CLASS_DIRE_TABLE.isInstance(te)) return null;

        if (outputs == null || outputs.length == 0 || outputs[0] == null) return null;
        ItemStack expectedOutput = outputs[0].createItemStack();
        if (expectedOutput.isEmpty()) return null;

        for (Object recipe : EXTREME_RECIPES.values()) {
            ItemStack recipeOutput = getRecipeOutput(recipe);
            if (RecipeCosts.outputMatches(recipeOutput, expectedOutput)) {
                return recipe;
            }
        }
        return null;
    }

    // ---- 辅助方法 ----

    private static ItemStack getRecipeOutput(Object recipe) {
        try {
            Object result = METHOD_GET_RECIPE_OUTPUT.invoke(recipe);
            return result instanceof ItemStack ? (ItemStack) result : ItemStack.EMPTY;
        } catch (Exception e) {
            return ItemStack.EMPTY;
        }
    }

    /**
     * 反射取配方的 ingredients；失败返回 {@code null}.
     *
     * <p>{@link IngredientMatcher} 与 {@link RecipeCosts} 都把 {@code null} 判为"无法匹配 / 无法计价"。</p>
     */
    @SuppressWarnings("unchecked")
    private static NonNullList<Ingredient> getIngredients(Object recipe) {
        try {
            return (NonNullList<Ingredient>) METHOD_GET_INGREDIENTS.invoke(recipe);
        } catch (Exception e) {
            return null;
        }
    }
}

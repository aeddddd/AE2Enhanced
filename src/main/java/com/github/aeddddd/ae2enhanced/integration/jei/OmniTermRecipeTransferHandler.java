package com.github.aeddddd.ae2enhanced.integration.jei;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm;
import com.github.aeddddd.ae2enhanced.integration.nae2.Nae2CraftIntegration;
import com.github.aeddddd.ae2enhanced.network.packet.PacketLoadOmniRecipe;
import com.github.aeddddd.ae2enhanced.util.compat.Ae2fcFluidHelper;
import mezz.jei.api.gui.IGuiIngredient;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.recipe.transfer.IRecipeTransferError;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandler;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;
import org.lwjgl.input.Keyboard;

import java.util.*;

/**
 * Omni Terminal JEI 配方快速转移 Handler.
 *
 * <p>普通点击填充编码区；Ctrl/Alt 按配方类型填充真实合成格或侧边存储区。
 * Shift 仅控制最大转移数量。</p>
 */
public class OmniTermRecipeTransferHandler implements IRecipeTransferHandler<ContainerOmniTerm> {

    @Override
    public Class<ContainerOmniTerm> getContainerClass() {
        return ContainerOmniTerm.class;
    }

    /**
     * 配方 → {@code PacketLoadOmniRecipe} 的转换逻辑（与容器类型无关）。
     *
     * <p>JEI 的转移处理器查找是<b>按打开容器的精确类</b>做的
     * （{@code RecipeRegistry.getRecipeTransferHandler}: {@code container.getClass()} 查表），
     * 所以可拼接终端（{@code ContainerSplicedTerm extends ContainerOmniTerm}）必须单独注册一份
     * 处理器——见 {@code SplicedTermRecipeTransferHandler}。两边共用这里同一段逻辑，避免分叉。</p>
     */
    public static IRecipeTransferError transfer(ContainerOmniTerm container, IRecipeLayout recipeLayout,
            boolean maxTransfer, boolean doTransfer) {
        String recipeUid = recipeLayout.getRecipeCategory().getUid();
        boolean isCrafting = recipeUid.equals("minecraft.crafting");
        int gridSize = 3; // default 3x3

        // 识别 Extended Crafting 工作台配方
        if (recipeUid.startsWith("jei.ec.table_crafting_")) {
            isCrafting = true;
            try {
                String suffix = recipeUid.substring("jei.ec.table_crafting_".length());
                gridSize = Integer.parseInt(suffix.substring(0, suffix.indexOf('x')));
            } catch (Exception ignored) {}
        }

        // 使用 Map 保留 JEI slot index
        Map<Integer, ItemStack> inputs = new HashMap<>();
        Map<Integer, ItemStack> outputs = new HashMap<>();

        // 收集物品 ingredients
        collectItemIngredients(recipeLayout, inputs, outputs);

        // 收集流体 ingredients(ae2fc)
        if (Ae2fcFluidHelper.isLoaded()) {
            collectFluidIngredients(recipeLayout, inputs, outputs);
        }

        if (inputs.isEmpty()) {
            return null;
        }

        if (!doTransfer) {
            return null;
        }

        // Crafting 配方: 检测并修正 key 偏移, 某些 recipe category 的 output 占用了 key 0, inputs 从 1 开始.
        // 只有 output 明确占用 key 0 时才偏移, 避免把"第一个 input slot 为空"误判为偏移
        if (isCrafting && outputs.containsKey(0)) {
            Map<Integer, ItemStack> shifted = new HashMap<>();
            for (Map.Entry<Integer, ItemStack> entry : inputs.entrySet()) {
                shifted.put(entry.getKey() - 1, entry.getValue());
            }
            inputs = shifted;
        }

        boolean isAlt = Keyboard.isKeyDown(Keyboard.KEY_LMENU) || Keyboard.isKeyDown(Keyboard.KEY_RMENU);
        Boolean ctrlOverride = com.github.aeddddd.ae2enhanced.container.dev.SplicedTermTestHarness.ctrlOverride();
        boolean isCtrl = ctrlOverride != null ? ctrlOverride
                : net.minecraft.client.gui.GuiScreen.isCtrlKeyDown();
        // 固定五区同一时刻只显示一个工作区：请求的目标不可见时收敛到当前可见的那个，
        // 否则服务端 adjustRecipeTransferMode 会整包拒绝，用户看到的就是“+ 完全没反应”。
        boolean patternVisible = true;
        boolean craftingVisible = true;
        if (container instanceof com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm) {
            int mask = ((com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm) container)
                    .getPanelMask();
            patternVisible = com.github.aeddddd.ae2enhanced.container.SplicedTermModules
                    .isVisible(mask, com.github.aeddddd.ae2enhanced.container.SplicedTermModules.PATTERN);
            craftingVisible = com.github.aeddddd.ae2enhanced.container.SplicedTermModules
                    .isVisible(mask, com.github.aeddddd.ae2enhanced.container.SplicedTermModules.CRAFTING);
        }
        byte mode = resolveMode(isCtrl, isAlt, isCrafting, patternVisible, craftingVisible);

        // Ctrl + 工作台配方优先走 NAE2；缺席或发送失败都回退到本终端的 mode 2。
        if (isCtrl && isCrafting && Nae2CraftIntegration.sendCraftRequest(inputs, outputs, maxTransfer)) {
            return null;
        }

        AE2Enhanced.network.sendToServer(new PacketLoadOmniRecipe(mode, isCrafting, gridSize, inputs, outputs));
        return null;
    }

    /** Ctrl/Alt 使用直接合成或侧边存储；目标不可见时收敛到可见工作区。 */
    public static byte resolveMode(boolean ctrl, boolean alt, boolean craftingRecipe,
            boolean patternVisible, boolean craftingVisible) {
        if (ctrl || alt) {
            // Ctrl 的语义是“直接合成 / 拉到侧边存储”，即 mode 2；服务端再按 isCrafting
            // 与当前可见工作区收敛。不能因为编码区可见就把 Ctrl 降级成 mode 1，
            // 否则处理配方会去填编码区，侧边存储永远拿不到东西。
            if (craftingRecipe && !craftingVisible && patternVisible) {
                // 工作台配方但合成区不可见：整包会被服务端拒掉，用户看到“+ 没反应”；
                // 此时退化为编码，至少把配方填进可见的编码区。
                return 1;
            }
            return 2;
        }
        if (patternVisible) {
            return 1;
        }
        return (byte) (craftingVisible ? 2 : 1);
    }

    @Override
    public IRecipeTransferError transferRecipe(ContainerOmniTerm container, IRecipeLayout recipeLayout, EntityPlayer player, boolean maxTransfer, boolean doTransfer) {
        return transfer(container, recipeLayout, maxTransfer, doTransfer);
    }

    private static void collectItemIngredients(IRecipeLayout recipeLayout, Map<Integer, ItemStack> inputs, Map<Integer, ItemStack> outputs) {
        List<Map.Entry<Integer, ? extends IGuiIngredient<ItemStack>>> sorted = new ArrayList<>();
        Map<Integer, ? extends IGuiIngredient<ItemStack>> ingredients = recipeLayout.getItemStacks().getGuiIngredients();
        for (Map.Entry<Integer, ? extends IGuiIngredient<ItemStack>> entry : ingredients.entrySet()) {
            sorted.add(entry);
        }
        sorted.sort(Comparator.comparingInt(Map.Entry::getKey));

        for (Map.Entry<Integer, ? extends IGuiIngredient<ItemStack>> entry : sorted) {
            int slotIndex = entry.getKey();
            IGuiIngredient<ItemStack> ing = entry.getValue();
            ItemStack toUse = getFirstNonEmpty(ing);
            if (toUse.isEmpty()) continue;
            if (ing.isInput()) {
                inputs.put(slotIndex, toUse.copy());
            } else {
                outputs.put(slotIndex, toUse.copy());
            }
        }
    }

    private static void collectFluidIngredients(IRecipeLayout recipeLayout, Map<Integer, ItemStack> inputs, Map<Integer, ItemStack> outputs) {
        Map<Integer, ? extends IGuiIngredient<FluidStack>> fluidIngredients = recipeLayout.getFluidStacks().getGuiIngredients();
        for (Map.Entry<Integer, ? extends IGuiIngredient<FluidStack>> entry : fluidIngredients.entrySet()) {
            int slotIndex = entry.getKey();
            IGuiIngredient<FluidStack> ing = entry.getValue();
            FluidStack fluid = ing.getDisplayedIngredient();
            if (fluid == null || fluid.amount <= 0) {
                List<FluidStack> all = ing.getAllIngredients();
                if (all != null) {
                    for (FluidStack f : all) {
                        if (f != null && f.amount > 0) {
                            fluid = f;
                            break;
                        }
                    }
                }
            }
            if (fluid == null || fluid.amount <= 0) continue;
            ItemStack drop = Ae2fcFluidHelper.packFluid2Drops(fluid);
            if (drop == null || drop.isEmpty()) continue;
            if (ing.isInput()) {
                inputs.put(slotIndex, drop);
            } else {
                outputs.put(slotIndex, drop);
            }
        }
    }

    /**
     * 从 IGuiIngredient 中获取第一个非空 ItemStack.
     * 优先使用 getDisplayedIngredient(),如果为空则尝试 getAllIngredients().
     */
    private static ItemStack getFirstNonEmpty(IGuiIngredient<ItemStack> ing) {
        ItemStack displayed = ing.getDisplayedIngredient();
        if (displayed != null && !displayed.isEmpty()) {
            return displayed;
        }
        List<ItemStack> all = ing.getAllIngredients();
        if (all != null) {
            for (ItemStack stack : all) {
                if (stack != null && !stack.isEmpty()) {
                    return stack;
                }
            }
        }
        return ItemStack.EMPTY;
    }
}

package com.github.aeddddd.ae2enhanced.integration.jei;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm;
import com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm;
import com.github.aeddddd.ae2enhanced.container.SplicedTermModules;
import com.github.aeddddd.ae2enhanced.integration.nae2.Nae2CraftIntegration;
import com.github.aeddddd.ae2enhanced.network.packet.PacketLoadOmniRecipe;
import com.github.aeddddd.ae2enhanced.network.packet.PacketOmniCraftingChoices;
import com.github.aeddddd.ae2enhanced.util.compat.Ae2fcFluidHelper;
import mezz.jei.api.gui.IGuiIngredient;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.recipe.transfer.IRecipeTransferError;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandler;
import mezz.jei.api.recipe.transfer.IRecipeTransferHandlerHelper;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fluids.FluidStack;
import org.lwjgl.input.Keyboard;

import java.awt.Rectangle;
import java.util.*;

/**
 * Omni Terminal JEI 配方快速转移 Handler.
 *
 * <p>普通点击填充编码区；Ctrl/Alt 按配方类型填充真实合成格或侧边存储区。
 * Shift 仅控制最大转移数量。</p>
 */
public class OmniTermRecipeTransferHandler implements IRecipeTransferHandler<ContainerOmniTerm> {

    /** 配方本身没有可转移物品时仍返回 null 会让 JEI 直接关界面，却什么都没做。 */
    private static String noTransferableIngredients() {
        return net.minecraft.client.resources.I18n.format("gui.ae2enhanced.jei.no_ingredients");
    }

    /** 服务端会静默丢弃 mode 与可见工作区不匹配的包，因此在客户端提前给出可读错误。 */
    private static String noVisibleTarget() {
        return net.minecraft.client.resources.I18n.format("gui.ae2enhanced.jei.no_visible_target");
    }

    private final IRecipeTransferHandlerHelper helper;

    public OmniTermRecipeTransferHandler(IRecipeTransferHandlerHelper helper) {
        this.helper = helper;
    }

    @Override
    public Class<ContainerOmniTerm> getContainerClass() {
        return ContainerOmniTerm.class;
    }

    @Override
    public IRecipeTransferError transferRecipe(ContainerOmniTerm container, IRecipeLayout recipeLayout,
            EntityPlayer player, boolean maxTransfer, boolean doTransfer) {
        return transfer(container, recipeLayout, maxTransfer, doTransfer, helper);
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
            boolean maxTransfer, boolean doTransfer, IRecipeTransferHandlerHelper helper) {
        String recipeUid = recipeLayout.getRecipeCategory().getUid();
        // 信息/燃料页没有可转移的配方，和 AE2 原生处理器一样直接隐藏 [+]，而不是假装成功。
        if ("jei.information".equals(recipeUid) || "minecraft.fuel".equals(recipeUid)) {
            return helper != null ? helper.createInternalError() : null;
        }
        boolean isCrafting = isCraftingCategory(recipeUid);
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
        Map<Integer, IGuiIngredient<ItemStack>> sources = new HashMap<>();
        Map<Integer, ItemStack> outputs = new HashMap<>();

        // 收集物品 ingredients
        collectItemIngredients(recipeLayout, inputs, outputs, sources);

        // 优先按 ingredient 的 GUI 坐标还原网格槽位：第三方配方页的 key 可能是连续序号，
        // 直接拿来当槽位会把手作配方压成左上角一排。
        GridInputs positioned = mapInputsByPosition(recipeLayout, isCrafting, gridSize);
        if (positioned != null) {
            inputs = positioned.inputs;
            sources = positioned.sources;
            if (isCrafting) {
                gridSize = positioned.gridSize;
            }
        } else if (isCrafting && outputs.containsKey(0)) {
            // 回退：原生 key 偏移，某些 recipe category 的 output 占用 key 0、inputs 从 1 开始。
            Map<Integer, ItemStack> shifted = new HashMap<>();
            Map<Integer, IGuiIngredient<ItemStack>> shiftedSources = new HashMap<>();
            for (Map.Entry<Integer, ItemStack> entry : inputs.entrySet()) {
                shifted.put(entry.getKey() - 1, entry.getValue());
                shiftedSources.put(entry.getKey() - 1, sources.get(entry.getKey()));
            }
            inputs = shifted;
            sources = shiftedSources;
        }

        // 收集流体 ingredients(ae2fc)；流体槽位不参与物品网格重排
        if (Ae2fcFluidHelper.isLoaded()) {
            collectFluidIngredients(recipeLayout, inputs, outputs, sources);
        }

        if (inputs.isEmpty()) {
            return helper != null ? helper.createUserErrorWithTooltip(noTransferableIngredients()) : null;
        }

        boolean isAlt = Keyboard.isKeyDown(Keyboard.KEY_LMENU) || Keyboard.isKeyDown(Keyboard.KEY_RMENU);
        boolean isCtrl = net.minecraft.client.gui.GuiScreen.isCtrlKeyDown();
        // 固定五区同一时刻只显示一个工作区：请求的目标不可见时收敛到当前可见的那个，
        // 否则服务端 adjustRecipeTransferMode 会整包拒绝，用户看到的就是“+ 完全没反应”。
        boolean patternVisible = true;
        boolean craftingVisible = true;
        int panelMask = container instanceof ContainerSplicedTerm
                ? ((ContainerSplicedTerm) container).getPanelMask() : -1;
        if (panelMask >= 0) {
            patternVisible = SplicedTermModules.isVisible(panelMask, SplicedTermModules.PATTERN);
            craftingVisible = SplicedTermModules.isVisible(panelMask, SplicedTermModules.CRAFTING);
        }
        byte mode = resolveMode(isCtrl, isAlt, isCrafting, patternVisible, craftingVisible);

        if (panelMask >= 0) {
            // 服务端 loadPattern 只接受与可见工作区匹配的 mode，否则静默丢弃。
            // 这里复用容器公开的同一套收敛规则，先挑一个服务端一定接受的 mode。
            byte preferred = mode;
            mode = acceptedMode(panelMask, isCrafting, mode);
            if (mode < 0) {
                if (doTransfer) {
                    // 现场诊断：服务端会静默丢弃不合法的 mode，这里至少留下一条可追溯的日志。
                    AE2Enhanced.LOGGER.warn("[AE2E] JEI recipe transfer rejected: no visible workspace (mask=0x{})",
                            Integer.toHexString(panelMask));
                }
                return helper != null ? helper.createUserErrorWithTooltip(noVisibleTarget()) : null;
            }
            if (doTransfer && mode != preferred) {
                AE2Enhanced.LOGGER.info("[AE2E] JEI recipe transfer mode {} -> {} for workspace mask=0x{}",
                        preferred, mode, Integer.toHexString(panelMask));
            }
        }

        // 预览阶段只做可用性判断，真正的转移在 doTransfer=true 时才发。
        if (!doTransfer) {
            return null;
        }

        // 编码保持展示栈；仅真实工作台和 NAE2 请求需要候选集合。
        if (isCrafting && (mode == 2 || isCtrl)) {
            Map<Integer, List<ItemStack>> choices = craftingChoices(inputs, sources);
            if (isCtrl && Nae2CraftIntegration.sendCraftRequest(choices, outputs, maxTransfer)) {
                return null;
            }
            if (mode == 2 && gridSize == 3 && choices.values().stream().anyMatch(list -> list.size() > 1)) {
                PacketOmniCraftingChoices packet;
                try {
                    packet = new PacketOmniCraftingChoices(container.getContainerSessionId(), choices);
                } catch (IllegalArgumentException invalid) {
                    return helper == null ? null : helper.createUserErrorWithTooltip(net.minecraft.client.resources.I18n.format(
                            "gui.ae2enhanced.jei.invalid_choices"));
                }
                AE2Enhanced.network.sendToServer(packet);
                return null;
            }
        }

        AE2Enhanced.network.sendToServer(new PacketLoadOmniRecipe(mode, isCrafting, gridSize, inputs, outputs));
        return null;
    }

    /** 先保留当前展示栈，再按 JEI 顺序去重。流体覆盖同一槽时不能混入原物品候选。 */
    static Map<Integer, List<ItemStack>> craftingChoices(Map<Integer, ItemStack> inputs,
            Map<Integer, IGuiIngredient<ItemStack>> sources) {
        Map<Integer, List<ItemStack>> result = new TreeMap<>();
        inputs.forEach((slot, displayed) -> {
            Map<NBTTagCompound, ItemStack> unique = new LinkedHashMap<>();
            unique.put(displayed.serializeNBT(), displayed);
            IGuiIngredient<ItemStack> source = sources.get(slot);
            if (source != null) {
                List<ItemStack> all = source.getAllIngredients();
                if (all != null) {
                    for (ItemStack stack : all) {
                        if (stack != null && !stack.isEmpty()) unique.putIfAbsent(stack.serializeNBT(), stack);
                    }
                }
            }
            result.put(slot, new ArrayList<>(unique.values()));
        });
        return result;
    }

    /**
     * 在 {@code preferred} 不可被服务端接受时换到另一个工作区。
     *
     * <p>规则来源是 {@link ContainerSplicedTerm} 的 {@code adjustRecipeTransferMode}
     * （通过 {@link ContainerSplicedTerm#allowsRecipeTransferForTest} 公开），不在这里重写一份，
     * 避免客户端预检与服务端收敛漂移。</p>
     *
     * @return 服务端会接受的 mode；{@code -1} 表示当前没有工作区能接收该配方
     */
    public static byte acceptedMode(int mask, boolean isCrafting, byte preferred) {
        if (ContainerSplicedTerm.allowsRecipeTransferForTest(mask, preferred, isCrafting)) {
            return preferred;
        }
        byte alternative = (byte) (preferred == 2 ? 1 : 2);
        return ContainerSplicedTerm.allowsRecipeTransferForTest(mask, alternative, isCrafting)
                ? alternative : (byte) -1;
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

    /** 第三方工作台页常用自定义 UID，但仍把 shaped 网格画在配方坐标里。 */
    static boolean isCraftingCategory(String recipeUid) {
        if (recipeUid == null || recipeUid.isEmpty()) {
            return false;
        }
        String lower = recipeUid.toLowerCase(Locale.ROOT);
        return lower.contains("crafting") && !lower.contains("uncrafting");
    }

    /**
     * 用 ingredient 的 GUI 矩形还原 3×3（或更大的方形）网格槽位。
     *
     * <p>JEI 的 slot key 在原生工作台是网格位置，但第三方配方页可能只是连续序号；
     * 坐标是唯一不依赖页面实现的共同信息。只有完整矩形网格才重排，非矩形/缺少
     * 坐标时返回 {@code null}，调用方回退到 key 映射。</p>
     */
    static GridInputs mapInputsByPosition(IRecipeLayout recipeLayout, boolean isCrafting,
            int declaredGridSize) {
        Map<Integer, ? extends IGuiIngredient<ItemStack>> ingredients =
                recipeLayout.getItemStacks().getGuiIngredients();
        List<Map.Entry<Integer, ? extends IGuiIngredient<ItemStack>>> inputEntries = new ArrayList<>();
        TreeSet<Integer> columns = new TreeSet<>();
        TreeSet<Integer> rows = new TreeSet<>();
        Set<Long> cells = new HashSet<>();
        for (Map.Entry<Integer, ? extends IGuiIngredient<ItemStack>> entry : ingredients.entrySet()) {
            IGuiIngredient<ItemStack> ingredient = entry.getValue();
            if (!ingredient.isInput()) {
                continue;
            }
            Rectangle rect = ingredientRect(ingredient);
            if (rect == null) {
                return null;
            }
            inputEntries.add(entry);
            columns.add(rect.x);
            rows.add(rect.y);
            cells.add((((long) rect.x) << 32) ^ (rect.y & 0xffffffffL));
        }
        if (inputEntries.isEmpty() || columns.isEmpty() || rows.isEmpty()
                || cells.size() != columns.size() * rows.size()) {
            return null;
        }
        List<Integer> columnList = new ArrayList<>(columns);
        List<Integer> rowList = new ArrayList<>(rows);
        int width = isCrafting
                ? Math.max(declaredGridSize, Math.max(columnList.size(), rowList.size()))
                : Math.max(1, columnList.size());
        if (width < 1 || width > 9 || rowList.size() > 9) {
            return null;
        }
        Map<Integer, ItemStack> mapped = new HashMap<>();
        Map<Integer, IGuiIngredient<ItemStack>> sources = new HashMap<>();
        for (Map.Entry<Integer, ? extends IGuiIngredient<ItemStack>> entry : inputEntries) {
            ItemStack stack = getFirstNonEmpty(entry.getValue());
            if (stack.isEmpty()) {
                continue;
            }
            Rectangle rect = ingredientRect(entry.getValue());
            int column = columnList.indexOf(rect.x);
            int row = rowList.indexOf(rect.y);
            int slot = row * width + column;
            if (slot < 0 || slot >= 81) {
                return null;
            }
            mapped.put(slot, stack.copy());
            sources.put(slot, entry.getValue());
        }
        return new GridInputs(mapped, sources, isCrafting ? width : declaredGridSize);
    }

    /** JEI/HEI 内部 {@code GuiIngredient#getRect()}；缺失时由调用方回退到 key。 */
    private static Rectangle ingredientRect(IGuiIngredient<?> ingredient) {
        try {
            Object rect = ingredient.getClass().getMethod("getRect").invoke(ingredient);
            return rect instanceof Rectangle ? (Rectangle) rect : null;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }

    static final class GridInputs {
        final Map<Integer, ItemStack> inputs;
        final Map<Integer, IGuiIngredient<ItemStack>> sources;
        final int gridSize;

        GridInputs(Map<Integer, ItemStack> inputs, Map<Integer, IGuiIngredient<ItemStack>> sources, int gridSize) {
            this.inputs = inputs;
            this.sources = sources;
            this.gridSize = gridSize;
        }
    }

    private static void collectItemIngredients(IRecipeLayout recipeLayout, Map<Integer, ItemStack> inputs,
            Map<Integer, ItemStack> outputs, Map<Integer, IGuiIngredient<ItemStack>> sources) {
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
                sources.put(slotIndex, ing);
            } else {
                outputs.put(slotIndex, toUse.copy());
            }
        }
    }

    private static void collectFluidIngredients(IRecipeLayout recipeLayout, Map<Integer, ItemStack> inputs,
            Map<Integer, ItemStack> outputs, Map<Integer, IGuiIngredient<ItemStack>> sources) {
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
                sources.remove(slotIndex);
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

package com.github.aeddddd.ae2enhanced.client.gui.terminal;

import appeng.api.storage.data.IAEItemStack;
import appeng.client.me.SlotME;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.item.ItemRegistry;
import com.github.aeddddd.ae2enhanced.item.fakeitem.EssentiaFakeItemChecks;
import com.github.aeddddd.ae2enhanced.terminal.client.UnifiedResourceTerminalBridge;
import com.github.aeddddd.ae2enhanced.util.compat.Ae2fcCompat;
import com.github.aeddddd.ae2enhanced.util.compat.Ae2fcFluidHelper;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.resources.I18n;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 终端 Tooltip 桥接类 —— 处理流体/气体/源质假物品的 tooltip 渲染.
 */
public final class TerminalTooltipBridge {

    private TerminalTooltipBridge() {}

    public static boolean onRenderSlotTooltip(GuiContainer gui, Slot slot, int mouseX, int mouseY) {
        if (slot instanceof SlotME) {
            if (Ae2fcCompat.AE2FC_LOADED && !(gui instanceof IOmniTerminalGui)) {
                return false;
            }
            return onRenderHoveredToolTip(gui, slot, mouseX, mouseY);
        }
        if (slot == null || !slot.getHasStack()) {
            return false;
        }
        ItemStack stack = slot.getStack();
        String tooltip = null;
        if (EssentiaFakeItemChecks.isEssentiaFakeItem(stack)) {
            String aspectTag = EssentiaFakeItemChecks.tryGetAspectTag(stack);
            if (aspectTag != null) {
                tooltip = "Essentia: " + aspectTag;
            }
        }
        if (tooltip == null) {
            return false;
        }
        gui.drawHoveringText(java.util.Collections.singletonList(tooltip), mouseX, mouseY);
        return true;
    }

    /**
     * 在 AE2 终端 SlotME 上渲染完整的资源提示.
     *
     * @return true 表示已处理 tooltip,Mixin 应 cancel 原方法
     */
    public static boolean onRenderHoveredToolTip(GuiContainer gui, Slot slot, int mouseX, int mouseY) {
        if (!(slot instanceof SlotME) || !((SlotME) slot).isEnabled()) {
            return false;
        }

        ItemStack mouseItem = gui.mc.player.inventory.getItemStack();
        if (!mouseItem.isEmpty()) {
            if (UnifiedResourceTerminalBridge.onRenderHoveredToolTip(gui, slot, mouseX, mouseY)) {
                return true;
            }
            return renderContainerToolTip(gui, slot, mouseX, mouseY);
        }

        IAEItemStack aeStack = ((SlotME) slot).getAEStack();
        if (aeStack == null) {
            return false;
        }

        if (ItemRegistry.ESSENTIA_DROP != null && aeStack.getItem() == ItemRegistry.ESSENTIA_DROP) {
            return renderEssentiaToolTip(gui, aeStack, mouseX, mouseY);
        }

        if (Ae2fcFluidHelper.isFluidDrop(aeStack.createItemStack())) {
            if (renderAe2fcFluidToolTip(gui, aeStack, mouseX, mouseY)) {
                return true;
            }
        }

        if (UnifiedResourceTerminalBridge.onRenderHoveredToolTip(gui, slot, mouseX, mouseY)) {
            return true;
        }

        // 普通物品：在原生 tooltip 上补“已存储”与“可合成”，避免终端里只有条目名/EMC。
        return renderStoredItemToolTip(gui, slot, aeStack, mouseX, mouseY);
    }

    private static boolean renderStoredItemToolTip(GuiContainer gui, Slot slot, IAEItemStack aeStack,
                                                   int mouseX, int mouseY) {
        try {
            ItemStack stack = aeStack.createItemStack();
            if (stack.isEmpty()) {
                return false;
            }
            List<String> tooltip = new ArrayList<>(gui.getItemToolTip(stack));
            long stored = aeStack.getStackSize();
            if (stored > 0) {
                tooltip.add(TextFormatting.DARK_GRAY + I18n.format("tooltip.ae2enhanced.stored")
                        + " : " + NumberFormat.getNumberInstance(Locale.US).format(stored));
            }
            if (aeStack.isCraftable()) {
                String craftable = I18n.format("gui.tooltips.appliedenergistics2.ItemsCraftable");
                boolean present = false;
                for (String line : tooltip) {
                    if (line != null && line.contains(craftable)) {
                        present = true;
                        break;
                    }
                }
                if (!present) {
                    tooltip.add(TextFormatting.GRAY + craftable);
                }
            }
            gui.drawHoveringText(tooltip, mouseX, mouseY);
            return true;
        } catch (Throwable throwable) {
            return false;
        }
    }

    /* ========================= ae2fc fluid drop ========================= */

    private static boolean renderAe2fcFluidToolTip(GuiContainer gui, IAEItemStack aeStack, int mouseX, int mouseY) {
        try {
            FluidStack fluid = Ae2fcFluidHelper.unpackFluid(aeStack.createItemStack());
            if (fluid == null || fluid.getFluid() == null) {
                return false;
            }
            List<String> tooltip = new ArrayList<>();
            tooltip.add(fluid.getLocalizedName());
            String fluidName = net.minecraftforge.fluids.FluidRegistry.getFluidName(fluid);
            String modId = fluidName != null && fluidName.indexOf(':') > 0
                    ? fluidName.substring(0, fluidName.indexOf(':')) : "ae2fc";
            String modName = modId;
            try {
                net.minecraftforge.fml.common.ModContainer container =
                        net.minecraftforge.fml.common.Loader.instance().getIndexedModList().get(modId);
                if (container != null && container.getName() != null && !container.getName().isEmpty()) {
                    modName = container.getName();
                }
            } catch (Throwable ignored) {
            }
            tooltip.add(TextFormatting.BLUE.toString() + TextFormatting.ITALIC + modName);
            tooltip.add(TextFormatting.DARK_GRAY + I18n.format("tooltip.ae2enhanced.stored_fluid")
                    + " : " + NumberFormat.getNumberInstance(Locale.US).format(aeStack.getStackSize()) + " B");
            if (aeStack.isCraftable()) {
                tooltip.add(TextFormatting.GRAY + I18n.format("gui.tooltips.appliedenergistics2.ItemsCraftable"));
            }
            gui.drawHoveringText(tooltip, mouseX, mouseY);
            return true;
        } catch (Throwable throwable) {
            return false;
        }
    }

    /* ========================= Essentia ========================= */

    private static boolean renderEssentiaToolTip(GuiContainer gui, IAEItemStack aeStack, int mouseX, int mouseY) {
        if (ItemRegistry.ESSENTIA_DROP == null || aeStack.getItem() != ItemRegistry.ESSENTIA_DROP) {
            return false;
        }
        String aspectTag = EssentiaFakeItemChecks.tryGetAspectTag(aeStack.createItemStack());
        if (aspectTag == null) return false;
        List<String> tooltip = new ArrayList<>();
        tooltip.add(formatAspectName(aspectTag));
        tooltip.add(TextFormatting.BLUE.toString() + TextFormatting.ITALIC + "Thaumcraft");
        long amount = aeStack.getStackSize();
        tooltip.add(TextFormatting.DARK_GRAY + I18n.format("tooltip.ae2enhanced.stored")
                + " : " + NumberFormat.getNumberInstance(Locale.US).format(amount));
        if (aeStack.isCraftable()) {
            tooltip.add(TextFormatting.GRAY + I18n.format("gui.tooltips.appliedenergistics2.ItemsCraftable"));
        }
        gui.drawHoveringText(tooltip, mouseX, mouseY);
        return true;
    }

    /**
     * 获取 aspect 的本地化名称(使用 Thaumcraft 自带的 tc.aspect.* 语言键).
     */
    private static String formatAspectName(String aspectTag) {
        String key = "tc.aspect." + aspectTag;
        String name = I18n.format(key);
        return key.equals(name) ? aspectTag : name;
    }

    /* ========================= Container (held item) ========================= */

    private static boolean renderContainerToolTip(GuiContainer gui, Slot slot, int mouseX, int mouseY) {
        ItemStack mouseItem = gui.mc.player.inventory.getItemStack();
        if (mouseItem.isEmpty()) return false;

        // ae2fc 只给自己的 GuiMEMonitorable 画容器气泡；可拼接终端走 GuiNull，
        // 拿不到 ae2fc 的 tooltip，因此这里必须补上（标准 AE2 终端仍交给 ae2fc）。
        boolean renderFluidHint = !Ae2fcCompat.AE2FC_LOADED || gui instanceof IOmniTerminalGui;
        if (renderFluidHint
                && mouseItem.hasCapability(CapabilityFluidHandler.FLUID_HANDLER_ITEM_CAPABILITY, null)) {
            FluidStack fluidInContainer = getFluidFromItem(mouseItem);
            if (fluidInContainer != null) {
                renderInjectTooltip(gui, mouseX, mouseY, fluidInContainer.getLocalizedName(), mouseItem.getDisplayName());
                return true;
            }
            if (renderEmptyContainerFillHint(gui, slot, mouseX, mouseY)) {
                return true;
            }
        }

        if (!Ae2fcCompat.AE2FC_LOADED) {
            try {
                Class<?> iGasItemClass = com.github.aeddddd.ae2enhanced.integration.RuntimeIntegrationRegistry
                        .classForName("mekanism.api.gas.IGasItem");
                if (iGasItemClass.isInstance(mouseItem.getItem())) {
                    Object gas = com.github.aeddddd.ae2enhanced.integration.RuntimeIntegrationRegistry
                            .method(iGasItemClass, "getGas", ItemStack.class).invoke(mouseItem.getItem(), mouseItem);
                    if (gas != null) {
                        int amount = (int) gas.getClass().getField("amount").get(gas);
                        if (amount > 0) {
                            Object gasObj = com.github.aeddddd.ae2enhanced.integration.RuntimeIntegrationRegistry
                                    .method(gas.getClass(), "getGas").invoke(gas);
                            String gasName = (String) com.github.aeddddd.ae2enhanced.integration.RuntimeIntegrationRegistry
                                    .method(gasObj.getClass(), "getLocalizedName").invoke(gasObj);
                            renderInjectTooltip(gui, mouseX, mouseY, gasName, mouseItem.getDisplayName());
                            return true;
                        }
                    }
                }
            } catch (Exception e) {
                AE2Enhanced.LOGGER.warn("[AE2E] Failed to get gas from container in tooltip", e);
            }
        }

        // 源质容器(安瓿/源质罐)提示:ae2fc 不处理源质,不受 AE2FC_LOADED 影响
        if (ItemRegistry.ESSENTIA_DROP != null
                && EssentiaFakeItemChecks.getEssentiaContainerCapacity(mouseItem) > 0) {
            String contained = EssentiaFakeItemChecks.tryGetContainerAspectTag(mouseItem);
            if (contained != null) {
                // 容器内有源质 → 提示可倾倒回网络
                renderInjectTooltip(gui, mouseX, mouseY, formatAspectName(contained), mouseItem.getDisplayName());
                return true;
            }
            // 空容器悬停源质条目 → 提示可装填
            IAEItemStack aeStack = ((SlotME) slot).getAEStack();
            if (aeStack != null && aeStack.getItem() == ItemRegistry.ESSENTIA_DROP) {
                String aspectTag = EssentiaFakeItemChecks.tryGetAspectTag(aeStack.createItemStack());
                if (aspectTag != null) {
                    String s = " : " + I18n.format("tooltip.ae2enhanced.essentia.fill", formatAspectName(aspectTag))
                            + TextFormatting.RESET;
                    List<String> tooltip = new ArrayList<>();
                    tooltip.add(TextFormatting.DARK_GRAY
                            + net.minecraft.client.settings.GameSettings.getKeyDisplayString(-100) + s);
                    gui.drawHoveringText(tooltip, mouseX, mouseY);
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * 手持空流体容器悬停 ae2fc 流体条目：提示左键可装填。
     * 只在可拼接终端生效，避免与 ae2fc 在标准终端里的原生 tooltip 重复。
     */
    private static boolean renderEmptyContainerFillHint(GuiContainer gui, Slot slot, int mouseX, int mouseY) {
        if (!(gui instanceof IOmniTerminalGui) || !(slot instanceof SlotME)) {
            return false;
        }
        IAEItemStack aeStack = ((SlotME) slot).getAEStack();
        if (aeStack == null) {
            return false;
        }
        // 用 definition（count=1）而不是 createItemStack()：可合成但库存为 0 的条目
        // createItemStack() 的 count 是 0，ae2fc 的 FakeItemRegister 会把它当成空栈。
        ItemStack definition = aeStack.getDefinition();
        if (!Ae2fcFluidHelper.isFluidDrop(definition)) {
            return false;
        }
        FluidStack fluid = Ae2fcFluidHelper.unpackFluid(definition);
        if (fluid == null) {
            return false;
        }
        String s = " : " + I18n.format("tooltip.ae2enhanced.fluid.fill", fluid.getLocalizedName())
                + TextFormatting.RESET;
        List<String> tooltip = new ArrayList<>();
        tooltip.add(TextFormatting.DARK_GRAY
                + net.minecraft.client.settings.GameSettings.getKeyDisplayString(-100) + s);
        gui.drawHoveringText(tooltip, mouseX, mouseY);
        return true;
    }

    private static void renderInjectTooltip(GuiContainer gui, int mouseX, int mouseY,
                                             String contentName, String itemName) {
        String injectKey = "gui.appliedenergistics2.security.inject.name";
        String s = " : " + I18n.format(injectKey) + " " + TextFormatting.RESET;
        List<String> tooltip = new ArrayList<>();
        tooltip.add(TextFormatting.DARK_GRAY + net.minecraft.client.settings.GameSettings.getKeyDisplayString(-100) + s + contentName);
        tooltip.add(TextFormatting.DARK_GRAY + net.minecraft.client.settings.GameSettings.getKeyDisplayString(-99) + s + itemName);
        gui.drawHoveringText(tooltip, mouseX, mouseY);
    }

    private static FluidStack getFluidFromItem(ItemStack stack) {
        if (!stack.isEmpty() && stack.hasCapability(CapabilityFluidHandler.FLUID_HANDLER_ITEM_CAPABILITY, null)) {
            net.minecraftforge.fluids.capability.IFluidHandlerItem handler = stack.getCapability(CapabilityFluidHandler.FLUID_HANDLER_ITEM_CAPABILITY, null);
            if (handler != null) {
                FluidStack drained = handler.drain(Integer.MAX_VALUE, false);
                if (drained != null && drained.amount > 0) {
                    return drained;
                }
            }
        }
        return null;
    }

    }

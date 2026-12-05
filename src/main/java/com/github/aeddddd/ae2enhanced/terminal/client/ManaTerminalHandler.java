package com.github.aeddddd.ae2enhanced.terminal.client;

import com.github.aeddddd.ae2enhanced.item.ItemManaDrop;
import com.github.aeddddd.ae2enhanced.item.ItemRegistry;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.fml.common.Loader;

import java.lang.reflect.Method;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Botania Mana 在终端中的无 TII fallback 处理器.
 */
@SideOnly(Side.CLIENT)
public class ManaTerminalHandler extends AbstractResourceTerminalHandler {

    private static final Class<?> IMANA_ITEM;
    private static final Method GET_MANA;
    private static final Method GET_MAX_MANA;

    static {
        Class<?> clazz = null;
        Method getMana = null;
        Method getMaxMana = null;
        if (Loader.isModLoaded("botania")) {
            try {
                clazz = Class.forName("vazkii.botania.api.mana.IManaItem");
                getMana = clazz.getMethod("getMana", ItemStack.class);
                getMaxMana = clazz.getMethod("getMaxMana", ItemStack.class);
            } catch (Throwable ignored) {
            }
        }
        IMANA_ITEM = clazz;
        GET_MANA = getMana;
        GET_MAX_MANA = getMaxMana;
    }

    @Override
    public String getName() {
        return "mana";
    }

    @Override
    protected Item resourceDrop() {
        return ItemRegistry.MANA_DROP;
    }

    @Override
    protected TextFormatting titleColor() {
        return TextFormatting.AQUA;
    }

    @Override
    protected String titleKey() {
        return "tooltip.ae2enhanced.mana";
    }

    @Override
    protected String unitLabel() {
        return "Mana";
    }

    @Override
    protected String containerTargetKey() {
        return "TargetMana";
    }

    @Override
    public boolean isContainer(ItemStack stack) {
        return IMANA_ITEM != null && !stack.isEmpty() && IMANA_ITEM.isInstance(stack.getItem());
    }

    @Override
    protected long packetAmount(ItemStack stack) {
        return ItemManaDrop.getAmount(stack);
    }

    @Override
    public List<String> getContainerTooltip(ItemStack container) {
        if (GET_MANA == null || GET_MAX_MANA == null) return null;
        try {
            int stored = (int) GET_MANA.invoke(container.getItem(), container);
            int max = (int) GET_MAX_MANA.invoke(container.getItem(), container);
            List<String> tooltip = new ArrayList<>();
            tooltip.add(TextFormatting.AQUA + I18n.format("tooltip.ae2enhanced.mana.container",
                    NumberFormat.getNumberInstance(Locale.US).format(stored),
                    NumberFormat.getNumberInstance(Locale.US).format(max)));
            tooltip.add(TextFormatting.DARK_GRAY + I18n.format("tooltip.ae2enhanced.left_click_network"));
            return tooltip;
        } catch (Throwable ignored) {
            return null;
        }
    }
}

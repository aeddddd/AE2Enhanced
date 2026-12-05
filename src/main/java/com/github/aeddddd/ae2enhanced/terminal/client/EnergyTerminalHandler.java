package com.github.aeddddd.ae2enhanced.terminal.client;

import com.github.aeddddd.ae2enhanced.item.ItemEnergyDrop;
import com.github.aeddddd.ae2enhanced.item.ItemRegistry;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.IEnergyStorage;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * RF 能量在终端中的无 TII fallback 处理器.
 */
@SideOnly(Side.CLIENT)
public class EnergyTerminalHandler extends AbstractResourceTerminalHandler {

    @Override
    public String getName() {
        return "energy";
    }

    @Override
    protected Item resourceDrop() {
        return ItemRegistry.ENERGY_DROP;
    }

    @Override
    protected TextFormatting titleColor() {
        return TextFormatting.GOLD;
    }

    @Override
    protected String titleKey() {
        return "tooltip.ae2enhanced.energy";
    }

    @Override
    protected String unitLabel() {
        return "FE";
    }

    @Override
    protected String containerTargetKey() {
        return "TargetEnergy";
    }

    @Override
    public boolean isContainer(ItemStack stack) {
        return !stack.isEmpty() && stack.hasCapability(CapabilityEnergy.ENERGY, null);
    }

    @Override
    protected long packetAmount(ItemStack stack) {
        return ItemEnergyDrop.getAmount(stack);
    }

    @Override
    public List<String> getContainerTooltip(ItemStack container) {
        IEnergyStorage cap = container.getCapability(CapabilityEnergy.ENERGY, null);
        if (cap == null) return null;
        List<String> tooltip = new ArrayList<>();
        tooltip.add(TextFormatting.GOLD + I18n.format("tooltip.ae2enhanced.energy.container",
                NumberFormat.getNumberInstance(Locale.US).format(cap.getEnergyStored()),
                NumberFormat.getNumberInstance(Locale.US).format(cap.getMaxEnergyStored())));
        tooltip.add(TextFormatting.DARK_GRAY + I18n.format("tooltip.ae2enhanced.left_click_network"));
        return tooltip;
    }
}

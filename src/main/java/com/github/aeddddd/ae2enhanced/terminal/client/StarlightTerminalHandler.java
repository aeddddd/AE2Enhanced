package com.github.aeddddd.ae2enhanced.terminal.client;

import com.github.aeddddd.ae2enhanced.item.ItemRegistry;
import com.github.aeddddd.ae2enhanced.item.ItemStarlightDrop;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.fml.common.Loader;

import java.util.List;

/**
 * Astral Sorcery Starlight 在终端中的无 TII fallback 处理器.
 * <p>
 * Starlight 目前无容器交互，仅提供 tooltip 与数据包物品提取/存入。
 * </p>
 */
@SideOnly(Side.CLIENT)
public class StarlightTerminalHandler extends AbstractResourceTerminalHandler {

    @Override
    public String getName() {
        return "starlight";
    }

    @Override
    protected Item resourceDrop() {
        return ItemRegistry.STARLIGHT_DROP;
    }

    @Override
    protected TextFormatting titleColor() {
        return TextFormatting.BLUE;
    }

    @Override
    protected String titleKey() {
        return "tooltip.ae2enhanced.starlight";
    }

    @Override
    protected String unitLabel() {
        return "Starlight";
    }

    @Override
    protected long extractAmount() {
        return 1_000L;
    }

    @Override
    protected boolean isAvailable() {
        return Loader.isModLoaded("astralsorcery");
    }

    @Override
    public boolean isContainer(ItemStack stack) {
        return false;
    }

    @Override
    protected long packetAmount(ItemStack stack) {
        return ItemStarlightDrop.getAmount(stack);
    }

    @Override
    public List<String> getContainerTooltip(ItemStack container) {
        return null;
    }
}

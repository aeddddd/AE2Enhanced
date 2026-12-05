package com.github.aeddddd.ae2enhanced.client.gui.widget;

import com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt;
import com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2Theme;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;

public class ModernGuiButton extends GuiButton {
    private boolean selected;
    private boolean toolbarStyle;
    private Ae2ModernArt.Icon icon;
    private String tooltip;

    public ModernGuiButton(int id, int x, int y, int width, int height, String label) {
        super(id, x, y, width, height, label);
    }

    public ModernGuiButton setSelected(boolean selected) {
        this.selected = selected;
        return this;
    }

    /** 左缘 16px 工具条按钮：底图与 ModernImgButton 相同（18×20 toolbar sprite）。 */
    public ModernGuiButton setToolbarStyle(boolean toolbarStyle) {
        this.toolbarStyle = toolbarStyle;
        return this;
    }

    private boolean iconOnly;

    public ModernGuiButton setIconOnly(boolean iconOnly) {
        this.iconOnly = iconOnly;
        return this;
    }

    public ModernGuiButton setIcon(Ae2ModernArt.Icon icon) {
        this.icon = icon;
        return this;
    }

    public ModernGuiButton setTooltip(String tooltip) {
        this.tooltip = tooltip;
        return this;
    }

    public String tooltip() {
        return tooltip == null || tooltip.isEmpty() ? this.displayString : tooltip;
    }

    @Override
    public void drawButton(Minecraft mc, int mouseX, int mouseY, float partialTicks) {
        if (!this.visible) {
            return;
        }
        this.hovered = mouseX >= this.x && mouseY >= this.y
                && mouseX < this.x + this.width && mouseY < this.y + this.height;
        if (toolbarStyle && this.width <= 20 && this.height <= 20) {
            Ae2ModernArt.drawToolbarButton(this.x - 1, this.y + (this.hovered ? 1 : 0),
                    this.hovered || this.selected, this.enabled);
        } else if (!iconOnly) {
            Ae2ModernArt.drawButton(this.x, this.y, this.width, this.height,
                    (this.hovered || this.selected) && this.enabled, this.enabled, 0.0F);
        }
        if (this.icon != null) {
            Ae2ModernArt.drawIcon(this.icon, this.x + (this.width - this.icon.width()) / 2,
                    this.y + (this.height - this.icon.height()) / 2 + (this.hovered ? 1 : 0), 0.0F);
            return;
        }
        String text = mc.fontRenderer.trimStringToWidth(this.displayString, Math.max(0, this.width - 4));
        int textWidth = mc.fontRenderer.getStringWidth(text);
        int baseline = this.y + (this.height - mc.fontRenderer.FONT_HEIGHT) / 2 + 1;
        if (this.enabled && !this.hovered && !this.selected) {
            baseline--;
        }
        mc.fontRenderer.drawString(text, this.x + (this.width - textWidth) / 2, baseline,
                Ae2Theme.buttonTextColor(this.enabled, this.hovered || this.selected), false);
    }
}

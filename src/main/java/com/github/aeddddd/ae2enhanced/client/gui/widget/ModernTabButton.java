package com.github.aeddddd.ae2enhanced.client.gui.widget;

import appeng.client.gui.widgets.GuiTabButton;
import com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.item.ItemStack;

/**
 * AE2 19.x（1.21.1）风格的页签按钮：底图用 {@code states.png} 的 {@code TAB_BUTTON_BACKGROUND}
 * （20×20，19.x 终端页签用的就是它），图标用 19.x 图标或物品渲染（编码区模式页签仍渲染合成台/熔炉物品）。
 *
 * <p>规格对齐 AE2 19.2.17 的 {@code TabButton}：底图 20×20 原尺寸、图标 16×16 画在
 * {@code (x + 2, y + 1)}。父类（{@link GuiTabButton}）的 1.12 精灵绘制被完全跳过。</p>
 */
public class ModernTabButton extends GuiTabButton {

    private final Ae2ModernArt.Icon icon;
    private final ItemStack item;
    private float paintZ;
    private boolean selected;
    private int tabWidth = 20;
    private int tabHeight = 20;

    public ModernTabButton(int x, int y, Ae2ModernArt.Icon icon, String message, RenderItem itemRenderer) {
        super(x, y, 0, message, itemRenderer);
        this.icon = icon;
        this.item = null;
        this.width = 20;
        this.height = 20;
    }

    public ModernTabButton(int x, int y, ItemStack itemStack, String message, RenderItem itemRenderer) {
        super(x, y, itemStack, message, itemRenderer);
        this.icon = null;
        this.item = itemStack;
        this.width = 20;
        this.height = 20;
    }

    public ModernTabButton setPaintZ(float paintZ) {
        this.paintZ = paintZ;
        return this;
    }

    public ModernTabButton setSelected(boolean selected) {
        this.selected = selected;
        return this;
    }

    /**
     * 与 {@link ModernImgButton} 相同：关闭 {@code GuiTabButton} 的 {@code ITooltip}
     * 原生通道，tooltip 只由可拼接终端的统一漏斗绘制一次。
     */
    @Override
    public boolean isVisible() {
        return false;
    }

    /** 19.x 模式页签是 22×22；标题栏的 compatibility tab 是 20×20。 */
    public ModernTabButton setTabSize(int width, int height) {
        this.tabWidth = Math.max(16, width);
        this.tabHeight = Math.max(16, height);
        this.width = this.tabWidth;
        this.height = this.tabHeight;
        return this;
    }

    @Override
    public void drawButton(Minecraft mc, int mouseX, int mouseY, float partialTicks) {
        if (!this.visible) {
            return;
        }
        this.hovered = mouseX >= this.x && mouseY >= this.y
                && mouseX < this.x + this.width && mouseY < this.y + this.height;
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        boolean pushed = com.github.aeddddd.ae2enhanced.client.gui.dock.NinePatch.pushZLevel(this.paintZ);
        try {
            Ae2ModernArt.Icon background;
            if (this.tabWidth >= 22) {
                background = this.selected
                        ? (this.hovered ? Ae2ModernArt.Icon.HORIZONTAL_TAB_FOCUS : Ae2ModernArt.Icon.HORIZONTAL_TAB_SELECTED)
                        : (this.hovered ? Ae2ModernArt.Icon.HORIZONTAL_TAB_FOCUS : Ae2ModernArt.Icon.HORIZONTAL_TAB);
            } else {
                // AE2 的 box tab 两种状态都按原尺寸绘制（focus 为 22×22，会比 20×20 按钮
                // 多出右下 2px 投影）；用九宫格按钮底会把这段投影拉成 4px 深色带。
                background = this.selected || this.hovered
                        ? Ae2ModernArt.Icon.TAB_BUTTON_BACKGROUND_FOCUS
                        : Ae2ModernArt.Icon.TAB_BUTTON_BACKGROUND;
            }
            Ae2ModernArt.drawIcon(background, this.x, this.y, 0.0F);
            if (this.icon != null) {
                Ae2ModernArt.drawIcon(this.icon, this.x + 2, this.y + 1, 0.0F);
            } else if (this.item != null && !this.item.isEmpty()) {
                float previousZ = this.zLevel;
                RenderItem renderItem = mc.getRenderItem();
                float previousItemZ = renderItem.zLevel;
                this.zLevel = 0.0F;
                renderItem.zLevel = 0.0F;
                GlStateManager.enableDepth();
                com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt.prepareItemLighting();
                renderItem.renderItemAndEffectIntoGUI(this.item, this.x + 2,
                        this.y + (this.height - 16) / 2);
                com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt.finishItemLighting();
                // 终端后续按钮仍依赖深度测试表达各自窗口层级。
                GlStateManager.enableDepth();
                renderItem.zLevel = previousItemZ;
                this.zLevel = previousZ;
            }
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        } finally {
            com.github.aeddddd.ae2enhanced.client.gui.dock.NinePatch.popZLevel(pushed);
        }
    }
}

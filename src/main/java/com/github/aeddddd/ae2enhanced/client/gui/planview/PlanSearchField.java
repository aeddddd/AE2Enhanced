package com.github.aeddddd.ae2enhanced.client.gui.planview;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiTextField;
import org.lwjgl.input.Keyboard;

/**
 * 计划视图（合成确认 / CPU 状态）标题栏搜索框.
 *
 * <p>统一创建、重定位、绘制、点击、按键与光标刷新；ESC 放行关闭界面，Enter 失焦，
 * 聚焦时其余按键全部由搜索框消费，避免触发界面快捷键.</p>
 */
public final class PlanSearchField {

    private static final int MAX_LENGTH = 64;
    private static final int HEIGHT = 12;

    private final GuiTextField field;

    public PlanSearchField(int id, int x, int y, int width) {
        this.field = new GuiTextField(id, Minecraft.getMinecraft().fontRenderer, x, y, width, HEIGHT);
        this.field.setMaxStringLength(MAX_LENGTH);
    }

    /** 屏幕尺寸变化后复用同一实例，保留已输入文本. */
    public void relocate(int x, int y, int width) {
        this.field.x = x;
        this.field.y = y;
        this.field.width = width;
    }

    public String text() {
        return this.field.getText();
    }

    public void draw() {
        this.field.drawTextBox();
    }

    public void mouseClicked(int mouseX, int mouseY, int button) {
        this.field.mouseClicked(mouseX, mouseY, button);
    }

    public void updateCursor() {
        this.field.updateCursorCounter();
    }

    /**
     * @return true 表示已消费按键；false 表示未聚焦或 ESC，调用方应继续原按键流程
     */
    public boolean keyTyped(char typedChar, int keyCode, Runnable onChange) {
        if (!this.field.isFocused()) {
            return false;
        }
        if (keyCode == Keyboard.KEY_ESCAPE) {
            return false;
        }
        if (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER) {
            this.field.setFocused(false);
            return true;
        }
        if (this.field.textboxKeyTyped(typedChar, keyCode)) {
            onChange.run();
        }
        return true;
    }

    /** 空文本且未聚焦时的悬停提示条件. */
    public boolean shouldShowHint(int mouseX, int mouseY) {
        return this.field.getText().isEmpty() && !this.field.isFocused()
                && mouseX >= this.field.x && mouseX < this.field.x + this.field.width
                && mouseY >= this.field.y && mouseY < this.field.y + this.field.height;
    }
}

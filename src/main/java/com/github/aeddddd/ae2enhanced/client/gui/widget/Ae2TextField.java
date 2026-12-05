package com.github.aeddddd.ae2enhanced.client.gui.widget;

import com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt;
import com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2Theme;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiTextField;

public final class Ae2TextField extends GuiTextField {
    private boolean enabled = true;
    private final FontRenderer font;
    private String placeholder = "";
    private boolean drawBackground = true;
    private int textInsetX = 4;

    public Ae2TextField(int id, FontRenderer font, int x, int y, int width) {
        super(id, font, x, y, width, Ae2Theme.FIELD_HEIGHT);
        this.font = font;
        setEnableBackgroundDrawing(false);
        setTextColor(Ae2Theme.TEXT);
    }

    public void setPlaceholder(String placeholder) {
        this.placeholder = placeholder == null ? "" : placeholder;
    }

    /**
     * 使用背景已烘焙进父 GUI 贴图的输入框：不重复画主题底板，并把文本起点右移给图标留位.
     */
    public Ae2TextField hideBackground(int insetX) {
        this.drawBackground = false;
        this.textInsetX = Math.max(0, insetX);
        return this;
    }

    public boolean isMouseIn(int mouseX, int mouseY) {
        return mouseX >= this.x && mouseX < this.x + this.width
                && mouseY >= this.y && mouseY < this.y + this.height;
    }

    public void selectAll() {
        setCursorPositionEnd();
        setSelectionPos(0);
    }

    public void setBounds(int x, int y, int width) {
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = Ae2Theme.FIELD_HEIGHT;
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        this.enabled = enabled;
    }

    @Override
    public boolean mouseClicked(int mouseX, int mouseY, int mouseButton) {
        if (mouseButton == 1 && isMouseIn(mouseX, mouseY)) {
            setText("");
            setFocused(true);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, mouseButton);
    }

    @Override
    public void drawTextBox() {
        int paintX = this.x;
        int paintY = this.y;
        if (drawBackground) {
            Ae2ModernArt.drawTextField(paintX, paintY, this.width, this.height,
                    this.isFocused(), this.enabled, 0.0F);
        }
        // GuiTextField 在 enableBackgroundDrawing=false 时把文本画在 x/y 原点，正好压在
        // 主题边框左上角。这里临时把绘制原点内移，只影响文本/光标，不影响命中区。
        this.x = paintX + textInsetX;
        this.y = paintY + Math.max(1, (this.height - 8) / 2);
        try {
            super.drawTextBox();
        } finally {
            this.x = paintX;
            this.y = paintY;
        }
        if (!this.isFocused() && this.getText().isEmpty() && !this.placeholder.isEmpty()) {
            this.font.drawString(this.placeholder, paintX + textInsetX, paintY + 3, Ae2Theme.MUTED);
        }
    }
}

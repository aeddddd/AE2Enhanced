package com.github.aeddddd.ae2enhanced.client.gui.widget;

import appeng.client.ActionKey;
import appeng.core.AppEng;
import net.minecraft.client.gui.GuiTextField;
import org.lwjgl.input.Keyboard;

/**
 * 终端搜索框的共用按键行为.
 *
 * <p>顺序固定为：未聚焦时 F 键触发 JEI/HEI 悬停搜索 → TOGGLE_FOCUS 切换聚焦 →
 * 聚焦时 Enter 失焦 → 空文本吞掉空格 → 自动聚焦 → 文本框输入.
 * 返回 false 表示未消费，调用方应继续 {@code super.keyTyped}.</p>
 */
public final class TerminalSearchKeys {

    private TerminalSearchKeys() {
    }

    public static boolean handle(char typedChar, int keyCode, GuiTextField field,
            boolean autoFocus, boolean pointerInSearchArea,
            Runnable jeiSearch, Runnable afterTyping) {
        if (keyCode == Keyboard.KEY_F && !field.isFocused()) {
            jeiSearch.run();
            return true;
        }
        if (AppEng.proxy.isActionKey(ActionKey.TOGGLE_FOCUS, keyCode)) {
            field.setFocused(!field.isFocused());
            return true;
        }
        if (field.isFocused() && keyCode == Keyboard.KEY_RETURN) {
            field.setFocused(false);
            return true;
        }
        if (typedChar == ' ' && field.getText().isEmpty()) {
            return true;
        }
        boolean wasFocused = field.isFocused();
        if (autoFocus && !wasFocused && pointerInSearchArea) {
            field.setFocused(true);
        }
        if (field.textboxKeyTyped(typedChar, keyCode)) {
            afterTyping.run();
            return true;
        }
        if (!wasFocused) {
            field.setFocused(false);
        }
        return false;
    }
}

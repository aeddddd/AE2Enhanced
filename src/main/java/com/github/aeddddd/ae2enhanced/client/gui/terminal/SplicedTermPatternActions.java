package com.github.aeddddd.ae2enhanced.client.gui.terminal;

import com.github.aeddddd.ae2enhanced.dock.model.FixedTerminalOptions;
import net.minecraft.client.gui.GuiButton;

/**
 * 编码/工作区按钮到 {@code PacketOmniTermAction} 的路由.
 *
 * <p>动作名与取值是既有线格式：编码按钮的 shift/merge 四值矩阵、处理/合成模式与替换开关
 * 都必须逐字保持不变. 本类只做身份映射，不持有布局或容器状态.</p>
 */
final class SplicedTermPatternActions {

    static final class Action {
        final String name;
        final String value;
        /** 需要切换的工作区；null 表示只发动作. */
        final FixedTerminalOptions.WorkspaceMode workspace;

        Action(String name, String value, FixedTerminalOptions.WorkspaceMode workspace) {
            this.name = name;
            this.value = value;
            this.workspace = workspace;
        }
    }

    private final GuiButton clearCrafting;
    private final GuiButton patternCrafting;
    private final GuiButton patternProcessing;
    private final GuiButton substituteEnabled;
    private final GuiButton substituteDisabled;
    private final GuiButton clearPattern;
    private final GuiButton encode;

    SplicedTermPatternActions(GuiButton clearCrafting, GuiButton patternCrafting,
            GuiButton patternProcessing, GuiButton substituteEnabled, GuiButton substituteDisabled,
            GuiButton clearPattern, GuiButton encode) {
        this.clearCrafting = clearCrafting;
        this.patternCrafting = patternCrafting;
        this.patternProcessing = patternProcessing;
        this.substituteEnabled = substituteEnabled;
        this.substituteDisabled = substituteDisabled;
        this.clearPattern = clearPattern;
        this.encode = encode;
    }

    Action route(GuiButton button, boolean shift, boolean merge) {
        if (button == null) {
            return null;
        }
        if (button == this.clearCrafting) {
            return simple("ClearCrafting");
        }
        if (button == this.patternCrafting) {
            return craftMode(false);
        }
        if (button == this.patternProcessing) {
            return craftMode(true);
        }
        if (button == this.substituteEnabled) {
            return substitute(true);
        }
        if (button == this.substituteDisabled) {
            return substitute(false);
        }
        if (button == this.clearPattern) {
            return simple("ClearPattern");
        }
        if (button == this.encode) {
            return encode(shift, merge);
        }
        return null;
    }

    static Action craftMode(boolean processing) {
        return new Action("CraftMode", craftModeValue(processing),
                processing ? FixedTerminalOptions.WorkspaceMode.PATTERN_PROCESSING
                        : FixedTerminalOptions.WorkspaceMode.PATTERN_CRAFTING);
    }

    static Action substitute(boolean enabledButtonClicked) {
        // 两颗按钮按状态切换可见性：点“已启用”图标表示关闭，反之开启。
        return new Action("Substitute", enabledButtonClicked ? "0" : "1", null);
    }

    static Action encode(boolean shift, boolean merge) {
        // 1/2=不合并（普通/shift），3/4=合并相同输出（普通/shift）。
        return new Action("Encode", shift ? (merge ? "4" : "2") : (merge ? "3" : "1"), null);
    }

    static Action scroll(int offset) {
        return new Action("Scroll", Integer.toString(offset), null);
    }

    static String craftModeValueForWorkspace(FixedTerminalOptions.WorkspaceMode workspace) {
        return workspace == FixedTerminalOptions.WorkspaceMode.PATTERN_PROCESSING ? "1" : "0";
    }

    private static Action simple(String name) {
        return new Action(name, "1", null);
    }

    private static String craftModeValue(boolean processing) {
        return processing ? "1" : "0";
    }
}

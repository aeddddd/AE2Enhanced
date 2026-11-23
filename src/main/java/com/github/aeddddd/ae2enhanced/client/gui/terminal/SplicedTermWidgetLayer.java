package com.github.aeddddd.ae2enhanced.client.gui.terminal;

import com.github.aeddddd.ae2enhanced.client.gui.dock.DockManager;
import com.github.aeddddd.ae2enhanced.client.gui.dock.ModulePanel;
import com.github.aeddddd.ae2enhanced.client.gui.panel.CraftingPanel;
import com.github.aeddddd.ae2enhanced.client.gui.panel.PatternEncodingPanel;
import com.github.aeddddd.ae2enhanced.client.gui.widget.ModernImgButton;
import com.github.aeddddd.ae2enhanced.client.gui.widget.ModernTabButton;
import com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm;
import com.github.aeddddd.ae2enhanced.dock.model.DockRect;
import com.github.aeddddd.ae2enhanced.dock.model.FixedTerminalOptions;
import net.minecraft.client.gui.GuiButton;

/** 五区固定终端的原生按钮布局；没有窗口拖动或编辑器坐标。 */
final class SplicedTermWidgetLayer {
    private final DockManager dock;

    SplicedTermWidgetLayer(DockManager dock) {
        this.dock = dock;
    }

    private static void setVisible(GuiButton button, boolean shown) {
        if (button == null) return;
        button.visible = shown;
        if (!shown) {
            button.x = -1000;
            button.y = -1000;
        }
    }

    /**
     * 左侧竖向工具栏：{@code 0} 号位留给“仓库/样板管理终端”切换，排序、视图、
     * 方向、搜索、设置依次向下。之前把切换按钮放在 {@code panel.y - 22}，
     * 列表较高时 {@code panel.y} 接近 0，按钮会直接跑出屏幕。
     */
    void layoutList(ModulePanel panel, ModernImgButton sortBy, ModernImgButton viewMode,
            ModernImgButton sortDir, ModernImgButton searchMode, ModernTabButton craftingStatus) {
        int x = Math.max(0, panel.x - 16);
        int top = panel.y + 3;
        ModernImgButton[] buttons = {sortBy, viewMode, sortDir, searchMode};
        for (int index = 0; index < buttons.length; index++) {
            buttons[index].x = x;
            buttons[index].y = top + (index + 1) * 22;
            buttons[index].setPaintZ(750.0F);
            setVisible(buttons[index], panel.visible && titleBarUnobscured(panel));
        }
        craftingStatus.x = panel.x + panel.width - 24;
        craftingStatus.y = panel.y - 5;
        craftingStatus.setPaintZ(750.0F);
        setVisible(craftingStatus, panel.visible && titleBarUnobscured(panel));
    }

    void layoutCrafting(ModulePanel panel, ModernImgButton clear) {
        boolean shown = panel instanceof CraftingPanel && panel.visible && contentUnobscured(panel);
        if (shown) {
            CraftingPanel crafting = (CraftingPanel) panel;
            clear.x = crafting.clearButtonX();
            clear.y = crafting.clearButtonY();
        }
        clear.setPaintZ(750.0F);
        setVisible(clear, shown);
    }

    void layoutWorkspaceCraft(CraftingPanel panel, ModernTabButton tab, boolean selected) {
        // mode-tab 是工作区切换器，不是内容按钮：只要该工作区可见就应稳定显示，
        // 不能被设置浮层/邻近附件的内容遮挡判定隐藏。
        boolean shown = panel.visible;
        // 直接合成与编码合成/处理共用 19.x 原生 mode-tab 第 0 格：
        // PatternEncodingPanel 的编码/处理页签用 index 1/2，index 0 留给直接合成。
        // 不能再把页签挂在 LIST 最后一行的右端（会和编码区右侧页签重复、越区）。
        tab.x = panel.x + 8 + PatternEncodingPanel.MODE_TAB_X;
        tab.y = panel.y + 15 + PatternEncodingPanel.MODE_TAB_Y;
        tab.setPaintZ(750.0F);
        tab.setSelected(selected);
        setVisible(tab, shown);
    }

    /**
     * 三模式统一页签列：直接合成 index 0，编码合成 index 1，处理 index 2。
     * 页签始终可见（包括直接合成工作区），用来填满 footer 右侧 mode-tab 竖条；
     * 点击编码/处理页签会切换 workspace，而不是只在编码面板内部切换。
     */
    void layoutPattern(PatternEncodingPanel panel, int footerX, int footerY,
            ContainerSplicedTerm container, PatternWidgets widgets,
            FixedTerminalOptions.WorkspaceMode workspace) {
        boolean visible = panel.visible && contentUnobscured(panel);
        boolean craftMode = container.isPatternCraftMode();
        float z = 750.0F;
        setVisible(widgets.craftTab, true);
        setVisible(widgets.processTab, true);
        widgets.craftTab.setPaintZ(z);
        widgets.processTab.setPaintZ(z);
        widgets.craftTab.setSelected(workspace == FixedTerminalOptions.WorkspaceMode.PATTERN_CRAFTING);
        widgets.processTab.setSelected(workspace == FixedTerminalOptions.WorkspaceMode.PATTERN_PROCESSING);
        int tabX = footerX + 8 + PatternEncodingPanel.MODE_TAB_X;
        widgets.craftTab.x = tabX;
        widgets.craftTab.y = footerY + 15 + PatternEncodingPanel.MODE_TAB_Y + 21;
        widgets.processTab.x = tabX;
        widgets.processTab.y = footerY + 15 + PatternEncodingPanel.MODE_TAB_Y + 42;

        boolean substituteShown = visible && craftMode;
        setVisible(widgets.substituteEnabled, substituteShown && container.isSubstitute());
        setVisible(widgets.substituteDisabled, substituteShown && !container.isSubstitute());
        setVisible(widgets.clear, visible);
        setVisible(widgets.encode, visible);
        widgets.substituteEnabled.setPaintZ(z);
        widgets.substituteDisabled.setPaintZ(z);
        widgets.clear.setPaintZ(z);
        widgets.encode.setPaintZ(z);
        widgets.substituteEnabled.x = panel.actionX(0);
        widgets.substituteEnabled.y = panel.actionY(0);
        widgets.substituteDisabled.x = panel.actionX(0);
        widgets.substituteDisabled.y = panel.actionY(0);
        widgets.clear.x = panel.actionX(1);
        widgets.clear.y = panel.actionY(1);
        widgets.encode.x = panel.actionX(2);
        widgets.encode.y = panel.actionY(2);
    }

    private boolean contentUnobscured(ModulePanel panel) {
        return panel != null && dock.isAreaUnobscured(panel, new DockRect(
                panel.contentLeft(), panel.contentTop(), panel.contentWidth(), panel.contentHeight()));
    }

    private boolean titleBarUnobscured(ModulePanel panel) {
        return panel != null && dock.isAreaUnobscured(panel,
                new DockRect(panel.x, panel.y, panel.width, ModulePanel.TITLE_BAR_HEIGHT));
    }

    static final class PatternWidgets {
        private final ModernTabButton craftTab;
        private final ModernTabButton processTab;
        private final ModernImgButton substituteEnabled;
        private final ModernImgButton substituteDisabled;
        private final ModernImgButton clear;
        private final ModernImgButton encode;

        PatternWidgets(ModernTabButton craftTab, ModernTabButton processTab,
                ModernImgButton substituteEnabled, ModernImgButton substituteDisabled,
                ModernImgButton clear, ModernImgButton encode) {
            this.craftTab = craftTab;
            this.processTab = processTab;
            this.substituteEnabled = substituteEnabled;
            this.substituteDisabled = substituteDisabled;
            this.clear = clear;
            this.encode = encode;
        }
    }
}

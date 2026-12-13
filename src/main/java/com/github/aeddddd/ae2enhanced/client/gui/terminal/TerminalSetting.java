package com.github.aeddddd.ae2enhanced.client.gui.terminal;

import com.github.aeddddd.ae2enhanced.dock.model.DockRect;

/** 设置浮窗内的局部坐标；绘制、悬停和点击共用同一矩形。 */
enum TerminalSetting {
    ROW_MINUS(100, 26, 16, 16), ROW_PLUS(120, 26, 16, 16),
    COLUMN_MINUS(100, 50, 16, 16), COLUMN_PLUS(120, 50, 16, 16),
    LIST(8, 74, 160, 16), WORKSPACE(8, 96, 160, 16),
    UPGRADE(8, 120, "upgrade"), MANAGEMENT(100, 120, "crafting_management"),
    STORAGE(8, 134, "storage"), TOOLKIT(100, 134, "network_toolkit"),
    VIEWCELL(8, 148, "viewcell");

    final DockRect bounds;
    final String module;

    TerminalSetting(int x, int y, int width, int height) {
        this(x, y, width, height, null);
    }

    TerminalSetting(int x, int y, String module) {
        this(x, y, 72, 12, module);
    }

    TerminalSetting(int x, int y, int width, int height, String module) {
        this.bounds = new DockRect(x, y, width, height);
        this.module = module;
    }

    static TerminalSetting at(int x, int y) {
        for (TerminalSetting setting : values()) {
            if (setting.bounds.contains(x, y)) return setting;
        }
        return null;
    }
}

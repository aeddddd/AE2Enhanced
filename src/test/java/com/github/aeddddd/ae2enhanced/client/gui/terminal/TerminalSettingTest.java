package com.github.aeddddd.ae2enhanced.client.gui.terminal;

import com.github.aeddddd.ae2enhanced.dock.model.DockRect;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class TerminalSettingTest {
    @Test
    void controlsRejectGapsAndPanelMargins() {
        for (TerminalSetting setting : TerminalSetting.values()) {
            DockRect r = setting.bounds;
            assertSame(setting, TerminalSetting.at(r.x(), r.y()));
            assertSame(setting, TerminalSetting.at(r.right() - 1, r.bottom() - 1));
            assertNull(TerminalSetting.at(r.right(), r.y()));
            assertNull(TerminalSetting.at(r.x(), r.bottom()));
        }
        assertNull(TerminalSetting.at(2, 75));
        assertNull(TerminalSetting.at(118, 30));
        assertNull(TerminalSetting.at(110, 150));
    }
}

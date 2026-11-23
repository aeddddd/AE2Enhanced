package com.github.aeddddd.ae2enhanced.client.gui.terminal;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** tooltip 只能有一个入口：宿主不得再显式调用 TooltipBridge，否则与 Mixin 重复绘制。 */
class TooltipRoutingTest {

    @Test
    void hostDoesNotCallTooltipBridgeTwice() throws Exception {
        Path source = Paths.get("src/main/java/com/github/aeddddd/ae2enhanced/client/gui/terminal/GuiSplicedTerm.java");
        String text = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
        assertFalse(text.contains("TerminalTooltipBridge.onRenderHoveredToolTip"));
        assertTrue(text.contains("settingsOpen && settingsRect().contains"));
    }
}

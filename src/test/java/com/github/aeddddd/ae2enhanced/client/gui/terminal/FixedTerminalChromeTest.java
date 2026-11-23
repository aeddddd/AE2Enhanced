package com.github.aeddddd.ae2enhanced.client.gui.terminal;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.*;

/** footer 板面与工作区页签的源码级守护：两者都曾把像素画到窗口外或透出世界。 */
class FixedTerminalChromeTest {

    private static final Path CHROME = Paths.get(
            "src/main/java/com/github/aeddddd/ae2enhanced/client/gui/terminal/FixedTerminalChrome.java");
    private static final Path WIDGETS = Paths.get(
            "src/main/java/com/github/aeddddd/ae2enhanced/client/gui/terminal/SplicedTermWidgetLayer.java");

    private static String read(Path path) throws Exception {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    @Test
    void footerOnlyBlitsTheNativeBottomStrip() throws Exception {
        String text = read(CHROME);
        int strip = text.indexOf("stripFixed(texture, sourceY, height, root.x(), footerTop, 195, zLevel)");
        assertTrue(strip >= 0, "footer 必须直接贴 19.x 原生底部条带");
        assertFalse(text.contains("Gui.drawRect(root.x(), footerTop, root.x() + mainWidth"),
                "footer 不得用 mainWidth 宽的 PLATE 铺底来掩盖扩列");
        assertFalse(text.contains("fillFooterRightMargin"),
                "不得再补无功能 19px PLATE 柱");
        assertFalse(text.contains("drawFooterFrame"),
                "footer 不得在 mainWidth 处二次收边");
        assertFalse(text.contains("drawFooterExtension"), "不允许再单独补一条扩列板面");
        assertFalse(text.contains("Math.max(195, options.mainWidth())"),
                "footer 不能随 extraColumns 拉伸");
    }

    @Test
    void footerRightMarginIsNativeTransparentAndCoveredByAttachments() throws Exception {
        Path textures = Paths.get("src/main/resources/assets/ae2enhanced/textures/gui/ae2modern");
        String[][] cases = {
                {"terminal.png", "71"}, {"crafting.png", "71"},
                {"pattern.png", "71"}, {"patternaccessterminal.png", "125"}};
        for (String[] testCase : cases) {
            BufferedImage image = ImageIO.read(textures.resolve(testCase[0]).toFile());
            int top = Integer.parseInt(testCase[1]);
            // 条带最顶行是 195 宽；主体 x=176..194 是 alpha=0，
            // 由 mode-tab + 3×3 附件覆盖，而不是再画 PLATE 填充柱。
            assertTrue((image.getRGB(180, top) >>> 24) != 0,
                    testCase[0] + " top row must be opaque");
            for (int y : new int[] {top + 9, top + 40, top + 90}) {
                assertEquals(0, image.getRGB(180, y) >>> 24,
                        testCase[0] + " body x=180 y=" + y + " must be transparent");
            }
        }
        String chrome = read(CHROME);
        assertFalse(chrome.contains("fillFooterRightMargin"),
                "不得再保留无功能 19px PLATE 填充");
    }

    @Test
    void workspaceCraftTabUsesNativeModeTabSlot() throws Exception {
        String text = read(WIDGETS);
        int method = text.indexOf("void layoutWorkspaceCraft");
        assertTrue(method >= 0);
        String body = text.substring(method, Math.min(text.length(), method + 700));
        assertTrue(body.contains("panel.x + 8 + PatternEncodingPanel.MODE_TAB_X"),
                "直接合成页签必须复用原生 mode-tab 列");
        assertTrue(body.contains("panel.y + 15 + PatternEncodingPanel.MODE_TAB_Y"),
                "直接合成页签必须落在 mode-tab 第 0 格");
        assertFalse(body.contains("panel.y - 16"),
                "页签不能挂到 LIST 末行右端");
        assertFalse(body.contains("panel.x + panel.width - 24"),
                "页签不能贴 footer 右缘形成重复入口");
    }
}

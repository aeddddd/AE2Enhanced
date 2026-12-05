package com.github.aeddddd.ae2enhanced.client.gui.terminal;

import com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt;
import com.github.aeddddd.ae2enhanced.client.gui.dock.NinePatch;
import com.github.aeddddd.ae2enhanced.client.gui.panel.ExtraPanelMetrics;
import com.github.aeddddd.ae2enhanced.dock.model.DockRect;
import com.github.aeddddd.ae2enhanced.dock.model.FixedTerminalOptions;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.ResourceLocation;

/** 五区固定终端的 19.2.17 条带 chrome；只读 Profile，不写面板或槽位状态。 */
public final class FixedTerminalChrome {
    private FixedTerminalChrome() {
    }

    /** 主面：只画标题条 + LIST 行（宽屏按 9 列槽井周期扩展）。 */
    public static void drawMain(DockRect root, FixedTerminalOptions options, float zLevel) {
        if (root == null || options == null) {
            return;
        }
        ResourceLocation workspaceTexture = workspaceTexture(options.workspace());
        ResourceLocation listTexture = options.listMode() == FixedTerminalOptions.ListMode.INTERFACE
                ? Ae2ModernArt.PATTERN_ACCESS : workspaceTexture;

        stripHeader(listTexture, root.x(), root.y(), root.width(), zLevel);
        for (int row = 0; row < options.rows(); row++) {
            int srcY = row == 0 ? 17 : row == options.rows() - 1 ? 53 : 35;
            if (options.listMode() == FixedTerminalOptions.ListMode.INTERFACE) {
                srcY = row == 0 ? 17 : row == options.rows() - 1 ? 89 : 53;
            }
            stripSlotRow(listTexture, srcY, root.x(), root.y() + 17 + row * 18,
                    root.width(), zLevel);
        }
        FontRenderer font = Minecraft.getMinecraft().fontRenderer;
        String title = I18n.format(options.listMode() == FixedTerminalOptions.ListMode.INTERFACE
                ? "gui.ae2enhanced.spliced_term.interface_terminal.title"
                : "gui.ae2enhanced.spliced_term.title");
        // 搜索范围按钮已移到左栏，标题两页都从 x+8 起，宽度按搜索框左边界动态计算。
        int titleX = 8;
        int searchWidth = Math.max(60, Math.min(140, root.width() / 2));
        int searchLeft = root.width() - searchWidth - 8;
        int titleWidth = Math.max(40, searchLeft - titleX - 4);
        font.drawString(font.trimStringToWidth(title, titleWidth),
                root.x() + titleX, root.y() + 6, Ae2ModernArt.OUTLINE, false);
    }

    /**
     * 底部区：工作区 + 玩家背包的内容恒 195px 宽。
     *
     * <p>直接使用 19.2.17 {@code base_terminal.json} 的 bottom 条带：
     * {@code crafting.png}/{@code pattern.png} 取 {@code (0,71,195,180)}，
     * {@code terminal.png} 取 {@code (0,71,195,99)}。条带本身已经包含工作区块、
     * 9×3 背包与 9×1 快捷栏的槽井，不能再自绘近似槽带，也不能用 PLATE 把
     * 扩列后的无功能宽度铺到屏幕底部。</p>
     */
    public static void drawFooter(DockRect root, FixedTerminalOptions options, float zLevel) {
        if (root == null || options == null) {
            return;
        }
        boolean workspaceHidden = options.workspace() == FixedTerminalOptions.WorkspaceMode.NONE;
        boolean interfaceOnly = options.listMode() == FixedTerminalOptions.ListMode.INTERFACE
                && workspaceHidden;
        int height = workspaceHidden ? SplicedTermDefaultLayout.PLAYER_HEIGHT
                : SplicedTermDefaultLayout.WORKSPACE_HEIGHT + SplicedTermDefaultLayout.PLAYER_HEIGHT;
        int sourceY = interfaceOnly ? 125 : 71;
        ResourceLocation texture = interfaceOnly
                ? Ae2ModernArt.PATTERN_ACCESS : workspaceTexture(options.workspace());
        int footerTop = root.y();
        stripFixed(texture, sourceY, height, root.x(), footerTop, 195, zLevel);
        // 不补 PLATE：footer 右侧 19px 由 mode-tab 竖条 + 3×3 真实附件覆盖，
        // 原生条带 alpha 缺口不再用填充柱掩盖。

        FontRenderer font = Minecraft.getMinecraft().fontRenderer;
        int bottom = root.y() + height;
        if (!workspaceHidden) {
            String label = options.workspace() == FixedTerminalOptions.WorkspaceMode.CRAFTING
                    ? I18n.format("gui.ae2enhanced.spliced_term.crafting")
                    : I18n.format("gui.ae2enhanced.spliced_term.pattern");
            font.drawString(label, root.x() + 8, bottom - 177, Ae2ModernArt.OUTLINE, false);
        }
        font.drawString(I18n.format("container.inventory"), root.x() + 8, bottom - 95,
                Ae2ModernArt.OUTLINE, false);
    }
    private static ResourceLocation workspaceTexture(FixedTerminalOptions.WorkspaceMode workspace) {
        if (workspace == FixedTerminalOptions.WorkspaceMode.NONE) return Ae2ModernArt.TERMINAL;
        if (workspace == FixedTerminalOptions.WorkspaceMode.CRAFTING) return Ae2ModernArt.CRAFTING;
        return Ae2ModernArt.PATTERN;
    }

    /** 固定 195 宽的条带（footer 不随 extraColumns 扩展）。 */
    private static void stripFixed(ResourceLocation texture, int sourceY, int height,
            int x, int y, int width, float zLevel) {
        if (width > 0) {
            Ae2ModernArt.blit(texture, 256, 256, 0, sourceY, Math.min(width, 195), height,
                    x, y, zLevel);
        }
    }

    /**
     * 标题条：{@code 0..170} 是标题/搜索/右端控件，{@code 170..195} 是右边框。
     * 宽屏只把中间的板面延长，不能复制搜索框，也不能把右边框整体右移。
     */
    private static void stripHeader(ResourceLocation texture, int x, int y, int width,
            float zLevel) {
        if (width <= 195) {
            stripFixed(texture, 0, 17, x, y, width, zLevel);
            return;
        }
        Ae2ModernArt.blit(texture, 256, 256, 0, 0, 170, 17, x, y, zLevel);
        int filled = 170;
        int remaining = width - 195;
        while (remaining > 0) {
            int slice = Math.min(remaining, 6);
            Ae2ModernArt.blitScaled(texture, 256, 256, 169, 0, 6, 17,
                    x + filled, y, slice, 17, zLevel);
            filled += slice;
            remaining -= slice;
        }
        Ae2ModernArt.blit(texture, 256, 256, 170, 0, 25, 17, x + filled, y, zLevel);
    }

    /**
     * LIST 行：按 9 列槽井的 18px 周期复制源图 {@code x=8..26}，再贴回 25px 右边框。
     * 这样新增列的槽井、1px 分隔线与右侧滚动条位置都与第 10 列之后的真实槽位对齐。
     */
    private static void stripSlotRow(ResourceLocation texture, int sourceY, int x, int y,
            int width, float zLevel) {
        if (width <= 195) {
            stripFixed(texture, sourceY, 18, x, y, width, zLevel);
            return;
        }
        Ae2ModernArt.blit(texture, 256, 256, 0, sourceY, 170, 18, x, y, zLevel);
        int filled = 170;
        int remaining = width - 195;
        while (remaining >= ExtraPanelMetrics.SLOT_SIZE) {
            Ae2ModernArt.blit(texture, 256, 256, 8, sourceY, ExtraPanelMetrics.SLOT_SIZE, 18,
                    x + filled, y, zLevel);
            filled += ExtraPanelMetrics.SLOT_SIZE;
            remaining -= ExtraPanelMetrics.SLOT_SIZE;
        }
        if (remaining > 0) {
            Ae2ModernArt.blitScaled(texture, 256, 256, 24, sourceY, 2, 18,
                    x + filled, y, remaining, 18, zLevel);
            filled += remaining;
        }
        Ae2ModernArt.blit(texture, 256, 256, 170, sourceY, 25, 18, x + filled, y, zLevel);
    }

    /**
     * 1×N 升级条：按 {@code extra_panels.png} 的单槽边框拼出连续列。
     *
     * <p>首行取 {@code (0,0,23,23)}（含顶部/左右边框），中间行取 {@code (0,5,23,18)}，
     * 末行取 {@code (0,5,23,25)}（含底边与阴影）。总高 {@code 18*N+12}，与
     * {@link ExtraPanelMetrics#columnHeight(int)} 一致。</p>
     */
    public static void drawUpgradeColumn(int x, int y, int rows, float zLevel) {
        drawUpgradeColumnBody(x, y, rows, -1, zLevel);
    }

    /** 1×N 升级条 + 右侧 7px 滚动条槽（本体系列共 30px 根宽）。 */
    public static void drawUpgradeColumnWithScrollbar(int x, int y, int rows, float zLevel) {
        drawUpgradeColumnBody(x, y, rows, x + ExtraPanelMetrics.COLUMN_BODY_WIDTH, zLevel);
    }

    /**
     * @param gutterX 滚动条槽左缘；{@code < 0} 表示不带滚动条槽，保持原图 23px 宽。
     */
    private static void drawUpgradeColumnBody(int x, int y, int rows, int gutterX, float zLevel) {
        int visibleRows = Math.max(1, rows);
        int height = ExtraPanelMetrics.columnHeight(visibleRows);
        int bodyWidth = gutterX < 0
                ? ExtraPanelMetrics.COLUMN_WIDTH : ExtraPanelMetrics.COLUMN_BODY_WIDTH;
        Ae2ModernArt.blit(Ae2ModernArt.EXTRA_PANELS, 128, 128, 0, 0, bodyWidth, 23, x, y, zLevel);
        for (int row = 1; row < visibleRows; row++) {
            int rowY = y + 5 + row * ExtraPanelMetrics.SLOT_SIZE;
            int sourceHeight = row == visibleRows - 1 ? 25 : ExtraPanelMetrics.SLOT_SIZE;
            Ae2ModernArt.blit(Ae2ModernArt.EXTRA_PANELS, 128, 128, 0, 5, bodyWidth, sourceHeight,
                    x, rowY, zLevel);
        }
        if (gutterX >= 0) {
            int chromeX = gutterX + ExtraPanelMetrics.SCROLLBAR_WIDTH;
            drawScrollbarGutter(gutterX, y, height, zLevel);
            // 右侧 2px 白高光 + 深描边移到滚动条槽之外，滑块不再悬在面板右边框外。
            Ae2ModernArt.blit(Ae2ModernArt.EXTRA_PANELS, 128, 128, 21, 0, 2, 23,
                    chromeX, y, zLevel);
            for (int row = 1; row < visibleRows; row++) {
                int rowY = y + 5 + row * ExtraPanelMetrics.SLOT_SIZE;
                int sourceHeight = row == visibleRows - 1 ? 25 : ExtraPanelMetrics.SLOT_SIZE;
                Ae2ModernArt.blit(Ae2ModernArt.EXTRA_PANELS, 128, 128, 21, 5, 2, sourceHeight,
                        chromeX, rowY, zLevel);
            }
        }
        // 原图左列是共享边（中段为底板、上下透明）：最后补 1px 深描边，独立悬挂时不会露黑缝。
        Gui.drawRect(x, y, x + 1, y + height, Ae2ModernArt.OUTLINE);
    }

    /** 3×3 附件面板：19.x {@code extra_panels.png} 的 {@code (69,62,59,66)} 原样切片。 */
    public static void drawExtraPanel3x3(int x, int y, float zLevel) {
        Ae2ModernArt.blit(Ae2ModernArt.EXTRA_PANELS, 128, 128, 69, 62,
                ExtraPanelMetrics.GRID_WIDTH, ExtraPanelMetrics.GRID_HEIGHT, x, y, zLevel);
        // 左列透明是原图的共享边；补 1px 深描边，避免独立悬挂时出现黑缝。
        Gui.drawRect(x, y, x + 1, y + ExtraPanelMetrics.GRID_HEIGHT, Ae2ModernArt.OUTLINE);
    }

    /** 3×3 附件 + 右侧 7px 滚动条槽（storage 的 66px 根宽）。 */
    public static void drawExtraPanel3x3WithScrollbar(int x, int y, float zLevel) {
        int height = ExtraPanelMetrics.GRID_HEIGHT;
        Ae2ModernArt.blit(Ae2ModernArt.EXTRA_PANELS, 128, 128, 69, 62,
                ExtraPanelMetrics.GRID_BODY_WIDTH, height, x, y, zLevel);
        int gutterX = x + ExtraPanelMetrics.GRID_BODY_WIDTH;
        drawScrollbarGutter(gutterX, y, height, zLevel);
        Ae2ModernArt.blit(Ae2ModernArt.EXTRA_PANELS, 128, 128, 126, 62, 2, height,
                gutterX + ExtraPanelMetrics.SCROLLBAR_WIDTH, y, zLevel);
        Gui.drawRect(x, y, x + 1, y + height, Ae2ModernArt.OUTLINE);
        // 底/右收边：滚动条槽与右描边拼接处不能留 1px 缺口。
        Gui.drawRect(x, y + height - 1, x + ExtraPanelMetrics.GRID_TOTAL_WIDTH,
                y + height, Ae2ModernArt.OUTLINE);
        Gui.drawRect(x + ExtraPanelMetrics.GRID_TOTAL_WIDTH - 1, y,
                x + ExtraPanelMetrics.GRID_TOTAL_WIDTH, y + height, Ae2ModernArt.OUTLINE);
    }

    /**
     * 滚动条槽：7px 宽，顶/底边框与所在附件的 1px 深描边、3px 底部阴影对齐。
     *
     * <p>19.2.17 的终端只在纹理里画一条灰色滑轨、不画独立轨道框；这里也不再叠
     * {@code LINE}/{@code OUTLINE} 方框，否则滑块看起来像脱离面板的独立控件。</p>
     */
    private static void drawScrollbarGutter(int x, int y, int height, float zLevel) {
        int width = ExtraPanelMetrics.SCROLLBAR_WIDTH;
        boolean pushed = NinePatch.pushZLevel(zLevel);
        try {
            Gui.drawRect(x, y, x + width, y + height, Ae2ModernArt.PLATE);
            Gui.drawRect(x, y, x + width, y + 1, Ae2ModernArt.OUTLINE);
            Gui.drawRect(x, y + 1, x + width, y + 2, Ae2ModernArt.HIGHLIGHT);
            // 19.x 原生滑槽是 5px 灰轨，不是纯底板；没有它滑块会看起来悬空。
            Gui.drawRect(x + 1, y + 2, x + width - 1, y + height - 3, Ae2ModernArt.LINE);
            Gui.drawRect(x, y + height - 3, x + width, y + height - 1, Ae2ModernArt.MUTED);
            Gui.drawRect(x, y + height - 1, x + width, y + height, Ae2ModernArt.OUTLINE);
        } finally {
            NinePatch.popZLevel(pushed);
        }
    }

    /**
     * 侧栏细滚动条：19.x {@code small_scroller.png} 滑块，不画独立轨道。
     * 轨道背景由 {@link #drawScrollbarGutter} 与所在附件一起绘制。
     */
    public static void drawSideScrollbar(int x, int y, int height, int scroll, int maxScroll, float zLevel) {
        if (height <= 0) {
            return;
        }
        int width = ExtraPanelMetrics.SCROLLBAR_WIDTH;
        int handleHeight = ExtraPanelMetrics.scrollbarThumbHeight(height);
        int handleY = ExtraPanelMetrics.scrollbarThumbTop(y, height, scroll, maxScroll);
        ResourceLocation texture = maxScroll <= 0
                ? Ae2ModernArt.SCROLLER_SMALL_DISABLED : Ae2ModernArt.SCROLLER_SMALL;
        Ae2ModernArt.blit(texture, 7, 15, 0, 0, width, handleHeight, x, handleY, zLevel);
    }
}

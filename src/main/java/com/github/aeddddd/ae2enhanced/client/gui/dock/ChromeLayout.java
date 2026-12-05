/*
 * Derived from MEST (ME Spliced Terminal)
 * https://github.com/lhy512103/MEST
 * Copyright (c) 2026 lhy512103
 * Licensed under the MIT License. See licenses/MEST-LICENSE.txt.
 */
package com.github.aeddddd.ae2enhanced.client.gui.dock;

import net.minecraft.util.ResourceLocation;


/**
 * 停靠面板 chrome 的几何/颜色常量集中处。
 *
 * <p>对应 MEST 的 {@code DockChromeLayout}（几何）+ {@code MestPanelSkin}（皮肤）+ {@code ModulePanel}
 * 内部的那批 chrome 常量。1.12.2 重写时不引入 AE2 的 {@code Blitter}/{@code Icon} 抽象，所有 9-slice
 * 与调色板数值集中在这里，渲染动作在 {@link NinePatch}，面板基类在 {@link ModulePanel}。</p>
 *
 * <p>本阶段<strong>不</strong>包含 MEST {@code DockChromeLayout} 的两个算法（{@code markRightmostLeaves}
 * 标记最右侧叶子、{@code joinOutsideRails} 合并相邻滚动轨背景），它们属于停靠引擎（DockManager），
 * 由后续任务移植。</p>
 */
public final class ChromeLayout {
    // --- 面板几何（MEST ModulePanel 的公开常量，数值逐字保留） -------------------------

    /** 标题栏（拖动手柄）高度。 */
    public static final int TITLE_BAR_HEIGHT = 17;
    /** 内容区与面板边框之间的内边距。 */
    public static final int CONTENT_PADDING = 7;
    /** 右下角缩放握把的命中尺寸。 */
    public static final int RESIZE_HANDLE = 10;
    /** 标题文字相对面板左边的缩进。 */
    public static final int TITLE_LEFT_INSET = 8;
    /** 标题栏 chrome 按钮边长。 */
    public static final int PIN_SIZE = 12;
    /** 标题栏 chrome 按钮间距。 */
    public static final int CHROME_BUTTON_GAP = 2;

    // --- 9-slice 窗口背景 --------------------------------------------------------------

    /**
     * 9-slice 源纹理（256x256，4px 边框，中部 248x248 平铺）。
     *
     * <p>这是 <b>Applied Energistics 2 19.2.17</b> 的官方 {@code guis/background.png} 原样文件
     * （窗口框：外缘 #413F54、高光 #F2F2F2、主体 #CBCCD4、右/下阴影 #878FA5）。见
     * {@code licenses/AE2-ASSETS.txt}（CC BY-NC-SA 3.0）。</p>
     */
    public static final ResourceLocation BACKGROUND_TEXTURE = Ae2ModernArt.BACKGROUND;
    /** 源纹理边长。 */
    public static final int TEXTURE_SIZE = Ae2ModernArt.BACKGROUND_SIZE;
    /** 9-slice 边框宽度（AE2 {@code BackgroundGenerator} 的 {@code BG_BORDER}）。 */
    public static final int BACKGROUND_BORDER = Ae2ModernArt.BACKGROUND_BORDER;
    /** 9-slice 中部平铺步长（{@code TEXTURE_SIZE - 2 * BACKGROUND_BORDER}）。 */
    public static final int BACKGROUND_TILE = Ae2ModernArt.BACKGROUND_TILE;

    // --- 调色板（AE2 19.2.17 逐像素采样，与 ae2modern/ 贴图同族） ----------------------

    /** 深压色（禁用面、深描边）。 */
    public static final int COLOR_DARK = Ae2ModernArt.DEEP;
    /** 中调（次要文字、阴影）。 */
    public static final int COLOR_MUTED = Ae2ModernArt.MUTED;
    /** 正文/标题文字色。 */
    public static final int COLOR_TITLE_TEXT = Ae2ModernArt.OUTLINE;

    /** Faint 1px rule separating sections inside an outer shell. */
    public static final int SECTION_RULE_COLOR = 0x66777B8C;
    /** The same rule while the pointer sits on its divider. */
    public static final int SECTION_RULE_HOVER_COLOR = 0xCCACE9FF;

    /** 标题栏按钮字形颜色。 */
    public static final int CHROME_GLYPH_COLOR = Ae2ModernArt.OUTLINE;

    private ChromeLayout() {
    }
}

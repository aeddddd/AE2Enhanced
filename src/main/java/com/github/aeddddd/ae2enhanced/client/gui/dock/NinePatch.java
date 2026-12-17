/*
 * Derived from MEST (ME Spliced Terminal)
 * https://github.com/lhy512103/MEST
 * Copyright (c) 2026 lhy512103
 * Licensed under the MIT License. See licenses/MEST-LICENSE.txt.
 */
package com.github.aeddddd.ae2enhanced.client.gui.dock;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GlStateManager;


/**
 * 终端面板使用的九宫格背景与绘制分层。
 * <ul>
 *   <li>纹理绘制用 {@code Minecraft.getMinecraft().getTextureManager().bindTexture(...)} +
 *       {@code Gui.drawModalRectWithCustomSizedTexture}（源矩形与目标矩形同尺寸，1 纹理像素 = 1 GUI 像素）；</li>
 *   <li>分层：每次绘制先 {@code pushMatrix} 并 {@code translate(0,0,zLevel)}，返回前 {@code popMatrix}，
 *       因此 {@code zLevel} 就是 MEST 里"画在谁上面"的显式表达；同一 zLevel 内则按调用顺序叠加
 *       （后画的在上），与 MEST 的绘制顺序一致。</li>
 * </ul>
 *
 * <p>绘制结束时混合（blend）被关闭、{@code GlStateManager.color} 复位为 (1,1,1,1)，与 vanilla GUI
 * 的默认状态一致；调用方若在两次 chrome 绘制之间自行开启了混合/改色，需要自己重设。</p>
 */
public final class NinePatch {
    private NinePatch() {
    }

    /**
     * 绘制 AE2 生成式窗口背景：4px bevel 边框 + 平铺中部。
     *
     * <p>{@code width} 或 {@code height} 小于 8 时直接返回（MEST 的早退条件），这样极窄的分段不会画出
     * 互相重叠的边框。</p>
     */
    public static void draw(int x, int y, int width, int height, float zLevel) {
        if (width < 2 * ChromeLayout.BACKGROUND_BORDER || height < 2 * ChromeLayout.BACKGROUND_BORDER) {
            return;
        }
        float tex = ChromeLayout.TEXTURE_SIZE;
        boolean pushed = pushZLevel(zLevel);
        Minecraft.getMinecraft().getTextureManager().bindTexture(ChromeLayout.BACKGROUND_TEXTURE);
        // drawRect 会把 GlStateManager 的当前颜色留在矩形色上，纹理绘制前必须复位，否则面板会被染色
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ONE,
                GlStateManager.DestFactor.ZERO);

        forEachSlice(x, y, width, height, (u, v, destX, destY, sliceW, sliceH) ->
                Gui.drawModalRectWithCustomSizedTexture(destX, destY, u, v, sliceW, sliceH, tex, tex));

        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        GlStateManager.disableBlend();
        popZLevel(pushed);
    }

    /** 一个 9-slice 切片：源矩形左上角 {@code (u,v)} + 目标左上角，两者尺寸相同（1 纹理像素 = 1 GUI 像素）。 */
    interface SliceConsumer {
        void accept(float u, float v, int destX, int destY, int width, int height);
    }

    /**
     * 遍历整窗背景的全部切片：四角 → 上/下边条 → 平铺中部 → 左/右边条（顺序与 MEST 相同，后画者在上）。
     *
     * <p>切片的"无缝且不重叠覆盖整个面板矩形"是 9-slice 唯一的硬性不变量，因此这段几何单独抽出成
     * 纯计算，供 {@link #draw} 与单元测试共用；{@link SliceConsumer} 收到的尺寸恒等于目标尺寸，
     * 所以测试可以据此逐像素统计覆盖率。</p>
     */
    static void forEachSlice(int x, int y, int width, int height, SliceConsumer consumer) {
        int border = ChromeLayout.BACKGROUND_BORDER;
        if (width < 2 * border || height < 2 * border) {
            return;
        }
        int tile = ChromeLayout.BACKGROUND_TILE;
        float tex = ChromeLayout.TEXTURE_SIZE;
        int innerX = x + border;
        int innerY = y + border;
        int innerW = width - 2 * border;
        int innerH = height - 2 * border;
        int right = x + width;
        int bottom = y + height;

        // 四角
        consumer.accept(0.0F, 0.0F, x, y, border, border);
        consumer.accept(tex - border, 0.0F, right - border, y, border, border);
        consumer.accept(0.0F, tex - border, x, bottom - border, border, border);
        consumer.accept(tex - border, tex - border, right - border, bottom - border, border, border);

        // 上/下边条 + 平铺中部
        for (int cx = 0; cx < innerW; cx += tile) {
            int tileW = Math.min(tile, innerW - cx);
            consumer.accept(border, 0.0F, innerX + cx, y, tileW, border);
            consumer.accept(border, tex - border, innerX + cx, bottom - border, tileW, border);
            for (int cy = 0; cy < innerH; cy += tile) {
                int tileH = Math.min(tile, innerH - cy);
                consumer.accept(border, border, innerX + cx, innerY + cy, tileW, tileH);
            }
        }
        // 左/右边条
        for (int cy = 0; cy < innerH; cy += tile) {
            int tileH = Math.min(tile, innerH - cy);
            consumer.accept(0.0F, border, x, innerY + cy, border, tileH);
            consumer.accept(tex - border, border, right - border, innerY + cy, border, tileH);
        }
    }

    /** 与 {@link #draw(int, int, int, int, float)} 相同，{@code zLevel = 0}。 */
    public static void draw(int x, int y, int width, int height) {
        draw(x, y, width, height, 0.0F);
    }
    // ==================== AE2 19.x 视觉原语（素材直搬，见 licenses/AE2-ASSETS.txt） ====================
    /** 画 {@code columns × rows} 的槽带（每格 18×18，AE2 19.x 槽格）。 */
    public static void drawSlotBand(int left, int top, int columns, int rows, float zLevel) {
        Ae2ModernArt.drawSlotBand(left, top, columns, rows, zLevel);
    }

    /** 槽内的槽位图案（view cell / 空白样板 / 已编码样板）。 */
    public static void drawSlotPattern(Ae2ModernArt.Icon pattern, int slotX, int slotY, float zLevel) {
        Ae2ModernArt.drawSlotPattern(pattern, slotX, slotY, zLevel);
    }

    /** 贴一个 states.png 图标。 */
    public static void drawIcon(Ae2ModernArt.Icon icon, int x, int y, float zLevel) {
        Ae2ModernArt.drawIcon(icon, x, y, zLevel);
    }

    /** 画 AE2 19.x 输入框（text_field.png：左右 1px 边 + 中间拉伸，12px 高）。 */
    public static void drawTextField(int x, int y, int width, int height, float zLevel) {
        Ae2ModernArt.drawTextField(x, y, width, height, false, true, zLevel);
    }

    /** 同上，带聚焦态（19.x 输入框聚焦时换一条带）。 */
    public static void drawTextField(int x, int y, int width, int height, boolean focused, float zLevel) {
        Ae2ModernArt.drawTextField(x, y, width, height, focused, true, zLevel);
    }

    /**
     * 画 AE2 19.x 滚动条（只有滑块贴图，没有轨道——19.x 的 {@code Scrollbar} 只画 handle）。
     *
     * @param scroll    当前滚动位置（{@code GuiScrollbar.getCurrentScroll()}）
     * @param maxScroll 最大滚动位置（0 = 禁用态）
     */
    public static void drawScrollbar(int x, int y, int width, int height,
            int scroll, int maxScroll, boolean hovered, float zLevel) {
        Ae2ModernArt.drawScrollbar(x, y, width, height, scroll, maxScroll, hovered, zLevel);
    }

    /** 画合成箭头（矩阵 → 输出）：AE2 19.x crafting.png 里的官方箭头。 */
    public static void drawCraftingArrow(int x, int y, int width, int height, float zLevel) {
        Ae2ModernArt.drawCraftingArrow(x, y, width, height, zLevel);
    }

    /** 画编码区模式底（124x66，craft / process）。 */
    public static void drawPatternModeBlock(int x, int y, boolean craftMode, float zLevel) {
        Ae2ModernArt.drawPatternModeBlock(x, y, craftMode, zLevel);
    }

    /** 画数量弹窗底（176x107）。 */
    public static void drawAmountDialog(int x, int y, float zLevel) {
        Ae2ModernArt.drawAmountDialog(x, y, zLevel);
    }

    /** 按需平移出 z 深度；返回是否需要 popMatrix。公开给面板/宿主在自绘内容时表达分层。 */
    public static boolean pushZLevel(float zLevel) {
        if (zLevel == 0.0F) {
            return false;
        }
        GlStateManager.pushMatrix();
        GlStateManager.translate(0.0F, 0.0F, zLevel);
        return true;
    }

    public static void popZLevel(boolean pushed) {
        if (pushed) {
            GlStateManager.popMatrix();
        }
    }


    /**
     * 画一个 AE2 19.x 槽格（18x18 精灵：16x16 槽体 #ADB0C4 + 1px 深色顶线，四周 1px 透明）。
     *
     * <p>透明边让面板底（#CBCCD4）透出，正好复现 AE2 19.x 终端里槽与槽之间 2px 间隙的观感；
     * 旧版"逐格凹陷 + 右下高光"的 vanilla 画法已删除。</p>
     */
    }

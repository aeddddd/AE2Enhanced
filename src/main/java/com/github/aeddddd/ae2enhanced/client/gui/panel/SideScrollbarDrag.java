package com.github.aeddddd.ae2enhanced.client.gui.panel;

/**
 * 侧栏细滚动条的拖动状态。
 *
 * <p>按下时先判断是否落在轨道内：落在滑块上保留抓取偏移，落在空白轨道上把滑块中心
 * 对齐到光标。之后每次拖动都用 {@link ExtraPanelMetrics#scrollFromThumbTop} 换算，
 * 与 {@code FixedTerminalChrome.drawSideScrollbar} 的绘制几何完全同源。</p>
 */
final class SideScrollbarDrag {
    private boolean dragging;
    private double grabOffset;

    /** @return 是否命中轨道并进入拖动；{@code maxScroll<=0} 时恒为 false。 */
    boolean begin(double mouseX, double mouseY, int trackX, int trackY,
            int trackHeight, int scroll, int maxScroll) {
        if (maxScroll <= 0
                || !ExtraPanelMetrics.inScrollbar(mouseX, mouseY, trackX, trackY, trackHeight)) {
            return false;
        }
        int thumbTop = ExtraPanelMetrics.scrollbarThumbTop(trackY, trackHeight, scroll, maxScroll);
        int thumbHeight = ExtraPanelMetrics.scrollbarThumbHeight(trackHeight);
        this.grabOffset = mouseY >= thumbTop && mouseY < thumbTop + thumbHeight
                ? mouseY - thumbTop : thumbHeight / 2.0D;
        this.dragging = true;
        return true;
    }

    int scrollFor(double mouseY, int trackY, int trackHeight, int maxScroll) {
        return ExtraPanelMetrics.scrollFromThumbTop(
                mouseY - grabOffset, trackY, trackHeight, maxScroll);
    }

    void release() {
        this.dragging = false;
    }

    boolean isDragging() {
        return this.dragging;
    }
}

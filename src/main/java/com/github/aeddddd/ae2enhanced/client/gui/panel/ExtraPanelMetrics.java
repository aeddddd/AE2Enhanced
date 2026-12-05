package com.github.aeddddd.ae2enhanced.client.gui.panel;

/**
 * 右侧附件（{@code extra_panels.png}）的唯一几何来源。
 *
 * <p>AE2 19.x 的附件不是普通终端窗口：它们没有标题栏，槽井直接压在面板边框内。
 * 纹理里实际可用的两件素材是</p>
 * <ul>
 *   <li>{@code (0,0,23,30)}：单槽升级条，槽井左上角在面板 {@code (+1,+7)}；</li>
 *   <li>{@code (69,62,59,66)}：3×3 附件面板，槽井左上角同样在 {@code (+1,+7)}，行距 18。</li>
 * </ul>
 * <p>升级列由若干条单槽边框拼成：首行 23px 高、中间行 18px、末行 25px（含底边与阴影），
 * 因此 1×N 的总高恒为 {@code 18*N + 12}。所有面板的 min/default 尺寸与槽位坐标都从这里取，
 * 避免布局引擎把某个附件按比例拉伸后再由面板自己写另一套坐标。</p>
 */
public final class ExtraPanelMetrics {
    /** 槽位网格步长（AE2 19.x 固定 18px）。 */
    public static final int SLOT_SIZE = 18;
    /** 附件槽井相对面板左上角的偏移。 */
    public static final int SLOT_ORIGIN_X = 1;
    /**
     * 槽位物品面相对面板顶部的偏移。
     *
     * <p>{@code extra_panels.png} 单槽外框从 y=5 开始、6 是内阴影行、7 起是槽底；AE2/MEST 的
     * 规矩是物品面放在 18px 外框内 1px（外框 5..22 → 物品面 6..21）。旧值 7 会让物品整体
     * 下移 1px，压到外框下沿。</p>
     */
    public static final int SLOT_ORIGIN_Y = 6;
    /** 单列升级条的原生宽度。 */
    public static final int COLUMN_WIDTH = 23;
    /** 单列升级条去掉右侧 2px 白色高光/深色描边后的本体宽度。 */
    public static final int COLUMN_BODY_WIDTH = 21;
    /** 右侧细滚动条宽度（small_scroller.png）。 */
    public static final int SCROLLBAR_WIDTH = 7;
    /** 滚动条滑块高度（small_scroller.png 源高）。 */
    public static final int SCROLLBAR_THUMB_HEIGHT = 15;
    /** 单列 + 右侧滚动条的总宽度。 */
    public static final int COLUMN_TOTAL_WIDTH = COLUMN_WIDTH + SCROLLBAR_WIDTH;
    /** 3×3 附件的固定尺寸（extra_panels.png 的 69,62,59,66）。 */
    public static final int GRID_WIDTH = 59;
    /** 3×3 附件去掉右侧 2px 白色高光/深色描边后的本体宽度。 */
    public static final int GRID_BODY_WIDTH = 57;
    /** 存储栏在 66px 槽格面板上方多出一条 10px 动作栏（两个 8px 按钮）。 */
    public static final int ACTION_BAR_HEIGHT = 10;
    /** 额外存储栏高度 = 动作栏 10 + 3×3 槽格 66。 */
    public static final int STORAGE_HEIGHT = 66 + ACTION_BAR_HEIGHT;
    /** 3×3 附件（存储栏）高度；其他 3×3 附件仍用 66。 */
    public static final int GRID_HEIGHT = 66;
    /** 3×3 槽格 + 细滚动条的整宽。 */
    public static final int GRID_TOTAL_WIDTH = GRID_WIDTH + SCROLLBAR_WIDTH;

    private ExtraPanelMetrics() {
    }

    /** 1×N 升级列 / 状态列的高度。 */
    public static int columnHeight(int rows) {
        return SLOT_SIZE * Math.max(1, rows) + 12;
    }

    /** 1×N 列的滚动条轨道左边缘（在本体与右侧 2px 描边之间）。 */
    public static int columnScrollbarX(int panelX) {
        return panelX + COLUMN_BODY_WIDTH;
    }

    /** 3×3 附件的滚动条轨道左边缘（在本体与右侧 2px 描边之间）。 */
    public static int gridScrollbarX(int panelX) {
        return panelX + GRID_BODY_WIDTH;
    }

    public static int scrollbarThumbHeight(int trackHeight) {
        return Math.min(SCROLLBAR_THUMB_HEIGHT, Math.max(0, trackHeight));
    }

    public static int scrollbarTravel(int trackHeight) {
        return Math.max(0, trackHeight - scrollbarThumbHeight(trackHeight));
    }

    /** 与 {@code FixedTerminalChrome.drawSideScrollbar} 完全一致的滑块顶端位置。 */
    public static int scrollbarThumbTop(int trackY, int trackHeight, int scroll, int maxScroll) {
        int travel = scrollbarTravel(trackHeight);
        if (maxScroll <= 0 || travel <= 0) {
            return trackY;
        }
        int clamped = Math.max(0, Math.min(scroll, maxScroll));
        return trackY + travel * clamped / maxScroll;
    }

    /** 滑块顶端的反向映射：把拖动位置换算成 scrollOffset。 */
    public static int scrollFromThumbTop(double thumbTop, int trackY, int trackHeight, int maxScroll) {
        if (maxScroll <= 0) {
            return 0;
        }
        int travel = scrollbarTravel(trackHeight);
        if (travel <= 0) {
            return 0;
        }
        double ratio = (thumbTop - trackY) / (double) travel;
        int scroll = (int) Math.round(ratio * maxScroll);
        return Math.max(0, Math.min(maxScroll, scroll));
    }

    /**
     * 列表滑动块左缘：固定终端的主面滑槽永远在窗口右缘（19.x 195px 窗口即 175）。
     * 手柄 12px，左侧留 8px 与 5px 原生滑轨中心对齐；面板窄于手柄时收回到内容左缘。
     */
    public static int scrollbarLeftAtRightEdge(int contentLeft, int panelRight) {
        return Math.max(contentLeft, panelRight - 20);
    }

    public static boolean inScrollbar(double mouseX, double mouseY,
            int trackX, int trackY, int trackHeight) {
        return mouseX >= trackX && mouseX < trackX + SCROLLBAR_WIDTH
                && mouseY >= trackY && mouseY < trackY + trackHeight;
    }

    public static int contentLeft(int panelX) {
        return panelX + SLOT_ORIGIN_X;
    }

    public static int contentTop(int panelY) {
        return panelY + SLOT_ORIGIN_Y;
    }

    public static int contentWidth(int panelWidth) {
        return Math.max(0, panelWidth - 2 * SLOT_ORIGIN_X);
    }

    public static int contentHeight(int rows) {
        return SLOT_SIZE * Math.max(0, rows);
    }

    public static int slotXForTest(int panelX, int column) {
        return contentLeft(panelX) + column * SLOT_SIZE;
    }

    public static int slotYForTest(int panelY, int row) {
        return contentTop(panelY) + row * SLOT_SIZE;
    }
}

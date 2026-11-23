package com.github.aeddddd.ae2enhanced.client.gui.panel;

import com.github.aeddddd.ae2enhanced.client.gui.terminal.FixedTerminalChrome;
import com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm;
import net.minecraft.client.resources.I18n;
import net.minecraft.inventory.Slot;

import java.util.ArrayList;
import java.util.List;

/** 升级卡：1×5 固定单列，原有槽位通过滚轮翻页，不横向展开。 */
public final class UpgradePanel extends SlotHostPanel {
    public static final String MODULE_ID = "upgrade";
    private static final int SLOT_SIZE = 18;
    private static final int COLUMNS = 1;
    private static final int ROWS = 5;
    private final SideScrollbarDrag scrollbarDrag = new SideScrollbarDrag();
    private int scrollOffset;

    public UpgradePanel(ContainerSplicedTerm container) {
        super(container);
        addSlotGroup(MODULE_ID, container.upgradeSlots());
    }

    @Override
    public String id() {
        return MODULE_ID;
    }

    @Override
    public String title() {
        return I18n.format("gui.ae2enhanced.spliced_term.upgrade");
    }

    public static int panelWidthForGrid() {
        return ExtraPanelMetrics.COLUMN_TOTAL_WIDTH;
    }

    public static int panelHeightForGrid() {
        return ExtraPanelMetrics.columnHeight(ROWS);
    }

    @Override
    public int contentLeft() {
        return ExtraPanelMetrics.contentLeft(x);
    }

    @Override
    public int contentTop() {
        return ExtraPanelMetrics.contentTop(y);
    }

    @Override
    public int contentWidth() {
        return ExtraPanelMetrics.contentWidth(width);
    }

    @Override
    public int contentHeight() {
        return ExtraPanelMetrics.contentHeight(ROWS);
    }

    @Override
    public int minWidth() {
        return panelWidthForGrid();
    }

    @Override
    public int defaultWidth() {
        return panelWidthForGrid();
    }

    @Override
    public int minHeight() {
        return panelHeightForGrid();
    }

    @Override
    public int defaultHeight() {
        return panelHeightForGrid();
    }

    private int maxScroll() {
        return Math.max(0, container.upgradeSlots().size() - ROWS);
    }

    private int scrollbarTrackHeight() {
        return ExtraPanelMetrics.columnHeight(ROWS);
    }

    @Override
    public boolean containsContent(double mx, double my) {
        // 滚动条轨道贯穿面板全高，顶部 7px 在槽井内容区之外，必须单独纳入内容路由。
        return super.containsContent(mx, my)
                || ExtraPanelMetrics.inScrollbar(mx, my,
                ExtraPanelMetrics.columnScrollbarX(x), y, scrollbarTrackHeight());
    }

    @Override
    public boolean scrollbarHit(double mx, double my) {
        return maxScroll() > 0 && ExtraPanelMetrics.inScrollbar(mx, my,
                ExtraPanelMetrics.columnScrollbarX(x), y, scrollbarTrackHeight());
    }

    @Override
    public boolean scrollbarPressed(double mx, double my) {
        if (!visible || !scrollbarDrag.begin(mx, my,
                ExtraPanelMetrics.columnScrollbarX(x), y, scrollbarTrackHeight(),
                scrollOffset, maxScroll())) {
            return false;
        }
        applyScrollbarDrag(my);
        return true;
    }

    @Override
    public boolean scrollbarDragged(double mx, double my) {
        if (!scrollbarDrag.isDragging()) {
            return false;
        }
        applyScrollbarDrag(my);
        return true;
    }

    @Override
    public void scrollbarReleased() {
        scrollbarDrag.release();
    }

    @Override
    public boolean scrollbarDragging() {
        return scrollbarDrag.isDragging();
    }

    private void applyScrollbarDrag(double my) {
        int next = scrollbarDrag.scrollFor(my, y, scrollbarTrackHeight(), maxScroll());
        if (next != scrollOffset) {
            scrollOffset = next;
            layoutSlots();
        }
    }

    public int harnessScrollOffset() {
        return scrollOffset;
    }

    public int harnessMaxScroll() {
        return maxScroll();
    }

    /** dev harness：{x, y, height} 轨道几何，和绘制共用同一套函数。 */
    public int[] harnessScrollbarTrack() {
        return new int[] {ExtraPanelMetrics.columnScrollbarX(x), y, scrollbarTrackHeight()};
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollY) {
        if (!visible || scrollY == 0) return false;
        int next = Math.max(0, Math.min(maxScroll(), scrollOffset - (int) Math.signum(scrollY)));
        if (next != scrollOffset) {
            scrollOffset = next;
            layoutSlots();
        }
        return true;
    }

    @Override
    public void layoutSlots() {
        if (!prepareLayout()) return;
        scrollOffset = Math.max(0, Math.min(maxScroll(), scrollOffset));
        List<Slot> slots = container.upgradeSlots();
        List<Slot> visibleSlots = new ArrayList<Slot>();
        for (int index = 0; index < slots.size(); index++) {
            Slot slot = slots.get(index);
            int relative = index - scrollOffset;
            if (relative >= 0 && relative < ROWS) {
                placeSlot(slot, contentLeft(), contentTop() + relative * SLOT_SIZE);
                visibleSlots.add(slot);
            } else {
                hideSlot(slot);
            }
        }
        container.slotPolicy().setModuleSlots(MODULE_ID, visibleSlots);
    }

    @Override
    public void renderBackgroundContent(int mouseX, int mouseY, float partialTicks, float zLevel) {
        if (visible) {
            FixedTerminalChrome.drawUpgradeColumn(x, y, ROWS, zLevel);
            FixedTerminalChrome.drawSideScrollbar(ExtraPanelMetrics.columnScrollbarX(x), y,
                    scrollbarTrackHeight(), scrollOffset, maxScroll(), zLevel);
        }
    }
}

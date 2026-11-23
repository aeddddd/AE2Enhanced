package com.github.aeddddd.ae2enhanced.client.gui.panel;

import com.github.aeddddd.ae2enhanced.client.gui.terminal.FixedTerminalChrome;
import com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm;
import net.minecraft.client.resources.I18n;
import net.minecraft.inventory.Slot;

import java.util.ArrayList;
import java.util.List;

/** 小仓库：3×3 可见格，36 个原槽位仅用鼠标滚轮翻页；右侧是两个 8px 动作按钮 + 细滚动条。 */
public final class StoragePanel extends SlotHostPanel {
    public static final String MODULE_ID = "storage";
    private static final int SLOT_SIZE = 18;
    private static final int COLUMNS = 3;
    private static final int ROWS = 3;
    private static final int BUTTON_SIZE = 8;
    /** dev harness：强制 Shift 语义（真实键盘无法在后台进程里按）。 */
    private static Boolean shiftOverride;
    private final SideScrollbarDrag scrollbarDrag = new SideScrollbarDrag();
    private int scrollOffset;

    public StoragePanel(ContainerSplicedTerm container) {
        super(container);
        addSlotGroup(MODULE_ID, container.storageSlots());
    }

    @Override
    public String id() {
        return MODULE_ID;
    }

    @Override
    public String title() {
        return I18n.format("gui.ae2enhanced.spliced_term.storage");
    }

    public static int contentWidthForGrid() {
        return COLUMNS * SLOT_SIZE;
    }

    public static int contentHeightForGrid() {
        return ROWS * SLOT_SIZE;
    }

    public static int panelWidthForGrid() {
        return ExtraPanelMetrics.GRID_TOTAL_WIDTH;
    }

    public static int panelHeightForGrid() {
        return ExtraPanelMetrics.STORAGE_HEIGHT;
    }

    private static boolean inRect(double mx, double my, int[] rect) {
        return mx >= rect[0] && my >= rect[1] && mx < rect[0] + rect[2] && my < rect[1] + rect[2];
    }

    /** dev harness：覆盖 Shift 状态（null = 真实键盘）。 */
    public static void harnessSetShiftOverride(Boolean value) {
        shiftOverride = value;
    }

    @Override
    public int contentLeft() {
        return ExtraPanelMetrics.contentLeft(x);
    }

    /** 正常视口用 76px（10px 动作栏 + 66px 槽格）；240px 小视口回退到 66px 紧凑面板。 */
    private boolean usesActionBar() {
        return height >= ExtraPanelMetrics.STORAGE_HEIGHT;
    }

    @Override
    public int contentTop() {
        return y + (usesActionBar() ? ExtraPanelMetrics.ACTION_BAR_HEIGHT : 0)
                + ExtraPanelMetrics.SLOT_ORIGIN_Y;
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

    @Override
    public int contentWidth() {
        return ExtraPanelMetrics.contentWidth(width);
    }

    @Override
    public int contentHeight() {
        return ExtraPanelMetrics.contentHeight(ROWS);
    }

    private int maxScroll() {
        return Math.max(0, container.storageSlots().size() - ROWS * COLUMNS);
    }

    private int scrollbarTrackHeight() {
        return ExtraPanelMetrics.GRID_HEIGHT;
    }

    private int scrollbarTrackTop() {
        return y + (usesActionBar() ? ExtraPanelMetrics.ACTION_BAR_HEIGHT : 0);
    }

    @Override
    public boolean containsContent(double mx, double my) {
        // 动作栏在槽格上方（y..y+10），不属于 ModulePanel 的 contentTop 区域；
        // 不纳入 containsContent 的话 dock 的固定布局门禁会直接吞掉按钮点击。
        boolean actionBar = usesActionBar() && mx >= x && mx < x + ExtraPanelMetrics.GRID_WIDTH
                && my >= y && my < y + ExtraPanelMetrics.ACTION_BAR_HEIGHT;
        return actionBar || super.containsContent(mx, my)
                || ExtraPanelMetrics.inScrollbar(mx, my,
                ExtraPanelMetrics.gridScrollbarX(x), scrollbarTrackTop(), scrollbarTrackHeight());
    }

    @Override
    public boolean scrollbarHit(double mx, double my) {
        return maxScroll() > 0 && ExtraPanelMetrics.inScrollbar(mx, my,
                ExtraPanelMetrics.gridScrollbarX(x), scrollbarTrackTop(), scrollbarTrackHeight());
    }

    @Override
    public boolean scrollbarPressed(double mx, double my) {
        if (!visible || !scrollbarDrag.begin(mx, my,
                ExtraPanelMetrics.gridScrollbarX(x), scrollbarTrackTop(), scrollbarTrackHeight(),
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
        int next = scrollbarDrag.scrollFor(my, scrollbarTrackTop(), scrollbarTrackHeight(), maxScroll());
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

    /** dev harness：两个 8px 动作按钮的 {x,y,size}（顺序：提取到物品栏、存入 AE）。 */
    public java.util.List<int[]> harnessActionButtons() {
        java.util.List<int[]> result = new ArrayList<int[]>();
        result.add(extractButtonRect());
        result.add(storeButtonRect());
        return result;
    }

    // 两个按钮放在 3×3 槽格上方的 10px 动作栏里（右对齐），不再占槽位右侧；
    // y+1 起画，避开附件顶部 7px 的窗口拖动条。
    private int[] extractButtonRect() {
        return new int[] {x + ExtraPanelMetrics.GRID_WIDTH - BUTTON_SIZE * 2 - 2, y + 1, BUTTON_SIZE};
    }

    private int[] storeButtonRect() {
        return new int[] {x + ExtraPanelMetrics.GRID_WIDTH - BUTTON_SIZE, y + 1, BUTTON_SIZE};
    }

    /** 动作按钮命中（宿主在窗口拖动条判定前先问一次，避免按下被当成拖动附件）。 */
    public boolean isOverActionButton(double mx, double my) {
        return inRect(mx, my, extractButtonRect()) || inRect(mx, my, storeButtonRect());
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (!visible) {
            return false;
        }
        if (inRect(mx, my, extractButtonRect())) {
            sendTransfer("player");
            return true;
        }
        if (inRect(mx, my, storeButtonRect())) {
            sendTransfer("network");
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    /** 真实动作包：整页 = 当前可见 9 格，Shift+点击 = 全部 36 格。 */
    private void sendTransfer(String mode) {
        boolean shift = shiftOverride != null ? shiftOverride
                : net.minecraft.client.gui.GuiScreen.isShiftKeyDown();
        // Shift = 全部 36 格，必须从 0 开始；普通点击 = 当前可见的 9 格（从 scrollOffset 起）。
        int start = shift ? 0 : scrollOffset;
        int count = shift ? Math.max(1, container.storageSlots().size()) : ROWS * COLUMNS;
        com.github.aeddddd.ae2enhanced.AE2Enhanced.LOGGER.info(
                "[AE2E][HARNESS] NOTE StorageTransfer mode={} start={} count={} shift={} offset={}",
                mode, start, count, shift, scrollOffset);
        com.github.aeddddd.ae2enhanced.AE2Enhanced.network.sendToServer(new com.github.aeddddd.ae2enhanced.network.packet.PacketOmniTermAction(
                "StorageTransfer", mode + ":" + start + ":" + count));
    }

    /** dev harness：{x, y, height} 轨道几何，和绘制共用同一套函数。 */
    public int[] harnessScrollbarTrack() {
        return new int[] {ExtraPanelMetrics.gridScrollbarX(x), scrollbarTrackTop(), scrollbarTrackHeight()};
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollY) {
        if (!visible || scrollY == 0) return false;
        int next = Math.max(0, Math.min(maxScroll(), scrollOffset - 3 * (int) Math.signum(scrollY)));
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
        List<Slot> slots = container.storageSlots();
        List<Slot> visibleSlots = new ArrayList<Slot>();
        for (int index = 0; index < slots.size(); index++) {
            Slot slot = slots.get(index);
            int relative = index - scrollOffset;
            if (relative >= 0 && relative < ROWS * COLUMNS) {
                placeSlot(slot, contentLeft() + (relative % COLUMNS) * SLOT_SIZE,
                        contentTop() + (relative / COLUMNS) * SLOT_SIZE);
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
            // 动作栏在槽格上方：先铺 59px 底板 + 两个 8px 按钮，再画 3×3 槽格与滚动条。
            if (usesActionBar()) {
                drawActionBar(mouseX, mouseY, zLevel);
            } else {
                // 小视口紧凑面板：按钮仍为 8px，浮在顶栏/首行上沿（不改槽格布局）。
                drawActionButton(extractButtonRect(), mouseX, mouseY, false);
                drawActionButton(storeButtonRect(), mouseX, mouseY, true);
            }
            FixedTerminalChrome.drawExtraPanel3x3(x,
                    y + (usesActionBar() ? ExtraPanelMetrics.ACTION_BAR_HEIGHT : 0), zLevel);
            FixedTerminalChrome.drawSideScrollbar(ExtraPanelMetrics.gridScrollbarX(x), scrollbarTrackTop(),
                    scrollbarTrackHeight(), scrollOffset, maxScroll(), zLevel);
        }
    }

    private void drawActionBar(int mouseX, int mouseY, float zLevel) {
        boolean pushed = com.github.aeddddd.ae2enhanced.client.gui.dock.NinePatch.pushZLevel(zLevel);
        try {
            net.minecraft.client.gui.Gui.drawRect(x, y, x + ExtraPanelMetrics.GRID_WIDTH,
                    y + ExtraPanelMetrics.ACTION_BAR_HEIGHT,
                    com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt.PLATE);
            net.minecraft.client.gui.Gui.drawRect(x, y, x + ExtraPanelMetrics.GRID_WIDTH, y + 1,
                    com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt.LINE);
            net.minecraft.client.gui.Gui.drawRect(x, y + ExtraPanelMetrics.ACTION_BAR_HEIGHT - 1,
                    x + ExtraPanelMetrics.GRID_WIDTH, y + ExtraPanelMetrics.ACTION_BAR_HEIGHT,
                    com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt.LINE);
            drawActionButton(extractButtonRect(), mouseX, mouseY, false);
            drawActionButton(storeButtonRect(), mouseX, mouseY, true);
        } finally {
            net.minecraft.client.renderer.GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            com.github.aeddddd.ae2enhanced.client.gui.dock.NinePatch.popZLevel(pushed);
        }
    }

    private void drawActionButton(int[] rect, int mouseX, int mouseY, boolean up) {
        boolean hovered = inRect(mouseX, mouseY, rect);
        com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt.drawButton(
                rect[0], rect[1], rect[2], rect[2], hovered, true, 0.0F);
        int color = com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt.OUTLINE;
        int cx = rect[0] + 4;
        int top = rect[1] + 2;
        net.minecraft.client.gui.Gui.drawRect(cx - 1, up ? top + 1 : top + 4, cx + 1, up ? top + 4 : top + 5, color);
        net.minecraft.client.gui.Gui.drawRect(cx - 2, up ? top + 2 : top + 3, cx + 2, up ? top + 3 : top + 4, color);
        net.minecraft.client.gui.Gui.drawRect(cx - 3, up ? top + 3 : top + 2, cx + 3, up ? top + 4 : top + 3, color);
    }
}

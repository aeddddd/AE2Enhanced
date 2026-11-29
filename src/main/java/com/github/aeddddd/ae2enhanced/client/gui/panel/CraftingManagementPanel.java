package com.github.aeddddd.ae2enhanced.client.gui.panel;

import com.github.aeddddd.ae2enhanced.client.gui.dock.ModulePanel;
import com.github.aeddddd.ae2enhanced.client.gui.dock.NinePatch;
import com.github.aeddddd.ae2enhanced.client.gui.terminal.FixedTerminalChrome;
import com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm;
import com.github.aeddddd.ae2enhanced.container.CraftingStatus;
import com.github.aeddddd.ae2enhanced.container.SplicedTermModules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.ItemStack;

import java.util.Arrays;
import java.util.List;

/** 1×5 合成状态概览；原版 Crafting Status 仍只由右上角锤子打开。 */
public final class CraftingManagementPanel extends ModulePanel {
    public static final String MODULE_ID = SplicedTermModules.CRAFTING_MANAGEMENT_ID;
    private static final int ROW_HEIGHT = 18;
    private static final int ROWS = 5;
    private final ContainerSplicedTerm container;
    private int scrollOffset;
    private final SideScrollbarDrag scrollbarDrag = new SideScrollbarDrag();

    public CraftingManagementPanel(ContainerSplicedTerm container) {
        this.container = container;
    }

    @Override
    public String id() {
        return MODULE_ID;
    }

    @Override
    public String title() {
        return I18n.format("gui.ae2enhanced.spliced_term.crafting_management");
    }

    static String compactCount(long value) {
        if (value < 1000L) {
            return Long.toString(value);
        }
        if (value < 1_000_000L) {
            return String.format(java.util.Locale.ROOT, "%.1fk", value / 1000.0D);
        }
        if (value < 1_000_000_000L) {
            return String.format(java.util.Locale.ROOT, "%.1fM", value / 1_000_000.0D);
        }
        return String.format(java.util.Locale.ROOT, "%.1fG", value / 1_000_000_000.0D);
    }

    @Override
    public int minWidth() {
        return ExtraPanelMetrics.COLUMN_TOTAL_WIDTH;
    }

    @Override
    public int defaultWidth() {
        return ExtraPanelMetrics.COLUMN_TOTAL_WIDTH;
    }

    @Override
    public int minHeight() {
        return ExtraPanelMetrics.columnHeight(ROWS);
    }

    @Override
    public int defaultHeight() {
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
    public void layoutSlots() {
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll()));
    }

    @Override
    public int contentHeight() {
        return ExtraPanelMetrics.contentHeight(ROWS);
    }

    private int maxScroll() {
        return Math.max(0, container.getClientActiveCrafting().size() - ROWS);
    }

    private int scrollbarTrackHeight() {
        return ExtraPanelMetrics.columnHeight(ROWS);
    }

    @Override
    public boolean containsContent(double mx, double my) {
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
    @Override
    public boolean mouseScrolled(double mx, double my, double scrollY) {
        if (!visible || scrollY == 0) return false;
        scrollOffset = Math.max(0, Math.min(maxScroll(), scrollOffset - (int) Math.signum(scrollY)));
        return true;
    }

    @Override
    public void renderBackgroundContent(int mouseX, int mouseY, float partialTicks, float zLevel) {
        if (!visible) return;
        FixedTerminalChrome.drawUpgradeColumn(x, y, ROWS, zLevel);
        FixedTerminalChrome.drawSideScrollbar(ExtraPanelMetrics.columnScrollbarX(x), y,
                scrollbarTrackHeight(), scrollOffset, maxScroll(), zLevel);
        List<CraftingStatus> jobs = container.getClientActiveCrafting();
        boolean pushed = NinePatch.pushZLevel(zLevel + 250.0F);
        com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt.prepareItemLighting();
        try {
            for (int row = 0; row < ROWS; row++) {
                int index = scrollOffset + row;
                if (index >= jobs.size()) break;
                CraftingStatus job = jobs.get(index);
                if (job.output == null) continue;
                ItemStack stack = job.output.createItemStack();
                if (stack.isEmpty()) continue;
                int x = contentLeft();
                int y = contentTop() + row * ExtraPanelMetrics.SLOT_SIZE;
                Minecraft.getMinecraft().getRenderItem().renderItemAndEffectIntoGUI(stack, x, y);
                com.github.aeddddd.ae2enhanced.crafting.CraftingResourceStatus status =
                        com.github.aeddddd.ae2enhanced.client.crafting.CraftingResourceClientCache.find(job.output);
                String count = status != null && status.infinite ? "∞" : compactCount(job.remaining);
                Minecraft.getMinecraft().getRenderItem().renderItemOverlayIntoGUI(
                        Minecraft.getMinecraft().fontRenderer, stack, x, y, count);
            }
        } finally {
            com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt.finishItemLighting();
            RenderHelper.disableStandardItemLighting();
        }
        try {
            for (int row = 0; row < ROWS; row++) {
                int index = scrollOffset + row;
                if (index >= jobs.size()) break;
                CraftingStatus job = jobs.get(index);
                if (job.output == null) continue;
                drawProgressBar(job, row, zLevel);
            }
        } finally {
            NinePatch.popZLevel(pushed);
        }
    }

    private void drawProgressBar(CraftingStatus job, int row, float zLevel) {
        int x = contentLeft() + 18;
        int y = contentTop() + row * ExtraPanelMetrics.SLOT_SIZE;
        int height = 16;
        int filled = Math.max(0, Math.min(height,
                Math.round(height * Math.max(0.0F, Math.min(1.0F, job.getRatio())))));
        int color = job.isDone() ? 0xFF878FA5
                : job.getRatio() > 0.5F ? 0xFF66C66A
                : job.getRatio() > 0.2F ? 0xFFE0B44A : 0xFFCE5A4A;
        net.minecraft.client.gui.Gui.drawRect(x, y, x + 2, y + height, 0xFF696D88);
        if (filled > 0) {
            net.minecraft.client.gui.Gui.drawRect(x, y + height - filled, x + 2, y + height, color);
        }
    }

    @Override
    public void renderForegroundContent(int mouseX, int mouseY, float partialTicks, float zLevel) {
        if (!visible || !containsContent(mouseX, mouseY)) return;
        int row = (mouseY - contentTop()) / ExtraPanelMetrics.SLOT_SIZE;
        int index = scrollOffset + row;
        List<CraftingStatus> jobs = container.getClientActiveCrafting();
        if (row < 0 || row >= ROWS || index >= jobs.size()) return;
        CraftingStatus job = jobs.get(index);
        String name = job.output == null ? "?" : job.output.getDefinition().getDisplayName();
        int percent = Math.round(Math.max(0.0F, Math.min(1.0F, job.getRatio())) * 100.0F);
        String base = name + '\n'
                + I18n.format("gui.ae2enhanced.spliced_term.crafting_management.progress",
                        job.remaining, job.start) + '\n'
                + I18n.format("gui.ae2enhanced.spliced_term.crafting_management.state",
                        I18n.format("gui.ae2enhanced.spliced_term.crafting_management.state."
                                + (job.isDone() ? "done" : "active")), percent);
        String text = job.output == null ? base
                : com.github.aeddddd.ae2enhanced.client.crafting.CraftingResourceTooltip.append(base, job.output);
        Minecraft.getMinecraft().currentScreen.drawHoveringText(Arrays.asList(text.split("\n")), mouseX, mouseY);
    }
}

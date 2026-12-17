/*
 * Derived from MEST (ME Spliced Terminal)
 * https://github.com/lhy512103/MEST
 * Copyright (c) 2026 lhy512103
 * Licensed under the MIT License. See licenses/MEST-LICENSE.txt.
 */
package com.github.aeddddd.ae2enhanced.client.gui.dock;

import com.github.aeddddd.ae2enhanced.dock.model.DockRect;
import com.github.aeddddd.ae2enhanced.dock.model.ModuleDefaults;
import net.minecraft.inventory.Slot;

import java.util.*;

/**
 * 全能无线终端 II 的面板。宿主负责固定区域的外框，面板负责内容、槽位坐标和控件输入。
 */
public abstract class ModulePanel {
    public static final int TITLE_BAR_HEIGHT = ChromeLayout.TITLE_BAR_HEIGHT;
    public static final int CONTENT_PADDING = ChromeLayout.CONTENT_PADDING;

    /** {@link #hideSlot(Slot)} 写入的坐标；{@link #renderSlots} 以 {@code <= -1000} 判定隐藏。 */
    public static final int HIDDEN_SLOT_POSITION =
            com.github.aeddddd.ae2enhanced.container.SplicedTermSlotPolicy.HIDDEN_SLOT_POSITION;

    // Panel bounds in absolute screen coordinates.
    public int x;
    public int y;
    public int width;
    public int height;
    public boolean visible = true;
    /** 同一根下有多个可见面板时，用于确定最下方的内容留白。 */
    public DockRect splicedWindow;
    /** 固定五区中由 section 语义提供的额外 Y 偏移，与旧内容编辑器无关。 */
    public int fixedContentOffsetY;
    private final List<Slot> ownedSlots = new ArrayList<Slot>();
    private final Set<Slot> ownedSlotSet = Collections.newSetFromMap(new IdentityHashMap<Slot, Boolean>());

    /** Stable identifier, used as the key for layout persistence and module recreation. */
    public abstract String id();

    /** 模块开关使用的本地化标题。 */
    public abstract String title();

    /** Minimum panel size; resizing cannot go below this. */
    public int minWidth() {
        return 60;
    }

    public int minHeight() {
        return TITLE_BAR_HEIGHT + CONTENT_PADDING + 18;
    }

    /** Initial/default size when no saved layout exists. */
    public abstract int defaultWidth();

    public abstract int defaultHeight();

    protected List<Slot> ownedSlotsForTest() {
        return ownedSlots;
    }

    protected void registerSlot(Slot slot) {
        ownedSlots.add(slot);
        ownedSlotSet.add(slot);
    }

    protected void unregisterSlot(Slot slot) {
        ownedSlots.remove(slot);
        ownedSlotSet.remove(slot);
    }

    protected static void placeSlot(Slot slot, int screenX, int screenY) {
        slot.xPos = screenX;
        slot.yPos = screenY;
    }

    protected static void hideSlot(Slot slot) {
        slot.xPos = HIDDEN_SLOT_POSITION;
        slot.yPos = HIDDEN_SLOT_POSITION;
    }

    public static int slotScreenXForTest(Slot slot) {
        return slot.xPos;
    }

    public static int slotScreenYForTest(Slot slot) {
        return slot.yPos;
    }

    // --- Geometry helpers -------------------------------------------------

    public int contentLeft() {
        return x + CONTENT_PADDING;
    }

    public int contentTop() {
        return y + CONTENT_PADDING + fixedContentOffsetY;
    }

    public int contentWidth() {
        return Math.max(0, width - 2 * CONTENT_PADDING);
    }

    public int contentHeight() {
        return height - CONTENT_PADDING - contentBottomPad() - fixedContentOffsetY;
    }
    /**
     * Spliced sections keep vanilla-tight spacing: only the bottom-most leaf in a window
     * still reserves the AE2 7px bottom inset.
     */
    private int contentBottomPad() {
        if (splicedWindow != null && y + height < splicedWindow.bottom()) {
            return 0;
        }
        return CONTENT_PADDING;
    }

    /** True when leftover vertical space should go to this leaf instead of a sibling. */
    public boolean expandsVertically() {
        return false;
    }

    /** How this module first appears in a layout that has never seen it. */
    public ModuleDefaults defaults() {
        return ModuleDefaults.STANDARD;
    }

    public boolean contains(double mx, double my) {
        return mx >= x && mx < x + width && my >= y && my < y + height;
    }

    /**
     * 面板控件的输入区域，排除边框和宿主预留的标题空间。
     */
    public boolean containsContent(double mx, double my) {
        int left = contentLeft();
        int top = contentTop();
        return mx >= left && mx < left + contentWidth() && my >= top && my < top + contentHeight();
    }

    /** 模块是否可以关闭。仓库与玩家背包覆盖为 {@code false}（关掉会让终端不可用）。 */
    public boolean closable() {
        return true;
    }

    // --- Lifecycle hooks --------------------------------------------------

    /**
     * Lay out this panel's slots in absolute screen coordinates based on the current content area.
     * Called once on init and again whenever the panel moves or resizes. Subclasses position their
     * owned slots by writing {@code slot.xPos}/{@code slot.yPos} directly.
     */
    public abstract void layoutSlots();

    public void clampSizeForTest() {
        if (width < minWidth()) {
            width = minWidth();
        }
        if (height < minHeight()) {
            height = minHeight();
        }
    }

    // --- Render layers (drawn in this order by the dock) -------------------

    /**
     * Drawn before the panel frame so overlapping chrome (encoding tabs) tucks under the window.
     */
    public void renderUnderlay(int mouseX, int mouseY, float partialTicks, float zLevel) {
    }

    /** Render panel-owned content that must appear below slot item contents. */
    public void renderBackgroundContent(int mouseX, int mouseY, float partialTicks, float zLevel) {
    }

    /** Render panel-owned content that must appear above slot item contents. */
    public void renderForegroundContent(int mouseX, int mouseY, float partialTicks, float zLevel) {
    }

    /**
     * Render this panel's owned slot icons immediately after the panel's own frame + background
     * content, so that a top panel's frame paints over a lower panel's slot icons (z-order correct).
     * Slots moved off-screen (hidden panel / inactive encoding mode) are skipped.
     *
     * <p>The hover highlight is <em>not</em> drawn here: 1.12.2 由宿主 {@code GuiContainer} 的
     * {@code isHovering} 决定高亮，只有最上层面板光标下的槽位会亮，避免跨面板高亮串色。</p>
     *
     * <p>每个槽位的绘制委托给 {@code renderer}（宿主 GUI），这样可以直接复用 AE2-UEL 现有的
     * {@code RepoSlot}/{@code AppEngSlot} 渲染，不在此处重复实现。</p>
     */
    public void renderSlots(int mouseX, int mouseY, float partialTicks, PanelSlotRenderer renderer,
            float zLevel) {
        if (renderer == null) {
            return;
        }
        for (Slot slot : slotsToRender()) {
            if (slot.xPos <= -1000 || slot.yPos <= -1000) {
                continue;
            }
            renderer.drawPanelSlot(slot, mouseX, mouseY, partialTicks, zLevel);
        }
    }

    /**
     * 交给 dock 按 root 顺序绘制的槽位集合。
     *
     * <p>默认就是通过 {@code addSlotGroup}/{@code registerSlot} 登记的那些。{@code RepoPanel} 的 ME 槽
     * 是它自己在 {@code applySlots} 里动态创建并追加到 {@code inventorySlots} 尾部的（不在基类列表里），
     * 这类面板必须覆写本方法返回自己的槽位：压平通道是按 {@link #ownsSlot(Slot)} 判断"归 dock 管"的，
     * 两边一旦不一致（压平通道跳过、per-root 通道又不画）这些槽位就会彻底不渲染。</p>
     */
    protected List<? extends Slot> slotsToRender() {
        return ownedSlots;
    }


    /**
     * Handle a click on panel-owned widgets (the dock routes content-area clicks here, topmost leaf first).
     * Default: not consumed.
     */
    public boolean mouseClicked(double mx, double my, int button) {
        return false;
    }

    /**
     * Handle a scroll-wheel event routed to this panel (the topmost leaf whose <em>content area</em>
     * contains the cursor). Default: not consumed.
     */
    public boolean mouseScrolled(double mx, double my, double scrollY) {
        return false;
    }

    /**
     * Begin a scrollbar drag (or page-jump). Returns true if consumed (the dock then owns the drag
     * until release). Default: no scrollbar.
     */
    public boolean scrollbarPressed(double mx, double my) {
        return false;
    }

    /**
     * True when the point is on this panel's active scrollbar track.
     *
     * <p>附件顶部 7px 是窗口拖动条；滚动条轨道贯穿全高，两者在右上角重叠。宿主用它判断
     * 是否应把按下让给滚动条，避免拖动窗口抢走滑块。</p>
     */
    public boolean scrollbarHit(double mx, double my) {
        return false;
    }

    /** Continue a scrollbar drag started by {@link #scrollbarPressed}. Returns true if consumed. */
    public boolean scrollbarDragged(double mx, double my) {
        return false;
    }

    /** End any scrollbar drag. */
    public void scrollbarReleased() {
    }

    /** True while this panel's scrollbar thumb is being dragged. */
    public boolean scrollbarDragging() {
        return false;
    }

    /** True if this panel owns the given slot (identity check). */
    public boolean ownsSlot(Slot slot) {
        return ownedSlotSet.contains(slot);
    }

    /**
     * Functional callback used by {@link #renderSlots} to delegate per-slot icon drawing back to the
     * hosting screen, which reuses AE2-UEL's existing {@code RepoSlot} / {@code AppEngSlot} rendering.
     */
    @FunctionalInterface
    public interface PanelSlotRenderer {
        void drawPanelSlot(Slot slot, int mouseX, int mouseY, float partialTicks, float zLevel);
    }
}

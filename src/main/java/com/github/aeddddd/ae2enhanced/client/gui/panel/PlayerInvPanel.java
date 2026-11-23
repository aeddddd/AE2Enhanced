package com.github.aeddddd.ae2enhanced.client.gui.panel;

import com.github.aeddddd.ae2enhanced.client.gui.dock.NinePatch;
import com.github.aeddddd.ae2enhanced.client.gui.terminal.SplicedTermDefaultLayout;
import com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm;
import com.github.aeddddd.ae2enhanced.container.SplicedTermSlotPolicy;
import net.minecraft.client.resources.I18n;
import net.minecraft.inventory.Slot;

import java.util.List;

/**
 * 玩家背包模块：承接 {@code ContainerOmniTerm.addCustomPlayerInventory} 创建的 36 个槽位
 * （27 主背包 + 9 快捷栏），在面板内容区重排为 9×4 网格。
 *
 * <p>槽位注册顺序与索引完全不动，只是由面板在每次投影重建时写 xPos/yPos（客户端行为）。
 * 槽井由 {@code FixedTerminalChrome.drawFooter} 的 19.2.17 原生 bottom 条带负责，
 * 本面板不再自绘近似槽带，避免在原生像素上再叠一层错位 1px 的槽底。</p>
 */
public final class PlayerInvPanel extends SlotHostPanel {
    public static final String MODULE_ID = SplicedTermSlotPolicy.MODULE_PLAYER;

    /** 槽带配色（参照 omnigui 的槽带规格）。 */
    private static final int SLOT_SEPARATOR = 0xFF9A9FB4;
    private static final int SLOT_BG = 0xFFADB0C4;

    private static final int SLOT_SIZE = 18;
    private static final int COLUMNS = 9;
    private static final int ROWS = 4;

    public PlayerInvPanel(ContainerSplicedTerm container) {
        super(container);
        addSlotGroup(MODULE_ID, container.playerInventorySlots());
    }

    @Override
    public String id() {
        return MODULE_ID;
    }

    @Override
    public String title() {
        return I18n.format("gui.ae2enhanced.spliced_term.playerinv");
    }

    /** 玩家背包是物品出入的唯一通道，不可关闭。 */
    @Override
    public boolean closable() {
        return false;
    }

    @Override
    public int minWidth() {
        return contentWidthFor(COLUMNS);
    }

    @Override
    public int defaultWidth() {
        return contentWidthFor(COLUMNS);
    }

    public static int panelWidthForGrid() {
        return contentWidthFor(COLUMNS);
    }

    public static int panelHeightForGrid() {
        return contentHeightFor(ROWS);
    }

    /** 独立面板需要单格槽底时使用；坐标是单元格原点（槽位面在 +1）。 */
    static void drawSlotBand(int left, int top, int columns, int rows, float zLevel) {
        NinePatch.drawSlotBand(left, top, columns, rows, zLevel);
    }

    @Override
    public int minHeight() {
        return SplicedTermDefaultLayout.PLAYER_HEIGHT;
    }

    @Override
    public int defaultHeight() {
        return SplicedTermDefaultLayout.PLAYER_HEIGHT;
    }

    /**
     * 玩家背包槽井在 19.x 底部区里的固定位置：三行主背包 + 4px 间隔 + 快捷栏。
     *
     * <p>{@code base_terminal.json} 的 {@code PLAYER_INVENTORY.bottom=84} 是 GUI 底边到
     * 18px 槽格外框上缘的距离，物品面在外框内 1px。footer 底边 = footer.y + 180，
     * 外框上缘 = footer.y + 95，物品面原点 = footer.y + 96。玩家背包叶子自身
     * y = footer.y + 81（工作区 81 高），所以这里必须是 {@code y + 15}。
     * 旧值 {@code y + 16} 会把 16px 物品压到下一行的分隔线上（物品栏整体歪 1px）。
     * footer 贴图已经包含槽井，面板不能再画一层近似槽带。</p>
     */
    @Override
    public int contentTop() {
        return y + 15;
    }

    private static int contentWidthFor(int columns) {
        return columns * SLOT_SIZE + 2 * CONTENT_PADDING;
    }

    private static int contentHeightFor(int rows) {
        return TITLE_BAR_HEIGHT + rows * SLOT_SIZE + CONTENT_PADDING;
    }

    @Override
    public int contentHeight() {
        return 74;
    }

    @Override
    public void layoutSlots() {
        if (!prepareLayout()) {
            return;
        }
        List<Slot> slots = container.playerInventorySlots();
        for (int index = 0; index < slots.size(); index++) {
            int column = index % COLUMNS;
            int row = index / COLUMNS;
            // 前 27 格是 3 行主背包；快捷栏与主背包之间在 19.x 纹理里有 4px 间隔。
            int rowOffset = index < COLUMNS * 3 ? row * SLOT_SIZE : 3 * SLOT_SIZE + 4;
            placeSlot(slots.get(index),
                    contentLeft() + column * SLOT_SIZE + 1,
                    contentTop() + rowOffset);
        }
    }

    /**
     * 槽井由 footer 的 19.2.17 原生底部条带负责。
     *
     * <p>这里只保留工具用的槽带绘制入口给需要独立槽底的面板（如样板 in/out 两格），
     * 本面板绝不重复绘制自己的 9×3 + 9×1 槽井。</p>
     */
    @Override
    public void renderBackgroundContent(int mouseX, int mouseY, float partialTicks, float zLevel) {
    }
}

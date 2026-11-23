package com.github.aeddddd.ae2enhanced.client.gui.panel;

import com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt;
import com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm;
import com.github.aeddddd.ae2enhanced.container.SplicedTermSlotPolicy;
import net.minecraft.client.resources.I18n;
import net.minecraft.inventory.Slot;

import java.util.List;

/** 直接合成工作区；坐标对应 19.2.17 crafting.png 的 (8,86,160,66) 裁剪。 */
public final class CraftingPanel extends SlotHostPanel {
    public static final String MODULE_ID = SplicedTermSlotPolicy.MODULE_CRAFTING_MATRIX;
    private static final int SLOT_SIZE = 18;
    private static final int MATRIX_COLUMNS = 3;
    private static final int MATRIX_ROWS = 3;
    private static final int BG_WIDTH = 160;
    private static final int BG_HEIGHT = 66;
    private static final int MATRIX_OFFSET_X = 18;
    private static final int MATRIX_OFFSET_Y = 7;
    private static final int RESULT_OFFSET_X = 126;
    private static final int RESULT_OFFSET_Y = 25;

    public CraftingPanel(ContainerSplicedTerm container) {
        super(container);
        addSlotGroup(MODULE_ID, container.craftingMatrixSlots());
        Slot output = container.craftingOutputSlot();
        addSlotGroup(SplicedTermSlotPolicy.MODULE_CRAFTING_OUTPUT,
                output == null ? null : java.util.Collections.singletonList(output));
    }

    @Override
    public String id() {
        return MODULE_ID;
    }

    @Override
    public String title() {
        return I18n.format("gui.ae2enhanced.spliced_term.crafting");
    }

    public static int contentWidthForGrid() {
        return BG_WIDTH;
    }

    public static int contentHeightForGrid() {
        return BG_HEIGHT;
    }

    public static int outputCellOffsetX() {
        return RESULT_OFFSET_X;
    }

    public static int panelHeightForGrid() {
        // 固定五区里工作区高 81：内容原点 +8、块高 66、底部 7。
        return 8 + contentHeightForGrid() + CONTENT_PADDING;
    }

    public int clearButtonX() {
        return contentLeft() + 73;
    }

    public static int panelWidthForGrid() {
        return contentWidthForGrid() + 2 * CONTENT_PADDING;
    }

    public int clearButtonY() {
        return contentTop() + 6;
    }

    /** 19.x 合成块的原点在 x+8（不是通用 7px 内边距）。 */
    @Override
    public int contentLeft() {
        return x + 8;
    }

    @Override
    public int contentWidth() {
        return Math.max(0, width - 8);
    }

    @Override
    public int contentHeight() {
        return contentHeightForGrid();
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
    public void layoutSlots() {
        if (!prepareLayout()) return;
        List<Slot> matrix = container.craftingMatrixSlots();
        for (int index = 0; index < matrix.size(); index++) {
            placeSlot(matrix.get(index),
                    contentLeft() + MATRIX_OFFSET_X + (index % MATRIX_COLUMNS) * SLOT_SIZE,
                    contentTop() + MATRIX_OFFSET_Y + (index / MATRIX_COLUMNS) * SLOT_SIZE);
        }
        Slot output = container.craftingOutputSlot();
        if (output != null) {
            placeSlot(output, contentLeft() + RESULT_OFFSET_X, contentTop() + RESULT_OFFSET_Y);
        }
    }

    @Override
    public void renderBackgroundContent(int mouseX, int mouseY, float partialTicks, float zLevel) {
        if (visible) {
            Ae2ModernArt.blit(Ae2ModernArt.CRAFTING, 256, 256,
                    8, 86, BG_WIDTH, BG_HEIGHT, contentLeft(), contentTop(), zLevel);
        }
    }
}

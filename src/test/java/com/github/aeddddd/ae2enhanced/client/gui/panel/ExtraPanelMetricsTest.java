package com.github.aeddddd.ae2enhanced.client.gui.panel;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 右侧附件几何：尺寸与槽井必须来自 extra_panels.png，而不是按布局比例推导。 */
class ExtraPanelMetricsTest {

    @Test
    void upgradeColumnIsExactlyTheSingleSlotChromeRepeated() {
        assertEquals(23, ExtraPanelMetrics.COLUMN_WIDTH);
        assertEquals(7, ExtraPanelMetrics.SCROLLBAR_WIDTH);
        assertEquals(30, ExtraPanelMetrics.COLUMN_TOTAL_WIDTH);
        assertEquals(102, ExtraPanelMetrics.columnHeight(5));
        assertEquals(10 + 1, ExtraPanelMetrics.slotXForTest(10, 0));
        assertEquals(20 + 6, ExtraPanelMetrics.slotYForTest(20, 0));
        assertEquals(20 + 6 + 4 * 18, ExtraPanelMetrics.slotYForTest(20, 4));
        // 最后一格必须仍在面板内
        assertTrue(ExtraPanelMetrics.slotYForTest(20, 4) + 16 <= 20 + 102);
    }

    @Test
    void threeByThreePanelKeepsTheOfficialFootprintPlusActionColumn() {
        assertEquals(59, ExtraPanelMetrics.GRID_WIDTH);
        assertEquals(59 + 7, ExtraPanelMetrics.GRID_TOTAL_WIDTH);
        assertEquals(76, ExtraPanelMetrics.STORAGE_HEIGHT);
        assertEquals(66, ExtraPanelMetrics.GRID_HEIGHT);
        assertEquals(1 + 2 * 18, ExtraPanelMetrics.slotXForTest(0, 2));
        assertEquals(6 + 2 * 18, ExtraPanelMetrics.slotYForTest(0, 2));
        assertTrue(ExtraPanelMetrics.slotXForTest(0, 2) + 16 <= ExtraPanelMetrics.GRID_WIDTH);
        assertTrue(ExtraPanelMetrics.slotYForTest(0, 2) + 16 <= ExtraPanelMetrics.GRID_HEIGHT);
    }
}

package com.github.aeddddd.ae2enhanced.client.gui.panel;

import com.github.aeddddd.ae2enhanced.client.gui.dock.ModulePanel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 阶段 3a：新增模块面板的网格几何（纯静态推导，可在无头环境验证）。
 *
 * <p>锁住的是一类真实 bug：网格尺寸与面板尺寸推导不一致 → 槽位被摆到面板外面去。
 * 每个模块的"内容尺寸 → 面板尺寸"都必须能原样推回来。</p>
 */
class ModuleGeometryTest {

    @Test
    void craftingGridPlusOutputFitsItsPanel() {
        assertEquals(160, CraftingPanel.contentWidthForGrid());
        assertEquals(66, CraftingPanel.contentHeightForGrid());
        assertEquals(126, CraftingPanel.outputCellOffsetXForTest());
        // 输出槽与矩阵中间一行对齐 → 偏移必须落在网格内部
        assertTrue(CraftingPanel.outputCellOffsetXForTest() + 18 <= CraftingPanel.contentWidthForGrid());

        assertEquals(CraftingPanel.contentWidthForGrid() + 2 * ModulePanel.CONTENT_PADDING,
                CraftingPanel.panelWidthForGrid());
        assertEquals(8 + CraftingPanel.contentHeightForGrid() + ModulePanel.CONTENT_PADDING,
                CraftingPanel.panelHeightForGrid());
    }

    @Test
    void storageGridIsThreeByThree() {
        assertEquals(3 * 18, StoragePanel.contentWidthForGrid());
        assertEquals(3 * 18, StoragePanel.contentHeightForGrid());
        assertEquals(66, StoragePanel.panelWidthForGrid());
        assertEquals(76, StoragePanel.panelHeightForGrid());
    }

    @Test
    void upgradeGridIsASingleFiveSlotColumn() {
        assertEquals(30, UpgradePanel.panelWidthForGrid());
        assertEquals(5 * 18 + 12, UpgradePanel.panelHeightForGrid());
    }

    @Test
    void allGridPanelsRespectTheSlotHostContract() {
        // 三个新面板都必须经 SlotHostPanel 承接槽位（可见性 → slotPolicy 登记）
        assertTrue(SlotHostPanel.class.isAssignableFrom(CraftingPanel.class));
        assertTrue(SlotHostPanel.class.isAssignableFrom(StoragePanel.class));
        assertTrue(SlotHostPanel.class.isAssignableFrom(UpgradePanel.class));
        assertTrue(SlotHostPanel.class.isAssignableFrom(PlayerInvPanel.class));
        assertTrue(SlotHostPanel.class.isAssignableFrom(ViewCellPanel.class));
        // repo 的槽位是运行时增删的 ME 槽，不走这个基类
        assertTrue(ModulePanel.class.isAssignableFrom(RepoPanel.class));
    }
}

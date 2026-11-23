package com.github.aeddddd.ae2enhanced.client.gui.panel;

import com.github.aeddddd.ae2enhanced.container.CraftingStatus;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 1×5 合成状态列使用真实 remaining/start，不伪造任务字段。 */
class CraftingStatusDisplayTest {

    @Test
    void progressAndCompactCountUseRealState() {
        CraftingStatus status = new CraftingStatus(null, 75L, 100L);
        assertEquals(0.75F, status.getRatio(), 0.001F);
        assertFalse(status.isDone());
        assertTrue(new CraftingStatus(null, 0L, 100L).isDone());
        assertEquals("999", CraftingManagementPanel.compactCount(999L));
        assertEquals("1.5k", CraftingManagementPanel.compactCount(1500L));
        assertEquals("2.0M", CraftingManagementPanel.compactCount(2_000_000L));
    }
}

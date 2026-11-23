package com.github.aeddddd.ae2enhanced.integration.jei;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** JEI [+] 的目标选择：Ctrl = 直接合成/侧边存储，直接点击 = 编码。 */
class OmniTermRecipeTransferHandlerTest {

    @Test
    void plainClickEncodes() {
        assertEquals(1, OmniTermRecipeTransferHandler.resolveMode(false, false, true, true, true));
        assertEquals(1, OmniTermRecipeTransferHandler.resolveMode(false, false, false, true, true));
    }

    @Test
    void ctrlCraftsOrPullsToStorage() {
        assertEquals(2, OmniTermRecipeTransferHandler.resolveMode(true, false, true, true, true));
        assertEquals(2, OmniTermRecipeTransferHandler.resolveMode(true, false, false, true, true));
    }

    @Test
    void altKeepsLegacyCraftingOnlyEntry() {
        assertEquals(2, OmniTermRecipeTransferHandler.resolveMode(false, true, true, true, true));
        assertEquals(2, OmniTermRecipeTransferHandler.resolveMode(false, true, false, true, true));
    }

    @Test
    void productionModeStillFallsBackToTheVisibleWorkspace() {
        assertEquals(1, OmniTermRecipeTransferHandler.resolveMode(true, false, true, true, false));
        assertEquals(2, OmniTermRecipeTransferHandler.resolveMode(false, false, true, false, true));
    }
}

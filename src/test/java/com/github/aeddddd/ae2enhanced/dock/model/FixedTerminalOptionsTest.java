package com.github.aeddddd.ae2enhanced.dock.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FixedTerminalOptionsTest {
    private static final String[] MODULE_IDS = {
            "upgrade", "viewcell", "crafting_management", "storage", "network_toolkit"};

    @Test
    void moduleVisibilityTableCoversEveryFixedModule() {
        FixedTerminalOptions options = FixedTerminalOptions.defaults();

        assertTrue(options.moduleVisible("upgrade"));
        assertFalse(options.moduleVisible("viewcell"));
        assertTrue(options.moduleVisible("crafting_management"));
        assertTrue(options.moduleVisible("storage"));
        assertTrue(options.moduleVisible("network_toolkit"));
        assertTrue(options.moduleVisible("not_a_module"));
    }

    @Test
    void withModuleFlipsOnlyTheNamedFlag() {
        FixedTerminalOptions base = FixedTerminalOptions.defaults();

        for (String id : MODULE_IDS) {
            FixedTerminalOptions flipped = base.withModule(id, !base.moduleVisible(id));
            assertEquals(!base.moduleVisible(id), flipped.moduleVisible(id));
            for (String other : MODULE_IDS) {
                if (!other.equals(id)) {
                    assertEquals(base.moduleVisible(other), flipped.moduleVisible(other));
                }
            }
        }
    }

    @Test
    void withModuleKeepsUnknownIdsUnchanged() {
        FixedTerminalOptions base = FixedTerminalOptions.defaults();

        assertEquals(base, base.withModule("not_a_module", false));
    }
}

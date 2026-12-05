package com.github.aeddddd.ae2enhanced.client.gui.terminal;

import com.github.aeddddd.ae2enhanced.dock.model.FixedTerminalOptions;
import net.minecraft.client.gui.GuiButton;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 编码/工作区按钮动作名与取值矩阵（既有线格式，不得漂移）. */
class SplicedTermPatternActionsTest {

    @Test
    void encodeValueCoversShiftAndMergeMatrix() {
        assertAction(SplicedTermPatternActions.encode(false, false), "Encode", "1");
        assertAction(SplicedTermPatternActions.encode(true, false), "Encode", "2");
        assertAction(SplicedTermPatternActions.encode(false, true), "Encode", "3");
        assertAction(SplicedTermPatternActions.encode(true, true), "Encode", "4");
    }

    @Test
    void patternTabsCarryWorkspaceAndModeValue() {
        SplicedTermPatternActions.Action crafting = SplicedTermPatternActions.craftMode(false);
        assertAction(crafting, "CraftMode", "0");
        assertEquals(FixedTerminalOptions.WorkspaceMode.PATTERN_CRAFTING, crafting.workspace);

        SplicedTermPatternActions.Action processing = SplicedTermPatternActions.craftMode(true);
        assertAction(processing, "CraftMode", "1");
        assertEquals(FixedTerminalOptions.WorkspaceMode.PATTERN_PROCESSING, processing.workspace);
    }

    @Test
    void substituteTogglesOppositeOfTheClickedIcon() {
        assertAction(SplicedTermPatternActions.substitute(true), "Substitute", "0");
        assertAction(SplicedTermPatternActions.substitute(false), "Substitute", "1");
    }

    @Test
    void scrollAndWorkspaceCraftModeKeepTheirEncoding() {
        assertAction(SplicedTermPatternActions.scroll(37), "Scroll", "37");
        assertEquals("1", SplicedTermPatternActions.craftModeValueForWorkspace(
                FixedTerminalOptions.WorkspaceMode.PATTERN_PROCESSING));
        assertEquals("0", SplicedTermPatternActions.craftModeValueForWorkspace(
                FixedTerminalOptions.WorkspaceMode.CRAFTING));
    }

    @Test
    void routesEveryButtonByIdentity() {
        GuiButton clearCrafting = new GuiButton(1, 0, 0, "clearCrafting");
        GuiButton crafting = new GuiButton(2, 0, 0, "crafting");
        GuiButton processing = new GuiButton(3, 0, 0, "processing");
        GuiButton substituteEnabled = new GuiButton(4, 0, 0, "substituteEnabled");
        GuiButton substituteDisabled = new GuiButton(5, 0, 0, "substituteDisabled");
        GuiButton clearPattern = new GuiButton(6, 0, 0, "clearPattern");
        GuiButton encode = new GuiButton(7, 0, 0, "encode");
        SplicedTermPatternActions router = new SplicedTermPatternActions(clearCrafting, crafting, processing,
                substituteEnabled, substituteDisabled, clearPattern, encode);

        assertAction(router.route(clearCrafting, false, false), "ClearCrafting", "1");
        assertAction(router.route(clearPattern, false, false), "ClearPattern", "1");
        SplicedTermPatternActions.Action craftAction = router.route(crafting, false, false);
        assertAction(craftAction, "CraftMode", "0");
        assertEquals(FixedTerminalOptions.WorkspaceMode.PATTERN_CRAFTING, craftAction.workspace);
        SplicedTermPatternActions.Action processAction = router.route(processing, false, false);
        assertAction(processAction, "CraftMode", "1");
        assertEquals(FixedTerminalOptions.WorkspaceMode.PATTERN_PROCESSING, processAction.workspace);
        assertAction(router.route(substituteEnabled, false, false), "Substitute", "0");
        assertAction(router.route(substituteDisabled, false, false), "Substitute", "1");
        assertAction(router.route(encode, false, false), "Encode", "1");
        assertAction(router.route(encode, true, false), "Encode", "2");
        assertAction(router.route(encode, false, true), "Encode", "3");
        assertAction(router.route(encode, true, true), "Encode", "4");
    }

    @Test
    void unmatchedButtonIsNotRouted() {
        SplicedTermPatternActions router = new SplicedTermPatternActions(
                null, null, null, null, null, null, null);
        assertNull(router.route(null, false, false));
        assertNull(router.route(new GuiButton(99, 0, 0, "unknown"), false, false));
    }

    private static void assertAction(SplicedTermPatternActions.Action action, String name, String value) {
        assertEquals(name, action.name);
        assertEquals(value, action.value);
    }
}

package com.github.aeddddd.ae2enhanced.container;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 阶段 3b：{@code panelMask} 的位序、归一化与集合换算。
 *
 * <p>位序一旦重排，旧存档里的掩码含义就会错位，因此这里把"下标 ↔ 模块 id"钉死。</p>
 */
class SplicedTermModulesTest {

    @Test
    void bitOrderIsStableAndCoversEveryMaskablePanel() {
        assertEquals(SplicedTermSlotPolicy.MODULE_REPO, SplicedTermModules.moduleIds().get(SplicedTermModules.REPO));
        assertEquals(SplicedTermSlotPolicy.MODULE_PLAYER, SplicedTermModules.moduleIds().get(SplicedTermModules.PLAYER));
        assertEquals(SplicedTermSlotPolicy.MODULE_VIEWCELL, SplicedTermModules.moduleIds().get(SplicedTermModules.VIEWCELL));
        assertEquals(SplicedTermSlotPolicy.MODULE_CRAFTING_MATRIX,
                SplicedTermModules.moduleIds().get(SplicedTermModules.CRAFTING));
        assertEquals(SplicedTermSlotPolicy.MODULE_STORAGE, SplicedTermModules.moduleIds().get(SplicedTermModules.STORAGE));
        assertEquals(SplicedTermSlotPolicy.MODULE_UPGRADE, SplicedTermModules.moduleIds().get(SplicedTermModules.UPGRADE));
        assertEquals(SplicedTermSlotPolicy.MODULE_PATTERN, SplicedTermModules.moduleIds().get(SplicedTermModules.PATTERN));
        assertEquals(SplicedTermModules.CRAFTING_MANAGEMENT_ID,
                SplicedTermModules.moduleIds().get(SplicedTermModules.CRAFTING_MANAGEMENT));
        assertEquals(SplicedTermModules.INTERFACE_TERMINAL_ID,
                SplicedTermModules.moduleIds().get(SplicedTermModules.INTERFACE_TERMINAL));

        assertEquals(0, SplicedTermModules.indexOf(SplicedTermSlotPolicy.MODULE_REPO));
        assertEquals(6, SplicedTermModules.indexOf(SplicedTermSlotPolicy.MODULE_PATTERN));
        assertEquals(7, SplicedTermModules.indexOf(SplicedTermModules.CRAFTING_MANAGEMENT_ID));
        assertEquals(8, SplicedTermModules.indexOf(SplicedTermModules.INTERFACE_TERMINAL_ID));
        assertEquals("network_toolkit", SplicedTermModules.moduleIds().get(SplicedTermModules.NETWORK_TOOLKIT));
        assertEquals(10, SplicedTermModules.moduleIds().size());
        assertEquals((1 << 10) - 1, SplicedTermModules.ALL, "ALL 是 10 位全开 = 1023");
    }

    @Test
    void craftingOutputGroupIsNotMaskable() {
        // crafting_output 是 crafting 模块内的子槽位组，位掩码只按模块粒度开关
        assertFalse(SplicedTermModules.isMaskableForTest(SplicedTermSlotPolicy.MODULE_CRAFTING_OUTPUT));
        assertFalse(SplicedTermModules.isMaskableForTest(SplicedTermSlotPolicy.MODULE_PATTERN_FEED));
        assertEquals(0, SplicedTermModules.bit(SplicedTermSlotPolicy.MODULE_CRAFTING_OUTPUT));
    }

    @Test
    void alwaysVisibleModulesSurviveSanitize() {
        int mask = SplicedTermModules.sanitize(0);
        assertTrue(SplicedTermModules.isVisible(mask, SplicedTermModules.REPO));
        assertTrue(SplicedTermModules.isVisible(mask, SplicedTermModules.PLAYER));
        assertFalse(SplicedTermModules.isVisible(mask, SplicedTermModules.STORAGE));
    }

    @Test
    void sanitizeDropsUnknownBits() {
        int polluted = SplicedTermModules.ALL | 0x7FFFFF80; // 高位全是垃圾
        assertEquals(SplicedTermModules.ALL, SplicedTermModules.sanitize(polluted));
        assertEquals(SplicedTermModules.ALL, SplicedTermModules.sanitize(-1));
    }

    @Test
    void withVisibilityRoundTrips() {
        int mask = SplicedTermModules.withVisibility(SplicedTermModules.ALL, SplicedTermSlotPolicy.MODULE_STORAGE,
                false);
        assertFalse(SplicedTermModules.isVisible(mask, SplicedTermSlotPolicy.MODULE_STORAGE));
        assertTrue(SplicedTermModules.isVisible(mask, SplicedTermSlotPolicy.MODULE_UPGRADE));

        int back = SplicedTermModules.withVisibility(mask, SplicedTermSlotPolicy.MODULE_STORAGE, true);
        assertEquals(SplicedTermModules.ALL, back);

        // 未登记的模块 id 不应影响掩码
        assertEquals(mask, SplicedTermModules.withVisibility(mask, "nope", true));
    }

    @Test
    void maskToIdSetRoundTrip() {
        int mask = SplicedTermModules.sanitize(SplicedTermModules.bit(SplicedTermModules.PATTERN)
                | SplicedTermModules.bit(SplicedTermModules.VIEWCELL));
        Set<String> ids = SplicedTermModules.visibleModuleIds(mask);
        assertEquals(4, ids.size(), "repo/playerinv 常显 + pattern + viewcell");
        assertTrue(ids.contains(SplicedTermSlotPolicy.MODULE_PATTERN));
        assertTrue(ids.contains(SplicedTermSlotPolicy.MODULE_VIEWCELL));
        assertTrue(ids.contains(SplicedTermSlotPolicy.MODULE_REPO));
        assertTrue(ids.contains(SplicedTermSlotPolicy.MODULE_PLAYER));
        assertFalse(ids.contains(SplicedTermSlotPolicy.MODULE_STORAGE));

        assertEquals(mask, SplicedTermModules.maskOfForTest(ids));
    }

    @Test
    void maskOfIgnoresUnknownIdsAndKeepsAlwaysVisible() {
        int mask = SplicedTermModules.maskOfForTest(Arrays.asList("does-not-exist"));
        assertEquals(SplicedTermModules.ALWAYS_VISIBLE, mask);
    }
}

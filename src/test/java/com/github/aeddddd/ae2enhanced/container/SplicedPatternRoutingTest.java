package com.github.aeddddd.ae2enhanced.container;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 编码辅助开关的纯判定与服务端动作白名单。
 *
 * <p>锁住服务端语义：自动补样板必须同时满足“开启 + 面板可见 + 输入槽为空”，
 * 任何一项不满足都不得触碰槽位；同时确认该动作在样板面板隐藏时被路由拒绝。</p>
 */
class SplicedPatternRoutingTest {

    @Test
    void refillRequiresEnabledVisiblePanelAndEmptyInput() {
        assertTrue(ContainerSplicedTerm.shouldRefillBlank(true, true, true));
        assertFalse(ContainerSplicedTerm.shouldRefillBlank(false, true, true));
        assertFalse(ContainerSplicedTerm.shouldRefillBlank(true, false, true));
        assertFalse(ContainerSplicedTerm.shouldRefillBlank(true, true, false));
    }

    @Test
    void patternAuxActionsFollowPatternPanelVisibility() {
        int visible = SplicedTermModules.ALL;
        int hidden = SplicedTermModules.withVisibility(
                visible, SplicedTermSlotPolicy.MODULE_PATTERN, false);

        assertTrue(SplicedActionRouter.isActionAllowed(visible, "AutoRefillBlank"));
        assertFalse(SplicedActionRouter.isActionAllowed(hidden, "AutoRefillBlank"));
        assertFalse(SplicedActionRouter.isActionAllowed(hidden, "Encode"));
    }
}

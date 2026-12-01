package com.github.aeddddd.ae2enhanced.container;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SplicedTermVisibilityTest {
    @Test
    void jeiTransfersRequireEveryTargetPanelToBeVisible() {
        int all = SplicedTermModules.ALL;
        assertThat(ContainerSplicedTerm.allowsRecipeTransferForTest(all, (byte) 0, true)).isTrue();
        assertThat(ContainerSplicedTerm.allowsRecipeTransferForTest(all, (byte) 2, false)).isTrue();

        int noCrafting = all & ~SplicedTermModules.bit(SplicedTermModules.CRAFTING);
        assertThat(ContainerSplicedTerm.allowsRecipeTransferForTest(noCrafting, (byte) 2, true)).isFalse();
        // 固定五区同一时刻只有一个工作区：mode 0 应收敛到当前可见的 pattern 面板，
        // 而不是因为隐藏的 crafting 面板拒绝整个 JEI 转移。
        assertThat(ContainerSplicedTerm.allowsRecipeTransferForTest(noCrafting, (byte) 0, true)).isTrue();
        assertThat(ContainerSplicedTerm.allowsRecipeTransferForTest(noCrafting, (byte) 1, true)).isTrue();

        int noPattern = all & ~SplicedTermModules.bit(SplicedTermModules.PATTERN);
        assertThat(ContainerSplicedTerm.allowsRecipeTransferForTest(noPattern, (byte) 1, true)).isFalse();
        assertThat(ContainerSplicedTerm.allowsRecipeTransferForTest(noPattern, (byte) 0, false)).isFalse();

        int noStorage = all & ~SplicedTermModules.bit(SplicedTermModules.STORAGE);
        assertThat(ContainerSplicedTerm.allowsRecipeTransferForTest(noStorage, (byte) 2, false)).isFalse();
        assertThat(ContainerSplicedTerm.allowsRecipeTransferForTest(all, (byte) 3, true)).isFalse();
    }
}

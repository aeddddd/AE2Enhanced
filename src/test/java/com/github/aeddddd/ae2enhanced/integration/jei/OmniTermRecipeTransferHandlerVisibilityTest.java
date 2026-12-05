package com.github.aeddddd.ae2enhanced.integration.jei;

import com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm;
import com.github.aeddddd.ae2enhanced.container.SplicedTermModules;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * JEI 转移的目标 mode 必须与服务端的可见性收敛规则一致：
 * {@code ContainerSplicedTerm.loadPattern} 对不匹配的 mode 直接丢弃，且不回传任何错误。
 */
class OmniTermRecipeTransferHandlerVisibilityTest {

    @Test
    void acceptedModeIsAlwaysAcceptedByTheServer() {
        for (int mask = 0; mask < (1 << 10); mask++) {
            for (byte mode = 0; mode <= 2; mode++) {
                for (boolean craftingRecipe : new boolean[] {true, false}) {
                    byte chosen = OmniTermRecipeTransferHandler.acceptedMode(mask, craftingRecipe, mode);
                    String context = "mask=" + Integer.toHexString(mask) + " mode=" + mode
                            + " crafting=" + craftingRecipe;
                    if (chosen >= 0) {
                        assertThat(ContainerSplicedTerm.allowsRecipeTransferForTest(mask, chosen, craftingRecipe))
                                .as(context + " -> " + chosen).isTrue();
                    } else {
                        for (byte candidate = 0; candidate <= 2; candidate++) {
                            assertThat(ContainerSplicedTerm.allowsRecipeTransferForTest(
                                    mask, candidate, craftingRecipe))
                                    .as(context + " rejected all, but " + candidate + " is accepted").isFalse();
                        }
                    }
                }
            }
        }
    }

    @Test
    void hiddenWorkspacesFallBackToTheVisibleOne() {
        int all = SplicedTermModules.ALL;
        int noPattern = all & ~SplicedTermModules.bit(SplicedTermModules.PATTERN);
        int noCrafting = all & ~SplicedTermModules.bit(SplicedTermModules.CRAFTING);

        // 编码区隐藏：普通点击（mode 1）必须换成合成格。
        assertThat(OmniTermRecipeTransferHandler.acceptedMode(noPattern, true, (byte) 1)).isEqualTo((byte) 2);
        // 合成区隐藏：Ctrl（mode 2）必须换成编码区。
        assertThat(OmniTermRecipeTransferHandler.acceptedMode(noCrafting, true, (byte) 2)).isEqualTo((byte) 1);
        // 处理配方：编码区隐藏时 Side storage 可见，mode 1 换成 mode 2。
        assertThat(OmniTermRecipeTransferHandler.acceptedMode(noPattern, false, (byte) 1)).isEqualTo((byte) 2);
    }

    @Test
    void noVisibleWorkspaceIsRejectedInsteadOfSilentlyDropped() {
        int onlyRepo = SplicedTermModules.ALWAYS_VISIBLE;
        assertThat(OmniTermRecipeTransferHandler.acceptedMode(onlyRepo, true, (byte) 1)).isEqualTo((byte) -1);
        assertThat(OmniTermRecipeTransferHandler.acceptedMode(onlyRepo, true, (byte) 2)).isEqualTo((byte) -1);
        assertThat(OmniTermRecipeTransferHandler.acceptedMode(onlyRepo, false, (byte) 1)).isEqualTo((byte) -1);
    }
}

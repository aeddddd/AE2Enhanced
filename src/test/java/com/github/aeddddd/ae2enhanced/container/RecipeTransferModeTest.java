package com.github.aeddddd.ae2enhanced.container;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 固定五区只显示一个工作区，JEI mode 0 必须收敛到当前可见模块。 */
class RecipeTransferModeTest {

    private static int mask(int... modules) {
        int result = 0;
        for (int module : modules) {
            result |= SplicedTermModules.bit(module);
        }
        return result;
    }

    @Test
    void craftingDefaultsFollowVisibleWorkspace() {
        assertEquals(2, ContainerSplicedTerm.adjustRecipeTransferMode(
                mask(SplicedTermModules.CRAFTING), 0, true));
        assertEquals(1, ContainerSplicedTerm.adjustRecipeTransferMode(
                mask(SplicedTermModules.PATTERN), 0, true));
        assertEquals(0, ContainerSplicedTerm.adjustRecipeTransferMode(
                mask(SplicedTermModules.CRAFTING, SplicedTermModules.PATTERN), 0, true));
        assertEquals(-1, ContainerSplicedTerm.adjustRecipeTransferMode(
                mask(SplicedTermModules.STORAGE), 0, true));
    }

    @Test
    void explicitAndProcessingModesMapToTheirPanels() {
        assertEquals(2, ContainerSplicedTerm.adjustRecipeTransferMode(
                mask(SplicedTermModules.CRAFTING), 2, true));
        assertEquals(1, ContainerSplicedTerm.adjustRecipeTransferMode(
                mask(SplicedTermModules.PATTERN), 1, true));
        assertEquals(1, ContainerSplicedTerm.adjustRecipeTransferMode(
                mask(SplicedTermModules.PATTERN), 0, false));
        assertEquals(2, ContainerSplicedTerm.adjustRecipeTransferMode(
                mask(SplicedTermModules.STORAGE), 2, false));
        assertEquals(-1, ContainerSplicedTerm.adjustRecipeTransferMode(
                mask(SplicedTermModules.PATTERN), 2, false));
    }
}

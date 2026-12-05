package com.github.aeddddd.ae2enhanced.client.gui;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GuiPersonalDimensionConfigTest {
    @Test
    void applyButtonUsesItsTwentyTwoPixelSpriteStride() {
        assertThat(GuiPersonalDimensionConfig.buttonSpriteV(256, 148, false, false, true)).isEqualTo(148);
        assertThat(GuiPersonalDimensionConfig.buttonSpriteV(256, 148, false, true, true)).isEqualTo(170);
        assertThat(GuiPersonalDimensionConfig.buttonSpriteV(256, 148, true, false, true)).isEqualTo(192);
        assertThat(GuiPersonalDimensionConfig.buttonSpriteV(256, 148, true, true, false)).isEqualTo(148);
    }

    @Test
    void tabAndRoadSpriteStatesKeepExistingMappings() {
        assertThat(GuiPersonalDimensionConfig.buttonSpriteV(336, 0, false, true, true)).isEqualTo(20);
        assertThat(GuiPersonalDimensionConfig.buttonSpriteV(336, 0, true, false, true)).isEqualTo(40);
        assertThat(GuiPersonalDimensionConfig.buttonSpriteV(256, 64, true, true, true)).isEqualTo(124);
        assertThat(GuiPersonalDimensionConfig.buttonSpriteV(256, 64, true, false, true)).isEqualTo(104);
    }
}

package com.github.aeddddd.ae2enhanced.client.gui;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FloorPreviewMathTest {
    @Test
    void scrollUpZoomsInAndClampsToReferenceRange() {
        assertThat(FloorPreviewMath.cellsAfterScroll(32, 1)).isEqualTo(28);
        assertThat(FloorPreviewMath.cellsAfterScroll(32, -1)).isEqualTo(36);
        assertThat(FloorPreviewMath.cellsAfterScroll(8, 1)).isEqualTo(8);
        assertThat(FloorPreviewMath.cellsAfterScroll(48, -1)).isEqualTo(48);
        assertThat(FloorPreviewMath.cellsAfterScroll(200, 0)).isEqualTo(48);
    }

    @Test
    void nonSquarePresetUsesOneStepAndIndependentAxisCounts() {
        int step = FloorPreviewMath.sampleStep(64, 32, 32);
        assertThat(step).isEqualTo(2);
        assertThat(FloorPreviewMath.cellsOnAxis(64, step)).isEqualTo(32);
        assertThat(FloorPreviewMath.cellsOnAxis(32, step)).isEqualTo(16);
        assertThat(FloorPreviewMath.sampleStep(16, 16, 48)).isEqualTo(1);
        assertThat(FloorPreviewMath.cellsOnAxis(16, 1)).isEqualTo(16);
    }
}

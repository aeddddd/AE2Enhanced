package com.github.aeddddd.ae2enhanced.client.gui;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 选项条绘制与命中必须共用同一组相对坐标。 */
class DisplayWallStripLayoutTest {

    @Test
    void chartButtonsStartBelowLabelAndDoNotOverlapRangeLabel() {
        assertThat(DisplayWallStripLayout.chartButtonTopRel(0)).isEqualTo(25);
        assertThat(DisplayWallStripLayout.chartButtonTopRel(4)).isEqualTo(77);
        assertThat(DisplayWallStripLayout.chartButtonTopRel(4) + DisplayWallStripLayout.ITEM_H)
                .isLessThanOrEqualTo(DisplayWallStripLayout.rangeLabelTopRel(5));
        assertThat(DisplayWallStripLayout.rangeLabelTopRel(5)).isEqualTo(92);
    }

    @Test
    void rangeAndYModeButtonsFollowLabels() {
        assertThat(DisplayWallStripLayout.rangeButtonTopRel(5, 0)).isEqualTo(100);
        assertThat(DisplayWallStripLayout.rangeButtonTopRel(5, 3)).isEqualTo(139);
        assertThat(DisplayWallStripLayout.yModeTopRel(5, 4)).isEqualTo(154);
    }
}

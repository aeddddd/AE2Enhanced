package com.github.aeddddd.ae2enhanced.client.gui;

/** 显示幕墙右侧选项条的相对 y 布局；绘制与命中共用同一组坐标。 */
final class DisplayWallStripLayout {

    static final int TOP = 17;
    static final int LABEL_H = 8;
    static final int ITEM_H = 13;

    private DisplayWallStripLayout() {
    }

    static int chartButtonTopRel(int index) {
        return TOP + LABEL_H + index * ITEM_H;
    }

    static int rangeLabelTopRel(int chartCount) {
        return chartButtonTopRel(chartCount) + 2;
    }

    static int rangeButtonTopRel(int chartCount, int index) {
        return rangeLabelTopRel(chartCount) + LABEL_H + index * ITEM_H;
    }

    static int yModeTopRel(int chartCount, int rangeCount) {
        return rangeButtonTopRel(chartCount, rangeCount) + 2;
    }
}

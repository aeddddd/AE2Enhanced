package com.github.aeddddd.ae2enhanced.client.gui;

/** 个人维度地板预览的采样网格计算。 */
final class FloorPreviewMath {
    static final int DEFAULT_CELLS = 32;
    static final int MIN_CELLS = 8;
    static final int MAX_CELLS = 48;
    private static final int CELL_STEP = 4;

    private FloorPreviewMath() {
    }

    static int cellsAfterScroll(int current, int scrollDirection) {
        int clamped = clampCells(current);
        if (scrollDirection == 0) {
            return clamped;
        }
        return clampCells(clamped - (scrollDirection > 0 ? CELL_STEP : -CELL_STEP));
    }

    static int sampleStep(int width, int depth, int cellBudget) {
        return Math.max(1, (int) Math.ceil(Math.max(width, depth) / (double) clampCells(cellBudget)));
    }

    static int cellsOnAxis(int size, int step) {
        return (size + step - 1) / step;
    }

    private static int clampCells(int cells) {
        return Math.max(MIN_CELLS, Math.min(MAX_CELLS, cells));
    }
}

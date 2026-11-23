package com.github.aeddddd.ae2enhanced.dock.model;

import java.util.Objects;

/** 单个右侧附件的拖拽偏移（可正可负），与固定五区布局分开持久化。 */
public final class AttachmentOffset {
    public static final AttachmentOffset ZERO = new AttachmentOffset(0, 0);

    private final int x;
    private final int y;

    public AttachmentOffset(int x, int y) {
        this.x = x;
        this.y = y;
    }

    public int x() {
        return x;
    }

    public int y() {
        return y;
    }

    public boolean isZero() {
        return x == 0 && y == 0;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof AttachmentOffset)) {
            return false;
        }
        AttachmentOffset that = (AttachmentOffset) other;
        return x == that.x && y == that.y;
    }

    @Override
    public int hashCode() {
        return Objects.hash(x, y);
    }

    @Override
    public String toString() {
        return "AttachmentOffset[x=" + x + ", y=" + y + "]";
    }
}

package com.github.aeddddd.ae2enhanced.display;

/**
 * 趋势显示幕墙的 X 轴时间范围.
 */
public enum TimeRange {
    M5(300),
    M30(1800),
    H2(7200),
    H24(86400);

    private final int seconds;

    TimeRange(int seconds) {
        this.seconds = seconds;
    }

    public int getSeconds() {
        return seconds;
    }

    public TimeRange next() {
        return VALUES[(ordinal() + 1) % VALUES.length];
    }

    private static final TimeRange[] VALUES = values();

    public static TimeRange byOrdinal(int ord) {
        return VALUES[Math.floorMod(ord, VALUES.length)];
    }
}

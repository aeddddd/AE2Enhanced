package com.github.aeddddd.ae2enhanced.storage;

import org.junit.jupiter.api.Test;

import java.math.BigInteger;

import static org.assertj.core.api.Assertions.assertThat;

class HugeCountSaturationTest {

    @Test
    void positiveOverflowSaturatesAtLongMax() {
        assertThat(HugeCount.saturatingAdd(Long.MAX_VALUE - 1L, 2L)).isEqualTo(Long.MAX_VALUE);
        assertThat(HugeCount.saturatingAdd(Long.MAX_VALUE, 1L)).isEqualTo(Long.MAX_VALUE);
    }

    @Test
    void negativeResultClampsToZero() {
        assertThat(HugeCount.saturatingAdd(5L, -10L)).isZero();
        assertThat(HugeCount.saturatingAdd(0L, -1L)).isZero();
    }

    @Test
    void subtractNeverReturnsNegative() {
        assertThat(HugeCount.saturatingSubtract(5L, 10L)).isZero();
        assertThat(HugeCount.saturatingSubtract(5L, 5L)).isZero();
        assertThat(HugeCount.saturatingSubtract(5L, 3L)).isEqualTo(2L);
    }

    @Test
    void negativeCurrentIsTreatedAsZero() {
        assertThat(HugeCount.saturatingAdd(-5L, 2L)).isEqualTo(2L);
        assertThat(HugeCount.saturatingSubtract(-5L, 1L)).isZero();
    }

    @Test
    void exactCarrierTracksSignedDeltas() {
        HugeCount carrier = HugeCount.of(Long.MAX_VALUE).add(5L);
        assertThat(HugeCount.applyDelta(carrier, 10L)).isEqualTo(carrier.add(10L));
        assertThat(HugeCount.applyDelta(carrier, -10L)).isEqualTo(carrier.subtract(10L));
        assertThat(HugeCount.applyDelta(HugeCount.of(3L), -10L)).isEqualTo(HugeCount.ZERO);
        assertThat(HugeCount.applySubtract(HugeCount.of(3L), 10L)).isEqualTo(HugeCount.ZERO);
        assertThat(HugeCount.applySubtract(carrier, Long.MIN_VALUE)).isEqualTo(carrier.add(
                HugeCount.of(BigInteger.valueOf(Long.MIN_VALUE).negate())));
    }
}

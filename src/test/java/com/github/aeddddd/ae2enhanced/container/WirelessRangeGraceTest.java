package com.github.aeddddd.ae2enhanced.container;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class WirelessRangeGraceTest {

    @Test
    void transientFailureStaysUsableWithinGraceThenExpires() {
        WirelessRangeGrace grace = new WirelessRangeGrace();

        for (int tick = 1; tick <= WirelessRangeGrace.GRACE_TICKS; tick++) {
            assertThat(grace.classify(false, () -> false))
                    .as("tick %d should wait", tick)
                    .isEqualTo(WirelessRangeGrace.STATUS_WAIT);
        }
        assertThat(grace.classify(false, () -> false)).isEqualTo(WirelessRangeGrace.STATUS_EXPIRED);
    }

    @Test
    void directRecoveryResetsFailureBudget() {
        WirelessRangeGrace grace = new WirelessRangeGrace();

        for (int tick = 0; tick < WirelessRangeGrace.GRACE_TICKS - 1; tick++) {
            assertThat(grace.classify(false, () -> false)).isEqualTo(WirelessRangeGrace.STATUS_WAIT);
        }
        assertThat(grace.classify(true, () -> false)).isEqualTo(WirelessRangeGrace.STATUS_REACHABLE);
        for (int tick = 0; tick < WirelessRangeGrace.GRACE_TICKS; tick++) {
            assertThat(grace.classify(false, () -> false)).isEqualTo(WirelessRangeGrace.STATUS_WAIT);
        }
    }

    @Test
    void refreshedLinkProbeIsThrottledAndKeepsTerminalOpen() {
        WirelessRangeGrace grace = new WirelessRangeGrace();
        AtomicInteger probes = new AtomicInteger();

        for (int tick = 0; tick < WirelessRangeGrace.GRACE_TICKS * 2; tick++) {
            int status = grace.classify(false, () -> {
                probes.incrementAndGet();
                return true;
            });
            assertThat(status).isNotEqualTo(WirelessRangeGrace.STATUS_EXPIRED);
        }
        assertThat(probes.get()).isGreaterThan(1);
        assertThat(probes.get()).isLessThan(WirelessRangeGrace.GRACE_TICKS * 2);
    }
}

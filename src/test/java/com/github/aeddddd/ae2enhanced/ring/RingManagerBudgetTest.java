package com.github.aeddddd.ae2enhanced.ring;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 供能预算的纯算术：未知哨兵只允许触发一次重探测，已知余量直接递减。 */
class RingManagerBudgetTest {

    @Test
    void unknownSentinelForcesReprobe() {
        assertThat(RingManager.nextRemaining(Integer.MAX_VALUE, 5L)).isEqualTo(-1L);
    }

    @Test
    void knownRemainingDecrements() {
        assertThat(RingManager.nextRemaining(100L, 30L)).isEqualTo(70L);
        assertThat(RingManager.nextRemaining(1L, 1L)).isZero();
    }
}

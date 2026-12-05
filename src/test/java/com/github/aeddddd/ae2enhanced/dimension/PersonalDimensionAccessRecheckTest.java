package com.github.aeddddd.ae2enhanced.dimension;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PersonalDimensionAccessRecheckTest {
    @Test
    void revokedPlayerIsRejectedImmediatelyThenCooldownIsApplied() {
        UUID player = UUID.randomUUID();
        assertThat(PersonalDimensionManager.shouldEvacuateRevokedPlayer(player, 100L, false)).isTrue();
        assertThat(PersonalDimensionManager.shouldEvacuateRevokedPlayer(player, 119L, false)).isFalse();
        assertThat(PersonalDimensionManager.shouldEvacuateRevokedPlayer(player, 120L, false)).isTrue();
    }

    @Test
    void authorizedPlayerDoesNotEnterRejectCooldown() {
        UUID player = UUID.randomUUID();
        assertThat(PersonalDimensionManager.shouldEvacuateRevokedPlayer(player, 100L, true)).isFalse();
        assertThat(PersonalDimensionManager.shouldEvacuateRevokedPlayer(player, 101L, false)).isTrue();
    }
}

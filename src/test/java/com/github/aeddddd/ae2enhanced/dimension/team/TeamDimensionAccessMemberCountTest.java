package com.github.aeddddd.ae2enhanced.dimension.team;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * {@link TeamDimensionAccess.Provider#memberCount} 的中性回退契约。
 *
 * <p>FTB 未安装时 provider 是内部的不可用实现；第三方 provider 也可以不覆写
 * memberCount。两种情况都走接口默认值 0，管理器据此显示 0 名成员，
 * 而不是 NPE 或误报 1 名。</p>
 */
class TeamDimensionAccessMemberCountTest {

    private static final UUID PLAYER = UUID.fromString("55555555-5555-5555-5555-555555555555");

    @AfterEach
    void resetProvider() {
        TeamDimensionAccess.setProvider(null);
    }

    @Test
    void unavailableProviderFallsBackToZeroMembers() {
        TeamDimensionAccess.setProvider(null);

        assertThat(TeamDimensionAccess.isAvailable()).isFalse();
        assertThat(TeamDimensionAccess.currentTeam(PLAYER)).isEmpty();
        assertThat(TeamDimensionAccess.memberCount("team-a")).isZero();
        assertThat(TeamDimensionAccess.memberCount("missing-team")).isZero();
        assertThat(TeamDimensionAccess.memberCount(null)).isZero();
    }

    @Test
    void providerWithoutMemberCountOverrideUsesZero() {
        TeamDimensionAccess.setProvider(new MinimalProvider());

        assertThat(TeamDimensionAccess.isAvailable()).isTrue();
        assertThat(TeamDimensionAccess.memberCount("team-a")).isZero();
        assertThat(TeamDimensionAccess.memberCount(null)).isZero();
    }

    @Test
    void providerMemberCountOverrideIsDelegated() {
        TeamDimensionAccess.setProvider(new CountingProvider(7));

        assertThat(TeamDimensionAccess.memberCount("team-a")).isEqualTo(7);
    }

    /** 只实现必选方法，故意不覆写 memberCount。 */
    private static class MinimalProvider implements TeamDimensionAccess.Provider {

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public Optional<TeamInfo> currentTeam(UUID playerId) {
            return Optional.empty();
        }

        @Override
        public boolean isMember(String teamId, UUID playerId) {
            return false;
        }

        @Override
        public boolean canManage(String teamId, UUID playerId) {
            return false;
        }

        @Override
        public boolean isBindingReady(String teamId) {
            return true;
        }

        @Override
        public boolean hasValidBinding(String teamId, String bindingId) {
            return false;
        }

        @Override
        public void bind(String teamId, String bindingId) {
        }
    }

    private static final class CountingProvider extends MinimalProvider {
        private final int members;

        private CountingProvider(int members) {
            this.members = members;
        }

        @Override
        public int memberCount(String teamId) {
            return members;
        }
    }
}

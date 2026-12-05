package com.github.aeddddd.ae2enhanced.dimension;

import com.github.aeddddd.ae2enhanced.dimension.team.TeamDimensionAccess;
import com.github.aeddddd.ae2enhanced.dimension.team.TeamInfo;
import com.github.aeddddd.ae2enhanced.dimension.team.TeamRank;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import com.mojang.authlib.GameProfile;
import net.minecraft.entity.player.EntityPlayerMP;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PrivateDimensionTeamPermissionTest {
    private static final UUID PLAYER_ID = UUID.randomUUID();

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @AfterEach
    void resetProvider() {
        TeamDimensionAccess.setProvider(null);
    }

    @Test
    void personalOwnerIsAllowedBeforeRankGrantCheck() {
        PlayerDimEntry entry = new PlayerDimEntry(PLAYER_ID);
        DimensionOwner owner = DimensionOwner.personal(entry);
        TeamDimensionAccess.setProvider(new RankProvider(TeamRank.NONE, false));

        assertThat(PrivateDimensionPermissions.canEnter(player(), new PersonalDimensionData(), owner)).isTrue();
        assertThat(PrivateDimensionPermissions.canBuild(player(), new PersonalDimensionData(), owner)).isTrue();
        assertThat(PrivateDimensionPermissions.canModifyRules(player(), new PersonalDimensionData(), owner)).isTrue();
    }

    @Test
    void allyCanEnterButCannotBuildOrManageByDefault() {
        TeamDimensionAccess.setProvider(new RankProvider(TeamRank.ALLY, false));
        DimensionOwner owner = teamOwner();

        assertThat(PrivateDimensionPermissions.canEnter(player(), new PersonalDimensionData(), owner)).isTrue();
        assertThat(PrivateDimensionPermissions.canBuild(player(), new PersonalDimensionData(), owner)).isFalse();
        assertThat(PrivateDimensionPermissions.canInteract(player(), new PersonalDimensionData(), owner)).isFalse();
        assertThat(PrivateDimensionPermissions.canModifyRules(player(), new PersonalDimensionData(), owner)).isFalse();
    }

    @Test
    void officerCanManageAndMemberCannot() {
        DimensionOwner owner = teamOwner();
        TeamDimensionAccess.setProvider(new RankProvider(TeamRank.OFFICER, false));
        assertThat(PrivateDimensionPermissions.canModifyRules(player(), new PersonalDimensionData(), owner)).isTrue();

        TeamDimensionAccess.setProvider(new RankProvider(TeamRank.MEMBER, false));
        assertThat(PrivateDimensionPermissions.canEnter(player(), new PersonalDimensionData(), owner)).isTrue();
        assertThat(PrivateDimensionPermissions.canBuild(player(), new PersonalDimensionData(), owner)).isTrue();
        assertThat(PrivateDimensionPermissions.canModifyRules(player(), new PersonalDimensionData(), owner)).isFalse();
    }

    @Test
    void explicitGrantAllowsButFalseDoesNotOverrideTeamFallback() {
        DimensionOwner owner = teamOwner();
        TeamDimensionAccess.setProvider(new RankProvider(TeamRank.NONE, true));
        assertThat(PrivateDimensionPermissions.canEnter(player(), new PersonalDimensionData(), owner)).isTrue();

        TeamDimensionAccess.setProvider(new RankProvider(TeamRank.MEMBER, false));
        assertThat(PrivateDimensionPermissions.canEnter(player(), new PersonalDimensionData(), owner)).isTrue();
    }

    @Test
    void rankConfigurationBranchesAreExplicit() {
        assertThat(PrivateDimensionPermissions.enterByRank(TeamRank.ALLY, false)).isFalse();
        assertThat(PrivateDimensionPermissions.buildByRank(TeamRank.ALLY, true)).isTrue();
        assertThat(PrivateDimensionPermissions.manageByRank(TeamRank.OFFICER, false)).isFalse();
        TeamDimensionAccess.setProvider(new RankProvider(TeamRank.NONE, true));
        assertThat(PrivateDimensionPermissions.grantsEnabled(false, PLAYER_ID,
                PrivateDimensionPermissions.ENTER)).isFalse();
        EntityPlayerMP player = player();
        when(player.canUseCommand(2, "")).thenReturn(true);
        assertThat(PrivateDimensionPermissions.bypass(player, 2)).isTrue();
        assertThat(PrivateDimensionPermissions.bypass(player, 3)).isFalse();
    }

    @Test
    void recheckCachesGrantDecisionForTwentyTicksThenRejects() {
        TeamDimensionAccess.setProvider(new RankProvider(TeamRank.NONE, true));
        PlayerDimEntry entry = new PlayerDimEntry(UUID.randomUUID());
        PersonalDimensionData data = new PersonalDimensionData();
        data.getEntry(PLAYER_ID);
        DimensionOwner owner = DimensionOwner.personal(entry);

        assertThat(PersonalDimensionManager.canEnterWithRecheck(player(), data, owner, 1_000L)).isTrue();
        TeamDimensionAccess.setProvider(new RankProvider(TeamRank.NONE, false));
        assertThat(PersonalDimensionManager.canEnterWithRecheck(player(), data, owner, 1_019L)).isTrue();
        assertThat(PersonalDimensionManager.canEnterWithRecheck(player(), data, owner, 1_020L)).isFalse();
    }

    private static DimensionOwner teamOwner() {
        return DimensionOwner.team(new TeamDimEntry("team", "binding"));
    }

    private static EntityPlayerMP player() {
        EntityPlayerMP player = mock(EntityPlayerMP.class);
        when(player.getUniqueID()).thenReturn(PLAYER_ID);
        when(player.getGameProfile()).thenReturn(new GameProfile(PLAYER_ID, "team-test"));
        return player;
    }

    private static final class RankProvider implements TeamDimensionAccess.Provider {
        private final TeamRank rank;
        private final boolean grant;

        private RankProvider(TeamRank rank, boolean grant) {
            this.rank = rank;
            this.grant = grant;
        }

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
            return rank == TeamRank.OWNER || rank == TeamRank.OFFICER || rank == TeamRank.MEMBER;
        }

        @Override
        public boolean canManage(String teamId, UUID playerId) {
            return rank == TeamRank.OWNER || rank == TeamRank.OFFICER;
        }

        @Override
        public TeamRank rankOf(String teamId, UUID playerId) {
            return rank;
        }

        @Override
        public boolean grants(UUID playerId, String node) {
            return grant;
        }

        @Override
        public boolean isBindingReady(String teamId) {
            return true;
        }

        @Override
        public boolean hasValidBinding(String teamId, String bindingId) {
            return "binding".equals(bindingId);
        }

        @Override
        public void bind(String teamId, String bindingId) {
        }
    }
}

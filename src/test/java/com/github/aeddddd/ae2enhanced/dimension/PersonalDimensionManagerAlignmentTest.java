package com.github.aeddddd.ae2enhanced.dimension;

import com.github.aeddddd.ae2enhanced.dimension.team.TeamDimensionAccess;
import com.github.aeddddd.ae2enhanced.dimension.team.TeamInfo;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.entity.player.EntityPlayerMP;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PersonalDimensionManagerAlignmentTest {
    private static final UUID PLAYER = UUID.fromString("44444444-4444-4444-4444-444444444444");
    private static final String TEAM = "team-a";

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @AfterEach
    void resetProvider() {
        TeamDimensionAccess.setProvider(null);
    }

    @Test
    void managerOutsidePrivateDimensionResolvesPreferredTeam() {
        PersonalDimensionData data = new PersonalDimensionData();
        data.setPreference(PLAYER, DimensionPreference.AUTO);
        StubProvider provider = new StubProvider();
        provider.current = Optional.of(new TeamInfo(TEAM, "Team A"));
        TeamDimensionAccess.setProvider(provider);
        EntityPlayerMP player = player(0);

        DimensionOwner owner = PersonalDimensionManager.resolveManagerOwner(player, data);

        assertThat(owner).isNotNull();
        assertThat(owner.isTeam()).isTrue();
        assertThat(owner.ownerId).isEqualTo(TEAM);
        assertThat(provider.boundId).isEqualTo(owner.bindingId);
    }

    @Test
    void unreadyTeamDataDefersWithoutQuarantiningEntry() {
        PersonalDimensionData data = new PersonalDimensionData();
        TeamDimEntry entry = data.getTeamEntry(TEAM, "binding-a");
        StubProvider provider = new StubProvider();
        provider.current = Optional.of(new TeamInfo(TEAM, "Team A"));
        provider.ready = false;
        provider.valid = false;
        TeamDimensionAccess.setProvider(provider);

        assertThat(PersonalDimensionManager.resolveManagerOwner(player(0), data)).isNull();
        assertThat(data.peekTeamEntry(TEAM)).isSameAs(entry);
        assertThat(data.getOrphanedTeamEntries()).isEmpty();
    }

    @Test
    void teamPreferenceWithoutTeamDoesNotFallBackToPersonal() {
        PersonalDimensionData data = new PersonalDimensionData();
        data.setPreference(PLAYER, DimensionPreference.TEAM);
        TeamDimensionAccess.setProvider(new StubProvider());

        assertThat(PersonalDimensionManager.resolveManagerOwner(player(0), data)).isNull();
        assertThat(data.peekEntry(PLAYER)).isNull();
    }

    @Test
    void personalPreferenceResolvesPersonalOwner() {
        PersonalDimensionData data = new PersonalDimensionData();
        data.setPreference(PLAYER, DimensionPreference.PERSONAL);
        TeamDimensionAccess.setProvider(new StubProvider());

        DimensionOwner owner = PersonalDimensionManager.resolveManagerOwner(player(0), data);

        assertThat(owner).isNotNull();
        assertThat(owner.isTeam()).isFalse();
        assertThat(owner.ownerId).isEqualTo(PLAYER.toString());
    }

    private static EntityPlayerMP player(int dimension) {
        EntityPlayerMP player = mock(EntityPlayerMP.class);
        when(player.getUniqueID()).thenReturn(PLAYER);
        player.dimension = dimension;
        return player;
    }

    private static final class StubProvider implements TeamDimensionAccess.Provider {
        private Optional<TeamInfo> current = Optional.empty();
        private boolean ready = true;
        private boolean valid = true;
        private String boundId;

        @Override
        public boolean isAvailable() {
            return current.isPresent();
        }

        @Override
        public Optional<TeamInfo> currentTeam(UUID playerId) {
            return current;
        }

        @Override
        public boolean isMember(String teamId, UUID playerId) {
            return true;
        }

        @Override
        public boolean canManage(String teamId, UUID playerId) {
            return true;
        }

        @Override
        public boolean isBindingReady(String teamId) {
            return ready;
        }

        @Override
        public boolean hasValidBinding(String teamId, String bindingId) {
            return valid;
        }

        @Override
        public void bind(String teamId, String bindingId) {
            this.boundId = bindingId;
        }
    }
}

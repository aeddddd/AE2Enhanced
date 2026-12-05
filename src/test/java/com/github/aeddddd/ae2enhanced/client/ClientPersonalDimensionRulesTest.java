package com.github.aeddddd.ae2enhanced.client;

import com.github.aeddddd.ae2enhanced.dimension.DimensionOwner;
import com.github.aeddddd.ae2enhanced.dimension.DimensionPreference;
import com.github.aeddddd.ae2enhanced.dimension.PrivateDimensionInfo;
import com.github.aeddddd.ae2enhanced.dimension.PrivateDimensionTeamInfo;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ClientPersonalDimensionRulesTest {
    @Test
    void disconnectResetClearsAuthorityAndTeamSnapshot() {
        ClientPersonalDimensionRules.updateInfo(new PrivateDimensionInfo(DimensionOwner.Scope.TEAM,
                "team", "旧服务器团队", DimensionPreference.TEAM, "road", 7, true));
        ClientPersonalDimensionRules.updateTeamInfo(new PrivateDimensionTeamInfo("旧服务器团队", 9, true, false));
        ClientPersonalDimensionRules.updateFloor(null, 4);

        ClientPersonalDimensionRules.reset();

        assertThat(ClientPersonalDimensionRules.info().ownerId).isEmpty();
        assertThat(ClientPersonalDimensionRules.info().displayName).isEmpty();
        assertThat(ClientPersonalDimensionRules.teamInfo().displayName).isEmpty();
        assertThat(ClientPersonalDimensionRules.teamInfo().memberCount).isZero();
        assertThat(ClientPersonalDimensionRules.teamInfo().teamAvailable).isFalse();
        assertThat(ClientPersonalDimensionRules.teamInfo().layoutApplies).isTrue();
        assertThat(ClientPersonalDimensionRules.repaintPending()).isEqualTo(-1);
    }
}

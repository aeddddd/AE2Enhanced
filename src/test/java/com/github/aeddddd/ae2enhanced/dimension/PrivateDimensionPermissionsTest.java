package com.github.aeddddd.ae2enhanced.dimension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.mojang.authlib.GameProfile;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.server.permission.DefaultPermissionLevel;
import net.minecraftforge.server.permission.PermissionAPI;

import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;

/** {@link PrivateDimensionPermissions} 的 FakePlayer 放行与真实玩家语义。 */
class PrivateDimensionPermissionsTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
        PermissionAPI.getPermissionHandler().registerNode(PrivateDimensionPermissions.ENTER,
                DefaultPermissionLevel.ALL, "test");
        PermissionAPI.getPermissionHandler().registerNode(PrivateDimensionPermissions.BUILD,
                DefaultPermissionLevel.ALL, "test");
        PermissionAPI.getPermissionHandler().registerNode(PrivateDimensionPermissions.INTERACT,
                DefaultPermissionLevel.ALL, "test");
    }

    private static EntityPlayer player(UUID id) {
        EntityPlayer player = mock(EntityPlayer.class);
        when(player.getUniqueID()).thenReturn(id);
        when(player.getGameProfile()).thenReturn(new GameProfile(id, "permission-test"));
        return player;
    }

    @Test
    void fakePlayerPassesAllPermissionGates() {
        FakePlayer fakePlayer = mock(FakePlayer.class);

        assertThat(PrivateDimensionPermissions.canEnter(fakePlayer, null, null)).isTrue();
        assertThat(PrivateDimensionPermissions.canBuild(fakePlayer, null, null)).isTrue();
        assertThat(PrivateDimensionPermissions.canInteract(fakePlayer, null, null)).isTrue();
        assertThat(PrivateDimensionPermissions.canModifyRules(fakePlayer, null, null)).isTrue();
    }

    @Test
    void realPlayerSemanticsRemainUnchanged() {
        UUID ownerId = UUID.randomUUID();
        UUID guestId = UUID.randomUUID();
        PersonalDimensionData data = new PersonalDimensionData();
        PlayerDimEntry ownerEntry = data.getEntry(ownerId);
        ownerEntry.allowedPlayers.add(guestId);
        DimensionOwner owner = DimensionOwner.personal(ownerEntry);

        EntityPlayer ownerPlayer = player(ownerId);
        EntityPlayer guest = player(guestId);
        EntityPlayer stranger = player(UUID.randomUUID());

        assertThat(PrivateDimensionPermissions.canEnter(ownerPlayer, data, owner)).isTrue();
        assertThat(PrivateDimensionPermissions.canBuild(ownerPlayer, data, owner)).isTrue();
        assertThat(PrivateDimensionPermissions.canInteract(ownerPlayer, data, owner)).isTrue();
        assertThat(PrivateDimensionPermissions.canModifyRules(ownerPlayer, data, owner)).isTrue();

        assertThat(PrivateDimensionPermissions.canEnter(guest, data, owner)).isTrue();
        assertThat(PrivateDimensionPermissions.canBuild(guest, data, owner)).isTrue();
        assertThat(PrivateDimensionPermissions.canInteract(guest, data, owner)).isTrue();
        assertThat(PrivateDimensionPermissions.canModifyRules(guest, data, owner)).isFalse();

        assertThat(PrivateDimensionPermissions.canEnter(stranger, data, owner)).isFalse();
        assertThat(PrivateDimensionPermissions.canBuild(stranger, data, owner)).isFalse();
        assertThat(PrivateDimensionPermissions.canInteract(stranger, data, owner)).isFalse();
        assertThat(PrivateDimensionPermissions.canModifyRules(stranger, data, owner)).isFalse();
    }

    @Test
    void realPlayerWithoutManageNodeCannotManageOthers() {
        assertThat(PrivateDimensionPermissions.canManageOther(player(UUID.randomUUID()))).isFalse();
    }
}

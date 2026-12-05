package com.github.aeddddd.ae2enhanced.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.mojang.authlib.GameProfile;

import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayer;

import com.github.aeddddd.ae2enhanced.dimension.PrivateDimensionPermissions;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;

/** {@code /ae2e pd delete <player>} 的他人维度删除权限。 */
class PersonalDimensionCommandDeletePermissionTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void opLevelAloneDoesNotAllowPlayerToDeleteAnotherDimension() {
        UUID id = UUID.randomUUID();
        EntityPlayer sender = mock(EntityPlayer.class);
        when(sender.getUniqueID()).thenReturn(id);
        when(sender.getGameProfile()).thenReturn(new GameProfile(id, "delete-test"));
        when(sender.canUseCommand(2, PrivateDimensionPermissions.ADMIN)).thenReturn(true);

        assertThat(PersonalDimensionCommand.canDeleteOther(sender)).isFalse();
    }

    @Test
    void consoleAdministratorCanDeleteAnotherDimension() {
        ICommandSender sender = mock(ICommandSender.class);
        when(sender.canUseCommand(2, PrivateDimensionPermissions.ADMIN)).thenReturn(true);

        assertThat(PersonalDimensionCommand.canDeleteOther(sender)).isTrue();
    }
}

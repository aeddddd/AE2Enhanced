package com.github.aeddddd.ae2enhanced.dimension;

import com.github.aeddddd.ae2enhanced.config.ServerConfig;
import com.github.aeddddd.ae2enhanced.dimension.team.TeamDimensionAccess;
import com.github.aeddddd.ae2enhanced.dimension.team.TeamRank;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.server.permission.DefaultPermissionLevel;
import net.minecraftforge.server.permission.PermissionAPI;

import java.util.UUID;

/** 私域统一权限入口；个人 Owner 与 OP 先放行，FTB ranks 只作显式授予。 */
public final class PrivateDimensionPermissions {
    public static final String ENTER = "ae2enhanced.personal_dimension.enter";
    public static final String BUILD = "ae2enhanced.personal_dimension.build";
    public static final String INTERACT = "ae2enhanced.personal_dimension.interact";
    public static final String MANAGE = "ae2enhanced.personal_dimension.manage";
    public static final String BYPASS = "ae2enhanced.personal_dimension.bypass";
    public static final String COMMAND = "ae2e";
    public static final String COMMAND_ROOT = "ae2enhanced";
    public static final String COMMAND_OVERRIDE = "ae2enhanced.ae2e";
    public static final String ADMIN = "ae2enhanced.admin";

    private static boolean registered;

    private PrivateDimensionPermissions() {
    }

    public static synchronized void register() {
        if (registered) {
            return;
        }
        registered = true;
        PermissionAPI.registerNode(COMMAND, DefaultPermissionLevel.ALL, "Use AE2Enhanced player commands");
        PermissionAPI.registerNode(COMMAND_ROOT, DefaultPermissionLevel.ALL, "Use AE2Enhanced player commands");
        PermissionAPI.registerNode(COMMAND_OVERRIDE, DefaultPermissionLevel.ALL, "Use AE2Enhanced player commands through FTB command overrides");
        PermissionAPI.registerNode(ADMIN, DefaultPermissionLevel.OP, "Use AE2Enhanced administrative commands");
        PermissionAPI.registerNode(ENTER, DefaultPermissionLevel.NONE, "Explicitly grant entry to a private dimension");
        PermissionAPI.registerNode(BUILD, DefaultPermissionLevel.NONE, "Explicitly grant building in a private dimension");
        PermissionAPI.registerNode(INTERACT, DefaultPermissionLevel.NONE, "Explicitly grant interaction in a private dimension");
        PermissionAPI.registerNode(MANAGE, DefaultPermissionLevel.OP, "Manage or delete another player's private dimension");
        PermissionAPI.registerNode(BYPASS, DefaultPermissionLevel.OP, "Bypass private dimension membership checks");
    }

    public static boolean canEnter(EntityPlayer player, PersonalDimensionData data, DimensionOwner owner) {
        if (player instanceof FakePlayer || isPersonalOwner(player, owner) || bypass(player)) {
            return true;
        }
        if (grants(player, ENTER)) {
            return true;
        }
        if (owner != null && owner.isTeam()) {
            TeamRank rank = teamRank(player, owner);
            return enterByRank(rank, ServerConfig.current().personalDimension.allowAllyEnter);
        }
        return hasLegacyPersonalAccess(player, data, owner);
    }

    public static boolean canBuild(EntityPlayer player, PersonalDimensionData data, DimensionOwner owner) {
        return canBuildOrInteract(player, data, owner, BUILD);
    }

    public static boolean canInteract(EntityPlayer player, PersonalDimensionData data, DimensionOwner owner) {
        return canBuildOrInteract(player, data, owner, INTERACT);
    }

    private static boolean canBuildOrInteract(EntityPlayer player, PersonalDimensionData data,
            DimensionOwner owner, String node) {
        if (player instanceof FakePlayer || isPersonalOwner(player, owner) || bypass(player)) {
            return true;
        }
        if (grants(player, node)) {
            return true;
        }
        if (owner != null && owner.isTeam()) {
            TeamRank rank = teamRank(player, owner);
            return buildByRank(rank, ServerConfig.current().personalDimension.allyCanBuild);
        }
        return hasLegacyPersonalAccess(player, data, owner);
    }

    public static boolean canModifyRules(EntityPlayer player, PersonalDimensionData data, DimensionOwner owner) {
        if (player instanceof FakePlayer || isPersonalOwner(player, owner) || bypass(player)
                || grants(player, MANAGE)) {
            return true;
        }
        if (owner == null || !owner.isTeam()) {
            return false;
        }
        TeamRank rank = teamRank(player, owner);
        return manageByRank(rank, ServerConfig.current().personalDimension.officerCanManage);
    }

    public static boolean canManageOther(EntityPlayer player) {
        return PermissionAPI.hasPermission(player, MANAGE) || bypass(player);
    }

    static boolean enterByRank(TeamRank rank, boolean allowAllyEnter) {
        return rank == TeamRank.OWNER || rank == TeamRank.OFFICER || rank == TeamRank.MEMBER
                || rank == TeamRank.ALLY && allowAllyEnter;
    }

    static boolean buildByRank(TeamRank rank, boolean allyCanBuild) {
        return rank == TeamRank.OWNER || rank == TeamRank.OFFICER || rank == TeamRank.MEMBER
                || rank == TeamRank.ALLY && allyCanBuild;
    }

    static boolean manageByRank(TeamRank rank, boolean officerCanManage) {
        return rank == TeamRank.OWNER || rank == TeamRank.OFFICER && officerCanManage;
    }

    static boolean grantsEnabled(boolean useFtbRanks, UUID playerId, String node) {
        return useFtbRanks && TeamDimensionAccess.grants(playerId, node);
    }

    private static TeamRank teamRank(EntityPlayer player, DimensionOwner owner) {
        return TeamDimensionAccess.hasValidBinding(owner.ownerId, owner.bindingId)
                ? TeamDimensionAccess.rankOf(owner.ownerId, player.getUniqueID()) : TeamRank.NONE;
    }

    private static boolean grants(EntityPlayer player, String node) {
        return grantsEnabled(ServerConfig.current().personalDimension.useFtbRanks, player.getUniqueID(), node);
    }

    private static boolean hasLegacyPersonalAccess(EntityPlayer player, PersonalDimensionData data,
            DimensionOwner owner) {
        if (owner == null || owner.isTeam()) {
            return false;
        }
        try {
            PlayerDimEntry entry = data.peekEntry(UUID.fromString(owner.ownerId));
            return entry != null && entry.allowedPlayers.contains(player.getUniqueID());
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static boolean isPersonalOwner(EntityPlayer player, DimensionOwner owner) {
        return owner != null && !owner.isTeam() && player.getUniqueID().toString().equals(owner.ownerId);
    }

    private static boolean bypass(EntityPlayer player) {
        return bypass(player, ServerConfig.current().personalDimension.opOverrideLevel);
    }

    static boolean bypass(EntityPlayer player, int opOverrideLevel) {
        return player.canUseCommand(opOverrideLevel, "") || PermissionAPI.hasPermission(player, BYPASS);
    }
}

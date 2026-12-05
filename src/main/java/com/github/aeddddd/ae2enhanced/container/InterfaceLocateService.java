package com.github.aeddddd.ae2enhanced.container;

import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.parts.IPart;
import appeng.api.parts.IPartHost;
import appeng.api.util.AEPartLocation;
import appeng.helpers.IInterfaceHost;
import appeng.util.Platform;
import com.github.aeddddd.ae2enhanced.item.ItemOmniUpgradeCard;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.World;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.items.IItemHandler;

/**
 * 接口终端的服务端定位/传送校验.
 *
 * <p>客户端只发 dim/x/y/z/teleport 请求；本类重新验证目标方块确为接口、属于同一 ME 网络、
 * 持有接口传送卡与方块权限后再高亮或传送，不在客户端直接移动玩家.</p>
 */
final class InterfaceLocateService {

    private final ContainerSplicedTerm container;

    InterfaceLocateService(ContainerSplicedTerm container) {
        this.container = container;
    }

    /** 终端升级栏里是否真的装了接口传送卡（服务端权威，不看客户端自报）。 */
    boolean hasTeleportCard() {
        IItemHandler upgrades = container.upgradeStorage();
        if (upgrades == null) {
            return false;
        }
        for (int index = 0; index < upgrades.getSlots(); index++) {
            if (ItemOmniUpgradeCard.isTeleportCard(upgrades.getStackInSlot(index))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 解析客户端请求；坐标或分段不合法时返回 {@code null}.
     *
     * <p>传送标志只认 {@code "1"}，其它值按高亮处理（保持既有行为）.</p>
     */
    static Request parse(String value) {
        if (value == null) {
            return null;
        }
        String[] parts = value.split(":");
        if (parts.length != 5) {
            return null;
        }
        try {
            return new Request(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]), Integer.parseInt(parts[3]), "1".equals(parts[4]));
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    void locate(EntityPlayerMP player, String value) {
        if (player == null) {
            return;
        }
        Request request = parse(value);
        if (request == null) {
            return;
        }
        World world = DimensionManager.getWorld(request.dimension);
        if (world == null) {
            failLocate(player, "chat.ae2enhanced.interface_locate.dimension_missing");
            return;
        }
        BlockPos pos = new BlockPos(request.x, request.y, request.z);
        if (!world.isBlockLoaded(pos)) {
            failLocate(player, "chat.ae2enhanced.interface_locate.unloaded");
            return;
        }
        IInterfaceHost host = findInterfaceHost(world, pos);
        IGridNode terminalNode = container.getNetworkNode();
        IGridNode targetNode = host instanceof IGridHost
                ? ((IGridHost) host).getGridNode(AEPartLocation.INTERNAL)
                : null;
        if (host == null || terminalNode == null || targetNode == null
                || terminalNode.getGrid() == null || terminalNode.getGrid() != targetNode.getGrid()) {
            failLocate(player, "chat.ae2enhanced.interface_locate.not_in_network");
            return;
        }
        // 传送的授权来自终端升级卡（真实装在升级栏里），不再是服务器权限位；
        // 高亮仍沿用方块权限，因为它不移动玩家。
        if (request.teleport && !hasTeleportCard()) {
            failLocate(player, "chat.ae2enhanced.interface_locate.card_missing");
            return;
        }
        if (!request.teleport && !Platform.hasPermissions(world, pos, player)) {
            failLocate(player, "chat.ae2enhanced.interface_locate.denied");
            return;
        }
        if (player.dimension != request.dimension) {
            failLocate(player, "chat.ae2enhanced.interface_locate.other_dimension");
            return;
        }
        if (request.teleport) {
            if (!world.isAirBlock(pos.up()) || !world.isAirBlock(pos.up(2))) {
                failLocate(player, "chat.ae2enhanced.interface_locate.teleport_blocked");
                return;
            }
            container.teleportPlayerTo(player, pos);
            player.sendMessage(new TextComponentTranslation(
                    "chat.ae2enhanced.interface_locate.teleported", request.x, request.y, request.z));
            player.closeScreen();
            return;
        }
        container.highlightInterfaceAt(player, pos);
        player.sendMessage(new TextComponentTranslation(
                "chat.ae2enhanced.interface_locate.highlighted", request.x, request.y, request.z));
    }

    private static void failLocate(EntityPlayerMP player, String key) {
        player.sendMessage(new TextComponentTranslation(key));
    }

    private static IInterfaceHost findInterfaceHost(World world, BlockPos pos) {
        TileEntity tile = world.getTileEntity(pos);
        if (tile instanceof IInterfaceHost) {
            return (IInterfaceHost) tile;
        }
        if (tile instanceof IPartHost) {
            IPartHost partHost = (IPartHost) tile;
            for (AEPartLocation location : AEPartLocation.values()) {
                IPart part = partHost.getPart(location);
                if (part instanceof IInterfaceHost) {
                    return (IInterfaceHost) part;
                }
            }
        }
        return null;
    }

    static final class Request {
        final int dimension;
        final int x;
        final int y;
        final int z;
        final boolean teleport;

        Request(int dimension, int x, int y, int z, boolean teleport) {
            this.dimension = dimension;
            this.x = x;
            this.y = y;
            this.z = z;
            this.teleport = teleport;
        }
    }
}

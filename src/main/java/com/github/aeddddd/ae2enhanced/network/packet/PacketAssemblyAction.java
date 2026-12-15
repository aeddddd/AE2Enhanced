package com.github.aeddddd.ae2enhanced.network.packet;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.container.ContainerAssemblyFormed;
import com.github.aeddddd.ae2enhanced.tile.TileAssemblyController;
import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

import java.nio.charset.StandardCharsets;

/** 装配枢纽统一 GUI 的滚动、搜索、导入与去重动作. */
public class PacketAssemblyAction implements IMessage {

    public static final byte SCROLL = 0;
    public static final byte SEARCH = 1;
    public static final byte IMPORT = 2;
    public static final byte OPTIMIZE = 3;

    private BlockPos pos;
    private byte action;
    private int value;
    private String query;

    public PacketAssemblyAction() {
    }

    public PacketAssemblyAction(BlockPos pos, byte action, int value, String query) {
        this.pos = pos;
        this.action = action;
        this.value = value;
        this.query = query == null ? "" : query;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        pos = BlockPos.fromLong(buf.readLong());
        action = buf.readByte();
        value = buf.readInt();
        if (buf.readBoolean()) {
            byte[] bytes = new byte[buf.readInt()];
            buf.readBytes(bytes);
            query = new String(bytes, StandardCharsets.UTF_8);
        } else {
            query = "";
        }
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeLong(pos.toLong());
        buf.writeByte(action);
        buf.writeInt(value);
        byte[] bytes = query.getBytes(StandardCharsets.UTF_8);
        buf.writeBoolean(bytes.length > 0);
        if (bytes.length > 0) {
            buf.writeInt(bytes.length);
            buf.writeBytes(bytes);
        }
    }

    public static class Handler implements IMessageHandler<PacketAssemblyAction, IMessage> {
        private static void sendWindow(EntityPlayerMP player, ContainerAssemblyFormed container,
                                       String status) {
            AE2Enhanced.network.sendTo(new PacketAssemblyWindow(container.getBaseRow(), status), player);
        }

        private static void sendFilter(EntityPlayerMP player, ContainerAssemblyFormed container) {
            AE2Enhanced.network.sendTo(new PacketAssemblyFilter(
                    container.filterMatchCount(), container.visibleSlotMask()), player);
        }

        private static String statusWithCount(String key, int count) {
            return key + PacketAssemblyWindow.STATUS_ARG_SEPARATOR + count;
        }

        @Override
        public IMessage onMessage(PacketAssemblyAction message, MessageContext ctx) {
            EntityPlayerMP player = ctx.getServerHandler().player;
            player.getServerWorld().addScheduledTask(() -> {
                World world = player.world;
                if (player.getDistanceSq(message.pos) > 64.0) {
                    return;
                }
                TileEntity te = world.getTileEntity(message.pos);
                if (!(te instanceof TileAssemblyController)) {
                    return;
                }
                TileAssemblyController tile = (TileAssemblyController) te;
                if (!(player.openContainer instanceof ContainerAssemblyFormed)) {
                    return;
                }
                ContainerAssemblyFormed container = (ContainerAssemblyFormed) player.openContainer;
                if (container.getTile() != tile) {
                    return;
                }
                switch (message.action) {
                    case SCROLL:
                        container.setBaseRow(message.value);
                        // 窗口基址变化会换一批槽位内容，必须先同步槽位再发窗口/摘要。
                        container.detectAndSendChanges();
                        if (container.getBaseRow() != message.value) {
                            sendWindow(player, container, "");
                        }
                        sendFilter(player, container);
                        break;
                    case SEARCH: {
                        container.applySearch(message.query);
                        // 过滤映射变化会换一批槽位内容，必须先同步槽位再发窗口/摘要。
                        container.detectAndSendChanges();
                        // 输入即筛选：只同步窗口，不在每次按键时向聊天栏发状态。
                        sendWindow(player, container, "");
                        sendFilter(player, container);
                        break;
                    }
                    case IMPORT: {
                        if (!tile.hasConnectedGrid()) {
                            sendWindow(player, container,
                                    "gui.ae2enhanced.assembly.status.offline");
                            sendFilter(player, container);
                            break;
                        }
                        int imported = tile.importPatternsFromNetwork(player);
                        // 导入会改变样板索引 revision；先让容器重算/校正窗口，再发包。
                        container.detectAndSendChanges();
                        sendWindow(player, container, statusWithCount(
                                "gui.ae2enhanced.assembly.status.imported", imported));
                        sendFilter(player, container);
                        break;
                    }
                    case OPTIMIZE: {
                        int removed = tile.optimizePatterns(player);
                        container.detectAndSendChanges();
                        sendWindow(player, container, statusWithCount(
                                "gui.ae2enhanced.assembly.status.removed", removed));
                        sendFilter(player, container);
                        break;
                    }
                    default:
                        break;
                }
            });
            return null;
        }
    }
}

package com.github.aeddddd.ae2enhanced.network.packet;

import com.github.aeddddd.ae2enhanced.storage.EmcStoragePort;
import com.github.aeddddd.ae2enhanced.tile.TileEMCInterface;
import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

/** 客户端请求切换 EMC 接口的创造模式。 */
public class PacketEMCInterfaceMode implements IMessage {

    private BlockPos pos;

    public PacketEMCInterfaceMode() {}

    public PacketEMCInterfaceMode(BlockPos pos) {
        this.pos = pos;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        this.pos = BlockPos.fromLong(buf.readLong());
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeLong(this.pos.toLong());
    }

    public static class Handler implements IMessageHandler<PacketEMCInterfaceMode, IMessage> {
        @Override
        public IMessage onMessage(PacketEMCInterfaceMode message, MessageContext ctx) {
            EntityPlayerMP player = ctx.getServerHandler().player;
            player.getServerWorld().addScheduledTask(() -> {
                if (player.getDistanceSq(message.pos) > 64.0) return;
                World world = player.world;
                TileEntity te = world.getTileEntity(message.pos);
                if (!(te instanceof TileEMCInterface)) return;
                TileEMCInterface tile = (TileEMCInterface) te;
                if (!tile.canManage(player)) {
                    player.sendMessage(new TextComponentTranslation(
                            "chat.ae2enhanced.emc_interface.no_permission"));
                    return;
                }

                if (tile.isCreativeMode()) {
                    tile.setCreativeMode(false);
                    player.sendMessage(new TextComponentTranslation(
                            "chat.ae2enhanced.emc_interface.creative_disabled"));
                    return;
                }

                if (!tile.isBound()) return;
                Object provider = tile.getKnowledgeProvider();
                long balance = provider == null ? 0L : EmcStoragePort.getEmc(provider);
                if (balance < TileEMCInterface.EMC_CAP) {
                    player.sendMessage(new TextComponentTranslation(
                            "chat.ae2enhanced.emc_interface.creative_denied"));
                    return;
                }
                tile.setCreativeMode(true);
                player.sendMessage(new TextComponentTranslation(
                        "chat.ae2enhanced.emc_interface.creative_enabled"));
            });
            return null;
        }
    }
}

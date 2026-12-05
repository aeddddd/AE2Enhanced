package com.github.aeddddd.ae2enhanced.network.packet;

import com.github.aeddddd.ae2enhanced.clientapi.ClientPacketHandlers;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.dimension.PrivateDimensionTeamInfo;
import com.github.aeddddd.ae2enhanced.dimension.PrivateDimensionTeamInfoSender;
import io.netty.buffer.ByteBuf;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

/** S→C 管理器附加团队信息；只读，不改变旧 PrivateDimensionInfo 协议。 */
public final class PacketPrivateDimensionTeamInfo implements IMessage {
    private PrivateDimensionTeamInfo info;

    public PacketPrivateDimensionTeamInfo() {
    }

    public PacketPrivateDimensionTeamInfo(PrivateDimensionTeamInfo info) {
        this.info = info;
    }

    public static void registerSender() {
        PrivateDimensionTeamInfoSender.register((info, player) ->
                AE2Enhanced.network.sendTo(new PacketPrivateDimensionTeamInfo(info), player));
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        String display = ByteBufUtils.readUTF8String(buf);
        int members = buf.readUnsignedByte();
        boolean available = buf.readBoolean();
        boolean layout = buf.readBoolean();
        this.info = new PrivateDimensionTeamInfo(display, members, available, layout);
    }

    @Override
    public void toBytes(ByteBuf buf) {
        ByteBufUtils.writeUTF8String(buf, info.displayName);
        buf.writeByte(Math.max(0, Math.min(255, info.memberCount)));
        buf.writeBoolean(info.teamAvailable);
        buf.writeBoolean(info.layoutApplies);
    }

    public static final class Handler implements IMessageHandler<PacketPrivateDimensionTeamInfo, IMessage> {
        @Override
        public IMessage onMessage(PacketPrivateDimensionTeamInfo message, MessageContext ctx) {
            ClientPacketHandlers.accept(ClientPacketHandlers.DIMENSION_TEAM_INFO, message.info);
            return null;
        }
    }
}

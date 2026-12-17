package com.github.aeddddd.ae2enhanced.network.packet;

import io.netty.buffer.ByteBuf;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

public class PacketPatternPage implements IMessage {

    private BlockPos pos;
    private int targetPage;

    public PacketPatternPage() {
    }

    public PacketPatternPage(BlockPos pos, int targetPage) {
        this.pos = pos;
        this.targetPage = targetPage;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        pos = BlockPos.fromLong(buf.readLong());
        targetPage = buf.readByte();
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeLong(pos.toLong());
        buf.writeByte(targetPage);
    }

    public static class Handler implements IMessageHandler<PacketPatternPage, IMessage> {

        @Override
        public IMessage onMessage(PacketPatternPage message, MessageContext ctx) {
            // 旧客户端仍可发送 1 号包；只保留编解码，不再查询方块或打开已退役的分页界面。
            return null;
        }
    }
}

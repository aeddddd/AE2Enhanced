package com.github.aeddddd.ae2enhanced.network.packet;

import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

/** 超 long 订单仅模拟，不传自动启动位。 */
public final class PacketCraftRequestHuge implements IMessage {
    private int windowId;
    private HugeCount amount;

    public PacketCraftRequestHuge() {
    }

    public PacketCraftRequestHuge(int windowId, HugeCount amount) {
        this.windowId = windowId;
        this.amount = amount;
    }

    @Override
    public void toBytes(ByteBuf buf) {
        if (windowId < 0 || !amount.exceedsLong()) throw new IllegalArgumentException("Invalid IM request");
        buf.writeInt(windowId);
        CraftCountWire.write(buf, amount);
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        windowId = buf.readInt();
        amount = CraftCountWire.read(buf);
        if (windowId < 0 || !amount.exceedsLong() || buf.isReadable()) throw new DecoderException("Invalid IM request");
    }

    public static final class Handler implements IMessageHandler<PacketCraftRequestHuge, IMessage> {
        @Override
        public IMessage onMessage(PacketCraftRequestHuge message, MessageContext ctx) {
            PacketCraftRequestLong.Handler.schedule(ctx, message.amount, false, message.windowId);
            return null;
        }
    }
}

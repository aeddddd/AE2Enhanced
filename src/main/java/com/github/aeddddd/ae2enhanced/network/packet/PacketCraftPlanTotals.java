package com.github.aeddddd.ae2enhanced.network.packet;

import com.github.aeddddd.ae2enhanced.clientapi.ClientPacketHandlers;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

/** 与 78 号包按窗口、计划编号关联，可独立显示精确需求与字节。 */
public final class PacketCraftPlanTotals implements IMessage {
    private int windowId;
    private long planId;
    private HugeCount request;
    private HugeCount bytes;

    public PacketCraftPlanTotals() {
    }

    public PacketCraftPlanTotals(int windowId, long planId, HugeCount request, HugeCount bytes) {
        this.windowId = windowId;
        this.planId = planId;
        this.request = request;
        this.bytes = bytes;
    }

    public int windowId() {
        return windowId;
    }

    public long planId() {
        return planId;
    }

    public HugeCount request() {
        return request;
    }

    public HugeCount bytes() {
        return bytes;
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeInt(windowId).writeLong(planId);
        CraftCountWire.write(buf, request);
        CraftCountWire.write(buf, bytes);
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        windowId = buf.readInt();
        planId = buf.readLong();
        request = CraftCountWire.read(buf);
        bytes = CraftCountWire.read(buf);
        if (request.isZero() || buf.isReadable()) throw new DecoderException("Invalid IM totals");
    }

    public static final class Handler implements IMessageHandler<PacketCraftPlanTotals, IMessage> {
        @Override
        public IMessage onMessage(PacketCraftPlanTotals message, MessageContext ctx) {
            ClientPacketHandlers.accept(ClientPacketHandlers.SPECIAL_PLAN_EXACT, message);
            return null;
        }
    }
}

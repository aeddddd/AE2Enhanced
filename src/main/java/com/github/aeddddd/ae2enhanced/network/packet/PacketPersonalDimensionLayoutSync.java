package com.github.aeddddd.ae2enhanced.network.packet;

import com.github.aeddddd.ae2enhanced.clientapi.ClientPacketHandlers;
import com.github.aeddddd.ae2enhanced.dimension.PersonalDimFloorLayout;
import io.netty.buffer.ByteBuf;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

public final class PacketPersonalDimensionLayoutSync implements IMessage {
    private PersonalDimFloorLayout layout = new PersonalDimFloorLayout();

    public PacketPersonalDimensionLayoutSync() {
    }

    public PacketPersonalDimensionLayoutSync(PersonalDimFloorLayout layout) {
        this.layout = layout == null ? new PersonalDimFloorLayout() : layout.copy();
    }

    public PersonalDimFloorLayout layout() {
        return layout.copy();
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        layout.floorCount = buf.readUnsignedByte();
        layout.roadEnabled = buf.readBoolean();
        layout.roadChunks = buf.readUnsignedByte();
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeByte(layout.floorCount);
        buf.writeBoolean(layout.roadEnabled);
        buf.writeByte(layout.roadChunks);
    }

    public static final class Handler implements IMessageHandler<PacketPersonalDimensionLayoutSync, IMessage> {
        @Override
        public IMessage onMessage(PacketPersonalDimensionLayoutSync message, MessageContext ctx) {
            ClientPacketHandlers.accept(ClientPacketHandlers.DIMENSION_LAYOUT, message);
            return null;
        }
    }
}

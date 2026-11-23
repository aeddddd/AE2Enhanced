package com.github.aeddddd.ae2enhanced.network.packet;

import com.github.aeddddd.ae2enhanced.container.ContainerPersonalDimensionConfig;
import com.github.aeddddd.ae2enhanced.dimension.FloorRepaintManager;
import com.github.aeddddd.ae2enhanced.dimension.PersonalDimFloorLayout;
import com.github.aeddddd.ae2enhanced.dimension.PersonalDimensionManager;
import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

public final class PacketPersonalDimensionLayoutAction implements IMessage {
    private PersonalDimFloorLayout layout = new PersonalDimFloorLayout();
    private boolean repaint;

    public PacketPersonalDimensionLayoutAction() {
    }

    public PacketPersonalDimensionLayoutAction(PersonalDimFloorLayout layout, boolean repaint) {
        this.layout = layout.copy();
        this.repaint = repaint;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        layout.floorCount = buf.readUnsignedByte();
        layout.roadEnabled = buf.readBoolean();
        layout.roadChunks = buf.readUnsignedByte();
        repaint = buf.readBoolean();
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeByte(layout.floorCount);
        buf.writeBoolean(layout.roadEnabled);
        buf.writeByte(layout.roadChunks);
        buf.writeBoolean(repaint);
    }

    public static final class Handler implements IMessageHandler<PacketPersonalDimensionLayoutAction, IMessage> {
        @Override
        public IMessage onMessage(PacketPersonalDimensionLayoutAction message, MessageContext ctx) {
            EntityPlayerMP player = ctx.getServerHandler().player;
            player.getServerWorld().addScheduledTask(() -> {
                if (!(player.openContainer instanceof ContainerPersonalDimensionConfig)
                        || !player.openContainer.canInteractWith(player)) return;
                if (PersonalDimensionManager.setFloorLayout(player, message.layout) && message.repaint) {
                    FloorRepaintManager.startRepaint(player);
                }
                PersonalDimensionManager.sendInfoToPlayer(player);
            });
            return null;
        }
    }
}

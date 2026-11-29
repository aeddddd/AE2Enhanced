package com.github.aeddddd.ae2enhanced.network.packet;

import com.github.aeddddd.ae2enhanced.container.ContainerAssemblyFormed;
import io.netty.buffer.ByteBuf;
import net.minecraft.client.Minecraft;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

import java.nio.charset.StandardCharsets;

/** 服务端把统一 GUI 的窗口基址与动作结果发回客户端. */
public class PacketAssemblyWindow implements IMessage {

    private int baseRow;
    private String status;

    public PacketAssemblyWindow() {
    }

    public PacketAssemblyWindow(int baseRow, String status) {
        this.baseRow = baseRow;
        this.status = status == null ? "" : status;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        baseRow = buf.readInt();
        byte[] bytes = new byte[buf.readInt()];
        buf.readBytes(bytes);
        status = new String(bytes, StandardCharsets.UTF_8);
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeInt(baseRow);
        byte[] bytes = status.getBytes(StandardCharsets.UTF_8);
        buf.writeInt(bytes.length);
        buf.writeBytes(bytes);
    }

    public static class Handler implements IMessageHandler<PacketAssemblyWindow, IMessage> {
        @Override
        public IMessage onMessage(PacketAssemblyWindow message, MessageContext ctx) {
            Minecraft.getMinecraft().addScheduledTask(() -> {
                if (Minecraft.getMinecraft().player != null
                        && Minecraft.getMinecraft().player.openContainer instanceof ContainerAssemblyFormed) {
                    ((ContainerAssemblyFormed) Minecraft.getMinecraft().player.openContainer)
                            .setBaseRow(message.baseRow);
                }
                if (Minecraft.getMinecraft().player != null && !message.status.isEmpty()) {
                    Minecraft.getMinecraft().player.sendMessage(new TextComponentString(message.status));
                }
            });
            return null;
        }
    }
}

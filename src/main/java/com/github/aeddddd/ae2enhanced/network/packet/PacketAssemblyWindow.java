package com.github.aeddddd.ae2enhanced.network.packet;

import com.github.aeddddd.ae2enhanced.container.ContainerAssemblyFormed;
import io.netty.buffer.ByteBuf;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.I18n;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

import java.nio.charset.StandardCharsets;

/** 服务端把统一 GUI 的窗口基址与动作结果发回客户端. */
public class PacketAssemblyWindow implements IMessage {

    /** 状态串里本地化键与整数参数的隔符；不改变既有 wire format（仍是单个 UTF-8 字符串）. */
    public static final char STATUS_ARG_SEPARATOR = '\u0000';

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
                    Minecraft.getMinecraft().player.sendMessage(
                            new TextComponentString(localize(message.status)));
                }
            });
            return null;
        }

        /** 服务端只发本地化键（可带整数参数），客户端统一翻译，避免硬编码英文. */
        private static String localize(String raw) {
            int separator = raw.indexOf(STATUS_ARG_SEPARATOR);
            if (separator < 0) {
                return I18n.format(raw);
            }
            String key = raw.substring(0, separator);
            String argument = raw.substring(separator + 1);
            try {
                return I18n.format(key, Integer.parseInt(argument));
            } catch (NumberFormatException exception) {
                return I18n.format(key, argument);
            }
        }
    }
}

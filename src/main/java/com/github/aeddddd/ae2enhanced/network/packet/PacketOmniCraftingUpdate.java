package com.github.aeddddd.ae2enhanced.network.packet;

import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.container.CraftingStatus;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

import java.util.ArrayList;
import java.util.List;

/**
 * 服务端 → 客户端：同步当前正在 Crafting CPU 中合成的物品列表及其进度
 */
public class PacketOmniCraftingUpdate implements IMessage {

    /** 与合成资源快照包一致的单包条目上限。 */
    public static final int MAX_ENTRIES = 4096;

    private List<CraftingStatus> activeCrafting = new ArrayList<>();

    public PacketOmniCraftingUpdate() {
    }

    public PacketOmniCraftingUpdate(List<CraftingStatus> activeCrafting) {
        this.activeCrafting = activeCrafting != null ? activeCrafting : new ArrayList<>();
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        this.activeCrafting = new ArrayList<>();
        int count = buf.readInt();
        if (count < 0 || count > MAX_ENTRIES) {
            throw new DecoderException("OmniCraftingUpdate entry count exceeds limit: " + count);
        }
        List<CraftingStatus> decoded = new ArrayList<>(count);
        try {
            for (int i = 0; i < count; i++) {
                IAEItemStack stack = AEItemStack.fromPacket(buf);
                long remaining = buf.readLong();
                long start = buf.readLong();
                if (stack != null) {
                    decoded.add(new CraftingStatus(stack, remaining, start));
                }
            }
        } catch (RuntimeException ex) {
            this.activeCrafting = new ArrayList<>();
            throw new DecoderException("Malformed OmniCraftingUpdate entry", ex);
        }
        this.activeCrafting = decoded;
    }

    @Override
    public void toBytes(ByteBuf buf) {
        int size = Math.min(this.activeCrafting.size(), MAX_ENTRIES);
        if (this.activeCrafting.size() > MAX_ENTRIES) {
            AE2Enhanced.LOGGER.warn("[AE2E] OmniCraftingUpdate entry count {} exceeds {}, truncating",
                    this.activeCrafting.size(), MAX_ENTRIES);
        }
        // 先逐条编码，任何一条失败都在写入包头之前终止，避免半包错位。
        byte[][] encodedOutputs = new byte[size][];
        for (int i = 0; i < size; i++) {
            CraftingStatus status = this.activeCrafting.get(i);
            if (status == null || status.output == null) {
                throw new IllegalStateException("OmniCraftingUpdate entry " + i + " has no output");
            }
            encodedOutputs[i] = encodeOutput(status.output);
            if (encodedOutputs[i] == null) {
                throw new IllegalStateException("OmniCraftingUpdate entry " + i + " cannot be encoded");
            }
        }
        buf.writeInt(size);
        for (int i = 0; i < size; i++) {
            CraftingStatus status = this.activeCrafting.get(i);
            buf.writeBytes(encodedOutputs[i]);
            buf.writeLong(status.remaining);
            buf.writeLong(status.start);
        }
    }

    private static byte[] encodeOutput(IAEItemStack output) {
        ByteBuf buffer = Unpooled.buffer();
        try {
            output.writeToPacket(buffer);
            byte[] bytes = new byte[buffer.readableBytes()];
            buffer.readBytes(bytes);
            return bytes;
        } catch (Exception | LinkageError ex) {
            return null;
        } finally {
            buffer.release();
        }
    }

    public List<CraftingStatus> getActiveCrafting() {
        return this.activeCrafting;
    }

    public static class Handler implements IMessageHandler<PacketOmniCraftingUpdate, IMessage> {
        @Override
        public IMessage onMessage(PacketOmniCraftingUpdate message, MessageContext ctx) {
            Minecraft.getMinecraft().addScheduledTask(() -> {
                if (Minecraft.getMinecraft().currentScreen instanceof GuiContainer) {
                    GuiContainer gui = (GuiContainer) Minecraft.getMinecraft().currentScreen;
                    if (gui.inventorySlots instanceof com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm) {
                        com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm container =
                                (com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm) gui.inventorySlots;
                        container.setClientActiveCrafting(message.getActiveCrafting());
                    }
                }
            });
            return null;
        }
    }
}

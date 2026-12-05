package com.github.aeddddd.ae2enhanced.network.packet;

import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 服务端 -> 客户端：Omni Terminal 分页结果。
 *
 * <p>R3 架构核心包。服务端完成排序/搜索/过滤后，只返回客户端请求范围内的物品。
 * 使用 per-session ID 压缩物品标识。
 */
public class PacketOmniPageResult implements IMessage {

    /** 与分页请求上限一致：服务端每页最多返回 {@link PacketOmniPageRequest#MAX_LIMIT} 条。 */
    public static final int MAX_ENTRIES = PacketOmniPageRequest.MAX_LIMIT;

    public static class Entry {
        public int id;              // per-session ID（用于压缩）
        public IAEItemStack stack;  // 物品模板（stackSize 可能为 0）
        public long count;          // 实际数量

        public Entry(int id, IAEItemStack stack, long count) {
            this.id = id;
            this.stack = stack;
            this.count = count;
        }
    }

    private int totalCount;
    private int offset;
    private List<Entry> entries = Collections.emptyList();

    public PacketOmniPageResult() {
    }

    public PacketOmniPageResult(int totalCount, int offset, List<Entry> entries) {
        this.totalCount = totalCount;
        this.offset = offset;
        this.entries = entries != null ? entries : Collections.emptyList();
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        this.entries = Collections.emptyList();
        this.totalCount = buf.readInt();
        this.offset = buf.readInt();
        int count = buf.readUnsignedShort();
        if (count > MAX_ENTRIES) {
            throw new DecoderException("OmniPageResult entry count exceeds limit: " + count);
        }
        if (count == 0) return;
        List<Entry> decoded = new ArrayList<>(count);
        try {
            for (int i = 0; i < count; i++) {
                int id = ByteBufUtils.readVarInt(buf, 4);
                IAEItemStack stack = AEItemStack.fromPacket(buf);
                long cnt = buf.readLong();
                decoded.add(new Entry(id, stack, cnt));
            }
        } catch (RuntimeException ex) {
            this.entries = Collections.emptyList();
            throw new DecoderException("Malformed OmniPageResult entry", ex);
        }
        this.entries = decoded;
    }

    @Override
    public void toBytes(ByteBuf buf) {
        int size = Math.min(this.entries.size(), MAX_ENTRIES);
        if (this.entries.size() > MAX_ENTRIES) {
            com.github.aeddddd.ae2enhanced.AE2Enhanced.LOGGER.warn(
                    "[AE2E] OmniPageResult entry count {} exceeds {}, truncating",
                    this.entries.size(), MAX_ENTRIES);
        }
        // 先逐条编码，任何一条失败都在写入包头之前终止，避免半包错位。
        byte[][] encodedStacks = new byte[size][];
        for (int i = 0; i < size; i++) {
            Entry entry = this.entries.get(i);
            if (entry == null || entry.stack == null) {
                throw new IllegalStateException("OmniPageResult entry " + i + " has no stack");
            }
            encodedStacks[i] = encodeStack(entry.stack);
            if (encodedStacks[i] == null) {
                throw new IllegalStateException("OmniPageResult entry " + i + " cannot be encoded");
            }
        }
        buf.writeInt(this.totalCount);
        buf.writeInt(this.offset);
        buf.writeShort(size);
        for (int i = 0; i < size; i++) {
            Entry e = this.entries.get(i);
            ByteBufUtils.writeVarInt(buf, e.id, 4);
            buf.writeBytes(encodedStacks[i]);
            buf.writeLong(e.count);
        }
    }

    private static byte[] encodeStack(IAEItemStack stack) {
        ByteBuf buffer = Unpooled.buffer();
        try {
            stack.writeToPacket(buffer);
            byte[] bytes = new byte[buffer.readableBytes()];
            buffer.readBytes(bytes);
            return bytes;
        } catch (Exception | LinkageError ex) {
            return null;
        } finally {
            buffer.release();
        }
    }

    public int getTotalCount() { return totalCount; }
    public int getOffset() { return offset; }
    public List<Entry> getEntries() { return entries; }

    public static class Handler implements IMessageHandler<PacketOmniPageResult, IMessage> {
        @Override
        public IMessage onMessage(PacketOmniPageResult message, MessageContext ctx) {
            net.minecraft.client.Minecraft.getMinecraft().addScheduledTask(() -> {
                net.minecraft.client.gui.GuiScreen gui = net.minecraft.client.Minecraft.getMinecraft().currentScreen;
                // 接口判定:旧 GUI 与可拼接终端(GuiSplicedTerm)都要收到 R3 分页回调
                if (gui instanceof com.github.aeddddd.ae2enhanced.client.gui.terminal.IOmniTerminalGui) {
                    ((com.github.aeddddd.ae2enhanced.client.gui.terminal.IOmniTerminalGui) gui).handlePageResult(message);
                }
            });
            return null;
        }
    }
}

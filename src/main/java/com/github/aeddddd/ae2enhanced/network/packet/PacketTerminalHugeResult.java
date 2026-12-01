package com.github.aeddddd.ae2enhanced.network.packet;

import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.clientapi.ClientPacketHandlers;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** S→C：当前终端中超过 long 的精确数量；只包含被截断的条目。 */
public final class PacketTerminalHugeResult implements IMessage {

    public static final int MAX_ENTRIES = 256;
    public static final int MAX_ENTRY_BYTES = 64 * 1024;
    public static final int MAX_COUNT_BYTES = 256;

    private int windowId;
    private int requestId;
    private List<Entry> entries = Collections.emptyList();

    public PacketTerminalHugeResult() {
    }

    public PacketTerminalHugeResult(int windowId, int requestId, List<Entry> entries) {
        this.windowId = windowId;
        this.requestId = requestId;
        this.entries = entries == null ? Collections.emptyList() : entries;
    }

    private static byte[] encode(Entry entry) {
        ByteBuf payload = Unpooled.buffer();
        try {
            ByteBufUtils.writeItemStack(payload, entry.stack.getDefinition().copy());
            byte[] count = entry.count.toByteArray();
            if (count.length == 0 || count.length > MAX_COUNT_BYTES) {
                return null;
            }
            payload.writeShort(count.length);
            payload.writeBytes(count);
            byte[] result = new byte[payload.readableBytes()];
            payload.readBytes(result);
            return result.length <= MAX_ENTRY_BYTES ? result : null;
        } finally {
            payload.release();
        }
    }

    public int getWindowId() {
        return this.windowId;
    }

    public int getRequestId() {
        return this.requestId;
    }

    public List<Entry> getEntries() {
        return this.entries;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        this.windowId = buf.readInt();
        this.requestId = buf.readInt();
        int count = buf.readUnsignedShort();
        if (count == 0 || count > MAX_ENTRIES) {
            this.entries = Collections.emptyList();
            buf.skipBytes(buf.readableBytes());
            return;
        }
        List<Entry> parsed = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int length = ByteBufUtils.readVarInt(buf, 5);
            if (length <= 0 || length > MAX_ENTRY_BYTES || length > buf.readableBytes()) {
                if (length > 0 && length <= buf.readableBytes()) {
                    buf.skipBytes(length);
                }
                continue;
            }
            ByteBuf payload = buf.readSlice(length);
            try {
                net.minecraft.item.ItemStack stack = ByteBufUtils.readItemStack(payload);
                int countLength = payload.readUnsignedShort();
                if (countLength == 0 || countLength > MAX_COUNT_BYTES || countLength > payload.readableBytes()) {
                    if (countLength > 0 && countLength <= payload.readableBytes()) {
                        payload.skipBytes(countLength);
                    }
                    continue;
                }
                byte[] countBytes = new byte[countLength];
                payload.readBytes(countBytes);
                IAEItemStack aeStack = AEItemStack.fromItemStack(stack);
                if (aeStack == null) {
                    continue;
                }
                aeStack.setStackSize(1L);
                parsed.add(new Entry(aeStack, HugeCount.fromByteArray(countBytes)));
            } catch (RuntimeException exception) {
                // 单条失败不影响后续条目
            }
        }
        this.entries = parsed.isEmpty() ? Collections.emptyList() : parsed;
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeInt(this.windowId);
        buf.writeInt(this.requestId);
        List<byte[]> encoded = new ArrayList<>(this.entries.size());
        for (Entry entry : this.entries) {
            byte[] payload = encode(entry);
            if (payload != null) {
                encoded.add(payload);
            }
        }
        buf.writeShort(encoded.size());
        for (byte[] payload : encoded) {
            ByteBufUtils.writeVarInt(buf, payload.length, 5);
            buf.writeBytes(payload);
        }
    }

    public static final class Entry {
        private final IAEItemStack stack;
        private final HugeCount count;

        public Entry(IAEItemStack stack, HugeCount count) {
            this.stack = stack;
            this.count = count;
        }

        public IAEItemStack stack() {
            return this.stack;
        }

        public HugeCount count() {
            return this.count;
        }
    }

    public static final class Handler implements IMessageHandler<PacketTerminalHugeResult, IMessage> {
        @Override
        public IMessage onMessage(PacketTerminalHugeResult message, MessageContext ctx) {
            ClientPacketHandlers.accept(ClientPacketHandlers.TERMINAL_HUGE, message);
            return null;
        }
    }
}

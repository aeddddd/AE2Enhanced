package com.github.aeddddd.ae2enhanced.network.packet;

import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.clientapi.ClientPacketHandlers;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** S→C：终端精确库存快照；按 snapshotId 整体替换客户端缓存。 */
public final class PacketHugeStockSnapshot implements IMessage {

    public static final int MAX_ENTRIES = 512;
    public static final int MAX_COUNT_BYTES = 256;
    public static final int MAX_TOTAL_BYTES = 1024 * 1024;

    private int windowId;
    private int snapshotId;
    private boolean truncated;
    private List<Entry> entries = Collections.emptyList();

    public PacketHugeStockSnapshot() {
    }

    public PacketHugeStockSnapshot(int windowId, int snapshotId, boolean truncated, List<Entry> entries) {
        this.windowId = windowId;
        this.snapshotId = snapshotId;
        this.truncated = truncated;
        this.entries = entries == null ? Collections.emptyList() : entries;
    }

    public int getWindowId() {
        return this.windowId;
    }

    public int getSnapshotId() {
        return this.snapshotId;
    }

    public boolean isTruncated() {
        return this.truncated;
    }

    public List<Entry> getEntries() {
        return this.entries;
    }

    private static byte[] encode(Entry entry) {
        ByteBuf payload = Unpooled.buffer();
        try {
            ByteBufUtils.writeItemStack(payload, entry.definition);
            byte[] count = entry.count.toByteArray();
            if (count.length == 0 || count.length > MAX_COUNT_BYTES) {
                return null;
            }
            payload.writeShort(count.length);
            payload.writeBytes(count);
            byte[] result = new byte[payload.readableBytes()];
            payload.readBytes(result);
            return result;
        } finally {
            payload.release();
        }
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        this.windowId = buf.readInt();
        this.snapshotId = buf.readInt();
        this.truncated = buf.readBoolean();
        int count = buf.readUnsignedShort();
        if (count == 0) {
            this.entries = Collections.emptyList();
            return;
        }
        if (count > MAX_ENTRIES) {
            this.entries = Collections.emptyList();
            this.truncated = true;
            buf.skipBytes(buf.readableBytes());
            return;
        }
        List<Entry> parsed = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int length = ByteBufUtils.readVarInt(buf, 5);
            if (length <= 0 || length > buf.readableBytes()) {
                break;
            }
            ByteBuf payload = buf.readSlice(length);
            try {
                ItemStack definition = ByteBufUtils.readItemStack(payload);
                int countLength = payload.readUnsignedShort();
                if (definition.isEmpty() || countLength == 0 || countLength > MAX_COUNT_BYTES
                        || countLength > payload.readableBytes()) {
                    continue;
                }
                byte[] countBytes = new byte[countLength];
                payload.readBytes(countBytes);
                if (AEItemStack.fromItemStack(definition) == null) {
                    continue;
                }
                parsed.add(new Entry(definition.copy(), HugeCount.fromByteArray(countBytes)));
            } catch (RuntimeException exception) {
                // 单条失败不影响后续条目
            }
        }
        this.entries = parsed.isEmpty() ? Collections.emptyList() : parsed;
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeInt(this.windowId);
        buf.writeInt(this.snapshotId);
        boolean writeTruncated = this.truncated;
        List<byte[]> encoded = new ArrayList<>(Math.min(this.entries.size(), MAX_ENTRIES));
        int total = 0;
        for (Entry entry : this.entries) {
            if (encoded.size() >= MAX_ENTRIES) {
                writeTruncated = true;
                break;
            }
            byte[] payload = encode(entry);
            if (payload == null) {
                writeTruncated = true;
                continue;
            }
            if (total + payload.length > MAX_TOTAL_BYTES) {
                writeTruncated = true;
                break;
            }
            total += payload.length;
            encoded.add(payload);
        }
        buf.writeBoolean(writeTruncated);
        buf.writeShort(encoded.size());
        for (byte[] payload : encoded) {
            ByteBufUtils.writeVarInt(buf, payload.length, 5);
            buf.writeBytes(payload);
        }
    }

    public static final class Entry {
        private final ItemStack definition;
        private final HugeCount count;

        public Entry(ItemStack definition, HugeCount count) {
            this.definition = definition.copy();
            this.definition.setCount(1);
            this.count = count;
        }

        public ItemStack definition() {
            return this.definition.copy();
        }

        public HugeCount count() {
            return this.count;
        }
    }

    public static final class Handler implements IMessageHandler<PacketHugeStockSnapshot, IMessage> {
        @Override
        public IMessage onMessage(PacketHugeStockSnapshot message, MessageContext ctx) {
            ClientPacketHandlers.accept(ClientPacketHandlers.HUGE_STOCK_SNAPSHOT, message);
            return null;
        }
    }
}

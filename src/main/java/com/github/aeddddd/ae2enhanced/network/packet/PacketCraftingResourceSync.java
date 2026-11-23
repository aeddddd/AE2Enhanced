package com.github.aeddddd.ae2enhanced.network.packet;

import com.github.aeddddd.ae2enhanced.clientapi.ClientPacketHandlers;
import com.github.aeddddd.ae2enhanced.crafting.BlockReason;
import com.github.aeddddd.ae2enhanced.crafting.CraftingResourceStatus;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** S→C 精确 CPU 资源快照；每条资源独立编码，单条失败不影响后续条目。 */
public final class PacketCraftingResourceSync implements IMessage {
    public static final int MAX_ENTRIES = 4096;
    public static final int MAX_ENTRY_BYTES = 64 * 1024;
    public static final int MAX_COUNT_BYTES = 256;

    private long containerSession;
    private long revision;
    private List<CraftingResourceStatus> statuses = Collections.emptyList();

    public PacketCraftingResourceSync() {
    }

    public PacketCraftingResourceSync(long containerSession, long revision, List<CraftingResourceStatus> statuses) {
        this.containerSession = containerSession;
        this.revision = revision;
        this.statuses = statuses == null ? Collections.emptyList() : statuses;
    }

    @Nullable
    private static byte[] encode(CraftingResourceStatus status) {
        ByteBuf payload = Unpooled.buffer();
        try {
            ByteBufUtils.writeItemStack(payload, status.key.toItemStack());
            writeCount(payload, status.available);
            payload.writeBoolean(status.infinite);
            writeCount(payload, status.cpuStored);
            writeCount(payload, status.active);
            writeCount(payload, status.planned);
            writeCount(payload, status.pendingDispatch);
            writeCount(payload, status.missing);
            if (status.blockReason == null) {
                payload.writeByte(255);
            } else {
                BlockReason reason = status.blockReason;
                payload.writeByte(reason.code.ordinal());
                payload.writeLong(reason.sinceTick);
                payload.writeLong(reason.statusRevision);
                ByteBufUtils.writeVarInt(payload, reason.blockedTaskCount, 5);
                ByteBufUtils.writeUTF8String(payload, reason.mediumId == null ? "" : reason.mediumId);
                payload.writeLong(reason.remainingTicks);
            }
            if (payload.readableBytes() > MAX_ENTRY_BYTES) return null;
            byte[] bytes = new byte[payload.readableBytes()];
            payload.readBytes(bytes);
            return bytes;
        } catch (RuntimeException | LinkageError ignored) {
            return null;
        } finally {
            payload.release();
        }
    }

    private static void writeCount(ByteBuf buf, HugeCount value) {
        byte[] bytes = value.toByteArray();
        if (bytes.length > MAX_COUNT_BYTES) throw new IllegalArgumentException("数量编码超过长度预算");
        buf.writeShort(bytes.length);
        buf.writeBytes(bytes);
    }

    @Nullable
    private static HugeCount readCount(ByteBuf buf) {
        int length = buf.readUnsignedShort();
        if (length == 0 || length > MAX_COUNT_BYTES || length > buf.readableBytes()) {
            if (length > 0 && length <= buf.readableBytes()) buf.skipBytes(length);
            return null;
        }
        byte[] bytes = new byte[length];
        buf.readBytes(bytes);
        try {
            return HugeCount.fromByteArray(bytes);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        containerSession = buf.readLong();
        revision = buf.readLong();
        int count = buf.readUnsignedShort();
        if (count > MAX_ENTRIES) throw new IllegalArgumentException("合成资源快照条目超限");
        List<CraftingResourceStatus> decoded = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int length = ByteBufUtils.readVarInt(buf, 5);
            if (length <= 0 || length > MAX_ENTRY_BYTES || length > buf.readableBytes()) {
                if (length > 0 && length <= buf.readableBytes()) buf.skipBytes(length);
                continue;
            }
            ByteBuf payload = buf.readSlice(length);
            try {
                ItemStack stack = ByteBufUtils.readItemStack(payload);
                if (stack.isEmpty()) continue;
                ResourceKey key = ResourceKey.of(stack);
                HugeCount available = readCount(payload);
                boolean infinite = payload.readBoolean();
                HugeCount stored = readCount(payload);
                HugeCount active = readCount(payload);
                HugeCount planned = readCount(payload);
                HugeCount pending = readCount(payload);
                HugeCount missing = readCount(payload);
                if (available == null || stored == null || active == null || planned == null
                        || pending == null || missing == null) continue;
                BlockReason reason = null;
                int reasonId = payload.readUnsignedByte();
                if (reasonId >= 0 && reasonId < BlockReason.Code.values().length) {
                    long since = payload.readLong();
                    long reasonRevision = payload.readLong();
                    int tasks = ByteBufUtils.readVarInt(payload, 5);
                    String medium = ByteBufUtils.readUTF8String(payload);
                    long remaining = payload.readLong();
                    reason = new BlockReason(BlockReason.Code.values()[reasonId], since, reasonRevision,
                            tasks, medium.isEmpty() ? null : medium, remaining);
                } else if (reasonId != 255) {
                    long since = payload.readLong();
                    long reasonRevision = payload.readLong();
                    int tasks = ByteBufUtils.readVarInt(payload, 5);
                    String medium = ByteBufUtils.readUTF8String(payload);
                    long remaining = payload.readLong();
                    reason = new BlockReason(BlockReason.Code.UNKNOWN, since, reasonRevision,
                            tasks, medium.isEmpty() ? null : medium, remaining);
                }
                decoded.add(new CraftingResourceStatus(key, available, infinite, stored, active, planned,
                        pending, missing, reason, revision));
            } catch (RuntimeException | LinkageError ignored) {
                // 当前条目失败时，长度边界仍保留下一条资源的完整数据。
            }
        }
        statuses = Collections.unmodifiableList(decoded);
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeLong(containerSession);
        buf.writeLong(revision);
        List<byte[]> encoded = new ArrayList<>(Math.min(statuses.size(), MAX_ENTRIES));
        for (CraftingResourceStatus status : statuses) {
            if (encoded.size() >= MAX_ENTRIES) break;
            byte[] payload = encode(status);
            if (payload != null) encoded.add(payload);
        }
        buf.writeShort(encoded.size());
        for (byte[] payload : encoded) {
            ByteBufUtils.writeVarInt(buf, payload.length, 5);
            buf.writeBytes(payload);
        }
    }

    public long getContainerSession() {
        return containerSession;
    }

    public long getRevision() {
        return revision;
    }

    public List<CraftingResourceStatus> getStatuses() {
        return statuses;
    }

    public static final class Handler implements IMessageHandler<PacketCraftingResourceSync, IMessage> {
        @Override
        public IMessage onMessage(PacketCraftingResourceSync message, MessageContext ctx) {
            ClientPacketHandlers.accept(ClientPacketHandlers.CRAFTING_RESOURCES, message);
            return null;
        }
    }
}

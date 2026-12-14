package com.github.aeddddd.ae2enhanced.specialcrafting.packet;

import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.im.StableOrder;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanExactInfo;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.common.network.ByteBufUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 精确计划附加包的载荷编解码。
 *
 * <p>载荷是自包含快照：版本、标志、三项精确汇总与四张数量表。条目数与单项字节数
 * 都有上限，超限时截断并置标志，避免单包无限增长；汇总仍保留完整值。所有长度在读取前校验。</p>
 */
public final class SpecialPlanExactCodec {

    /** 单个分片的载荷上限；1.12.2 的整包仍远低于 2MiB。 */
    public static final int MAX_CHUNK_BYTES = 16 * 1024;
    /** 单个计划最多允许的分片数，防拼接内存放大。 */
    public static final int MAX_CHUNKS = 64;
    public static final int MAX_TOTAL_BYTES = MAX_CHUNK_BYTES * MAX_CHUNKS;
    public static final int MAX_ENTRIES_PER_MAP = 4096;
    public static final int MAX_HUGE_BYTES = 256;

    private static final int VERSION = 1;
    private static final int FLAG_BYTES_AVAILABLE = 1;
    private static final int FLAG_TRUNCATED = 2;

    private SpecialPlanExactCodec() {
    }

    public static byte[] encode(SpecialPlanExactInfo info) {
        ByteBuf out = Unpooled.buffer(1024, MAX_TOTAL_BYTES);
        try {
            out.writeByte(VERSION);
            int flagsPosition = out.writerIndex();
            out.writeByte(0);
            writeHuge(out, info.storedTotal);
            writeHuge(out, info.pendingTotal);
            writeHuge(out, info.missingTotal);
            boolean[] truncated = { info.truncated };
            int storedCountPosition = out.writerIndex();
            out.writeInt(0);
            int storedCount = writeMap(out, info.stored, truncated, 3);
            int pendingCountPosition = out.writerIndex();
            out.writeInt(0);
            int pendingCount = writeMap(out, info.pending, truncated, 2);
            int missingCountPosition = out.writerIndex();
            out.writeInt(0);
            int missingCount = writeMap(out, info.missing, truncated, 1);
            int callsCountPosition = out.writerIndex();
            out.writeInt(0);
            int callsCount = writeMap(out, info.calls, truncated, 0);
            out.setInt(storedCountPosition, storedCount);
            out.setInt(pendingCountPosition, pendingCount);
            out.setInt(missingCountPosition, missingCount);
            out.setInt(callsCountPosition, callsCount);
            int flags = (info.bytesAvailable ? FLAG_BYTES_AVAILABLE : 0)
                    | (truncated[0] ? FLAG_TRUNCATED : 0);
            out.setByte(flagsPosition, flags);
            byte[] bytes = new byte[out.readableBytes()];
            out.readBytes(bytes);
            return bytes;
        } finally {
            out.release();
        }
    }

    public static SpecialPlanExactInfo decode(ByteBuf buf) {
        if (buf.readableBytes() < 2) {
            throw new DecoderException("精确计划载荷为空");
        }
        int version = buf.readUnsignedByte();
        if (version != VERSION) {
            throw new DecoderException("未知精确计划载荷版本: " + version);
        }
        int flags = buf.readUnsignedByte();
        if ((flags & ~(FLAG_BYTES_AVAILABLE | FLAG_TRUNCATED)) != 0) {
            throw new DecoderException("未知精确计划标志: " + flags);
        }
        HugeCount storedTotal = readHuge(buf);
        HugeCount pendingTotal = readHuge(buf);
        HugeCount missingTotal = readHuge(buf);
        Map<IAEItemStack, HugeCount> stored = readMap(buf);
        Map<IAEItemStack, HugeCount> pending = readMap(buf);
        Map<IAEItemStack, HugeCount> missing = readMap(buf);
        Map<IAEItemStack, HugeCount> calls = readMap(buf);
        return new SpecialPlanExactInfo(stored, pending, missing, calls, storedTotal, pendingTotal, missingTotal,
                (flags & FLAG_BYTES_AVAILABLE) != 0, (flags & FLAG_TRUNCATED) != 0);
    }

    private static int writeMap(ByteBuf out, Map<IAEItemStack, HugeCount> map, boolean[] truncated, int remainingMaps) {
        int written = 0;
        List<Map.Entry<IAEItemStack, HugeCount>> entries = new ArrayList<>();
        for (Map.Entry<IAEItemStack, HugeCount> entry : map.entrySet()) {
            if (entry.getValue().exceedsLong()) entries.add(entry);
        }
        entries.sort((left, right) -> {
            int amount = right.getValue().compareTo(left.getValue());
            return amount != 0 ? amount : StableOrder.KEY_COMPARATOR.compare(left.getKey(), right.getKey());
        });
        for (Map.Entry<IAEItemStack, HugeCount> entry : entries) {
            // long 范围内的单项已经在原生列表/48 号包中；仅发溢出补丁与三项完整汇总。
            if (written >= MAX_ENTRIES_PER_MAP) {
                truncated[0] = true;
                break;
            }
            ItemStack definition = entry.getKey().getDefinition();
            if (definition == null || definition.isEmpty()) {
                truncated[0] = true;
                continue;
            }
            int before = out.writerIndex();
            try {
                ByteBufUtils.writeItemStack(out, definition);
                writeHuge(out, entry.getValue());
            } catch (IndexOutOfBoundsException tooLarge) {
                out.writerIndex(before);
                truncated[0] = true;
                break;
            }
            if (out.writerIndex() > MAX_TOTAL_BYTES - Integer.BYTES * remainingMaps) {
                out.writerIndex(before);
                truncated[0] = true;
                break;
            }
            written++;
        }
        return written;
    }

    private static Map<IAEItemStack, HugeCount> readMap(ByteBuf buf) {
        int count = buf.readInt();
        if (count < 0 || count > MAX_ENTRIES_PER_MAP) {
            throw new DecoderException("精确计划条目数越界: " + count);
        }
        Map<IAEItemStack, HugeCount> result = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            IAEItemStack key = AEItemStack.fromItemStack(ByteBufUtils.readItemStack(buf));
            if (key == null) {
                throw new DecoderException("精确计划条目键为空");
            }
            HugeCount amount = readHuge(buf);
            if (result.put(key, amount) != null) {
                throw new DecoderException("精确计划条目键重复");
            }
        }
        return result;
    }

    private static void writeHuge(ByteBuf out, HugeCount value) {
        byte[] bytes = (value == null ? HugeCount.ZERO : value).toByteArray();
        if (bytes.length <= 0 || bytes.length > MAX_HUGE_BYTES) {
            throw new IndexOutOfBoundsException("精确数量长度越界: " + bytes.length);
        }
        ByteBufUtils.writeVarInt(out, bytes.length, 5);
        out.writeBytes(bytes);
    }

    private static HugeCount readHuge(ByteBuf buf) {
        int length = ByteBufUtils.readVarInt(buf, 5);
        if (length <= 0 || length > MAX_HUGE_BYTES || length > buf.readableBytes()) {
            throw new DecoderException("精确数量长度越界: " + length);
        }
        byte[] bytes = new byte[length];
        buf.readBytes(bytes);
        try {
            return HugeCount.fromByteArray(bytes);
        } catch (RuntimeException invalid) {
            throw new DecoderException("精确数量无效", invalid);
        }
    }
}

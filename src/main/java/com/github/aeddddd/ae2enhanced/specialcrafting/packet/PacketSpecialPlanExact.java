package com.github.aeddddd.ae2enhanced.specialcrafting.packet;

import com.github.aeddddd.ae2enhanced.clientapi.ClientPacketHandlers;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 服务端 → 客户端的 IM 精确计划附加包（78 号，分片）。
 *
 * <p>48 号包保持 long 投影不变；只有数量超 long 或字节统计不可信时才追加本包。
 * 每个分片携带 windowId 与 planId：客户端只接受当前确认窗口，并按 planId 组装，
 * 旧计划/其他窗口的分片不会串入新计划。chunkCount 与单分片长度均有限制。</p>
 */
public class PacketSpecialPlanExact implements IMessage {

    private int windowId;
    private long planId;
    private int chunkIndex;
    private int chunkCount;
    private byte[] payload = new byte[0];

    public PacketSpecialPlanExact() {
    }

    public PacketSpecialPlanExact(int windowId, long planId, int chunkIndex, int chunkCount, byte[] payload) {
        this.windowId = windowId;
        this.planId = planId;
        this.chunkIndex = chunkIndex;
        this.chunkCount = chunkCount;
        this.payload = payload == null ? new byte[0] : payload.clone();
    }

    /** 把完整载荷切成有限数量的分片；超限时返回空表，调用方应放弃本次附加显示。 */
    public static List<PacketSpecialPlanExact> split(int windowId, long planId, byte[] payload) {
        if (payload == null || payload.length <= 0) {
            return Collections.emptyList();
        }
        int chunkCount = (payload.length + SpecialPlanExactCodec.MAX_CHUNK_BYTES - 1)
                / SpecialPlanExactCodec.MAX_CHUNK_BYTES;
        if (chunkCount <= 0 || chunkCount > SpecialPlanExactCodec.MAX_CHUNKS) {
            return Collections.emptyList();
        }
        List<PacketSpecialPlanExact> packets = new ArrayList<>(chunkCount);
        for (int index = 0; index < chunkCount; index++) {
            int from = index * SpecialPlanExactCodec.MAX_CHUNK_BYTES;
            int to = Math.min(payload.length, from + SpecialPlanExactCodec.MAX_CHUNK_BYTES);
            packets.add(new PacketSpecialPlanExact(windowId, planId, index, chunkCount,
                    Arrays.copyOfRange(payload, from, to)));
        }
        return packets;
    }

    public int getWindowId() {
        return this.windowId;
    }

    public long getPlanId() {
        return this.planId;
    }

    public int getChunkIndex() {
        return this.chunkIndex;
    }

    public int getChunkCount() {
        return this.chunkCount;
    }

    public byte[] getPayload() {
        return this.payload.clone();
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeInt(this.windowId);
        buf.writeLong(this.planId);
        ByteBufUtils.writeVarInt(buf, this.chunkIndex, 5);
        ByteBufUtils.writeVarInt(buf, this.chunkCount, 5);
        ByteBufUtils.writeVarInt(buf, this.payload.length, 5);
        buf.writeBytes(this.payload);
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        this.windowId = buf.readInt();
        this.planId = buf.readLong();
        this.chunkIndex = ByteBufUtils.readVarInt(buf, 5);
        this.chunkCount = ByteBufUtils.readVarInt(buf, 5);
        int length = ByteBufUtils.readVarInt(buf, 5);
        if (this.chunkCount <= 0 || this.chunkCount > SpecialPlanExactCodec.MAX_CHUNKS
                || this.chunkIndex < 0 || this.chunkIndex >= this.chunkCount) {
            throw new DecoderException("精确计划分片头无效: " + this.chunkIndex + "/" + this.chunkCount);
        }
        if (length <= 0 || length > SpecialPlanExactCodec.MAX_CHUNK_BYTES || length > buf.readableBytes()) {
            throw new DecoderException("精确计划分片长度无效: " + length);
        }
        this.payload = new byte[length];
        buf.readBytes(this.payload);
    }

    public static class Handler implements IMessageHandler<PacketSpecialPlanExact, IMessage> {
        @Override
        public IMessage onMessage(PacketSpecialPlanExact message, MessageContext ctx) {
            ClientPacketHandlers.accept(ClientPacketHandlers.SPECIAL_PLAN_EXACT, message);
            return null;
        }
    }
}

package com.github.aeddddd.ae2enhanced.specialcrafting.packet;

import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanExactInfo;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

/**
 * 客户端精确计划分片组装器。
 *
 * <p>同一时间只组装一个 (windowId, planId)。新计划必须从 0 号分片开始；
 * 同计划内重复/乱序分片忽略，总数或长度超限立即丢弃整单。</p>
 */
public final class SpecialPlanExactAssembler {

    private int windowId = Integer.MIN_VALUE;
    private long planId;
    private int chunkCount;
    private byte[][] chunks;
    private int received;
    private int totalBytes;

    /** 接收一个分片；完整且有效时返回解码后的快照，否则返回 null。 */
    public SpecialPlanExactInfo accept(int windowId, long planId, int chunkIndex, int chunkCount, byte[] payload) {
        if (chunkCount <= 0 || chunkCount > SpecialPlanExactCodec.MAX_CHUNKS
                || chunkIndex < 0 || chunkIndex >= chunkCount) {
            return null;
        }
        if (payload == null || payload.length <= 0 || payload.length > SpecialPlanExactCodec.MAX_CHUNK_BYTES) {
            return null;
        }
        if (this.windowId == windowId && (planId < this.planId || (planId == this.planId && chunks == null))) {
            return null;
        }
        if (this.chunks == null || this.windowId != windowId || this.planId != planId) {
            if (chunkIndex != 0) {
                return null;
            }
            start(windowId, planId, chunkCount);
        } else if (this.chunkCount != chunkCount) {
            return null;
        }
        if (this.chunks[chunkIndex] != null) {
            return null;
        }
        this.chunks[chunkIndex] = payload.clone();
        this.received++;
        this.totalBytes += payload.length;
        if (this.totalBytes > SpecialPlanExactCodec.MAX_TOTAL_BYTES) {
            reset();
            return null;
        }
        if (this.received < this.chunkCount) {
            return null;
        }
        byte[] assembled = new byte[this.totalBytes];
        int offset = 0;
        for (byte[] chunk : this.chunks) {
            System.arraycopy(chunk, 0, assembled, offset, chunk.length);
            offset += chunk.length;
        }
        // 保留窗口和已完成计划的高水位，迟到的单片旧包不得覆盖新结果。
        this.chunks = null;
        ByteBuf buffer = Unpooled.wrappedBuffer(assembled);
        try {
            SpecialPlanExactInfo info = SpecialPlanExactCodec.decode(buffer);
            if (buffer.isReadable()) {
                return null;
            }
            return info;
        } catch (RuntimeException invalid) {
            return null;
        } finally {
            buffer.release();
        }
    }

    public void reset() {
        this.windowId = Integer.MIN_VALUE;
        this.planId = 0L;
        this.chunkCount = 0;
        this.chunks = null;
        this.received = 0;
        this.totalBytes = 0;
    }

    private void start(int windowId, long planId, int chunkCount) {
        reset();
        this.windowId = windowId;
        this.planId = planId;
        this.chunkCount = chunkCount;
        this.chunks = new byte[chunkCount][];
    }
}

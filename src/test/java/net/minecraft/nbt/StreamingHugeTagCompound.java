package net.minecraft.nbt;

import java.io.DataOutput;
import java.io.IOException;

/** 用流式零字节模拟大型 byte[]，避免边界测试本身消耗等量堆内存。 */
public final class StreamingHugeTagCompound extends NBTTagCompound {
    private final int payloadBytes;

    public StreamingHugeTagCompound(int payloadBytes) {
        this.payloadBytes = payloadBytes;
    }

    @Override
    void write(DataOutput output) throws IOException {
        output.writeByte(7);
        output.writeUTF("payload");
        output.writeInt(payloadBytes);
        byte[] zeroes = new byte[4096];
        int remaining = payloadBytes;
        while (remaining > 0) {
            int count = Math.min(remaining, zeroes.length);
            output.write(zeroes, 0, count);
            remaining -= count;
        }
        output.writeByte(0);
    }
}

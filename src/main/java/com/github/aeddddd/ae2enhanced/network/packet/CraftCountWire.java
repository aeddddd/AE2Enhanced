package com.github.aeddddd.ae2enhanced.network.packet;

import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;

final class CraftCountWire {
    private static final int MAX_BYTES = 256;

    private CraftCountWire() {
    }

    static void write(ByteBuf buf, HugeCount count) {
        byte[] data = count.toByteArray();
        if (data.length > MAX_BYTES) throw new IllegalArgumentException("IM count too large");
        buf.writeShort(data.length).writeBytes(data);
    }

    static HugeCount read(ByteBuf buf) {
        int length = buf.readUnsignedShort();
        if (length < 1 || length > MAX_BYTES || length > buf.readableBytes()) {
            throw new DecoderException("Invalid IM count length");
        }
        byte[] data = new byte[length];
        buf.readBytes(data);
        if (data[0] < 0 || (length > 1 && data[0] == 0 && data[1] >= 0)) {
            throw new DecoderException("Invalid IM count");
        }
        return HugeCount.fromByteArray(data);
    }
}

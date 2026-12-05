package com.github.aeddddd.ae2enhanced.network.packet;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PacketTerminalHugeTest {

    @Test
    void requestRoundTripsWindowAndRequestId() {
        PacketTerminalHugeRequest request = new PacketTerminalHugeRequest(12, 34);
        ByteBuf buffer = Unpooled.buffer();
        try {
            request.toBytes(buffer);
            PacketTerminalHugeRequest decoded = new PacketTerminalHugeRequest();
            decoded.fromBytes(buffer);
            assertThat(decoded).extracting("windowId", "requestId").containsExactly(12, 34);
        } finally {
            buffer.release();
        }
    }
}

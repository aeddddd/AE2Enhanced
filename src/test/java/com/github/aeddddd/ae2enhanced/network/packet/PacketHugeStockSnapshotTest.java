package com.github.aeddddd.ae2enhanced.network.packet;

import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

class PacketHugeStockSnapshotTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void roundTripKeepsExactCountsAndGeneration() {
        PacketHugeStockSnapshot packet = new PacketHugeStockSnapshot(3, 9, true, Arrays.asList(
                new PacketHugeStockSnapshot.Entry(new ItemStack(Items.IRON_INGOT),
                        HugeCount.of(Long.MAX_VALUE).add(5L)),
                new PacketHugeStockSnapshot.Entry(new ItemStack(Items.GOLD_INGOT), HugeCount.of(7L))));
        ByteBuf buf = Unpooled.buffer();
        try {
            packet.toBytes(buf);
            PacketHugeStockSnapshot decoded = new PacketHugeStockSnapshot();
            decoded.fromBytes(buf);

            assertThat(buf.isReadable()).isFalse();
            assertThat(decoded.getWindowId()).isEqualTo(3);
            assertThat(decoded.getSnapshotId()).isEqualTo(9);
            assertThat(decoded.isTruncated()).isTrue();
            assertThat(decoded.getEntries()).hasSize(2);
            assertThat(decoded.getEntries().get(0).definition().getItem()).isEqualTo(Items.IRON_INGOT);
            assertThat(decoded.getEntries().get(0).count()).isEqualTo(HugeCount.of(Long.MAX_VALUE).add(5L));
            assertThat(decoded.getEntries().get(1).count()).isEqualTo(HugeCount.of(7L));
        } finally {
            buf.release();
        }
    }

    @Test
    void emptySnapshotRoundTrips() {
        PacketHugeStockSnapshot packet = new PacketHugeStockSnapshot(4, 10, false, Collections.emptyList());
        ByteBuf buf = Unpooled.buffer();
        packet.toBytes(buf);
        PacketHugeStockSnapshot decoded = new PacketHugeStockSnapshot();
        decoded.fromBytes(buf);

        assertThat(decoded.getWindowId()).isEqualTo(4);
        assertThat(decoded.getSnapshotId()).isEqualTo(10);
        assertThat(decoded.isTruncated()).isFalse();
        assertThat(decoded.getEntries()).isEmpty();
    }

    @Test
    void entrySliceMayNotReadPastDeclaredPayloadLength() {
        ByteBuf payload = Unpooled.buffer();
        ByteBuf wire = Unpooled.buffer();
        try {
            ByteBufUtils.writeItemStack(payload, new ItemStack(Items.IRON_INGOT));
            byte[] count = HugeCount.of(4L).toByteArray();
            payload.writeShort(count.length);
            payload.writeBytes(count);
            int payloadLength = payload.readableBytes();

            wire.writeInt(5).writeInt(8).writeBoolean(true).writeShort(2);
            ByteBufUtils.writeVarInt(wire, payloadLength, 5);
            wire.writeBytes(payload);
            ByteBufUtils.writeVarInt(wire, payloadLength + 1, 5);

            PacketHugeStockSnapshot decoded = new PacketHugeStockSnapshot();
            decoded.fromBytes(wire);

            assertThat(decoded.getWindowId()).isEqualTo(5);
            assertThat(decoded.getSnapshotId()).isEqualTo(8);
            assertThat(decoded.isTruncated()).isTrue();
            assertThat(decoded.getEntries()).hasSize(1);
            assertThat(decoded.getEntries().get(0).count()).isEqualTo(HugeCount.of(4L));
        } finally {
            wire.release();
            payload.release();
        }
    }
}

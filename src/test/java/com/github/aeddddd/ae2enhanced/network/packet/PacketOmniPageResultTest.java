package com.github.aeddddd.ae2enhanced.network.packet;

import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PacketOmniPageResultTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    private static IAEItemStack stack(ItemStack item, long count) {
        IAEItemStack stack = AEItemStack.fromItemStack(item);
        stack.setStackSize(count);
        return stack;
    }

    @Test
    void validPageRoundTripsAllFields() {
        PacketOmniPageResult original = new PacketOmniPageResult(137, 90,
                Collections.singletonList(new PacketOmniPageResult.Entry(130,
                        stack(new ItemStack(Items.DIAMOND), 5_000_000_000L), 5_000_000_000L)));
        ByteBuf buffer = Unpooled.buffer();
        try {
            original.toBytes(buffer);
            PacketOmniPageResult decoded = new PacketOmniPageResult();
            decoded.fromBytes(buffer);
            assertThat(buffer.isReadable()).isFalse();
            assertThat(decoded.getTotalCount()).isEqualTo(137);
            assertThat(decoded.getOffset()).isEqualTo(90);
            assertThat(decoded.getEntries()).hasSize(1);
            PacketOmniPageResult.Entry entry = decoded.getEntries().get(0);
            assertThat(entry.id).isEqualTo(130);
            assertThat(entry.stack.getDefinition().getItem()).isEqualTo(Items.DIAMOND);
            assertThat(entry.count).isEqualTo(5_000_000_000L);
        } finally {
            buffer.release();
        }
    }

    @Test
    void oversizedEntryCountIsRejectedBeforeAllocation() {
        ByteBuf buffer = Unpooled.buffer();
        try {
            buffer.writeInt(0).writeInt(0).writeShort(PacketOmniPageResult.MAX_ENTRIES + 1);
            PacketOmniPageResult packet = new PacketOmniPageResult();
            assertThatThrownBy(() -> packet.fromBytes(buffer))
                    .isInstanceOf(DecoderException.class);
            assertThat(packet.getEntries()).isEmpty();
        } finally {
            buffer.release();
        }
    }

    @Test
    void truncatedEntryFailsClosedWithoutPartialEntries() {
        IAEItemStack diamond = stack(new ItemStack(Items.DIAMOND), 4);
        IAEItemStack stick = stack(new ItemStack(Items.STICK), 9);
        PacketOmniPageResult original = new PacketOmniPageResult(2, 0, Arrays.asList(
                new PacketOmniPageResult.Entry(1, diamond, 4),
                new PacketOmniPageResult.Entry(2, stick, 9)));
        ByteBuf full = Unpooled.buffer();
        try {
            original.toBytes(full);
            byte[] bytes = new byte[full.readableBytes()];
            full.readBytes(bytes);
            ByteBuf truncated = Unpooled.wrappedBuffer(bytes, 0, bytes.length - 4);
            try {
                PacketOmniPageResult decoded = new PacketOmniPageResult();
                assertThatThrownBy(() -> decoded.fromBytes(truncated))
                        .isInstanceOf(DecoderException.class);
                assertThat(decoded.getEntries()).isEmpty();
            } finally {
                truncated.release();
            }
        } finally {
            full.release();
        }
    }

    @Test
    void unencodableEntryFailsBeforeWritingAnyPayload() {
        PacketOmniPageResult packet = new PacketOmniPageResult(1, 0,
                Collections.singletonList(new PacketOmniPageResult.Entry(1, null, 0)));
        ByteBuf buffer = Unpooled.buffer();
        try {
            assertThatThrownBy(() -> packet.toBytes(buffer))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(buffer.readableBytes()).isZero();
        } finally {
            buffer.release();
        }
    }

    @Test
    void entryCountOverLimitIsCappedBeforeWrite() {
        PacketOmniPageResult.Entry entry = new PacketOmniPageResult.Entry(1,
                stack(new ItemStack(Items.DIAMOND), 1), 1);
        PacketOmniPageResult packet = new PacketOmniPageResult(1, 0,
                Collections.nCopies(PacketOmniPageResult.MAX_ENTRIES + 1, entry));
        ByteBuf buffer = Unpooled.buffer();
        try {
            packet.toBytes(buffer);
            assertThat(buffer.readInt()).isEqualTo(1);
            assertThat(buffer.readInt()).isZero();
            assertThat(buffer.readUnsignedShort()).isEqualTo(PacketOmniPageResult.MAX_ENTRIES);
        } finally {
            buffer.release();
        }
    }
}

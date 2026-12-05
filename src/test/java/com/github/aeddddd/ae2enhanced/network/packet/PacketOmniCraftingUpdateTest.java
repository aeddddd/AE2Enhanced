package com.github.aeddddd.ae2enhanced.network.packet;

import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.container.CraftingStatus;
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

class PacketOmniCraftingUpdateTest {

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
    void craftingProgressRoundTripsInOrder() {
        CraftingStatus apple = new CraftingStatus(
                stack(new ItemStack(Items.APPLE), 7), 3_000_000_000L, 8_000_000_000L);
        CraftingStatus diamond = new CraftingStatus(
                stack(new ItemStack(Items.DIAMOND), 5_000_000_000L), 5_000_000_000L, 5_000_000_000L);
        PacketOmniCraftingUpdate decoded = new PacketOmniCraftingUpdate();
        ByteBuf buffer = Unpooled.buffer();
        try {
            new PacketOmniCraftingUpdate(Arrays.asList(apple, diamond)).toBytes(buffer);
            decoded.fromBytes(buffer);
            assertThat(buffer.isReadable()).isFalse();
        } finally {
            buffer.release();
        }
        assertThat(decoded.getActiveCrafting()).hasSize(2);
        CraftingStatus first = decoded.getActiveCrafting().get(0);
        assertThat(first.output.getDefinition().getItem()).isEqualTo(Items.APPLE);
        assertThat(first.remaining).isEqualTo(3_000_000_000L);
        assertThat(first.start).isEqualTo(8_000_000_000L);
        CraftingStatus second = decoded.getActiveCrafting().get(1);
        assertThat(second.output.getDefinition().getItem()).isEqualTo(Items.DIAMOND);
        assertThat(second.output.getStackSize()).isEqualTo(5_000_000_000L);
        assertThat(second.remaining).isEqualTo(5_000_000_000L);
        assertThat(second.start).isEqualTo(5_000_000_000L);
    }

    @Test
    void negativeAndOversizedCountsAreRejectedBeforeAllocation() {
        ByteBuf negative = Unpooled.buffer();
        try {
            negative.writeInt(-1);
            PacketOmniCraftingUpdate packet = new PacketOmniCraftingUpdate();
            assertThatThrownBy(() -> packet.fromBytes(negative))
                    .isInstanceOf(DecoderException.class);
            assertThat(packet.getActiveCrafting()).isEmpty();
        } finally {
            negative.release();
        }

        ByteBuf oversized = Unpooled.buffer();
        try {
            oversized.writeInt(PacketOmniCraftingUpdate.MAX_ENTRIES + 1);
            PacketOmniCraftingUpdate packet = new PacketOmniCraftingUpdate();
            assertThatThrownBy(() -> packet.fromBytes(oversized))
                    .isInstanceOf(DecoderException.class);
            assertThat(packet.getActiveCrafting()).isEmpty();
        } finally {
            oversized.release();
        }
    }

    @Test
    void truncatedSecondEntryFailsClosedWithoutPartialEntries() {
        CraftingStatus apple = new CraftingStatus(stack(new ItemStack(Items.APPLE), 3), 2, 4);
        CraftingStatus diamond = new CraftingStatus(stack(new ItemStack(Items.DIAMOND), 5), 6, 8);
        ByteBuf full = Unpooled.buffer();
        try {
            new PacketOmniCraftingUpdate(Arrays.asList(apple, diamond)).toBytes(full);
            byte[] bytes = new byte[full.readableBytes()];
            full.readBytes(bytes);
            ByteBuf truncated = Unpooled.wrappedBuffer(bytes, 0, bytes.length - 4);
            try {
                PacketOmniCraftingUpdate decoded = new PacketOmniCraftingUpdate();
                assertThatThrownBy(() -> decoded.fromBytes(truncated))
                        .isInstanceOf(DecoderException.class);
                assertThat(decoded.getActiveCrafting()).isEmpty();
            } finally {
                truncated.release();
            }
        } finally {
            full.release();
        }
    }

    @Test
    void nullOutputFailsBeforeWritingAnyPayload() {
        PacketOmniCraftingUpdate packet = new PacketOmniCraftingUpdate(
                Collections.singletonList(new CraftingStatus(null, 1, 1)));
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
        CraftingStatus status = new CraftingStatus(stack(new ItemStack(Items.APPLE), 1), 1, 1);
        PacketOmniCraftingUpdate packet = new PacketOmniCraftingUpdate(
                Collections.nCopies(PacketOmniCraftingUpdate.MAX_ENTRIES + 1, status));
        ByteBuf buffer = Unpooled.buffer();
        try {
            packet.toBytes(buffer);
            assertThat(buffer.readInt()).isEqualTo(PacketOmniCraftingUpdate.MAX_ENTRIES);
        } finally {
            buffer.release();
        }
    }
}

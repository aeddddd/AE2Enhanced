package com.github.aeddddd.ae2enhanced.network.packet;

import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class PacketTerminalHugeTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    private static IAEItemStack stack(net.minecraft.item.Item item) {
        IAEItemStack stack = AEItemStack.fromItemStack(new ItemStack(item));
        stack.setStackSize(1L);
        return stack;
    }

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

    @Test
    void resultRoundTripsBeyondLongCounts() {
        HugeCount huge = HugeCount.of(new BigInteger("123456789012345678901234567890"));
        PacketTerminalHugeResult result = new PacketTerminalHugeResult(7, 9, Arrays.asList(
                new PacketTerminalHugeResult.Entry(stack(Items.IRON_INGOT), huge),
                new PacketTerminalHugeResult.Entry(stack(Items.GOLD_INGOT), HugeCount.of(Long.MAX_VALUE).add(1L))));
        ByteBuf buffer = Unpooled.buffer();
        try {
            result.toBytes(buffer);
            PacketTerminalHugeResult decoded = new PacketTerminalHugeResult();
            decoded.fromBytes(buffer);
            assertThat(decoded.getWindowId()).isEqualTo(7);
            assertThat(decoded.getRequestId()).isEqualTo(9);
            assertThat(decoded.getEntries()).hasSize(2);
            assertThat(decoded.getEntries().get(0).count()).isEqualTo(huge);
            assertThat(decoded.getEntries().get(1).count()).isEqualTo(HugeCount.of(Long.MAX_VALUE).add(1L));
            assertThat(ItemStack.areItemStacksEqual(
                    decoded.getEntries().get(0).stack().getDefinition(), new ItemStack(Items.IRON_INGOT))).isTrue();
        } finally {
            buffer.release();
        }
    }
}

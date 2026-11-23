package com.github.aeddddd.ae2enhanced.network.packet;

import com.github.aeddddd.ae2enhanced.crafting.BlockReason;
import com.github.aeddddd.ae2enhanced.crafting.CraftingResourceStatus;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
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

class PacketCraftingResourceSyncTest {
    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void exactCountsCreativeMarkerAndReasonRoundTrip() {
        HugeCount huge = HugeCount.of(new BigInteger("123456789012345678901234567890"));
        CraftingResourceStatus hugeStatus = new CraftingResourceStatus(
                ResourceKey.of(new ItemStack(Items.IRON_INGOT)), huge, false, HugeCount.of(8), HugeCount.of(9),
                huge, HugeCount.of(3), HugeCount.ZERO, null, 7L);
        CraftingResourceStatus creativeStatus = new CraftingResourceStatus(
                ResourceKey.of(new ItemStack(Items.GOLD_INGOT)), HugeCount.of(Long.MAX_VALUE), true,
                HugeCount.ZERO, HugeCount.of(1), HugeCount.of(1), HugeCount.ZERO, HugeCount.ZERO,
                new BlockReason(BlockReason.Code.PUSH_COOLDOWN, 30L, 7L, 2, "medium", 5L), 7L);
        PacketCraftingResourceSync packet = new PacketCraftingResourceSync(11L, 7L,
                Arrays.asList(hugeStatus, creativeStatus));
        ByteBuf buffer = Unpooled.buffer();
        try {
            packet.toBytes(buffer);
            PacketCraftingResourceSync decoded = new PacketCraftingResourceSync();
            decoded.fromBytes(buffer);
            assertThat(decoded.getContainerSession()).isEqualTo(11L);
            assertThat(decoded.getRevision()).isEqualTo(7L);
            assertThat(decoded.getStatuses()).hasSize(2);
            assertThat(decoded.getStatuses().get(0).available).isEqualTo(huge);
            assertThat(decoded.getStatuses().get(0).infinite).isFalse();
            assertThat(decoded.getStatuses().get(1).infinite).isTrue();
            assertThat(decoded.getStatuses().get(1).blockReason.remainingTicks).isEqualTo(5L);
            assertThat(decoded.getStatuses().get(1).blockReason.blockedTaskCount).isEqualTo(2);
        } finally {
            buffer.release();
        }
    }

    @Test
    void overlongBinaryPayloadIsRejectedWithoutChangingOtherEntries() {
        HugeCount excessive = HugeCount.of(BigInteger.ONE.shiftLeft(4096));
        CraftingResourceStatus invalid = new CraftingResourceStatus(ResourceKey.of(new ItemStack(Items.IRON_INGOT)),
                excessive, false, HugeCount.ZERO, HugeCount.ZERO, HugeCount.ZERO, HugeCount.ZERO,
                HugeCount.ZERO, null, 1L);
        CraftingResourceStatus valid = new CraftingResourceStatus(ResourceKey.of(new ItemStack(Items.GOLD_INGOT)),
                HugeCount.of(9), false, HugeCount.ZERO, HugeCount.ZERO, HugeCount.ZERO, HugeCount.ZERO,
                HugeCount.ZERO, null, 1L);
        PacketCraftingResourceSync packet = new PacketCraftingResourceSync(2L, 1L, Arrays.asList(invalid, valid));
        ByteBuf buffer = Unpooled.buffer();
        try {
            packet.toBytes(buffer);
            PacketCraftingResourceSync decoded = new PacketCraftingResourceSync();
            decoded.fromBytes(buffer);
            assertThat(decoded.getStatuses()).hasSize(1);
            assertThat(decoded.getStatuses().get(0).key).isEqualTo(valid.key);
        } finally {
            buffer.release();
        }
    }

    @Test
    void excessiveEntryCountCannotAllocateAnUnboundedList() {
        PacketCraftingResourceSync packet = new PacketCraftingResourceSync();
        ByteBuf buffer = Unpooled.buffer();
        try {
            buffer.writeLong(1L).writeLong(1L).writeShort(PacketCraftingResourceSync.MAX_ENTRIES + 1);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> packet.fromBytes(buffer))
                    .isInstanceOf(IllegalArgumentException.class);
        } finally {
            buffer.release();
        }
    }
}

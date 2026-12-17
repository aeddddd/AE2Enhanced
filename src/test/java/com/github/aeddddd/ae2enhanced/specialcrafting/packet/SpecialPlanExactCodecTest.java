package com.github.aeddddd.ae2enhanced.specialcrafting.packet;

import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.client.specialcrafting.SpecialPlanClientCache;
import com.github.aeddddd.ae2enhanced.client.specialcrafting.SpecialPlanTooltip;
import com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob;
import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanExactInfo;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.network.packet.PacketCraftPlanTotals;
import com.github.aeddddd.ae2enhanced.test.support.ProcessingPatternBuilder;
import com.github.aeddddd.ae2enhanced.test.support.SimulationEnv;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 78 号分片附加包的编解码、分片限制与防串单组装测试。 */
public class SpecialPlanExactCodecTest {

    private static final HugeCount HUGE = HugeCount.of(
            BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE));

    @BeforeAll
    static void bootstrap() {
        AE2TestBootstrap.boot();
    }

    private static IAEItemStack tagged(String variant) {
        ItemStack stack = new ItemStack(Items.APPLE);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("variant", variant);
        stack.setTagCompound(tag);
        return AEItemStack.fromItemStack(stack);
    }

    private static SpecialPlanExactInfo sample() {
        Map<IAEItemStack, HugeCount> stored = new LinkedHashMap<>();
        stored.put(key(Items.APPLE), HUGE);
        Map<IAEItemStack, HugeCount> pending = new LinkedHashMap<>();
        pending.put(key(Items.STICK), HUGE);
        Map<IAEItemStack, HugeCount> missing = new LinkedHashMap<>();
        missing.put(key(Items.GUNPOWDER), HUGE);
        Map<IAEItemStack, HugeCount> calls = new LinkedHashMap<>();
        calls.put(key(Items.STICK), HUGE);
        return new SpecialPlanExactInfo(stored, pending, missing, calls, false, false);
    }

    private static IAEItemStack key(Item item) {
        IAEItemStack stack = AEItemStack.fromItemStack(new ItemStack(item));
        return RecursiveCraftingHelper.canon(stack);
    }

    private static List<byte[]> split(byte[] payload, int count) {
        List<byte[]> chunks = new ArrayList<>(count);
        int size = (payload.length + count - 1) / count;
        for (int index = 0; index < count; index++) {
            int from = index * size;
            int to = Math.min(payload.length, from + size);
            byte[] chunk = new byte[to - from];
            System.arraycopy(payload, from, chunk, 0, chunk.length);
            chunks.add(chunk);
        }
        return chunks;
    }

    @Test
    public void codecRoundTripsSuperLongMapsAndFlags() {
        SpecialPlanExactInfo original = sample();
        byte[] payload = SpecialPlanExactCodec.encode(original);
        SpecialPlanExactInfo decoded = SpecialPlanExactCodec.decode(Unpooled.wrappedBuffer(payload));

        assertThat(decoded.bytesAvailable).isFalse();
        assertThat(decoded.storedTotal).isEqualTo(HUGE);
        assertThat(decoded.pendingTotal).isEqualTo(HUGE);
        assertThat(decoded.amountFor(key(Items.APPLE), SpecialPlanExactInfo.Kind.STORED)).isEqualTo(HUGE);
        assertThat(decoded.amountFor(AEItemStack.fromItemStack(new ItemStack(Items.APPLE, 7)),
                SpecialPlanExactInfo.Kind.STORED)).isEqualTo(HUGE);
        assertThat(decoded.amountFor(key(Items.STICK), SpecialPlanExactInfo.Kind.PENDING)).isEqualTo(HUGE);
        assertThat(decoded.callCountOf(key(Items.STICK))).isEqualTo(HUGE);
        assertThat(SpecialPlanExactCodec.decode(Unpooled.wrappedBuffer(payload)).stored).hasSize(1);
    }

    @Test
    public void assemblerIgnoresOtherPlanChunksAndRejectsOversize() {
        byte[] payload = SpecialPlanExactCodec.encode(sample());
        List<byte[]> chunks = split(payload, 3);
        SpecialPlanExactAssembler assembler = new SpecialPlanExactAssembler();

        assertThat(assembler.accept(7, 10L, 1, 3, chunks.get(1))).isNull();
        assertThat(assembler.accept(7, 10L, 0, 3, chunks.get(0))).isNull();
        assertThat(assembler.accept(7, 11L, 1, 3, chunks.get(1))).isNull();
        assertThat(assembler.accept(7, 10L, 1, 3, chunks.get(1))).isNull();
        SpecialPlanExactInfo completed = assembler.accept(7, 10L, 2, 3, chunks.get(2));

        assertThat(completed).isNotNull();
        assertThat(completed.storedTotal).isEqualTo(HUGE);
        assertThat(assembler.accept(7, 9L, 0, 1, payload)).isNull();
        assertThat(assembler.accept(7, 10L, 0, 1, payload)).isNull();
        assertThat(assembler.accept(7, 11L, 0, 1, payload)).isNotNull();
        assertThat(assembler.accept(7, 12L, 0, 1,
                new byte[SpecialPlanExactCodec.MAX_CHUNK_BYTES + 1])).isNull();
    }

    @Test
    public void assemblerRejectsDuplicateChunk() {
        byte[] payload = SpecialPlanExactCodec.encode(sample());
        List<byte[]> chunks = split(payload, 2);
        SpecialPlanExactAssembler assembler = new SpecialPlanExactAssembler();

        assertThat(assembler.accept(3, 5L, 0, 2, chunks.get(0))).isNull();
        assertThat(assembler.accept(3, 5L, 0, 2, chunks.get(0))).isNull();
        assertThat(assembler.accept(3, 5L, 1, 2, chunks.get(1))).isNotNull();
    }

    @Test
    public void codecPreservesExplicitSummaryWhenEntriesAreTruncated() {
        Map<IAEItemStack, HugeCount> stored = new LinkedHashMap<>();
        stored.put(key(Items.APPLE), HugeCount.of(1));
        SpecialPlanExactInfo info = new SpecialPlanExactInfo(stored, new LinkedHashMap<>(), new LinkedHashMap<>(),
                new LinkedHashMap<>(), HUGE, HUGE, HugeCount.ZERO, true, true);
        SpecialPlanExactInfo decoded = SpecialPlanExactCodec.decode(
                Unpooled.wrappedBuffer(SpecialPlanExactCodec.encode(info)));

        assertThat(decoded.truncated).isTrue();
        assertThat(decoded.stored).isEmpty();
        assertThat(decoded.storedTotal).isEqualTo(HUGE);
        assertThat(decoded.pendingTotal).isEqualTo(HUGE);
        assertThat(decoded.missingTotal).isEqualTo(HugeCount.ZERO);
    }

    @Test
    public void sumCanOverflowEvenWhenEveryEntryFitsNativeList() {
        Map<IAEItemStack, HugeCount> stored = new LinkedHashMap<>();
        stored.put(key(Items.APPLE), HugeCount.of(Long.MAX_VALUE));
        stored.put(key(Items.STICK), HugeCount.of(1));
        SpecialPlanExactInfo info = new SpecialPlanExactInfo(stored, new LinkedHashMap<>(), new LinkedHashMap<>(),
                new LinkedHashMap<>(), true, false);
        assertThat(info.requiresTransfer()).isTrue();
        SpecialPlanExactInfo decoded = SpecialPlanExactCodec.decode(Unpooled.wrappedBuffer(SpecialPlanExactCodec.encode(info)));
        assertThat(decoded.storedTotal).isEqualTo(HUGE);
        assertThat(decoded.stored).isEmpty();
        assertThat(decoded.truncated).isFalse();
    }

    @Test
    public void earlyTotalsSurviveBrokenFragmentsAndRetireWithWindow() {
        HugeCount huge = HugeCount.of(BigInteger.TEN.pow(30));
        PacketCraftPlanTotals totals = new PacketCraftPlanTotals(7, 42L, huge, huge.multiply(8));
        SpecialPlanClientCache.clear();
        try {
            SpecialPlanClientCache.acceptTotals(totals);
            SpecialPlanClientCache.acceptExact(new PacketSpecialPlanExact(7, 42L, 0, 1, new byte[] { -1 }));
            assertThat(SpecialPlanClientCache.totals()).isNull();
            Object screen = new Object();
            SpecialPlanClientCache.beginWindow(screen, 0);
            SpecialPlanClientCache.beginWindow(screen, 7);
            assertThat(SpecialPlanClientCache.totals()).isSameAs(totals);
            assertThat(SpecialPlanClientCache.exactInfo()).isNull();
            SpecialPlanClientCache.closeWindow();
            SpecialPlanClientCache.acceptTotals(totals);
            SpecialPlanClientCache.beginWindow(new Object(), 7);
            assertThat(SpecialPlanClientCache.totals()).isNull();
        } finally {
            SpecialPlanClientCache.clear();
        }
    }

    @Test
    public void earlyFragmentsAndTotalsBindOnlyToTheirWindowAndPlan() {
        HugeCount huge = HugeCount.of(BigInteger.TEN.pow(30));
        PacketCraftPlanTotals totals = new PacketCraftPlanTotals(7, 42L, huge, huge.multiply(8));
        SpecialPlanExactInfo view = new SpecialPlanExactInfo(Collections.emptyMap(), Collections.emptyMap(),
                Collections.emptyMap(), Collections.emptyMap(), false, false);
        SpecialPlanClientCache.clear();
        try {
            SpecialPlanClientCache.acceptTotals(totals);
            for (PacketSpecialPlanExact packet : PacketSpecialPlanExact.split(7, 42L, SpecialPlanExactCodec.encode(view))) {
                SpecialPlanClientCache.acceptExact(packet);
            }
            assertThat(SpecialPlanClientCache.exactInfo()).isNull();
            SpecialPlanClientCache.beginWindow(new Object(), 7);
            assertThat(SpecialPlanClientCache.exactInfo()).isNotNull();
            assertThat(SpecialPlanClientCache.totals()).isSameAs(totals);
            SpecialPlanClientCache.acceptTotals(new PacketCraftPlanTotals(7, 43L, huge, huge));
            SpecialPlanClientCache.acceptTotals(totals);
            assertThat(SpecialPlanClientCache.exactInfo()).isNull();
            assertThat(SpecialPlanClientCache.totals().bytes()).isEqualTo(huge);
        } finally {
            SpecialPlanClientCache.clear();
        }
    }

    @Test
    public void unstartedCycleDoesNotImplyOverflowBeforeOrAfterGuiSync() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack a = SimulationEnv.item(Items.STICK);
        IAEItemStack b = SimulationEnv.item(Items.IRON_INGOT);
        env.addPattern(new ProcessingPatternBuilder(SimulationEnv.mult(b, 2)).addPreciseInput(1, a).build());
        env.addPattern(new ProcessingPatternBuilder(a).addPreciseInput(1, b).build());
        ImCraftingJob job = (ImCraftingJob) env.runIm(a);
        assertThat(job.isSimulation()).isTrue();
        assertThat(job.resolvedPlan()).isNull();
        assertThat(job.unresolvedUnits()).isPositive();
        assertThat(job.unresolvedReasonForTest()).contains("调度", "剩余=", "需要=1", "可用=0", "输入=minecraft:");
        SpecialPlanExactInfo info = SpecialPlanExactInfo.compute(job);
        assertThat(info.pendingTotal.exceedsLong()).isFalse();
        assertThat(info.pendingTotal.isZero()).isFalse();
        try {
            SpecialPlanClientCache.beginWindow(new Object(), 7);
            for (PacketSpecialPlanExact packet : PacketSpecialPlanExact.split(7, 42L, SpecialPlanExactCodec.encode(info))) {
                SpecialPlanClientCache.acceptExact(packet);
            }
            assertThat(SpecialPlanTooltip.byteWarningKey(0)).isEqualTo("gui.ae2enhanced.plan.exact.bytes_unavailable");
            assertThat(SpecialPlanTooltip.byteWarningKey(job.unresolvedUnits())).isEqualTo("gui.ae2enhanced.plan.exact.unresolved");
            SpecialPlanClientCache.closeWindow();
            assertThat(SpecialPlanTooltip.byteWarningKey(0)).isNull();
        } finally {
            SpecialPlanClientCache.clear();
        }
    }

    @Test
    public void overflowJobKeepsDistinctTaggedOutputsThroughWindowDelivery() {
        SimulationEnv env = new SimulationEnv();
        IAEItemStack root = SimulationEnv.item(Items.STICK);
        IAEItemStack raw = SimulationEnv.item(Items.IRON_INGOT);
        IAEItemStack a = tagged("first");
        IAEItemStack b = tagged("second");
        env.addPattern(new ProcessingPatternBuilder(root, SimulationEnv.mult(a, 2), SimulationEnv.mult(b, 3))
                .addPreciseInput(2, raw).build());
        env.addStoredItem(raw);
        SpecialPlanExactInfo info = SpecialPlanExactInfo.compute(env.runIm(SimulationEnv.mult(root, Long.MAX_VALUE)));
        BigInteger n = BigInteger.valueOf(Long.MAX_VALUE);
        byte[] payload = SpecialPlanExactCodec.encode(info);
        Object screen = new Object();
        try {
            SpecialPlanClientCache.beginWindow(screen, 7);
            for (PacketSpecialPlanExact packet : PacketSpecialPlanExact.split(8, 23L, payload)) {
                SpecialPlanClientCache.acceptExact(packet);
            }
            assertThat(SpecialPlanClientCache.exactInfo()).isNull();
            for (PacketSpecialPlanExact packet : PacketSpecialPlanExact.split(7, 24L, payload)) {
                SpecialPlanClientCache.acceptExact(packet);
            }
            SpecialPlanClientCache.beginWindow(screen, 7);
            SpecialPlanExactInfo view = SpecialPlanClientCache.exactInfo();
            assertThat(view).isNotNull();
            assertThat(view.bytesAvailable).isFalse();
            HugeCount bytes = HugeCount.of(n.shiftLeft(3).add(BigInteger.ONE));
            SpecialPlanClientCache.acceptTotals(new PacketCraftPlanTotals(7, 23L, HugeCount.of(n), bytes));
            assertThat(SpecialPlanClientCache.totals()).isNull();
            SpecialPlanClientCache.acceptTotals(new PacketCraftPlanTotals(7, 24L, HugeCount.of(n), bytes));
            assertThat(SpecialPlanClientCache.totals().bytes()).isEqualTo(bytes);
            assertThat(SpecialPlanTooltip.byteWarningKey(0)).isNull();
            assertThat(view.pendingTotal.toBigInteger()).isEqualTo(n.multiply(BigInteger.valueOf(6)));
            assertThat(view.missingTotal.toBigInteger()).isEqualTo(n.shiftLeft(1).subtract(BigInteger.ONE));
            assertThat(view.amountFor(a, SpecialPlanExactInfo.Kind.PENDING).toBigInteger()).isEqualTo(n.shiftLeft(1));
            assertThat(view.amountFor(b, SpecialPlanExactInfo.Kind.PENDING).toBigInteger())
                    .isEqualTo(n.multiply(BigInteger.valueOf(3)));
            SpecialPlanClientCache.beginWindow(new Object(), 7);
            assertThat(SpecialPlanClientCache.totals()).isNull();
            assertThat(SpecialPlanClientCache.exactInfo()).isNull();
        } finally {
            SpecialPlanClientCache.clear();
        }
    }

    @Test
    public void packetRoundTripsHeaderAndPayload() {
        byte[] payload = SpecialPlanExactCodec.encode(sample());
        PacketSpecialPlanExact original = new PacketSpecialPlanExact(7, 42L, 0, 1, payload);
        assertThat(PacketSpecialPlanExact.split(7, 42L, payload)).hasSize(1);
        ByteBuf buffer = Unpooled.buffer();
        try {
            original.toBytes(buffer);
            PacketSpecialPlanExact decoded = new PacketSpecialPlanExact();
            decoded.fromBytes(buffer);
            assertThat(buffer.isReadable()).isFalse();
            assertThat(decoded.getWindowId()).isEqualTo(7);
            assertThat(decoded.getPlanId()).isEqualTo(42L);
            assertThat(decoded.getChunkIndex()).isEqualTo(0);
            assertThat(decoded.getChunkCount()).isEqualTo(1);
            assertThat(decoded.getPayload()).containsExactly(payload);
        } finally {
            buffer.release();
        }
    }
}

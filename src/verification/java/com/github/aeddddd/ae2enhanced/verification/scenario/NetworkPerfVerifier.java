package com.github.aeddddd.ae2enhanced.verification.scenario;

import com.github.aeddddd.ae2enhanced.network.packet.PacketOmniCraftingUpdate;
import com.github.aeddddd.ae2enhanced.network.packet.PacketOmniUpdateNotify;
import com.github.aeddddd.ae2enhanced.network.packet.PacketSetSlotAmount;
import com.github.aeddddd.ae2enhanced.network.packet.PacketToggleMagnet;
import com.github.aeddddd.ae2enhanced.tile.packet.PacketChunkPowerNodeSync;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * T5 network 编解码基准：对协议目录中代表性的控制包做 {@code toBytes}/{@code fromBytes}
 * 往返，测量编码和解码的每包微秒耗时，并校验解码消耗的字节数与编码写出的一致。
 *
 * <p>只测协议编解码本身，不启动网络连接、不触发 handler；因此可以在任意服务端场景中运行。</p>
 */
public final class NetworkPerfVerifier extends AbstractPerfVerifier {
    public static final String VERIFIER_ID = "network-perf";

    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedperf");
    private static final int BUFFER_SIZE = 4096;

    private IMessage[] templates = new IMessage[0];
    private IMessage[] decoded = new IMessage[0];
    private long[] encodeNanos = new long[0];
    private long[] decodeNanos = new long[0];
    private int encodeCount;
    private int decodeCount;
    private long encodedBytes;
    private long decodedBytes;

    public NetworkPerfVerifier(String mode, WorldServer world, Path workspace) {
        super(VERIFIER_ID, "core.network", world, workspace, mode);
    }

    @Override
    protected void onStart() {
        templates = createSamples();
        decoded = createSamples();
        int measured = samples * iterations * templates.length;
        encodeNanos = new long[measured];
        decodeNanos = new long[measured];
    }

    @Override
    protected String logTag() {
        return "NETWORK_PERF";
    }

    @Override
    protected String resultPrefix() {
        return "network";
    }

    @Override
    protected void warmupOnce() {
        roundTrip();
    }

    @Override
    protected void measureSample(int index) {
        roundTrip();
    }

    private void roundTrip() {
        ByteBuf buffer = Unpooled.buffer(BUFFER_SIZE);
        try {
            for (int i = 0; i < templates.length; i++) {
                checkDeadline();
                buffer.clear();
                long encodeStart = System.nanoTime();
                templates[i].toBytes(buffer);
                encodeNanos[encodeCount++] = System.nanoTime() - encodeStart;
                int written = buffer.readableBytes();
                IMessage target = decoded[i];
                long decodeStart = System.nanoTime();
                target.fromBytes(buffer);
                decodeNanos[decodeCount++] = System.nanoTime() - decodeStart;
                int remaining = buffer.readableBytes();
                if (remaining != 0) {
                    throw new IllegalStateException(target.getClass().getSimpleName()
                            + " left " + remaining + " unread bytes");
                }
                encodedBytes += written;
                decodedBytes += written;
            }
        } finally {
            buffer.release();
        }
    }

    @Override
    protected void finishMeasurements() {
        double encodeP50 = percentileUs(encodeNanos, encodeCount, 0.50);
        double encodeP95 = percentileUs(encodeNanos, encodeCount, 0.95);
        double encodeP99 = percentileUs(encodeNanos, encodeCount, 0.99);
        double encodeMax = percentileUs(encodeNanos, encodeCount, 1.0);
        double decodeP50 = percentileUs(decodeNanos, decodeCount, 0.50);
        double decodeP95 = percentileUs(decodeNanos, decodeCount, 0.95);
        double decodeP99 = percentileUs(decodeNanos, decodeCount, 0.99);
        double decodeMax = percentileUs(decodeNanos, decodeCount, 1.0);

        List<Map<String, Object>> perfAssertions = new ArrayList<>();
        addBudgetedAssertion(perfAssertions, "perf.network.encode.p95Us", encodeP95);
        addBudgetedAssertion(perfAssertions, "perf.network.decode.p95Us", decodeP95);
        addRecordedAssertion(perfAssertions, "perf.network.encode.p99Us", encodeP99);
        addRecordedAssertion(perfAssertions, "perf.network.decode.p99Us", decodeP99);
        addAllocAssertion(perfAssertions);
        addIntegrityAssertion(perfAssertions);

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("p50Ms", encodeP50 / 1000.0);
        metrics.put("p95Ms", encodeP95 / 1000.0);
        metrics.put("p99Ms", encodeP99 / 1000.0);
        metrics.put("maxMs", encodeMax / 1000.0);
        metrics.put("allocBytes", allocBytes);
        metrics.put("encode.p50Us", encodeP50);
        metrics.put("encode.p95Us", encodeP95);
        metrics.put("encode.p99Us", encodeP99);
        metrics.put("encode.maxUs", encodeMax);
        metrics.put("encode.count", encodeCount);
        metrics.put("decode.p50Us", decodeP50);
        metrics.put("decode.p95Us", decodeP95);
        metrics.put("decode.p99Us", decodeP99);
        metrics.put("decode.maxUs", decodeMax);
        metrics.put("decode.count", decodeCount);
        metrics.put("throughputPerSec", throughput(encodeNanos, encodeCount));
        metrics.put("packetsPerBatch", templates.length);
        metrics.put("bytesPerPacket", templates.length == 0 ? 0 : encodedBytes / Math.max(1, encodeCount));

        Map<String, Object> operations = new LinkedHashMap<>();
        operations.put("encode", operation(encodeP50, encodeP95, encodeP99, encodeMax, encodeCount));
        operations.put("decode", operation(decodeP50, decodeP95, decodeP99, decodeMax, decodeCount));

        Map<String, Object> budget = new LinkedHashMap<>();
        if (budgetP95Us > 0.0) {
            budget.put("p95Ms", budgetP95Us / 1000.0);
        }

        Map<String, Object> perf = basePerf();
        perf.put("metrics", metrics);
        perf.put("operations", operations);
        perf.put("budget", budget);
        perf.put("assertions", perfAssertions);
        publishPerf(perf);

        LOGGER.info("NETWORK_PERF_DONE encodeP95Us={} decodeP95Us={} allocBytes={} passed={}",
                encodeP95, decodeP95, allocBytes, isPassed());
    }

    private void addIntegrityAssertion(List<Map<String, Object>> perfAssertions) {
        boolean ok = encodedBytes == decodedBytes;
        String expectedText = Long.toString(encodedBytes);
        String actualText = Long.toString(decodedBytes);
        assertions.add(ok
                ? AssertionResult.pass(OP, "perf.network.integrity: decoded bytes match encoded bytes",
                        expectedText, actualText)
                : AssertionResult.fail(OP, "perf.network.integrity: decoded bytes diverged from encoded bytes",
                        expectedText, actualText));
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", "perf.network.integrity");
        entry.put("status", ok ? ScenarioStatus.PASS.name() : ScenarioStatus.FAIL.name());
        entry.put("value", actualText);
        entry.put("expected", expectedText);
        perfAssertions.add(entry);
    }

    private static IMessage[] createSamples() {
        List<IMessage> samples = new ArrayList<>();
        samples.add(new PacketToggleMagnet());
        samples.add(new PacketOmniUpdateNotify());
        samples.add(new PacketSetSlotAmount(1, 7, 4096));
        samples.add(new PacketOmniCraftingUpdate(new ArrayList<>()));
        List<PacketChunkPowerNodeSync.TargetInfo> targets = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            targets.add(new PacketChunkPowerNodeSync.TargetInfo(
                    new BlockPos(i * 16, 64, i * 16), ItemStack.EMPTY, "tile.ae2enhanced.test", false, i * 64L));
        }
        samples.add(new PacketChunkPowerNodeSync(new BlockPos(16, 64, 16), true, true, 4096L, targets));
        return samples.toArray(new IMessage[0]);
    }
}

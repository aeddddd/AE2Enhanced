package com.github.aeddddd.ae2enhanced.verification.scenario;

import com.github.aeddddd.ae2enhanced.dimension.FloorDefinition;
import com.github.aeddddd.ae2enhanced.dimension.PersonalDimFloorLayout;
import com.github.aeddddd.ae2enhanced.dimension.PrivateDimensionInfo;
import com.github.aeddddd.ae2enhanced.dimension.PrivateDimensionTeamInfo;
import com.github.aeddddd.ae2enhanced.network.PacketCatalog;
import com.github.aeddddd.ae2enhanced.network.PacketDescriptor;
import com.github.aeddddd.ae2enhanced.network.packet.PacketAssemblyAction;
import com.github.aeddddd.ae2enhanced.network.packet.PacketAssemblyWindow;
import com.github.aeddddd.ae2enhanced.network.packet.PacketCraftingResourceSync;
import com.github.aeddddd.ae2enhanced.network.packet.PacketGuideSync;
import com.github.aeddddd.ae2enhanced.network.packet.PacketHugeStockSnapshot;
import com.github.aeddddd.ae2enhanced.network.packet.PacketOmniPageRequestV2;
import com.github.aeddddd.ae2enhanced.network.packet.PacketOmniPageResultV2;
import com.github.aeddddd.ae2enhanced.network.packet.PacketPersonalDimensionFloorAction;
import com.github.aeddddd.ae2enhanced.network.packet.PacketPersonalDimensionFloorSync;
import com.github.aeddddd.ae2enhanced.network.packet.PacketPersonalDimensionLayoutAction;
import com.github.aeddddd.ae2enhanced.network.packet.PacketPersonalDimensionLayoutSync;
import com.github.aeddddd.ae2enhanced.network.packet.PacketPrivateDimensionInfo;
import com.github.aeddddd.ae2enhanced.network.packet.PacketPrivateDimensionTeamInfo;
import com.github.aeddddd.ae2enhanced.network.packet.PacketTerminalHugeRequest;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.relauncher.Side;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.BufferedReader;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * T2 core.network 语义场景：只校验登记目录、无参构造、handler 契约和编解码往返，
 * 不建立任何网络连接。
 *
 * <p>69 个 discriminator 使用冻结的 {@code packet-wire-v1.tsv} 字节做真实解码→重编码→再解码；
 * 解码后没有剩余可读字节，并覆盖 {@link PacketCatalog} 的全部 descriptor。</p>
 */
public final class NetworkProtocolVerifier implements ScenarioVerifier {
    public static final String VERIFIER_ID = "network-protocol";
    public static final String CONDITION_COMPLETE = "complete";

    private static final String OP = "run_verifier";
    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedscenario");

    private final WorldServer world;
    private final Path workspace;
    private final List<AssertionResult> assertions = new ArrayList<>();

    private boolean started;
    private boolean done;
    private boolean passed = true;

    public NetworkProtocolVerifier(String mode, WorldServer world, Path workspace) {
        this.world = world;
        this.workspace = workspace;
    }

    @Override
    public synchronized void start() {
        if (started) {
            throw new IllegalStateException(VERIFIER_ID + " verifier already started");
        }
        started = true;
        try {
            verifyCatalog();
        } catch (Throwable throwable) {
            fail("network.failure", "network protocol checks aborted",
                    throwable.getClass().getName(), describe(throwable));
        }
        done = true;
        for (AssertionResult assertion : assertions) {
            if (assertion.status != ScenarioStatus.PASS) {
                passed = false;
            }
        }
        check(passed, "network.complete", "network protocol checks completed",
                "all assertions passed", "passed=" + passed + " assertions=" + assertions.size());
        passed = true;
        for (AssertionResult assertion : assertions) {
            if (assertion.status != ScenarioStatus.PASS) {
                passed = false;
            }
        }
        LOGGER.info("NETWORK_PROTOCOL_DONE passed={} assertions={}", passed, assertions.size());
    }

    @Override
    public synchronized void tick() {
    }

    @Override
    public synchronized boolean isDone() {
        return done;
    }

    @Override
    public synchronized boolean isPassed() {
        return passed;
    }

    @Override
    public synchronized boolean condition(String name) {
        if (!CONDITION_COMPLETE.equals(name)) {
            throw new IllegalArgumentException("unknown " + VERIFIER_ID + " condition: " + name);
        }
        return done;
    }

    @Override
    public synchronized List<AssertionResult> assertions() {
        return Collections.unmodifiableList(new ArrayList<>(assertions));
    }

    private void verifyCatalog() throws IOException {
        Path root = findProjectRoot();
        if (root == null) {
            fail("network.golden", "project root with protocol goldens was not found",
                    "gradle.properties + src/test/resources/protocol", "root=<not found>");
            return;
        }
        GoldenTable table = GoldenTable.read(
                root.resolve("src/test/resources/protocol/protocol-v1.tsv"));
        WireGolden wire = WireGolden.read(
                root.resolve("src/test/resources/protocol/packet-wire-v1.tsv"));

        List<PacketDescriptor> descriptors = PacketCatalog.descriptors();
        Map<Integer, String> actual = new LinkedHashMap<>();
        List<String> duplicateIds = new ArrayList<>();
        for (PacketDescriptor descriptor : descriptors) {
            int id = descriptor.discriminator();
            String value = (descriptor.receivingSideForTest() == Side.SERVER ? "C2S" : "S2C")
                    + ":" + descriptor.packetTypeForTest().getSimpleName();
            String previous = actual.put(id, value);
            if (previous != null) {
                duplicateIds.add(Integer.toString(id));
            }
        }
        List<String> mismatches = new ArrayList<>();
        for (Map.Entry<Integer, GoldenEntry> entry : table.entries.entrySet()) {
            String expected = entry.getValue().direction + ":" + entry.getValue().packetClass;
            String observed = actual.get(entry.getKey());
            if (!expected.equals(observed)) {
                mismatches.add(entry.getKey() + " expected=" + expected + " actual=" + observed);
            }
        }
        for (Integer id : actual.keySet()) {
            if (!table.entries.containsKey(id)) {
                mismatches.add(id + " unexpected=" + actual.get(id));
            }
        }
        check(duplicateIds.isEmpty() && mismatches.isEmpty()
                        && actual.size() == table.entries.size()
                        && PacketCatalog.NEXT_DISCRIMINATOR == table.next
                        && !table.entries.containsKey(12)
                        && !table.entries.containsKey(13)
                        && !table.entries.containsKey(14)
                        && !table.entries.containsKey(21)
                        && !table.entries.containsKey(23)
                        && !table.entries.containsKey(26)
                        && !table.entries.containsKey(47)
                        && !table.entries.containsKey(51)
                        && !table.entries.containsKey(72),
                "network.golden",
                "catalog exactly matches the frozen protocol golden",
                "entries=" + table.entries.size() + " next=" + table.next + " holes=12,13,14,21,23,26,47,51,72",
                duplicateIds.isEmpty() && mismatches.isEmpty()
                        ? "entries=" + actual.size() + " next=" + PacketCatalog.NEXT_DISCRIMINATOR
                                + " holes=12,13,14,21,23,26,47,51,72"
                        : "duplicates=" + duplicateIds + " mismatches=" + mismatches);

        List<String> instantiationFailures = new ArrayList<>();
        for (PacketDescriptor descriptor : descriptors) {
            try {
                descriptor.packetTypeForTest().newInstance();
            } catch (ReflectiveOperationException exception) {
                instantiationFailures.add(descriptor.discriminator() + ":"
                        + descriptor.packetTypeForTest().getSimpleName() + " " + describe(exception));
            }
        }
        check(instantiationFailures.isEmpty(), "network.constructors",
                "every catalog packet has a usable no-arg constructor",
                "failures=0", "failures=" + (instantiationFailures.isEmpty()
                        ? "0" : instantiationFailures.toString()));

        List<String> handlerFailures = new ArrayList<>();
        for (PacketDescriptor descriptor : descriptors) {
            Class<?> handler = handlerType(descriptor);
            if (handler == null) {
                handlerFailures.add(descriptor.discriminator() + ":null");
                continue;
            }
            if (!IMessageHandler.class.isAssignableFrom(handler)) {
                handlerFailures.add(descriptor.discriminator() + ":" + handler.getName()
                        + " is not IMessageHandler");
                continue;
            }
            try {
                handler.newInstance();
            } catch (ReflectiveOperationException exception) {
                handlerFailures.add(descriptor.discriminator() + ":" + handler.getName()
                        + " cannot be instantiated: " + describe(exception));
            }
        }
        check(handlerFailures.isEmpty(), "network.handlers",
                "every catalog handler is loadable, instantiable and implements IMessageHandler",
                "failures=0", "failures=" + (handlerFailures.isEmpty()
                        ? "0" : handlerFailures.toString()));

        int goldenRoundTrips = 0;
        List<String> roundTripFailures = new ArrayList<>();
        for (Map.Entry<Integer, GoldenEntry> entry : table.entries.entrySet()) {
            Integer id = entry.getKey();
            PacketDescriptor descriptor = descriptor(descriptors, id);
            if (descriptor == null) {
                roundTripFailures.add(id + ":descriptor missing");
                continue;
            }
            GoldenBytes golden = wire.bytes.get(id);
            if (golden == null) {
                continue;
            }
            Class<? extends IMessage> type = descriptor.packetTypeForTest();
            try {
                IMessage decoded = decode(type, golden.bytes);
                byte[] reencoded = encode(decoded);
                if (!golden.packetClass.equals(type.getSimpleName()) || !golden.packetClass.equals(
                        descriptor.packetTypeForTest().getSimpleName())) {
                    roundTripFailures.add(id + ":wire golden class mismatch");
                    continue;
                }
                decode(type, reencoded);
                goldenRoundTrips++;
            } catch (Throwable throwable) {
                roundTripFailures.add(id + ":" + type.getSimpleName() + " " + describe(throwable));
            }
        }

        int supplementalRoundTrips = 0;
        Set<Integer> supplementalIds = new HashSet<>();
        for (PacketDescriptor descriptor : descriptors) {
            int id = descriptor.discriminator();
            if (wire.bytes.containsKey(id)) {
                continue;
            }
            supplementalIds.add(id);
            Class<? extends IMessage> type = descriptor.packetTypeForTest();
            try {
                IMessage sample = supplementalSample(id, type);
                if (sample == null) {
                    roundTripFailures.add(id + ":" + type.getSimpleName() + " no deterministic sample");
                    continue;
                }
                byte[] encoded = encode(sample);
                IMessage decoded = decode(type, encoded);
                if (!Arrays.equals(encoded, encode(decoded))) {
                    roundTripFailures.add(id + ":" + type.getSimpleName() + " re-encode diverged");
                    continue;
                }
                supplementalRoundTrips++;
            } catch (Throwable throwable) {
                roundTripFailures.add(id + ":" + type.getSimpleName() + " " + describe(throwable));
            }
        }

        int covered = goldenRoundTrips + supplementalRoundTrips;
        check(roundTripFailures.isEmpty() && covered == descriptors.size()
                        && goldenRoundTrips == wire.bytes.size(),
                "network.roundtrip",
                "every catalog packet survives a byte-complete encode/decode round-trip",
                "descriptors=" + descriptors.size() + " wireGolden=" + wire.bytes.size()
                        + " supplemental=" + supplementalIds.size(),
                "covered=" + covered + " wireGolden=" + goldenRoundTrips
                        + " supplemental=" + supplementalRoundTrips
                        + (roundTripFailures.isEmpty() ? "" : " failures=" + roundTripFailures));

        check(supplementalIds.size() == table.entries.size() - wire.bytes.size(),
                "network.supplemental",
                "supplemental samples cover exactly the descriptors without a wire golden",
                "supplemental=" + (table.entries.size() - wire.bytes.size()),
                "supplemental=" + supplementalIds.size() + " ids=" + supplementalIds);
    }

    private static PacketDescriptor descriptor(List<PacketDescriptor> descriptors, int id) {
        for (PacketDescriptor descriptor : descriptors) {
            if (descriptor.discriminator() == id) {
                return descriptor;
            }
        }
        return null;
    }

    private static IMessage supplementalSample(int id, Class<? extends IMessage> type) throws Exception {
        switch (id) {
            case 61:
                return new PacketOmniPageRequestV2(1L, 2L, 3L, "query", (byte) 0, (byte) 0,
                        (byte) 0, (byte) 0, 0, 45, Collections.emptyList());
            case 62:
                return new PacketOmniPageResultV2(1L, 2L, 3L, 0, 0, Collections.emptyList());
            case 64:
                return new PacketGuideSync(1L, 4, 0, 1, new byte[] { 1, 2, 3, 4 });
            case 65:
                return new PacketPrivateDimensionInfo(PrivateDimensionInfo.empty());
            case 66:
                return new PacketPersonalDimensionFloorSync(new FloorDefinition(), 2);
            case 67:
                return new PacketPersonalDimensionFloorAction(new FloorDefinition(), true);
            case 68:
                return new PacketPersonalDimensionLayoutSync(new PersonalDimFloorLayout());
            case 69:
                return new PacketPersonalDimensionLayoutAction(new PersonalDimFloorLayout(), true);
            case 70:
                return new PacketCraftingResourceSync(1L, 2L, Collections.emptyList());
            case 71:
                return new PacketTerminalHugeRequest(1, 2);
            case 73:
                return new PacketAssemblyAction(BlockPos.ORIGIN, PacketAssemblyAction.SCROLL, 5, "query");
            case 74:
                return new PacketAssemblyWindow(3, "ok");
            case 76:
                return new PacketHugeStockSnapshot(1, 2, false, Collections.emptyList());
            case 77:
                return new PacketPrivateDimensionTeamInfo(PrivateDimensionTeamInfo.empty());
            default:
                return null;
        }
    }

    private static byte[] encode(IMessage message) {
        ByteBuf buffer = Unpooled.buffer(4096);
        try {
            message.toBytes(buffer);
            byte[] bytes = new byte[buffer.readableBytes()];
            buffer.readBytes(bytes);
            return bytes;
        } finally {
            buffer.release();
        }
    }

    private static IMessage decode(Class<? extends IMessage> type, byte[] bytes) throws Exception {
        ByteBuf buffer = Unpooled.wrappedBuffer(bytes);
        try {
            IMessage message = type.newInstance();
            message.fromBytes(buffer);
            if (buffer.isReadable()) {
                throw new IllegalStateException(type.getSimpleName() + " left "
                        + buffer.readableBytes() + " unread bytes of " + bytes.length);
            }
            return message;
        } finally {
            buffer.release();
        }
    }

    private void check(boolean condition, String prefix, String description, String expected, String actual) {
        String message = prefix + ": " + description;
        assertions.add(condition
                ? AssertionResult.pass(OP, message, expected, actual)
                : AssertionResult.fail(OP, message, expected, actual));
        if (!condition) {
            passed = false;
        }
    }

    private void fail(String prefix, String description, String expected, String actual) {
        assertions.add(AssertionResult.fail(OP, prefix + ": " + description, expected, actual));
        passed = false;
    }

    private static Class<?> handlerType(PacketDescriptor descriptor) {
        try {
            Field field = PacketDescriptor.class.getDeclaredField("handlerType");
            field.setAccessible(true);
            return (Class<?>) field.get(descriptor);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("PacketDescriptor.handlerType is not readable", exception);
        }
    }

    private Path findProjectRoot() {
        Path current = workspace == null
                ? Paths.get("").toAbsolutePath()
                : workspace.toAbsolutePath();
        for (int depth = 0; depth < 8 && current != null; depth++) {
            if (Files.isRegularFile(current.resolve("gradle.properties"))
                    && Files.isRegularFile(current.resolve(
                    "src/test/resources/protocol/protocol-v1.tsv"))) {
                return current;
            }
            current = current.getParent();
        }
        return null;
    }

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getName() + (message == null ? "" : ": " + message);
    }

    private static final class GoldenEntry {
        private final String direction;
        private final String packetClass;

        private GoldenEntry(String direction, String packetClass) {
            this.direction = direction;
            this.packetClass = packetClass;
        }
    }

    private static final class GoldenTable {
        private final Map<Integer, GoldenEntry> entries;
        private final int next;

        private GoldenTable(Map<Integer, GoldenEntry> entries, int next) {
            this.entries = entries;
            this.next = next;
        }

        private static GoldenTable read(Path file) throws IOException {
            if (!Files.isRegularFile(file)) {
                throw new IOException("protocol golden is missing: " + file);
            }
            Map<Integer, GoldenEntry> entries = new LinkedHashMap<>();
            int next = -1;
            try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("# next=")) {
                        next = Integer.parseInt(line.substring(7).trim());
                    }
                    if (line.isEmpty() || line.startsWith("#") || line.startsWith("id\t")) {
                        continue;
                    }
                    String[] columns = line.split("\t", -1);
                    if (columns.length != 4) {
                        throw new IOException("invalid protocol golden line: " + line);
                    }
                    entries.put(Integer.parseInt(columns[0]),
                            new GoldenEntry(columns[1], columns[2]));
                }
            }
            return new GoldenTable(entries, next);
        }
    }

    private static final class GoldenBytes {
        private final String packetClass;
        private final byte[] bytes;

        private GoldenBytes(String packetClass, byte[] bytes) {
            this.packetClass = packetClass;
            this.bytes = bytes;
        }
    }

    private static final class WireGolden {
        private final Map<Integer, GoldenBytes> bytes;

        private WireGolden(Map<Integer, GoldenBytes> bytes) {
            this.bytes = bytes;
        }

        private static WireGolden read(Path file) throws IOException {
            if (!Files.isRegularFile(file)) {
                throw new IOException("packet wire golden is missing: " + file);
            }
            Map<Integer, GoldenBytes> result = new LinkedHashMap<>();
            try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty() || line.startsWith("#") || line.startsWith("id\t")) {
                        continue;
                    }
                    String[] columns = line.split("\t", -1);
                    if (columns.length != 3) {
                        throw new IOException("invalid packet wire golden line: " + line);
                    }
                    byte[] bytes = "-".equals(columns[2]) ? new byte[0] : parseHex(columns[2]);
                    result.put(Integer.parseInt(columns[0]), new GoldenBytes(columns[1], bytes));
                }
            }
            return new WireGolden(result);
        }

        private static byte[] parseHex(String hex) throws IOException {
            if ((hex.length() & 1) != 0) {
                throw new IOException("packet wire golden hex is not byte aligned: " + hex);
            }
            byte[] bytes = new byte[hex.length() / 2];
            for (int i = 0; i < bytes.length; i++) {
                try {
                    bytes[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
                } catch (NumberFormatException exception) {
                    throw new IOException("invalid packet wire golden hex: " + hex, exception);
                }
            }
            return bytes;
        }
    }
}

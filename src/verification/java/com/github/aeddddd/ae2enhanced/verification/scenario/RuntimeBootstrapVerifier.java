package com.github.aeddddd.ae2enhanced.verification.scenario;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.block.BlockRegistry;
import com.github.aeddddd.ae2enhanced.config.BootConfig;
import com.github.aeddddd.ae2enhanced.crafting.smartpattern.SmartPatternData;
import com.github.aeddddd.ae2enhanced.crafting.smartpattern.SmartPatternRepository;
import com.github.aeddddd.ae2enhanced.item.ItemRegistry;
import com.github.aeddddd.ae2enhanced.network.PacketCatalog;
import com.github.aeddddd.ae2enhanced.network.PacketDescriptor;
import com.github.aeddddd.ae2enhanced.registry.content.ContentDefinition;
import com.github.aeddddd.ae2enhanced.runtime.RuntimeScopes;
import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * T2 core.runtime-config 语义场景：核对构建期注入的版本、协议目录的基本不变量、
 * Forge 注册表与 {@link ContentDefinition} 声明的一致性，以及冻结的 boot 快照和
 * 智能样板仓储的读写语义。
 */
public final class RuntimeBootstrapVerifier implements ScenarioVerifier {
    public static final String VERIFIER_ID = "runtime-bootstrap";
    public static final String CONDITION_COMPLETE = "complete";

    private static final String OP = "run_verifier";
    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedscenario");

    private final WorldServer world;
    private final Path workspace;
    private final List<AssertionResult> assertions = new ArrayList<>();

    private boolean started;
    private boolean done;
    private boolean passed = true;

    public RuntimeBootstrapVerifier(String mode, WorldServer world, Path workspace) {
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
            verifyVersion();
            verifyPacketCatalog();
            verifyRegistries();
            verifyContentOwnership();
            verifySmartPatternRepository();
            verifyBootConfig();
        } catch (Throwable throwable) {
            fail("runtime.failure", "runtime bootstrap checks aborted", throwable.getClass().getName(),
                    describe(throwable));
        }
        done = true;
        for (AssertionResult assertion : assertions) {
            if (assertion.status != ScenarioStatus.PASS) {
                passed = false;
            }
        }
        check(passed, "runtime.complete", "runtime bootstrap checks completed",
                "all assertions passed", "passed=" + passed + " assertions=" + assertions.size());
        passed = true;
        for (AssertionResult assertion : assertions) {
            if (assertion.status != ScenarioStatus.PASS) {
                passed = false;
            }
        }
        LOGGER.info("RUNTIME_BOOTSTRAP_DONE passed={} assertions={}", passed, assertions.size());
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

    private void verifyVersion() {
        Path root = findProjectRoot();
        String gradleVersion = root == null ? null : readGradleVersion(root.resolve("gradle.properties"));
        check(gradleVersion != null && gradleVersion.equals(AE2Enhanced.VERSION),
                "runtime.version.gradle",
                "AE2Enhanced.VERSION matches gradle.properties mod_version",
                "mod_version=" + (gradleVersion == null ? "<missing>" : gradleVersion),
                "AE2Enhanced.VERSION=" + AE2Enhanced.VERSION + " projectRoot="
                        + (root == null ? "<not found>" : root));

        ModContainer container = Loader.instance().getIndexedModList().get(AE2Enhanced.MOD_ID);
        String containerVersion = container == null ? null : container.getVersion();
        check(containerVersion != null && containerVersion.equals(AE2Enhanced.VERSION),
                "runtime.version.container",
                "loaded mod container version matches AE2Enhanced.VERSION",
                "container=" + (containerVersion == null ? "<missing>" : containerVersion),
                "AE2Enhanced.VERSION=" + AE2Enhanced.VERSION);

        String mcmodVersion = null;
        try {
            mcmodVersion = readMcmodInfoVersion(container);
        } catch (Throwable throwable) {
            fail("runtime.version.mcmod", "could not read packaged mcmod.info",
                    "readable mcmod.info", describe(throwable));
        }
        if (mcmodVersion != null) {
            check(mcmodVersion.equals(AE2Enhanced.VERSION),
                    "runtime.version.mcmod",
                    "packaged mcmod.info version matches AE2Enhanced.VERSION",
                    "mcmod.info=" + mcmodVersion, "AE2Enhanced.VERSION=" + AE2Enhanced.VERSION);
        }
    }

    private void verifyPacketCatalog() {
        List<PacketDescriptor> descriptors = PacketCatalog.descriptors();
        check(descriptors != null && !descriptors.isEmpty(),
                "runtime.packet-catalog.size",
                "PacketCatalog exposes at least one descriptor",
                ">0 descriptors", "descriptors=" + (descriptors == null ? "null" : descriptors.size()));

        Set<Integer> ids = new HashSet<>();
        List<Integer> duplicates = new ArrayList<>();
        List<String> nullFields = new ArrayList<>();
        if (descriptors != null) {
            for (PacketDescriptor descriptor : descriptors) {
                if (!ids.add(descriptor.discriminator())) {
                    duplicates.add(descriptor.discriminator());
                }
                if (descriptor.packetTypeForTest() == null) {
                    nullFields.add(descriptor.discriminator() + ":packet");
                }
                Class<?> handler = handlerType(descriptor);
                if (handler == null) {
                    nullFields.add(descriptor.discriminator() + ":handler");
                }
            }
        }
        check(duplicates.isEmpty(), "runtime.packet-catalog.unique",
                "packet discriminators are unique", "duplicates=[]", "duplicates=" + duplicates);
        check(nullFields.isEmpty(), "runtime.packet-catalog.fields",
                "every descriptor has a packet and handler class",
                "nullFields=[]", "nullFields=" + nullFields);
        check(descriptors != null && ids.size() == descriptors.size()
                        && PacketCatalog.NEXT_DISCRIMINATOR > 0,
                "runtime.packet-catalog.ids",
                "descriptor ids are unique and the append cursor is positive",
                "unique=" + (descriptors == null ? 0 : descriptors.size())
                        + " next>0",
                "unique=" + ids.size() + " descriptors=" + (descriptors == null ? 0 : descriptors.size())
                        + " next=" + PacketCatalog.NEXT_DISCRIMINATOR);
    }

    private void verifyRegistries() {
        List<String> blockProblems = new ArrayList<>();
        checkBlock(blockProblems, "assembly_controller", BlockRegistry.ASSEMBLY_CONTROLLER);
        checkBlock(blockProblems, "hyperdimensional_controller", BlockRegistry.HYPERDIMENSIONAL_CONTROLLER);
        checkBlock(blockProblems, "computation_core", BlockRegistry.COMPUTATION_CORE);
        checkBlock(blockProblems, "central_me_interface", BlockRegistry.CENTRAL_ME_INTERFACE);
        checkBlock(blockProblems, "personal_dimension_manager", BlockRegistry.PERSONAL_DIMENSION_MANAGER);
        check(blockProblems.isEmpty(), "runtime.registry.blocks",
                "stable AE2Enhanced blocks are registered with the expected instances",
                "5 blocks registered", blockProblems.isEmpty() ? "5 blocks registered" : blockProblems.toString());

        List<String> itemProblems = new ArrayList<>();
        checkItem(itemProblems, "conformal_invariant_charge", ItemRegistry.CONFORMAL_CHARGE);
        checkItem(itemProblems, "smart_pattern", ItemRegistry.SMART_PATTERN);
        checkItem(itemProblems, "me_omni_tool", ItemRegistry.ME_OMNI_TOOL);
        checkItem(itemProblems, "personal_dimension", ItemRegistry.PERSONAL_DIMENSION);
        checkItem(itemProblems, "guide_book", ItemRegistry.GUIDE_BOOK);
        check(itemProblems.isEmpty(), "runtime.registry.items",
                "stable AE2Enhanced items are registered with the expected instances",
                "5 items registered", itemProblems.isEmpty() ? "5 items registered" : itemProblems.toString());
    }

    private void verifyContentOwnership() {
        List<String> problems = new ArrayList<>();
        Set<String> blockNames = new HashSet<>();
        Set<String> itemNames = new HashSet<>();
        Set<String> tileNames = new HashSet<>();
        int enabledBlocks = 0;
        int enabledItems = 0;
        for (ContentDefinition.BlockDefinition definition : ContentDefinition.BLOCKS) {
            if (!blockNames.add(definition.registryName)) {
                problems.add("duplicate block declaration " + definition.registryName);
            }
        }
        for (ContentDefinition.ItemDefinition definition : ContentDefinition.ITEMS) {
            if (!itemNames.add(definition.registryName)) {
                problems.add("duplicate item declaration " + definition.registryName);
            }
        }
        for (ContentDefinition.TileDefinition definition : ContentDefinition.TILES) {
            if (!tileNames.add(definition.registryName)) {
                problems.add("duplicate tile declaration " + definition.registryName);
            }
        }
        for (ContentDefinition.BlockDefinition definition : ContentDefinition.BLOCKS) {
            if (!definition.condition.isEnabled()) {
                continue;
            }
            enabledBlocks++;
            Block block = definition.getter.get();
            ResourceLocation id = new ResourceLocation(AE2Enhanced.MOD_ID, definition.registryName);
            if (block == null) {
                problems.add("uninstantiated block " + id);
            } else {
                if (block.getRegistryName() == null || !id.equals(block.getRegistryName())) {
                    problems.add("block registry name mismatch " + id + " -> " + block.getRegistryName());
                }
                if (ForgeRegistries.BLOCKS.getValue(id) != block) {
                    problems.add("block registry does not own " + id);
                }
                if (definition.itemBlock && ForgeRegistries.ITEMS.getValue(id) == null) {
                    problems.add("block item is missing for " + id);
                }
            }
        }
        for (ContentDefinition.ItemDefinition definition : ContentDefinition.ITEMS) {
            if (!definition.condition.isEnabled()) {
                continue;
            }
            enabledItems++;
            Item item = definition.getter.get();
            ResourceLocation id = new ResourceLocation(AE2Enhanced.MOD_ID, definition.registryName);
            if (item == null) {
                problems.add("uninstantiated item " + id);
                continue;
            }
            if (item.getRegistryName() == null || !id.equals(item.getRegistryName())) {
                problems.add("item registry name mismatch " + id + " -> " + item.getRegistryName());
            }
            if (ForgeRegistries.ITEMS.getValue(id) != item) {
                problems.add("item registry does not own " + id);
            }
        }
        check(problems.isEmpty(), "runtime.content.ownership",
                "ContentDefinition owns every enabled registry entry exactly once",
                "duplicates=0 unregistered=0",
                problems.isEmpty()
                        ? "blocks=" + enabledBlocks + " items=" + enabledItems
                                + " tiles=" + ContentDefinition.TILES.size()
                        : problems.toString());
    }

    private void verifySmartPatternRepository() {
        SmartPatternRepository repository = SmartPatternRepository.get(world);
        UUID id = UUID.randomUUID();
        check(repository != null && repository.get(id) == null,
                "runtime.smart-pattern.reachable",
                "smart pattern repository is reachable and absent ids do not fabricate data",
                "repository!=null absent=null",
                "repository=" + (repository != null) + " absent=" + (repository == null ? "n/a" : repository.get(id)));

        SmartPatternData data = new SmartPatternData(id, "minecraft:furnace", Collections.emptyList());
        SmartPatternRepository.UpdateResult migrated = repository.migrate(data, 0L);
        SmartPatternRepository.Snapshot snapshot = repository.get(id);
        check(migrated.committed() && snapshot != null && snapshot.revision() == 1L,
                "runtime.smart-pattern.commit",
                "fresh smart pattern commit starts at a stable revision",
                "committed=true revision=1",
                "committed=" + migrated.committed() + " revision="
                        + (snapshot == null ? "<missing>" : snapshot.revision()));

        SmartPatternRepository.UpdateResult stale = repository.edit(id, 0L, current -> current);
        check(stale.status() == SmartPatternRepository.Status.STALE,
                "runtime.smart-pattern.stale",
                "stale smart pattern revision is rejected",
                "status=STALE", "status=" + stale.status());
    }

    private void verifyBootConfig() {
        BootConfig current = BootConfig.current();
        boolean processScope = RuntimeScopes.currentProcess().isPresent();
        check(current != null && processScope,
                "runtime.boot-config.scope",
                "boot config and process scope exist after server start",
                "bootConfig!=null processScope=true",
                "bootConfig=" + (current != null) + " processScope=" + processScope);

        BootConfig frozen = BootConfig.freeze();
        boolean sameSnapshot = current == frozen;
        boolean stable = current.channelEnabled("energy") == current.channelEnabled("energy")
                && current.integrationEnabled("botania") == current.integrationEnabled("botania");
        check(sameSnapshot && stable,
                "runtime.boot-config.frozen",
                "BootConfig.current() returns the single frozen preInit snapshot",
                "sameInstance=true stableQueries=true",
                "sameInstance=" + sameSnapshot + " stableQueries=" + stable);
    }

    private void checkBlock(List<String> problems, String name, Block expected) {
        ResourceLocation id = new ResourceLocation(AE2Enhanced.MOD_ID, name);
        Block actual = ForgeRegistries.BLOCKS.getValue(id);
        if (expected == null) {
            problems.add(name + ": expected instance is null");
        } else if (actual != expected) {
            problems.add(name + ": registry=" + (actual == null ? "<missing>" : actual.getRegistryName()));
        }
    }

    private void checkItem(List<String> problems, String name, Item expected) {
        ResourceLocation id = new ResourceLocation(AE2Enhanced.MOD_ID, name);
        Item actual = ForgeRegistries.ITEMS.getValue(id);
        if (expected == null) {
            problems.add(name + ": expected instance is null");
        } else if (actual != expected) {
            problems.add(name + ": registry=" + (actual == null ? "<missing>" : actual.getRegistryName()));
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
            if (Files.isRegularFile(current.resolve("gradle.properties"))) {
                return current;
            }
            current = current.getParent();
        }
        return null;
    }

    private static String readGradleVersion(Path file) {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        Properties properties = new Properties();
        try (InputStream input = Files.newInputStream(file)) {
            properties.load(input);
            return properties.getProperty("mod_version");
        } catch (IOException exception) {
            return null;
        }
    }

    private static String readMcmodInfoVersion(ModContainer container) throws IOException {
        if (container == null) {
            return null;
        }
        File source = container.getSource();
        if (source == null) {
            return null;
        }
        String text;
        if (source.isDirectory()) {
            Path file = source.toPath().resolve("mcmod.info");
            if (!Files.isRegularFile(file)) {
                return null;
            }
            text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } else {
            try (ZipFile zip = new ZipFile(source)) {
                ZipEntry entry = zip.getEntry("mcmod.info");
                if (entry == null) {
                    return null;
                }
                try (InputStream input = zip.getInputStream(entry)) {
                    text = readUtf8(input);
                }
            }
        }
        Matcher matcher = Pattern.compile("\"version\"\\s*:\\s*\"([^\"]+)\"").matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static String readUtf8(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = input.read(buffer)) >= 0) {
            output.write(buffer, 0, read);
        }
        return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getName() + (message == null ? "" : ": " + message);
    }
}

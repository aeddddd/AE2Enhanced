package com.github.aeddddd.ae2enhanced.verification.scenario;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.command.CommandAE2Enhanced;
import com.github.aeddddd.ae2enhanced.dimension.DimensionOwner;
import com.github.aeddddd.ae2enhanced.dimension.PersonalDimensionData;
import com.github.aeddddd.ae2enhanced.dimension.PersonalDimensionManager;
import com.github.aeddddd.ae2enhanced.dimension.PlayerDimEntry;
import com.github.aeddddd.ae2enhanced.dimension.PrivateDimensionPermissions;
import com.mojang.authlib.GameProfile;
import net.minecraft.command.ICommand;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.DimensionType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * T2 core.dimension-guide 语义场景：用确定性 FakePlayer 验证个人维度的类型注册、
 * 首个 ID 分配、所有权/非所有者拒绝和删除注销；同时核对指南清单、中英文页配对
 * 与索引章节，不依赖客户端资源管理器。
 */
public final class DimensionGuideVerifier implements ScenarioVerifier {
    public static final String VERIFIER_ID = "dimension-guide";
    public static final String CONDITION_COMPLETE = "complete";

    private static final String OP = "run_verifier";
    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedscenario");
    private static final UUID OWNER_ID = new UUID(0xA2E2E00000000001L, 1L);
    private static final UUID INTRUDER_ID = new UUID(0xA2E2E00000000002L, 2L);
    private static final String OWNER_NAME = "ae2e_dim_owner";
    private static final String INTRUDER_NAME = "ae2e_dim_intruder";
    private static final String GUIDE_ROOT = "assets/ae2enhanced/guides/ae2enhanced/guide/";
    private static final List<String> TOP_LEVEL_CHAPTERS = Arrays.asList(
            "index.md", "machines.md", "devices.md", "buses.md", "tools.md",
            "systems.md", "integration.md", "faq.md");
    private static final List<String> INDEX_CHAPTER_LINKS = Arrays.asList(
            "machines.md", "devices.md", "buses.md", "tools.md",
            "systems.md", "integration.md", "faq.md");

    private final WorldServer world;
    private final Path workspace;
    private final List<AssertionResult> assertions = new ArrayList<>();

    private boolean started;
    private boolean done;
    private boolean passed = true;

    public DimensionGuideVerifier(String mode, WorldServer world, Path workspace) {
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
            verifyDimensionType();
            verifyDimensionCommands();
            verifyDimensionAllocation();
            verifyGuide();
        } catch (Throwable throwable) {
            fail("dimension.failure", "dimension and guide checks aborted",
                    throwable.getClass().getName(), describe(throwable));
        }
        done = true;
        for (AssertionResult assertion : assertions) {
            if (assertion.status != ScenarioStatus.PASS) {
                passed = false;
            }
        }
        check(passed, "dimension.complete", "dimension and guide checks completed",
                "all assertions passed", "passed=" + passed + " assertions=" + assertions.size());
        passed = true;
        for (AssertionResult assertion : assertions) {
            if (assertion.status != ScenarioStatus.PASS) {
                passed = false;
            }
        }
        LOGGER.info("DIMENSION_GUIDE_DONE passed={} assertions={}", passed, assertions.size());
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

    private void verifyDimensionType() {
        DimensionType type = PersonalDimensionManager.getDimensionType();
        check(type != null
                        && (AE2Enhanced.MOD_ID + ":personal_dim").equals(type.getName())
                        && "_pdim".equals(type.getSuffix())
                        && type.getId() > 0
                        && type != DimensionType.OVERWORLD
                        && !PersonalDimensionManager.isPersonalDimension(0),
                "dimension.type",
                "personal dimension type is registered with a stable identity",
                "name=ae2enhanced:personal_dim suffix=_pdim id>0 overworld=false",
                type == null ? "type=null"
                        : "name=" + type.getName() + " suffix=" + type.getSuffix()
                                + " id=" + type.getId() + " overworld="
                                + PersonalDimensionManager.isPersonalDimension(0));
    }

    private void verifyDimensionCommands() {
        MinecraftServer server = world.getMinecraftServer();
        ICommand command = server == null ? null
                : server.getCommandManager().getCommands().get("ae2enhanced");
        check(command instanceof CommandAE2Enhanced
                        && command.getAliases() != null
                        && command.getAliases().contains("ae2e"),
                "dimension.commands",
                "the ae2enhanced command (with ae2e alias) is registered on the server",
                "command=CommandAE2Enhanced alias=ae2e",
                command == null ? "command=<missing>"
                        : "command=" + command.getClass().getSimpleName()
                                + " aliases=" + command.getAliases());
    }

    private void verifyDimensionAllocation() {
        PersonalDimensionData data = PersonalDimensionData.get(world);
        check(PersonalDimensionManager.getEntry(OWNER_ID) == null
                        && PersonalDimensionManager.getEntry(INTRUDER_ID) == null,
                "dimension.absent",
                "read-only entry lookup does not fabricate personal dimension entries",
                "owner=null intruder=null",
                "owner=" + PersonalDimensionManager.getEntry(OWNER_ID)
                        + " intruder=" + PersonalDimensionManager.getEntry(INTRUDER_ID));

        int expectedNext = DimensionManager.getNextFreeDimId();
        EntityPlayerMP owner = FakePlayerFactory.get(world,
                new GameProfile(OWNER_ID, OWNER_NAME));
        int allocated = PersonalDimensionManager.getOrCreateDimension(owner);
        PlayerDimEntry entry = PersonalDimensionManager.getEntry(OWNER_ID);
        DimensionOwner ownerView = entry == null ? null : DimensionOwner.personal(entry);
        boolean idempotent = allocated != Integer.MIN_VALUE
                && PersonalDimensionManager.getOrCreateDimension(owner) == allocated;
        check(allocated != Integer.MIN_VALUE && allocated == expectedNext
                        && DimensionManager.isDimensionRegistered(allocated)
                        && PersonalDimensionManager.isPersonalDimension(allocated)
                        && entry != null && entry.dimensionId == allocated
                        && ownerView != null && OWNER_ID.toString().equals(ownerView.ownerId)
                        && idempotent,
                "dimension.allocation",
                "the first personal dimension uses the next free id and is allocated idempotently",
                "dimension=" + expectedNext + " registered=true owner=true idempotent=true",
                "dimension=" + allocated + " registered="
                        + DimensionManager.isDimensionRegistered(allocated)
                        + " personal=" + PersonalDimensionManager.isPersonalDimension(allocated)
                        + " entry=" + (entry == null ? "null" : entry.dimensionId)
                        + " owner=" + (ownerView == null ? "null" : ownerView.ownerId)
                        + " idempotent=" + idempotent);

        EntityPlayerMP intruder = FakePlayerFactory.get(world,
                new GameProfile(INTRUDER_ID, INTRUDER_NAME));
        boolean ownerEnter = ownerView != null
                && PrivateDimensionPermissions.canEnter(owner, data, ownerView);
        boolean intruderEnter = ownerView != null
                && PrivateDimensionPermissions.canEnter(intruder, data, ownerView);
        boolean intruderTeleport = PersonalDimensionManager.teleportPlayerToDimension(intruder, OWNER_ID);
        check(ownerEnter && !intruderEnter && !intruderTeleport,
                "dimension.permissions",
                "owner can enter and a non-owner without membership is rejected",
                "ownerEnter=true intruderEnter=false intruderTeleport=false",
                "ownerEnter=" + ownerEnter + " intruderEnter=" + intruderEnter
                        + " intruderTeleport=" + intruderTeleport);

        boolean deleted = PersonalDimensionManager.deleteDimension(OWNER_ID);
        PlayerDimEntry afterDelete = PersonalDimensionManager.getEntry(OWNER_ID);
        check(deleted && afterDelete == null
                        && !DimensionManager.isDimensionRegistered(allocated)
                        && !PersonalDimensionManager.isPersonalDimension(allocated),
                "dimension.deletion",
                "deleting a personal dimension removes its entry and unregisters its id",
                "deleted=true entry=null registered=false",
                "deleted=" + deleted + " entry=" + (afterDelete == null ? "null" : afterDelete.dimensionId)
                        + " registered=" + DimensionManager.isDimensionRegistered(allocated));
    }

    private void verifyGuide() throws IOException {
        ModContainer container = Loader.instance().getIndexedModList().get(AE2Enhanced.MOD_ID);
        if (container == null || container.getSource() == null) {
            fail("guide.manifest", "ae2enhanced mod source is unavailable",
                    "mod source directory or jar", "source=<missing>");
            return;
        }
        GuideSource source = new GuideSource(container.getSource());
        try {
            String manifest = source.readText(GUIDE_ROOT + "pages.txt");
            if (manifest == null) {
                fail("guide.manifest", "guide pages.txt is missing from the packaged mod",
                        GUIDE_ROOT + "pages.txt", "missing");
                return;
            }
            List<String> pageIds = new ArrayList<>();
            Set<String> declared = new LinkedHashSet<>();
            List<String> duplicates = new ArrayList<>();
            for (String raw : manifest.split("\\r?\\n")) {
                String id = raw.trim();
                if (id.isEmpty() || id.startsWith("#")) {
                    continue;
                }
                pageIds.add(id);
                if (!declared.add(id)) {
                    duplicates.add(id);
                }
            }
            List<String> missingBase = new ArrayList<>();
            List<String> emptyBase = new ArrayList<>();
            for (String pageId : pageIds) {
                byte[] bytes = source.read(GUIDE_ROOT + pageId);
                if (bytes == null) {
                    missingBase.add(pageId);
                } else if (bytes.length == 0) {
                    emptyBase.add(pageId);
                }
            }
            check(!pageIds.isEmpty() && duplicates.isEmpty() && missingBase.isEmpty()
                            && emptyBase.isEmpty() && declared.containsAll(TOP_LEVEL_CHAPTERS)
                            && declared.contains("systems/personal-dimension.md"),
                    "guide.manifest",
                    "pages.txt lists unique, non-empty base pages including the declared chapters",
                    "pages>0 duplicates=0 missing=0 chapters=8",
                    "pages=" + pageIds.size() + " duplicates=" + duplicates
                            + " missing=" + missingBase + " empty=" + emptyBase);

            List<String> missingTranslation = new ArrayList<>();
            List<String> emptyTranslation = new ArrayList<>();
            for (String pageId : pageIds) {
                byte[] bytes = source.read(GUIDE_ROOT + "_zh_cn/" + pageId);
                if (bytes == null) {
                    missingTranslation.add(pageId);
                } else if (bytes.length == 0) {
                    emptyTranslation.add(pageId);
                }
            }
            check(missingTranslation.isEmpty() && emptyTranslation.isEmpty(),
                    "guide.translation",
                    "every declared guide page has a non-empty zh_cn translation",
                    "missing=0 empty=0",
                    "missing=" + missingTranslation + " empty=" + emptyTranslation);

            String index = source.readText(GUIDE_ROOT + "index.md");
            List<String> unlinked = new ArrayList<>();
            for (String chapter : INDEX_CHAPTER_LINKS) {
                if (index == null || !index.contains("(" + chapter + ")")) {
                    unlinked.add(chapter);
                }
            }
            check(index != null
                            && index.contains("item_ids: [guide_book]")
                            && index.contains("navigation:")
                            && unlinked.isEmpty(),
                    "guide.index",
                    "index.md declares guide_book navigation and links every top-level chapter",
                    "item_ids=[guide_book] navigation=true unlinked=[]",
                    "index=" + (index == null ? "<missing>" : "present")
                            + " itemIds=" + (index != null && index.contains("item_ids: [guide_book]"))
                            + " navigation=" + (index != null && index.contains("navigation:"))
                            + " unlinked=" + unlinked);
        } finally {
            source.close();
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

    private static String describe(Throwable throwable) {
        String message = throwable.getMessage();
        return throwable.getClass().getName() + (message == null ? "" : ": " + message);
    }

    /** 直接读取打包后的 mod 目录或 jar，避免依赖客户端资源管理器。 */
    private static final class GuideSource implements AutoCloseable {
        private final File root;
        private final ZipFile zip;

        private GuideSource(File root) throws IOException {
            this.root = root;
            this.zip = root.isDirectory() ? null : new ZipFile(root);
        }

        private byte[] read(String path) throws IOException {
            if (zip == null) {
                Path file = root.toPath().resolve(path);
                return Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
            }
            ZipEntry entry = zip.getEntry(path);
            if (entry == null) {
                return null;
            }
            try (InputStream input = zip.getInputStream(entry)) {
                return readAll(input);
            }
        }

        private String readText(String path) throws IOException {
            byte[] bytes = read(path);
            return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
        }

        private static byte[] readAll(InputStream input) throws IOException {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        }

        @Override
        public void close() throws IOException {
            if (zip != null) {
                zip.close();
            }
        }
    }
}

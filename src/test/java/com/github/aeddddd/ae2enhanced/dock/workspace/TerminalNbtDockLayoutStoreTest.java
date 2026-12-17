package com.github.aeddddd.ae2enhanced.dock.workspace;

import com.github.aeddddd.ae2enhanced.client.gui.dock.workspace.AtomicFileDockLayoutStore;
import com.github.aeddddd.ae2enhanced.client.gui.dock.workspace.TerminalNbtDockLayoutStore;
import com.github.aeddddd.ae2enhanced.container.OmniTerminalLayoutNbt;
import com.github.aeddddd.ae2enhanced.dock.model.DockRect;
import com.github.aeddddd.ae2enhanced.dock.model.DockWorkspace;
import com.github.aeddddd.ae2enhanced.dock.model.DockWorkspaceEditor;
import com.github.aeddddd.ae2enhanced.dock.model.FixedTerminalOptions;
import com.github.aeddddd.ae2enhanced.dock.model.FloatingRoot;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 阶段 4a：物品 NBT（权威）+ 本地文件（兜底）的复合持久化。
 *
 * <p>覆盖三条关键语义：读优先物品 NBT、NBT 没有布局时回落文件、NBT 布局损坏时<strong>标记损坏
 * 且不覆盖</strong>（由 {@code DockManager} 据此进入"禁止回写"状态）。</p>
 */
class TerminalNbtDockLayoutStoreTest {

    private static Path tempDir;

    @BeforeAll
    static void boot() throws IOException {
        net.minecraft.init.Bootstrap.register();
        tempDir = Files.createTempDirectory("ae2e-layout-store");
    }

    @AfterAll
    static void cleanup() {
        // 手工清理：不用 JUnit 的 @TempDir，避免 Windows 上删除被占用文件导致的假失败
        try {
            if (tempDir != null) {
                Files.walk(tempDir)
                        .sorted(java.util.Comparator.reverseOrder())
                        .forEach(path -> {
                            try {
                                Files.deleteIfExists(path);
                            } catch (IOException e) {
                                System.err.println("删除布局测试临时文件失败: " + path + ": " + e);
                            }
                        });
            }
        } catch (IOException e) {
            System.err.println("清理布局测试临时目录失败: " + tempDir + ": " + e);
        }
    }

    private static Path backupPath(String name) {
        return tempDir.resolve(name + "/layout.json");
    }

    private static DockRect rootBounds(DockWorkspace workspace, String rootId) {
        for (FloatingRoot root : workspace.roots()) {
            if (root.rootId().equals(rootId)) {
                return root.bounds();
            }
        }
        return null;
    }

    private static DockWorkspace shiftedWorkspace(DockLayoutCodec codec) {
        DockWorkspace base = WorkspacePersistenceFixtures.workspace();
        return new DockWorkspaceEditor(WorkspacePersistenceFixtures.catalog())
                .setRootBounds(base, "root-a", new DockRect(300, 300, 100, 80));
    }

    private static String nbtJson(DockLayoutCodec codec, boolean shifted) {
        return codec.encode(shifted ? shiftedWorkspace(codec) : WorkspacePersistenceFixtures.workspace());
    }

    @Test
    void saveUploadsTheLayoutAndWritesTheBackupFile() throws IOException {
        DockLayoutCodec codec = new DockLayoutCodec(WorkspacePersistenceFixtures.catalog(),
                WorkspacePersistenceFixtures.migrationContext());
        RecordingUploader uploader = new RecordingUploader();
        Path path = backupPath("save");
        TerminalNbtDockLayoutStore store = new TerminalNbtDockLayoutStore(codec,
                () -> new ItemStack(Items.STICK), uploader,
                new AtomicFileDockLayoutStore(path, codec));

        store.save(WorkspacePersistenceFixtures.workspace());

        assertEquals(1, uploader.uploads.size(), "save 必须把布局发出去");
        assertTrue(Files.isRegularFile(path), "save 也必须落一份本地兜底");
        assertFalse(Files.exists(path.resolveSibling("presets.json")));
        assertEquals(WorkspacePersistenceFixtures.workspace().roots().size(),
                codec.decode(uploader.uploads.get(0)).workspace().roots().size());
        assertEquals(codec.encode(WorkspacePersistenceFixtures.workspace()),
                new String(Files.readAllBytes(path), java.nio.charset.StandardCharsets.UTF_8),
                "文件内容与上传内容同源");
    }

    @Test
    void saveWithoutBackupStillUploads() throws IOException {
        DockLayoutCodec codec = new DockLayoutCodec(WorkspacePersistenceFixtures.catalog(),
                WorkspacePersistenceFixtures.migrationContext());
        RecordingUploader uploader = new RecordingUploader();
        TerminalNbtDockLayoutStore store = new TerminalNbtDockLayoutStore(codec,
                () -> new ItemStack(Items.STICK), uploader, null);

        store.save(WorkspacePersistenceFixtures.workspace());

        assertEquals(1, uploader.uploads.size());
    }

    @Test
    void loadPrefersTheTerminalItemNbt() throws IOException {
        DockLayoutCodec codec = new DockLayoutCodec(WorkspacePersistenceFixtures.catalog(),
                WorkspacePersistenceFixtures.migrationContext());
        ItemStack stack = new ItemStack(Items.STICK);
        assertTrue(OmniTerminalLayoutNbt.write(stack, nbtJson(codec, false)));

        Path path = backupPath("prefer-nbt");
        AtomicFileDockLayoutStore backup = new AtomicFileDockLayoutStore(path, codec);
        backup.saveEncoded(nbtJson(codec, true));

        TerminalNbtDockLayoutStore store = new TerminalNbtDockLayoutStore(codec, () -> stack,
                json -> { }, backup);

        Optional<DockLayoutCodec.DecodedLayout> loaded = store.load();
        assertTrue(loaded.isPresent());
        assertEquals(new DockRect(10, 20, 100, 80), rootBounds(loaded.get().workspace(), "root-a"),
                "物品 NBT 优先于本地文件");
        assertFalse(store.lastLoadWasCorrupt());
    }

    @Test
    void loadFallsBackToTheBackupFileWhenTheItemHasNoLayout() throws IOException {
        DockLayoutCodec codec = new DockLayoutCodec(WorkspacePersistenceFixtures.catalog(),
                WorkspacePersistenceFixtures.migrationContext());
        Path path = backupPath("fallback-file");
        AtomicFileDockLayoutStore backup = new AtomicFileDockLayoutStore(path, codec);
        backup.saveEncoded(nbtJson(codec, true));

        TerminalNbtDockLayoutStore store = new TerminalNbtDockLayoutStore(codec,
                () -> new ItemStack(Items.STICK), json -> { }, backup);

        Optional<DockLayoutCodec.DecodedLayout> loaded = store.load();
        assertTrue(loaded.isPresent(), "物品上没有布局时用本地兜底");
        assertEquals(new DockRect(300, 300, 100, 80), rootBounds(loaded.get().workspace(), "root-a"));
    }

    @Test
    void corruptItemLayoutIsFlaggedAndNeverOverwritten() throws IOException {
        DockLayoutCodec codec = new DockLayoutCodec(WorkspacePersistenceFixtures.catalog(),
                WorkspacePersistenceFixtures.migrationContext());
        ItemStack stack = new ItemStack(Items.STICK);
        String corrupt = "{ this is not a valid layout ";
        assertTrue(OmniTerminalLayoutNbt.write(stack, corrupt));

        TerminalNbtDockLayoutStore store = new TerminalNbtDockLayoutStore(codec, () -> stack,
                json -> { }, null);

        Optional<DockLayoutCodec.DecodedLayout> loaded = store.load();
        assertFalse(loaded.isPresent(), "损坏 → 退回默认布局");
        assertTrue(store.lastLoadWasCorrupt(), "必须标记损坏，DockManager 据此禁止回写");
        assertEquals(corrupt, OmniTerminalLayoutNbt.read(stack), "绝不就地覆盖原 NBT");
    }

    @Test
    void corruptItemLayoutRecoversFromValidBackupAndMarksRepair() throws IOException {
        DockLayoutCodec codec = new DockLayoutCodec(WorkspacePersistenceFixtures.catalog(),
                WorkspacePersistenceFixtures.migrationContext());
        ItemStack stack = new ItemStack(Items.STICK);
        assertTrue(OmniTerminalLayoutNbt.write(stack, "{ not a layout "));
        AtomicFileDockLayoutStore backup = new AtomicFileDockLayoutStore(backupPath("repair-nbt"), codec);
        backup.saveEncoded(nbtJson(codec, true));
        TerminalNbtDockLayoutStore store = new TerminalNbtDockLayoutStore(codec, () -> stack,
                json -> { }, backup);

        Optional<DockLayoutCodec.DecodedLayout> loaded = store.load();

        assertTrue(loaded.isPresent());
        assertTrue(store.lastLoadWasCorrupt());
        assertTrue(store.lastLoadNeedsRepair());
        assertEquals(new DockRect(300, 300, 100, 80), rootBounds(loaded.get().workspace(), "root-a"));
    }

    @Test
    void missingItemAndMissingFileYieldEmpty() throws IOException {
        DockLayoutCodec codec = new DockLayoutCodec(WorkspacePersistenceFixtures.catalog(),
                WorkspacePersistenceFixtures.migrationContext());
        TerminalNbtDockLayoutStore store = new TerminalNbtDockLayoutStore(codec,
                () -> ItemStack.EMPTY, json -> { }, null);

        assertFalse(store.load().isPresent());
        assertFalse(store.lastLoadWasCorrupt(), "新物品不算损坏");
        assertNotNull(store.lastQuarantinedPath());
        assertFalse(store.lastQuarantinedPath().isPresent());
    }

    @Test
    void legacyActiveSlotIsReadOnlyAndHasLowestPriority() throws IOException {
        DockLayoutCodec codec = new DockLayoutCodec(WorkspacePersistenceFixtures.catalog(),
                WorkspacePersistenceFixtures.migrationContext());
        Path backup = backupPath("legacy-active");
        Path presets = backup.resolveSibling("presets.json");
        Files.createDirectories(backup.getParent());
        DockWorkspace active = shiftedWorkspace(codec).withFixedOptions(FixedTerminalOptions.defaults());
        String bank = "{\"version\":1,\"active\":1,\"presets\":[{\"layout\":{}},{\"layout\":"
                + codec.encode(active) + "}]}";
        byte[] original = bank.getBytes(StandardCharsets.UTF_8);
        Files.write(presets, original);
        ItemStack item = new ItemStack(Items.STICK);
        RecordingUploader uploader = new RecordingUploader();
        TerminalNbtDockLayoutStore store = new TerminalNbtDockLayoutStore(codec, () -> item, uploader,
                new AtomicFileDockLayoutStore(backup, codec));
        assertEquals(active, store.load().get().workspace());
        assertFalse(Files.exists(backup));
        assertTrue(uploader.uploads.isEmpty());
        DockWorkspace edited = WorkspacePersistenceFixtures.workspace().withFixedOptions(FixedTerminalOptions.defaults());
        store.save(edited);
        assertEquals(edited, store.load().get().workspace(), "layout.json takes priority over the old preset");
        assertTrue(OmniTerminalLayoutNbt.write(item, nbtJson(codec, true)));
        assertEquals(shiftedWorkspace(codec), store.load().get().workspace());
        assertArrayEquals(original, Files.readAllBytes(presets));
    }

    @Test
    void legacyStandaloneDocumentSurvivesCorruptPrimarySources() throws IOException {
        DockLayoutCodec codec = new DockLayoutCodec(WorkspacePersistenceFixtures.catalog(),
                WorkspacePersistenceFixtures.migrationContext());
        Path backup = backupPath("legacy-document");
        Files.createDirectories(backup.getParent());
        Files.write(backup, new byte[] { '{' });
        Path presets = backup.resolveSibling("presets.json");
        byte[] original = nbtJson(codec, true).getBytes(StandardCharsets.UTF_8);
        Files.write(presets, original);
        ItemStack item = new ItemStack(Items.STICK);
        assertTrue(OmniTerminalLayoutNbt.write(item, "{ invalid"));
        TerminalNbtDockLayoutStore store = new TerminalNbtDockLayoutStore(codec, () -> item,
                json -> fail("reading a preset must not upload it"), new AtomicFileDockLayoutStore(backup, codec));
        assertEquals(shiftedWorkspace(codec), store.load().get().workspace());
        assertTrue(store.lastLoadWasCorrupt());
        assertTrue(store.lastQuarantinedPath().isPresent());
        assertEquals("{ invalid", OmniTerminalLayoutNbt.read(item));
        assertArrayEquals(original, Files.readAllBytes(presets));
    }

    @Test
    void invalidOrMissingActivePresetNeverSelectsAnotherSlot() throws IOException {
        DockLayoutCodec codec = new DockLayoutCodec(WorkspacePersistenceFixtures.catalog(),
                WorkspacePersistenceFixtures.migrationContext());
        Path backup = backupPath("legacy-broken");
        Files.createDirectories(backup.getParent());
        Path presets = backup.resolveSibling("presets.json");
        TerminalNbtDockLayoutStore store = new TerminalNbtDockLayoutStore(codec, () -> ItemStack.EMPTY,
                json -> fail("invalid preset uploaded"), new AtomicFileDockLayoutStore(backup, codec));
        String first = "{\"layout\":" + nbtJson(codec, true) + "}";
        String prefix = "{\"active\":1,\"presets\":[" + first;
        String all = ",\"presets\":[" + first + "," + first + "," + first + "]}";
        for (String invalid : new String[] { "{", prefix + "]}", prefix + ",{}]}",
                prefix + ",{\"layout\":{}}]}", "{\"active\":3" + all, "{\"active\":-1" + all,
                "{\"active\":1.5" + all, "{\"active\":null" + all }) {
            byte[] bytes = invalid.getBytes(StandardCharsets.UTF_8);
            Files.write(presets, bytes);
            assertFalse(store.load().isPresent(), invalid);
            assertFalse(store.lastQuarantinedPath().isPresent());
            assertArrayEquals(bytes, Files.readAllBytes(presets));
        }
    }

    /** 记录上传内容的假通道。 */
    private static final class RecordingUploader implements TerminalNbtDockLayoutStore.LayoutUploader {
        private final List<String> uploads = new ArrayList<String>();

        @Override
        public void upload(String layoutJson) {
            uploads.add(layoutJson);
        }
    }
}

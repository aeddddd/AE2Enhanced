/*
 * Derived from MEST (ME Spliced Terminal)
 * https://github.com/lhy512103/MEST
 * Copyright (c) 2026 lhy512103
 * Licensed under the MIT License. See licenses/MEST-LICENSE.txt.
 */
package com.github.aeddddd.ae2enhanced.client.gui.dock;

import com.github.aeddddd.ae2enhanced.client.gui.dock.workspace.AtomicFileDockLayoutStore;
import com.github.aeddddd.ae2enhanced.client.gui.dock.workspace.DockLayoutPersistence;
import com.github.aeddddd.ae2enhanced.client.gui.dock.workspace.TerminalNbtDockLayoutStore;
import com.github.aeddddd.ae2enhanced.client.gui.terminal.SplicedTermDefaultLayout;
import com.github.aeddddd.ae2enhanced.container.OmniTerminalLayoutNbt;
import com.github.aeddddd.ae2enhanced.dock.model.*;
import com.github.aeddddd.ae2enhanced.dock.workspace.DockLayoutCodec;
import com.github.aeddddd.ae2enhanced.dock.workspace.DockLayoutDto;
import com.github.aeddddd.ae2enhanced.dock.workspace.DockWorkspaceDefaults;
import com.github.aeddddd.ae2enhanced.dock.workspace.LegacyMigrationContext;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.ItemStack;
import net.minecraft.init.Items;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DockManager 的行为测试：固定布局、输入路由、Z 序和持久化防抖。
 *
 * <p>渲染方法一概不调用（需要 GL）；被驱动的路径只经过 {@link DockHost} 与 model/workspace 包。</p>
 */
class DockManagerTest {

    private static final int SCREEN_WIDTH = 800;
    private static final int SCREEN_HEIGHT = 600;

    @TempDir
    Path temporaryDirectory;

    // --- 测试夹具 ----------------------------------------------------------------

    @Test
    void projectionDoesNotCommitPanelLayoutAndCommitIsIdempotent() {
        TestPanel panel = new TestPanel("repo", 100, 100, 160, 140);
        DockManager manager = new DockManager(new TestHost(new FakePersistence(null)));
        manager.init(Collections.singletonList(panel));

        int initialCommits = panel.layoutCommits;
        manager.projectionForTest();
        manager.projectionForTest();
        assertEquals(initialCommits, panel.layoutCommits);

        manager.flushPanelLayouts();
        manager.flushPanelLayouts();
        assertEquals(initialCommits + 1, panel.layoutCommits);
    }

    private static final class FakePersistence implements DockLayoutPersistence {
        private final DockWorkspace preloaded;
        private final Path quarantine;
        private int saveCount;
        private DockWorkspace savedWorkspace;

        private FakePersistence(DockWorkspace preloaded, Path quarantine) {
            this.preloaded = preloaded;
            this.quarantine = quarantine;
        }

        private FakePersistence(DockWorkspace preloaded) {
            this(preloaded, null);
        }

        @Override
        public Optional<DockLayoutCodec.DecodedLayout> load() throws IOException {
            if (preloaded == null) {
                return Optional.empty();
            }
            return Optional.of(new DockLayoutCodec.DecodedLayout(preloaded,
                    DockLayoutDto.CURRENT_VERSION, false, false));
        }

        @Override
        public void save(DockWorkspace workspace) {
            saveCount++;
            savedWorkspace = workspace;
        }

        @Override
        public Optional<Path> lastQuarantinedPath() {
            return Optional.ofNullable(quarantine);
        }
    }

    @Test
    void viewportChangesDoNotPersistAndRealEditSavesOnce() {
        FakePersistence persistence = new FakePersistence(null);
        DockManager manager = initManager(new TestHost(persistence), defaultPanels());
        manager.save();
        int initialSaves = persistence.saveCount;

        manager.updateViewport(640, 480);
        manager.updateViewport(640, 480);
        manager.updateViewport(800, 600);
        manager.save();
        assertEquals(initialSaves, persistence.saveCount);

        manager.syncModuleVisible("beta", false);
        manager.save();
        manager.save();
        assertEquals(initialSaves + 1, persistence.saveCount);
    }

    @Test
    void layoutSurvivesARealStoreRoundTrip() throws IOException {
        Path file = temporaryDirectory.resolve("layout.json");
        DockManager first = new DockManager(new HostWithStore(file));
        first.init(defaultPanels());
        assertFalse(Files.isRegularFile(file), "no file is written before the first edit");

        assertTrue(first.syncModuleVisible("beta", false));
        assertTrue(Files.isRegularFile(file));
        String written = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        assertTrue(written.contains("\"version\": 11"));
        assertTrue(written.contains("alpha"));

        DockManager second = new DockManager(new HostWithStore(file));
        second.init(defaultPanels());
        assertEquals(first.workspaceSnapshot(), second.workspaceSnapshot(),
                "the stored layout must decode back to the same workspace");
        assertFalse(second.isModuleVisible("beta"));
    }

    private static List<ModulePanel> defaultPanels() {
        return new ArrayList<ModulePanel>(Arrays.<ModulePanel>asList(
                new TestPanel("alpha", 90, 60, 160, 110),
                new TestPanel("beta", 100, 70, 180, 140),
                new TestPanel("gamma", 80, 60, 150, 120)));
    }

    private static DockManager initManager(DockHost host, List<ModulePanel> panels) {
        DockManager manager = new DockManager(host);
        manager.init(panels);
        return manager;
    }

    private static FloatingRoot rootFor(DockWorkspace workspace, String moduleId) {
        for (FloatingRoot root : workspace.roots()) {
            for (LeafNode leaf : LayoutTrees.leaves(root.content())) {
                if (leaf.moduleId().equals(moduleId)) {
                    return root;
                }
            }
        }
        throw new AssertionError("no root holds module " + moduleId);
    }

    private static DockWorkspace workspaceOf(List<FloatingRoot> roots) {
        return new DockWorkspace(roots);
    }

    private static FloatingRoot leafRoot(String rootId, String leafNodeId, String moduleId, DockRect bounds,
            boolean floating) {
        return new FloatingRoot(rootId, bounds, new LeafNode(leafNodeId, moduleId, true), floating, false);
    }

    /** 拖拽：按下 → 移动 → 释放。 */
    @Test
    void initBuildsOneAnchoredWindowPerModule() {
        DockManager manager = initManager(new TestHost(null), defaultPanels());

        DockWorkspace workspace = manager.workspaceSnapshot();
        assertEquals(3, workspace.roots().size());
        assertTrue(manager.hasVisibleAnchored());
        for (FloatingRoot root : workspace.roots()) {
            assertFalse(root.floating(), "defaults are anchored");
            assertInstanceOf(LeafNode.class, root.content());
        }
        // 默认级联位置来自 LegacyMigrationContext：tileStart 8、step 16、窗口 = default + rootInsets
        assertEquals(new DockRect(8, 8, 160, 110), rootFor(workspace, "alpha").bounds());
        assertEquals(new DockRect(24, 24, 180, 140), rootFor(workspace, "beta").bounds());
        assertEquals(new DockRect(40, 40, 150, 120), rootFor(workspace, "gamma").bounds());
        assertTrue(manager.isEffectivelyVisible(manager.panelsForTest().get(0)));
        assertEquals(DockWorkspaceDefaults.rootId("alpha"), rootFor(workspace, "alpha").rootId());
    }

    @Test
    void projectionIsReusedUntilTheWorkspaceChanges() {
        DockManager manager = initManager(new TestHost(null), defaultPanels());

        LayoutProjection first = manager.projectionForTest();
        assertSame(first, manager.projectionForTest(), "the projection must be cached between calls");

        assertTrue(manager.syncModuleVisible("gamma", false));
        assertNotSame(first, manager.projectionForTest(), "a layout change must invalidate the cache");
        assertSame(manager.projectionForTest(), manager.projectionForTest(), "and be cached again");

        manager.resetLayout();
        assertTrue(manager.structureVersionForTest() > 1, "structural edits bump the structure version");
    }

    @Test
    void viewportResizeReclampsWithoutTouchingTheCanonicalWorkspace() {
        TestHost host = new TestHost(null);
        DockManager manager = initManager(host, defaultPanels());
        DockWorkspace before = manager.workspaceSnapshot();

        host.width = 120;
        host.height = 100;
        manager.updateViewport(host.width, host.height);

        assertSame(before, manager.workspaceSnapshot(), "viewport clamping must not rewrite the layout");
        String betaRootId = rootFor(before, "beta").rootId();
        DockRect clamped = null;
        for (LayoutProjection.RootPlacement placement : manager.projectionForTest().roots()) {
            if (placement.rootId().equals(betaRootId)) {
                clamped = placement.bounds();
            }
        }
        assertTrue(clamped != null, "the root must stay projected");
        assertTrue(clamped.x() >= 0 && clamped.y() >= 0);
        assertTrue(clamped.right() <= 120 && clamped.bottom() <= 100);
    }

    @Test
    void mainPanelClickAndDragDoNotRaiseResizeOrSave() {
        FakePersistence persistence = new FakePersistence(null);
        DockManager manager = initManager(new TestHost(persistence), defaultPanels());
        DockWorkspace original = manager.workspaceSnapshot();
        assertFalse(manager.mouseClicked(12, 12, 0));
        assertFalse(manager.mouseDragged(300, 220));
        assertFalse(manager.releaseScrollbar());
        assertFalse(manager.mouseClicked(188, 158, 0));
        assertFalse(manager.mouseDragged(350, 260));
        assertSame(original, manager.workspaceSnapshot());
        assertEquals(0, persistence.saveCount);
    }

    @Test
    void pinnedRootSharesPaintOrderBandAndOcclusionAuthority() {
        FloatingRoot pinned = leafRoot("root-pinned", "leaf-pinned", "pinned", new DockRect(0, 0, 100, 80), true)
                .withMode(true, true);
        FloatingRoot owner = leafRoot("root-owner", "leaf-owner", "owner", new DockRect(0, 0, 100, 80), true);
        RootStack stack = new RootStack(workspaceOf(Arrays.asList(pinned, owner)), null, 2);

        assertEquals("root-owner", stack.roots().get(0).rootId());
        assertEquals("root-pinned", stack.roots().get(1).rootId());
        assertEquals(0, stack.bandOf(owner.rootId()));
        assertEquals(1, stack.bandOf(pinned.rootId()));
        assertFalse(stack.isAreaUnobscured(owner.rootId(), new DockRect(10, 1, 16, 18)));
        assertTrue(stack.isAreaUnobscured(pinned.rootId(), new DockRect(10, 1, 16, 18)));
    }

    @Test
    void everyVisibleWindowFloatingIsRepairedOnLoad() {
        DockWorkspace floating = workspaceOf(Arrays.asList(
                leafRoot("root-a", "leaf-a", "alpha", new DockRect(10, 10, 160, 110), true),
                leafRoot("root-b", "leaf-b", "beta", new DockRect(200, 10, 180, 140), true),
                leafRoot("root-c", "leaf-c", "gamma", new DockRect(400, 10, 150, 120), true)));
        FakePersistence persistence = new FakePersistence(floating.withFixedOptions(FixedTerminalOptions.defaults()));
        DockManager manager = initManager(new TestHost(persistence), defaultPanels());

        assertTrue(manager.hasVisibleAnchored(), "init must restore the anchored invariant");
        assertTrue(persistence.saveCount >= 1, "the repaired layout must be persisted");
    }

    @Test
    void saveIsDebouncedUntilTheWorkspaceRevisionChanges() {
        DockWorkspace anchored = new DockWorkspace(Arrays.asList(
                leafRoot("root-a", "leaf-a", "alpha", new DockRect(10, 10, 160, 110), false),
                leafRoot("root-b", "leaf-b", "beta", new DockRect(200, 10, 180, 140), false),
                leafRoot("root-c", "leaf-c", "gamma", new DockRect(400, 10, 150, 120), false)));
        FakePersistence persistence = new FakePersistence(anchored.withFixedOptions(FixedTerminalOptions.defaults()));
        DockManager manager = initManager(new TestHost(persistence), defaultPanels());

        manager.save();
        assertEquals(0, persistence.saveCount, "a layout loaded at the current revision is not rewritten");

        assertTrue(manager.syncModuleVisible("alpha", false));
        assertEquals(1, persistence.saveCount);

        manager.save();
        assertEquals(1, persistence.saveCount, "a repeated save at the same revision writes nothing");

        assertTrue(manager.syncModuleVisible("alpha", true));
        assertEquals(2, persistence.saveCount);
        assertSame(manager.workspaceSnapshot(), persistence.savedWorkspace);
    }

    @Test
    void quarantineBlocksWritesUntilARealEditHappens() {
        FakePersistence persistence = new FakePersistence(null, Paths.get("layout.json.corrupt.1"));
        DockManager manager = initManager(new TestHost(persistence), defaultPanels());

        manager.save();
        assertEquals(0, persistence.saveCount, "a quarantined load must not be overwritten by defaults");

        assertTrue(manager.syncModuleVisible("beta", false));
        assertEquals(0, persistence.saveCount);
        manager.resetLayout();
        assertEquals(1, persistence.saveCount);
    }

    @Test
    void layoutChangeRequestsARedraw() {
        TestHost host = new TestHost(null);
        DockManager manager = initManager(host, defaultPanels());
        int before = host.redrawRequests;

        manager.syncModuleVisible("gamma", false);
        manager.resetLayout();

        assertTrue(host.redrawRequests > before);
    }

    // --- 可见性（panelMask 的本地真相） --------------------------------------------

    @Test
    void visibleModulesAndMaskAlignment() {
        DockManager manager = initManager(new TestHost(null), defaultPanels());

        assertEquals(3, manager.visibleModuleIds().size());
        assertTrue(manager.isModuleVisible("alpha"));
        assertTrue(manager.isModuleVisible("beta"));
        assertTrue(manager.isModuleVisible("gamma"));
        assertFalse(manager.isModuleVisible("nope"));

        assertTrue(manager.syncModuleVisible("beta", false));
        assertFalse(manager.isModuleVisible("beta"));
        assertEquals(2, manager.visibleModuleIds().size());
        // 幂等：再隐藏一次不算改动
        assertFalse(manager.syncModuleVisible("beta", false));

        assertTrue(manager.syncModuleVisible("beta", true));
        assertTrue(manager.isModuleVisible("beta"));
        assertEquals(3, manager.visibleModuleIds().size());
    }

    @Test
    void oneAnchoredWindowMustStayVisible() {
        List<ModulePanel> panels = defaultPanels();
        DockManager manager = initManager(new TestHost(null), panels);
        // 把 alpha 单独留成唯一的 anchored 窗口
        assertTrue(manager.syncModuleVisible("beta", false));
        assertTrue(manager.syncModuleVisible("gamma", false));

        // 最后一个锚定窗口不允许隐藏（否则终端变空白）
        assertFalse(manager.syncModuleVisible("alpha", false));
        assertTrue(manager.isModuleVisible("alpha"));
    }

    @Test
    void nonClosableModuleCannotBeHidden() {
        List<ModulePanel> panels = defaultPanels();
        TestPanel alpha = (TestPanel) panels.get(0);
        alpha.closable = false;
        DockManager manager = initManager(new TestHost(null), panels);

        assertFalse(manager.syncModuleVisible("alpha", false));
        assertTrue(manager.isModuleVisible("alpha"));
        // 但可以重新显示（幂等为 false）
        assertFalse(manager.syncModuleVisible("alpha", true));
    }

    @Test
    void applyVisibleModulesAlignsTheWholeSet() {
        List<ModulePanel> panels = defaultPanels();
        DockManager manager = initManager(new TestHost(null), panels);

        assertTrue(manager.applyVisibleModules(java.util.Arrays.asList("alpha")));
        assertEquals(1, manager.visibleModuleIds().size());
        assertFalse(manager.isModuleVisible("gamma"));

        assertTrue(manager.applyVisibleModules(java.util.Arrays.asList("alpha", "beta", "gamma")));
        assertEquals(3, manager.visibleModuleIds().size());
        assertFalse(manager.applyVisibleModules(java.util.Arrays.asList("alpha", "beta", "gamma")),
                "已经是目标状态 → 无改动");
    }

    // --- 查询 / 路由 --------------------------------------------------------------

    @Test
    void wheelIsRoutedToTheTopmostLeafOnly() {
        List<ModulePanel> panels = defaultPanels();
        TestPanel alpha = (TestPanel) panels.get(0);
        TestPanel beta = (TestPanel) panels.get(1);
        DockManager manager = initManager(new TestHost(null), panels);

        // alpha 的 root 在 (8,8) 尺寸 174×142 → 标题栏 y 8..25，内容区起点 (15,25)
        // (20,30) 落在 alpha 的内容区里
        assertFalse(manager.mouseScrolled(20, 30, 1.0D), "panels that do not consume return false");
        assertEquals(1, alpha.wheelCalls);
        assertEquals(0, beta.wheelCalls);
        assertEquals(20.0D, alpha.lastWheelX);

        // 标题栏不是内容区：滚轮不该被列表吞掉
        assertFalse(manager.mouseScrolled(12, 12, 1.0D), "top padding is not content");
        assertEquals(1, alpha.wheelCalls);

        alpha.consumeWheel = true;
        assertTrue(manager.mouseScrolled(20, 30, 1.0D));
        assertEquals(2, alpha.wheelCalls);
    }

    @Test
    void contentClickIsRoutedToTheTopmostLeafAndSwallowedWhenConsumed() {
        List<ModulePanel> panels = defaultPanels();
        TestPanel alpha = (TestPanel) panels.get(0);
        DockManager manager = initManager(new TestHost(null), panels);

        // 未消费：仍然交回宿主（AE2 的槽位逻辑要靠返回值判断）
        assertFalse(manager.mouseClicked(20, 30, 0));
        assertEquals(1, alpha.clickCalls);

        // 消费：dock 吞掉，不再往下穿透
        alpha.consumeClick = true;
        assertTrue(manager.mouseClicked(20, 30, 0));
        assertEquals(2, alpha.clickCalls);

        assertFalse(manager.mouseClicked(12, 12, 0));
        assertEquals(2, alpha.clickCalls);
    }

    @Test
    void nonLeftButtonIsRoutedToPanelContentOnly() {
        List<ModulePanel> panels = defaultPanels();
        TestPanel alpha = (TestPanel) panels.get(0);
        DockManager manager = initManager(new TestHost(null), panels);
        DockRect before = rootFor(manager.workspaceSnapshot(), "alpha").bounds();

        // 右键落在内容区：交给面板（SlotFake 的清空/减半语义靠这条路由）
        assertFalse(manager.mouseClicked(20, 30, 1));
        assertEquals(1, alpha.clickCalls);

        alpha.consumeClick = true;
        assertTrue(manager.mouseClicked(20, 30, 1), "面板消费右键后 dock 吞掉");
        assertEquals(2, alpha.clickCalls);

        // 右键落在标题栏：dock 手势只认左键，这里既不拖动也不路由
        assertFalse(manager.mouseClicked(12, 12, 1));
        assertEquals(2, alpha.clickCalls);
        assertEquals(before, rootFor(manager.workspaceSnapshot(), "alpha").bounds());
    }

    @Test
    void scrollbarDragIsOwnedByThePanelUntilRelease() {
        List<ModulePanel> panels = defaultPanels();
        TestPanel alpha = (TestPanel) panels.get(0);
        DockManager manager = initManager(new TestHost(null), panels);
        DockRect before = rootFor(manager.workspaceSnapshot(), "alpha").bounds();
        alpha.consumeScrollbar = true;

        assertTrue(manager.mouseClicked(20, 30, 0), "the panel takes the scrollbar press");
        assertTrue(manager.isScrollbarDraggingForTest());
        assertEquals(1, alpha.scrollbarPressCalls);

        // 拖动期间不会变成窗口拖动：root 位置保持不变
        assertTrue(manager.mouseDragged(200, 120));
        assertEquals(1, alpha.scrollbarDragCalls);
        assertEquals(before, rootFor(manager.workspaceSnapshot(), "alpha").bounds());

        assertTrue(manager.releaseScrollbar());
        assertEquals(1, alpha.scrollbarReleaseCalls);
        assertFalse(manager.isScrollbarDraggingForTest());
        assertFalse(manager.mouseDragged(200, 120), "after release the drag is no longer owned");
    }

    @Test
    void topPanelQueriesFollowTheProjection() {
        DockManager manager = initManager(new TestHost(null), defaultPanels());

        assertEquals("alpha", manager.topPanelAt(12, 12).id());
        assertNull(manager.topPanelAt(-50, -50));
        assertEquals("gamma", manager.topPanelAt(60, 60).id());
    }

    @Test
    void panelsRegisterNoSlotsInThisStage() {
        DockManager manager = initManager(new TestHost(null), defaultPanels());
        // 本阶段没有 Container：面板不注册槽位，因此槽位渲染回调永远不会触发
        for (ModulePanel panel : manager.panelsForTest()) {
            assertTrue(panel.ownedSlotsForTest().isEmpty(), panel.id() + " must own no slots yet");
        }
    }

    @Test
    void legacyPresetIsReadOnlyAcrossOpenAttachmentMoveSaveAndReopen() throws IOException {
        Bootstrap.register();
        Path backup = temporaryDirectory.resolve("layout.json");
        Path presets = temporaryDirectory.resolve("presets.json");
        FixedHost first = new FixedHost(backup);
        first.options = FixedTerminalOptions.defaults().withRows(6).withAttachmentOffset("storage", 3, 4);
        DockManager fresh = initManager(first, fixedPanels());
        fresh.save();
        assertFalse(Files.exists(presets));
        assertEquals(1, first.uploads.size());
        byte[] bank = ("{\"version\":1,\"active\":2,\"presets\":[{},{},{\"layout\":"
                + first.uploads.get(0) + "}]}").getBytes(StandardCharsets.UTF_8);
        Files.write(presets, bank);
        Files.delete(backup);

        FixedHost host = new FixedHost(backup);
        DockManager restored = initManager(host, fixedPanels());
        assertEquals(first.options, restored.workspaceSnapshot().fixedOptions());
        assertTrue(restored.syncModuleVisible("network_toolkit", false));
        restored.save();
        assertTrue(host.uploads.isEmpty(), "automatic toolbox visibility sync must keep legacy recovery read-only");
        assertFalse(Files.exists(backup));
        assertArrayEquals(bank, Files.readAllBytes(presets));
        DockWorkspace before = restored.workspaceSnapshot();
        host.options = before.fixedOptions().withModule("network_toolkit", false);
        restored.refreshFixedViewport();
        ModulePanel storage = restored.panelsForTest().stream().filter(p -> "storage".equals(p.id()))
                .findFirst().get();
        int x = storage.x;
        int y = storage.y;
        restored.translateFixedSideRoot("storage", 7, -5);
        assertEquals(x + 7, storage.x);
        assertEquals(y - 5, storage.y);
        assertSame(before, restored.workspaceSnapshot());
        assertFalse(Files.exists(backup));
        assertTrue(host.uploads.isEmpty());
        host.options = host.options.withAttachmentOffset("storage", 10, -1);
        restored.resetLayout();
        restored.releaseScrollbar();
        restored.save();
        assertEquals(1, host.uploads.size());
        assertTrue(Files.isRegularFile(backup));
        FixedHost reopenedHost = new FixedHost(backup);
        DockManager reopened = initManager(reopenedHost, fixedPanels());
        assertEquals(host.options, reopened.workspaceSnapshot().fixedOptions());
        assertEquals(x + 7, rootFor(reopened.workspaceSnapshot(), "storage").bounds().x());
        assertEquals(y - 5, rootFor(reopened.workspaceSnapshot(), "storage").bounds().y());
        reopened.save();
        assertTrue(reopenedHost.uploads.isEmpty());
        assertArrayEquals(bank, Files.readAllBytes(presets));
    }

    @Test
    void automaticToolboxAndMaskSyncMustNotReleaseCorruptLayoutWriteGuard() throws IOException {
        Bootstrap.register();
        Path backup = temporaryDirectory.resolve("layout.json");
        FixedHost host = new FixedHost(backup);
        host.stack = new ItemStack(Items.STICK);
        assertTrue(OmniTerminalLayoutNbt.write(host.stack, "{ invalid"));
        DockManager manager = initManager(host, fixedPanels());
        assertTrue(manager.isModuleVisible("network_toolkit"));
        assertTrue(manager.syncModuleVisible("network_toolkit", false));
        Set<String> serverMask = manager.visibleModuleIds();
        serverMask.remove("storage");
        assertTrue(manager.applyVisibleModules(serverMask));
        manager.save();
        assertTrue(host.uploads.isEmpty(), "automatic visibility changes are not user edits");
        assertFalse(Files.exists(backup));
        assertEquals("{ invalid", OmniTerminalLayoutNbt.read(host.stack));
        host.options = host.options.withRows(6);
        manager.resetLayout();
        assertEquals(1, host.uploads.size());
        assertTrue(Files.exists(backup));
    }

    @Test
    void corruptItemAndBackupRecoverOldPresetWithoutSavingUntilAnEdit() throws IOException {
        Bootstrap.register();
        Path backup = temporaryDirectory.resolve("layout.json");
        Path presets = backup.resolveSibling("presets.json");
        FixedHost source = new FixedHost(backup);
        source.options = FixedTerminalOptions.defaults().withRows(7);
        initManager(source, fixedPanels()).save();
        byte[] original = ("{\"version\":1,\"presets\":[{\"layout\":"
                + source.uploads.get(0) + "}]}").getBytes(StandardCharsets.UTF_8);
        Files.write(presets, original);
        Files.write(backup, new byte[] { '{' });
        FixedHost host = new FixedHost(backup);
        host.stack = new ItemStack(Items.STICK);
        assertTrue(OmniTerminalLayoutNbt.write(host.stack, "{ invalid"));
        DockManager restored = initManager(host, fixedPanels());
        assertEquals(source.options, restored.workspaceSnapshot().fixedOptions());
        assertTrue(restored.syncModuleVisible("network_toolkit", false));
        restored.save();
        assertTrue(host.uploads.isEmpty(), "opening and closing must not replace the item with an old preset");
        assertEquals("{ invalid", OmniTerminalLayoutNbt.read(host.stack));
        assertFalse(Files.exists(backup));
        host.options = source.options.withModule("network_toolkit", false).withRows(8);
        restored.resetLayout();
        restored.save();
        assertEquals(1, host.uploads.size());
        assertArrayEquals(host.uploads.get(0).getBytes(StandardCharsets.UTF_8), Files.readAllBytes(backup));
        assertArrayEquals(original, Files.readAllBytes(presets));
    }

    @Test
    void legacyLayoutsRebuildFixedRootsOnceAndLeavePresetFilesUntouched() throws IOException {
        Bootstrap.register();
        for (int version : new int[] { 10, 11 }) {
            Path backup = temporaryDirectory.resolve("v" + version).resolve("layout.json");
            Path presets = backup.resolveSibling("presets.json");
            FixedHost source = new FixedHost(backup);
            source.options = FixedTerminalOptions.defaults().withRows(7);
            initManager(source, fixedPanels()).save();
            JsonObject layout = new JsonParser().parse(source.uploads.get(0)).getAsJsonObject();
            layout.addProperty("version", version);
            if (version == 11) {
                layout.remove("fixed");
            }
            byte[] original = ("{\"active\":0,\"presets\":[{\"layout\":" + layout + "}]}")
                    .getBytes(StandardCharsets.UTF_8);
            Files.write(presets, original);
            Files.delete(backup);
            FixedHost host = new FixedHost(backup);
            DockManager manager = initManager(host, fixedPanels());
            assertEquals(7, manager.workspaceSnapshot().roots().size());
            assertEquals(FixedTerminalOptions.defaults(), manager.workspaceSnapshot().fixedOptions());
            assertTrue(host.uploads.isEmpty(), "read-only preset migration must wait for a user edit");
            manager.save();
            assertTrue(host.uploads.isEmpty(), "closing a migrated preset must not overwrite the legacy source");
            host.options = host.options.withModule("viewcell", true);
            manager.resetLayout();
            assertTrue(manager.isModuleVisible("viewcell"));
            assertEquals(1, host.uploads.size(), "the first explicit edit writes the migrated layout once");
            FixedHost reopened = new FixedHost(backup);
            DockManager reloaded = initManager(reopened, fixedPanels());
            reloaded.save();
            assertEquals(manager.workspaceSnapshot(), reloaded.workspaceSnapshot());
            assertTrue(reopened.uploads.isEmpty());
            assertArrayEquals(original, Files.readAllBytes(presets));
        }
    }

    private static List<ModulePanel> fixedPanels() {
        List<ModulePanel> panels = new ArrayList<>();
        for (String id : Arrays.asList("repo", "interface_terminal", "crafting", "pattern", "playerinv",
                "upgrade", "crafting_management", "viewcell", "storage", "network_toolkit")) {
            panels.add(new TestPanel(id, 18, 18, 40, 60));
        }
        return panels;
    }

    private static final class FixedHost extends TestHost {
        private final Path backup;
        private final List<String> uploads = new ArrayList<>();
        private FixedTerminalOptions options = FixedTerminalOptions.defaults();
        private ItemStack stack = ItemStack.EMPTY;

        private FixedHost(Path backup) {
            super(null);
            this.backup = backup;
        }

        @Override
        public DockLayoutPersistence createPersistence(DockLayoutCodec codec) {
            return new TerminalNbtDockLayoutStore(codec, () -> stack, uploads::add,
                    new AtomicFileDockLayoutStore(backup, codec));
        }

        @Override
        public FixedTerminalOptions fixedOptions() {
            return options;
        }

        @Override
        public DockWorkspace createDefaultWorkspace(ModuleCatalog catalog, LegacyMigrationContext geometry,
                UnaryOperator<DockWorkspace> shellFit) {
            return SplicedTermDefaultLayout.create(catalog, geometry, shellFit, options);
        }
    }

    private static class TestHost implements DockHost {
        private final DockLayoutPersistence persistence;
        private int width = SCREEN_WIDTH;
        private int height = SCREEN_HEIGHT;
        private int redrawRequests;

        private TestHost(DockLayoutPersistence persistence) {
            this.persistence = persistence;
        }

        @Override
        public int screenWidth() {
            return width;
        }

        @Override
        public int screenHeight() {
            return height;
        }

        @Override
        public DockLayoutPersistence createPersistence(DockLayoutCodec codec) {
            return persistence;
        }

        @Override
        public DockWorkspace createDefaultWorkspace(ModuleCatalog catalog, LegacyMigrationContext geometry,
                UnaryOperator<DockWorkspace> shellFit) {
            return DockHost.super.createDefaultWorkspace(catalog, geometry, shellFit)
                    .withFixedOptions(fixedOptions());
        }
        @Override
        public void requestRedraw() {
            redrawRequests++;
        }
    }

    /** 宿主：把编解码器包进真实的原子文件存储。 */
    private static final class HostWithStore extends TestHost {
        private final Path file;

        private HostWithStore(Path file) {
            super(null);
            this.file = file;
        }

        @Override
        public DockLayoutPersistence createPersistence(DockLayoutCodec codec) {
            return new AtomicFileDockLayoutStore(file, codec);
        }
    }

    // --- MEST 静态判定（工作区层面的可见性） ---------------------------------------

    @Test
    void panelWidgetAreaIsHiddenWhenAnyHigherVisibleRootOverlapsIt() {
        FloatingRoot owner = leafRoot("root-owner", "leaf-owner", "owner", new DockRect(0, 0, 100, 80), true);
        FloatingRoot higher = leafRoot("root-higher", "leaf-higher", "higher", new DockRect(80, 0, 100, 80), true);

        assertFalse(DockManager.isAreaUnobscured(
                workspaceOf(Arrays.asList(owner, higher)), owner.rootId(), new DockRect(82, 1, 16, 18)));
        assertTrue(DockManager.isAreaUnobscured(
                workspaceOf(Arrays.asList(owner, higher)), owner.rootId(), new DockRect(60, 1, 16, 18)));
    }

    @Test
    void hiddenHigherRootDoesNotOccludePanelWidgets() {
        FloatingRoot owner = leafRoot("root-owner", "leaf-owner", "owner", new DockRect(0, 0, 100, 80), true);
        FloatingRoot hiddenHigher = leafRoot("root-higher", "leaf-higher", "higher", new DockRect(80, 0, 100, 80),
                true);
        Map<String, ModuleLayoutPolicy> policies = new LinkedHashMap<String, ModuleLayoutPolicy>();
        policies.put("owner", new ModuleLayoutPolicy(true, true, true));
        policies.put("higher", new ModuleLayoutPolicy(false, true, true));
        DockWorkspace workspace = new DockWorkspace(Arrays.asList(owner, hiddenHigher), policies);

        assertTrue(DockManager.isAreaUnobscured(workspace, owner.rootId(), new DockRect(82, 1, 16, 18)));
    }

    private static final class TestPanel extends ModulePanel {
        private final String moduleId;
        private final int minimumWidth;
        private final int minimumHeight;
        private final int defaultWidth;
        private final int defaultHeight;
        private boolean consumeWheel;
        private int wheelCalls;
        private double lastWheelX = Double.NaN;
        private boolean consumeClick;
        private int clickCalls;
        private boolean closable = true;
        private boolean consumeScrollbar;
        private int scrollbarPressCalls;
        private int scrollbarDragCalls;
        private int scrollbarReleaseCalls;
        private boolean scrollbarDragging;
        private int layoutCommits;

        private TestPanel(String moduleId, int minimumWidth, int minimumHeight, int defaultWidth,
                int defaultHeight) {
            this.moduleId = moduleId;
            this.minimumWidth = minimumWidth;
            this.minimumHeight = minimumHeight;
            this.defaultWidth = defaultWidth;
            this.defaultHeight = defaultHeight;
        }

        @Override
        public String id() {
            return moduleId;
        }

        @Override
        public String title() {
            return moduleId;
        }

        @Override
        public int minWidth() {
            return minimumWidth;
        }

        @Override
        public int minHeight() {
            return minimumHeight;
        }

        @Override
        public int defaultWidth() {
            return defaultWidth;
        }

        @Override
        public int defaultHeight() {
            return defaultHeight;
        }

        @Override
        public void layoutSlots() {
            layoutCommits++;
        }

        @Override
        public boolean mouseScrolled(double mx, double my, double scrollY) {
            wheelCalls++;
            lastWheelX = mx;
            return consumeWheel;
        }

        @Override
        public boolean mouseClicked(double mx, double my, int button) {
            clickCalls++;
            return consumeClick;
        }

        @Override
        public boolean scrollbarPressed(double mx, double my) {
            scrollbarPressCalls++;
            scrollbarDragging = consumeScrollbar;
            return consumeScrollbar;
        }

        @Override
        public boolean scrollbarDragged(double mx, double my) {
            scrollbarDragCalls++;
            return scrollbarDragging;
        }

        @Override
        public void scrollbarReleased() {
            scrollbarReleaseCalls++;
            scrollbarDragging = false;
        }

        @Override
        public boolean scrollbarDragging() {
            return scrollbarDragging;
        }

        @Override
        public boolean closable() {
            return closable;
        }
    }

    @Test
    void areaMustBelongToTheOwningRoot() {
        FloatingRoot owner = leafRoot("root-owner", "leaf-owner", "owner", new DockRect(0, 0, 100, 80), true);

        assertFalse(DockManager.isAreaUnobscured(
                workspaceOf(Collections.singletonList(owner)), owner.rootId(), new DockRect(90, 1, 16, 18)));
        assertFalse(DockManager.isAreaUnobscured(
                workspaceOf(Collections.singletonList(owner)), "missing", new DockRect(10, 1, 16, 18)));
    }

    @Test
    void workspacesWithUnknownModulesAreRejectedInsteadOfSilentlyPatched() {
        // DockManager 只负责注册当前模块集；工作区里的模块集合与 catalog 不一致时，引擎抛错而不是静默修补
        DockWorkspace extra = workspaceOf(Arrays.asList(
                leafRoot("root-a", "leaf-a", "alpha", new DockRect(10, 10, 160, 110), false),
                leafRoot("root-b", "leaf-b", "beta", new DockRect(200, 10, 180, 140), false),
                leafRoot("root-c", "leaf-c", "gamma", new DockRect(400, 10, 150, 120), false),
                leafRoot("root-d", "leaf-d", "delta", new DockRect(600, 10, 100, 80), false)));
        FakePersistence persistence = new FakePersistence(extra.withFixedOptions(FixedTerminalOptions.defaults()));

        boolean threw = false;
        try {
            initManager(new TestHost(persistence), defaultPanels());
        } catch (RuntimeException e) {
            threw = true;
        }
        assertTrue(threw, "a workspace with unknown modules must not be projected");
    }
}

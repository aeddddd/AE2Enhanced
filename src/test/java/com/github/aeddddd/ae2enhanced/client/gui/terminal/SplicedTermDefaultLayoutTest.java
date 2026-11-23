package com.github.aeddddd.ae2enhanced.client.gui.terminal;

import com.github.aeddddd.ae2enhanced.client.gui.panel.*;
import com.github.aeddddd.ae2enhanced.container.SplicedTermModules;
import com.github.aeddddd.ae2enhanced.dock.model.*;
import com.github.aeddddd.ae2enhanced.dock.workspace.DockLayoutCodec;
import com.github.aeddddd.ae2enhanced.dock.workspace.DockLayoutFormatException;
import com.github.aeddddd.ae2enhanced.dock.workspace.LegacyMigrationContext;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

/** 固定五区布局：模块切换不再重建可拖动的 MEST 窗口。 */
class SplicedTermDefaultLayoutTest {
    private static ModuleCatalog catalog() {
        Map<String, ModuleMetrics> entries = new LinkedHashMap<String, ModuleMetrics>();
        add(entries, RepoPanel.MODULE_ID, 190, 107);
        add(entries, SplicedTermModules.INTERFACE_TERMINAL_ID, 190, 53);
        add(entries, PlayerInvPanel.MODULE_ID, 176, 99);
        add(entries, CraftingPanel.MODULE_ID, 174, 81);
        add(entries, PatternEncodingPanel.MODULE_ID, 195, 81);
        add(entries, UpgradePanel.MODULE_ID, 23, 102);
        add(entries, CraftingManagementPanel.MODULE_ID, 23, 102);
        add(entries, StoragePanel.MODULE_ID, 59, 66);
        add(entries, NetworkToolkitPanel.MODULE_ID, 59, 66);
        add(entries, ViewCellPanel.MODULE_ID, 23, 102);
        return new ModuleCatalog(entries);
    }

    private static void add(Map<String, ModuleMetrics> entries, String id, int width, int height) {
        entries.put(id, new ModuleMetrics(new DockSize(width, height), new DockSize(width, height)));
    }

    private static DockWorkspace create(FixedTerminalOptions options) {
        return SplicedTermDefaultLayout.create(catalog(),
                LegacyMigrationContext.currentDockDefaults(854, 480), UnaryOperator.identity(), options);
    }

    private static DockRect visible(DockWorkspace workspace, String moduleId) {
        LayoutProjection projection = new LayoutEngine(catalog(), new LayoutStyle(DockInsets.NONE, 0)).project(workspace);
        for (FloatingRoot root : workspace.roots()) {
            for (LeafNode leaf : LayoutTrees.leaves(root.content())) {
                if (leaf.moduleId().equals(moduleId)) {
                    assertTrue(projection.visibleLeaf(leaf.nodeId()).isPresent(), moduleId + " 应可见");
                    return projection.visibleLeaf(leaf.nodeId()).get().bounds();
                }
            }
        }
        return fail("缺少模块 " + moduleId);
    }

    @Test
    void defaultsUseExactMainFooterAndAttachmentRoots() {
        DockWorkspace workspace = create(FixedTerminalOptions.defaults());
        assertEquals(7, workspace.roots().size());
        assertEquals("fixed-main", workspace.roots().get(0).rootId());
        assertEquals("fixed-footer", workspace.roots().get(1).rootId());
        // 主体单独居中（与普通终端一致）：(854-195)/2 = 329；附件挂在主体右侧。
        // 存储栏 59×66 槽格 + 上方 10px 动作栏 = 66×76；工具在下方竖排。
        assertEquals(new DockRect(329, 96, 195, 107), workspace.roots().get(0).bounds());
        assertEquals(new DockRect(329, 203, 195, 180), workspace.roots().get(1).bounds());
        assertEquals(new DockRect(526, 96, 30, 102), workspace.roots().get(2).bounds());
        assertEquals(new DockRect(556, 96, 30, 102), workspace.roots().get(3).bounds());
        assertEquals(new DockRect(586, 96, 23, 102), workspace.roots().get(4).bounds());
        assertEquals(new DockRect(505, 273, 66, 76), workspace.roots().get(5).bounds());
        assertEquals(new DockRect(505, 351, 59, 66), workspace.roots().get(6).bounds());
        assertTrue(workspace.policyFor(RepoPanel.MODULE_ID).visible());
        assertTrue(workspace.policyFor(CraftingPanel.MODULE_ID).visible());
        assertTrue(workspace.policyFor(NetworkToolkitPanel.MODULE_ID).visible());
        assertFalse(workspace.policyFor(SplicedTermModules.INTERFACE_TERMINAL_ID).visible());
        assertFalse(workspace.policyFor(PatternEncodingPanel.MODULE_ID).visible());
        assertFalse(workspace.policyFor(ViewCellPanel.MODULE_ID).visible());
        assertEquals(5, (visible(workspace, RepoPanel.MODULE_ID).height() - 17) / 18);
    }

    @Test
    void repositoryAndPatternAccessKeepIndependentRowCounts() {
        FixedTerminalOptions options = FixedTerminalOptions.defaults()
                .withListMode(FixedTerminalOptions.ListMode.INTERFACE)
                .withRows(12).withWorkspace(FixedTerminalOptions.WorkspaceMode.NONE);
        DockWorkspace workspace = create(options);
        assertEquals(12, options.interfaceRows());
        assertEquals(5, options.repoRows());
        assertEquals(17 + 12 * 18, workspace.roots().get(0).bounds().height());
        assertEquals(99, workspace.roots().get(1).bounds().height());
        assertEquals(12, (visible(workspace, SplicedTermModules.INTERFACE_TERMINAL_ID).height() - 17) / 18);
        FixedTerminalOptions back = options.withListMode(FixedTerminalOptions.ListMode.REPO);
        assertEquals(5, back.rows());
    }

    @Test
    void wideListDoesNotChangeWorkspaceOrInventoryContentMetrics() {
        FixedTerminalOptions options = FixedTerminalOptions.defaults().withExtraColumns(6);
        DockWorkspace workspace = create(options);
        assertEquals(303, workspace.roots().get(0).bounds().width());
        assertEquals(303, visible(workspace, RepoPanel.MODULE_ID).width());
        assertEquals(174, CraftingPanel.panelWidthForGrid());
        assertEquals(176, PlayerInvPanel.panelWidthForGrid());
    }

    @Test
    void extraColumnsNeverStretchTheFooter() {
        for (int extra = 1; extra <= 6; extra++) {
            FixedTerminalOptions options = FixedTerminalOptions.defaults().withExtraColumns(extra);
            DockWorkspace workspace = create(options);
            DockRect main = workspace.roots().get(0).bounds();
            DockRect footer = workspace.roots().get(1).bounds();
            assertEquals(195 + extra * 18, main.width());
            assertEquals(195, footer.width(), "footer 不能随 extraColumns 拉伸");
        }
    }

    @Test
    void storageAndToolboxDockToFooterRightEdgeWhenListIsWider() {
        FixedTerminalOptions options = FixedTerminalOptions.defaults().withExtraColumns(2);
        DockWorkspace workspace = create(options);
        DockRect footer = workspace.roots().get(1).bounds();
        DockRect storage = workspace.roots().get(5).bounds();
        DockRect toolbox = workspace.roots().get(6).bounds();
        assertEquals(195, footer.width());
        assertEquals(footer.x() + 176, storage.x(), "存储覆盖 footer 原生右边距，不留在 overhang 外");
        assertEquals(footer.y() + 70, storage.y(), "存储在 mode-tab 竖条之下");
        assertEquals(storage.x(), toolbox.x(), "正常视口仍竖向堆叠");
        assertEquals(storage.y() + 76 + 2, toolbox.y(), "存储含 10px 动作栏");
    }

    @Test
    void smallViewportFallsBackToSeparateRightRailWithoutOverlap() {
        DockWorkspace workspace = SplicedTermDefaultLayout.create(catalog(),
                LegacyMigrationContext.currentDockDefaults(427, 240), UnaryOperator.identity(),
                FixedTerminalOptions.defaults().withRows(2));
        DockRect footer = workspace.roots().get(1).bounds();
        DockRect upgrade = workspace.roots().get(2).bounds();
        DockRect storage = workspace.roots().get(5).bounds();
        DockRect toolbox = workspace.roots().get(6).bounds();
        assertTrue(storage.x() > footer.x() + footer.width(),
                "小视口不能把 3×3 塞进 footer，否则会和 1×5 列重叠");
        assertEquals(storage.x(), toolbox.x());
        assertEquals(66, storage.height(), "小视口回退 66px 紧凑面板");
        assertEquals(storage.y() + 66 + 2, toolbox.y());
        assertTrue(storage.y() >= upgrade.y() + upgrade.height());
        assertTrue(toolbox.y() + toolbox.height() <= 240, "竖排必须留在 240px 视口内");
    }

    @Test
    void workspaceVariantsKeepThe195WideFooterBaseline() {
        for (FixedTerminalOptions.WorkspaceMode mode : FixedTerminalOptions.WorkspaceMode.values()) {
            DockWorkspace workspace = create(FixedTerminalOptions.defaults().withWorkspace(mode));
            DockRect main = workspace.roots().get(0).bounds();
            DockRect footer = workspace.roots().get(1).bounds();
            assertEquals(195, main.width());
            assertEquals(195, footer.width());
            assertEquals(mode == FixedTerminalOptions.WorkspaceMode.NONE ? 99 : 180, footer.height());
            assertTrue(workspace.policyFor(CraftingPanel.MODULE_ID).visible()
                    == (mode == FixedTerminalOptions.WorkspaceMode.CRAFTING));
            assertTrue(workspace.policyFor(PatternEncodingPanel.MODULE_ID).visible()
                    == (mode == FixedTerminalOptions.WorkspaceMode.PATTERN_CRAFTING
                    || mode == FixedTerminalOptions.WorkspaceMode.PATTERN_PROCESSING));
        }
    }

    @Test
    void fixedOptionsSurviveLayoutRoundTrip() throws DockLayoutFormatException {
        FixedTerminalOptions options = FixedTerminalOptions.defaults()
                .withListMode(FixedTerminalOptions.ListMode.INTERFACE)
                .withWorkspace(FixedTerminalOptions.WorkspaceMode.PATTERN_PROCESSING)
                .withExtraColumns(3).withModule("viewcell", true);
        DockLayoutCodec codec = new DockLayoutCodec(catalog(),
                LegacyMigrationContext.currentDockDefaults(854, 480));
        DockWorkspace decoded = codec.decode(codec.encode(create(options))).workspace();
        assertEquals(options, decoded.fixedOptions());
        assertEquals(create(options).roots(), decoded.roots());
        FixedTerminalOptions shifted = options
                .withAttachmentOffset("storage", 37, -19)
                .withAttachmentOffset("upgrade", -11, 23)
                .withMergeSameOutputs(true);
        DockWorkspace shiftedRoundTrip = codec.decode(codec.encode(create(shifted))).workspace();
        assertEquals(shifted, shiftedRoundTrip.fixedOptions());
        assertEquals(37, shifted.offset("storage").x());
        assertEquals(-19, shifted.offset("storage").y());
        assertEquals(-11, shifted.offset("upgrade").x());
        assertEquals(23, shifted.offset("upgrade").y());
        assertEquals(true, shifted.mergeSameOutputs());
        DockWorkspace normal = create(options);
        DockRect baseStorage = visible(normal, StoragePanel.MODULE_ID);
        DockRect baseUpgrade = visible(normal, UpgradePanel.MODULE_ID);
        DockWorkspace shiftedWorkspace = create(options.withAttachmentOffset("storage", 37, -19));
        DockRect storage = visible(shiftedWorkspace, StoragePanel.MODULE_ID);
        assertEquals(baseStorage.x() + 37, storage.x());
        assertEquals(baseStorage.y() - 19, storage.y());
        DockRect upgrade = visible(shiftedWorkspace, UpgradePanel.MODULE_ID);
        assertEquals(baseUpgrade.x(), upgrade.x());
        assertEquals(baseUpgrade.y(), upgrade.y());
    }
}

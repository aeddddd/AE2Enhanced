/*
 * Derived from MEST (ME Spliced Terminal)
 * https://github.com/lhy512103/MEST
 * Copyright (c) 2026 lhy512103
 * Licensed under the MIT License. See licenses/MEST-LICENSE.txt.
 */
package com.github.aeddddd.ae2enhanced.client.gui.dock;

import com.github.aeddddd.ae2enhanced.client.gui.dock.workspace.DockLayoutPersistence;
import com.github.aeddddd.ae2enhanced.dock.model.*;
import com.github.aeddddd.ae2enhanced.dock.workspace.DockLayoutCodec;
import com.github.aeddddd.ae2enhanced.dock.workspace.DockLayoutDto;
import com.github.aeddddd.ae2enhanced.dock.workspace.LegacyMigrationContext;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.util.*;
import java.util.function.UnaryOperator;

/**
 * 全能无线终端 II 的固定五区投影、遮挡、输入和布局持久化。
 * 主面和背包固定。附件的拖动由宿主处理，预览只平移视口，松手后提交布局。
 * 面板控件只接收最上层内容区的输入；滚动条独占拖动直到松手或关闭界面。
 */
public final class DockManager {
    private static final int DIVIDER_THICKNESS = 0;
    /**
     * 相邻"重叠带"之间的 z 间距；<b>必须大于槽位内容的内部 z 偏移</b>。
     *
     * <p>原版 {@code GuiContainer.drawSlot} 把物品画在
     * {@code itemRender.zLevel(100) + renderItemAndEffectIntoGUI(+50) + setupGuiTransform(100) = 250}
     * 处（AE2-UEL 的 {@code AEBaseGui} 覆写走同一条路），所以"压住某个窗口的那扇窗"必须比
     * 被压窗口的槽位内容再高 250 以上，否则被压窗口的物品会从上层窗口的框里透出来（实机 bug：
     * 抬升/遮挡窗口后物品渲染错乱）。{@code 300} 留出 {@code SLOT_CONTENT_Z} 之外的余量。</p>
     *
     * <p><b>整个 z 预算必须落在 {@code [-1000, 1000]} 内</b>：1.12.2 的 GUI 正交投影是
     * {@code ortho(0, w, h, 0, 1000, 3000)} + 模型视图 {@code translate(0, 0, -2000)}，
     * 于是世界 z 只有 {@code [-1000, 1000]} 这一段在视锥内，再深一点就会被<b>近裁剪面裁掉</b>
     * （不是深度测试失败：连绘制都没有，且不经过 z 平移的字体文字照常显示）。</p>
     *
     * <p>MEST 用的是 1.21.1 的 GUI 区间（可见 z 约 ±10000），它敢用 {@code 400/层}；移植时逐字照搬
     * 会让第 4 个窗口（{@code 3 * 400 = 1200}）整块消失。本实现另外改成<b>按重叠关系分配带</b>
     * （不重叠的窗口共用一条带），所以默认布局只占 1 条带，{@code MAX_Z_BAND = 2} 条带覆盖到
     * {@code 2 * 300 + 250 = 850}，仍在预算内。</p>
     */
    public static final float ROOT_LAYER_Z = 300.0F;
    /** 带号上限：{@code 2 * 300 + 12 + 250 = 862 ≤ 1000}，再多就只能共用最高带（牺牲层序不裁掉画面）。 */
    private static final int MAX_Z_BAND = 2;
    /** 槽位内容相对所在根的 z 偏移（叠在物品自带的 ~250 上）。 */
    public static final float SLOT_CONTENT_Z = 12.0F;
    /** 前景内容相对所在根的 z 偏移；高于槽位内容且低于下一根。 */
    private static final float FOREGROUND_Z = 288.0F;

    private static final LayoutStyle LAYOUT_STYLE = new LayoutStyle(DockInsets.NONE, DIVIDER_THICKNESS);
    private static final Logger LOGGER = LogManager.getLogger(DockManager.class);

    private final DockHost host;

    // --- 模块注册 ----------------------------------------------------------------

    private final List<ModulePanel> panels = new ArrayList<ModulePanel>();
    private final Map<String, ModulePanel> panelsByModuleId = new LinkedHashMap<String, ModulePanel>();
    private List<ModulePanel> panelsView = Collections.emptyList();

    /** {@code LayoutTrees.leaves(root.content())} 的热路径缓存，投影重建时清空。 */
    private final Map<String, List<LeafNode>> leavesCache = new HashMap<String, List<LeafNode>>();

    // --- 布局核心 ----------------------------------------------------------------

    private ModuleCatalog catalog;
    private ModuleCatalog persistenceCatalog;
    private DockWorkspaceEditor editor;
    private LayoutEngine layoutEngine;
    private LegacyMigrationContext migrationContext;
    private final DockSession dockSession = new DockSession();

    private DockWorkspace viewportWorkspace;
    private LayoutProjection projection;
    private boolean projectionDirty;
    private int structureVersion;
    private int screenWidth;
    private final PanelLayoutReconciler panelLayoutReconciler = new PanelLayoutReconciler();
    private int screenHeight;

    private RootStack rootStack;
    private ModulePanel scrollbarDragPanel;

    public DockManager(DockHost host) {
        if (host == null) {
            throw new NullPointerException("host");
        }
        this.host = host;
    }

    public boolean isEmpty() {
        return panels.isEmpty();
    }

    static boolean isAreaUnobscured(DockWorkspace workspace, String ownerRootId, DockRect area) {
        return new RootStack(workspace, null, MAX_Z_BAND).isAreaUnobscured(ownerRootId, area);
    }

    private DockWorkspace workspace() {
        return dockSession.workspace();
    }

    private static String fixedAttachmentRootId(String moduleId) {
        if ("upgrade".equals(moduleId)) return "fixed-upgrade";
        if ("crafting_management".equals(moduleId)) return "fixed-status";
        if ("viewcell".equals(moduleId)) return "fixed-viewcell";
        if ("storage".equals(moduleId)) return "fixed-storage";
        if ("network_toolkit".equals(moduleId)) return "fixed-toolbox";
        return null;
    }

    /** 按宿主当前的固定设置重新生成布局。 */
    public void resetLayout() {
        if (persistenceCatalog == null || migrationContext == null) {
            return;
        }
        DockWorkspace defaults = host.createDefaultWorkspace(
                persistenceCatalog, migrationContext, UnaryOperator.identity());
        if (defaults != null) {
            replaceWorkspace(defaults, true, true);
            save();
        }
    }

    /**
     * 注册模块面板、按宿主尺寸构建布局并载入持久化布局。
     *
     * <p>加载语义与 MEST 一致：损坏文档被隔离/标记时（{@code lastLoadWasCorrupt}）或加载抛异常时，
     * 进入"禁止回写"状态（{@code DockSession} 的写保护状态），直到用户做出一次真实布局
     * 编辑才解除——这样恢复出来的默认布局不会覆写用户那份待人工检查的原文件。</p>
     */
    public void init(List<ModulePanel> initialPanels) {
        if (initialPanels == null || initialPanels.isEmpty()) {
            throw new IllegalArgumentException("at least one module panel is required");
        }
        this.screenWidth = positiveViewport(host.screenWidth());
        this.screenHeight = positiveViewport(host.screenHeight());

        panels.clear();
        panelsByModuleId.clear();
        for (ModulePanel panel : initialPanels) {
            if (panel == null) {
                throw new NullPointerException("module panel");
            }
            if (panelsByModuleId.putIfAbsent(panel.id(), panel) != null) {
                throw new IllegalArgumentException("duplicate module panel id: " + panel.id());
            }
            panels.add(panel);
        }
        panelsView = Collections.unmodifiableList(new ArrayList<ModulePanel>(panels));

        migrationContext = LegacyMigrationContext.currentDockDefaults(screenWidth, screenHeight);
        catalog = createCatalog(panels, DockInsets.NONE);
        persistenceCatalog = createCatalog(panels, migrationContext.rootInsets());
        editor = new DockWorkspaceEditor(catalog);
        layoutEngine = new LayoutEngine(catalog, LAYOUT_STYLE);
        // codec 用真实 catalog（不含 legacy v1 内边距）：persistenceCatalog 的每个模块尺寸都比面板真实
        // 尺寸小 rootInsets（7,25,7,7），拿它做"多叶窗口按内容尺寸重算"会把窗口缩掉 14/32px，
        // 与默认布局构造（真实尺寸）不一致 → 读回后叶子溢出 root（实机表现为面板背景/按钮跑到窗口框外）。
        // v1 文档的坐标迁移由 migrationContext 负责，与这里的 catalog 口径无关。
        DockLayoutCodec codec = new DockLayoutCodec(catalog, migrationContext);
        DockLayoutPersistence persistence = host.createPersistence(codec);
        dockSession.attach(persistence);

        boolean loadedCurrentLayout = false;
        boolean rewriteMigratedLayout = false;
        dockSession.setPersistenceBlocked(false);
        if (persistence != null) {
            try {
                Optional<DockLayoutCodec.DecodedLayout> loaded = persistence.load();
                if (persistence.lastLoadWasCorrupt()) {
                    dockSession.setPersistenceBlocked(!loaded.isPresent());
                    LOGGER.warn("Dock layout source is corrupt; recovered={}: {}", loaded.isPresent(),
                            persistence.lastQuarantinedPath().<Object>map(Object::toString)
                                    .orElse("terminal item NBT (omni_layout)"));
                }
                // 旧预设仅作只读兜底，迁移和自动同步不得先于用户编辑写回。
                if (persistence.lastLoadFromLegacyPreset()) {
                    dockSession.setPersistenceBlocked(true);
                }
                if (loaded.isPresent()) {
                    DockLayoutCodec.DecodedLayout decoded = loaded.get();
                    if (decoded.sourceVersion() < 11 || decoded.workspace().fixedOptions() == null) {
                        dockSession.replace(host.createDefaultWorkspace(persistenceCatalog, migrationContext,
                                UnaryOperator.identity()));
                        rewriteMigratedLayout = true;
                        loadedCurrentLayout = false;
                    } else {
                        dockSession.replace(decoded.workspace());
                        rewriteMigratedLayout = decoded.needsRewrite() || persistence.lastLoadNeedsRepair();
                        loadedCurrentLayout = !rewriteMigratedLayout;
                    }
                } else {
                    dockSession.replace(host.createDefaultWorkspace(persistenceCatalog, migrationContext,
                            UnaryOperator.identity()));
                }
            } catch (IOException | RuntimeException e) {
                LOGGER.warn("Failed to load dock layout v{}, using defaults", DockLayoutDto.CURRENT_VERSION, e);
                // This also covers a failed quarantine move. In that case the original file may still
                // exist, so it is especially important that a later close hook cannot overwrite it.
                dockSession.setPersistenceBlocked(true);
                dockSession.replace(host.createDefaultWorkspace(persistenceCatalog, migrationContext,
                        UnaryOperator.identity()));
            }
        } else {
            dockSession.replace(host.createDefaultWorkspace(persistenceCatalog, migrationContext,
                    UnaryOperator.identity()));
        }

        viewportWorkspace = fitRootsToViewport(clampWorkspaceToViewport(workspace()));
        dockSession.initializeRevision(1L, loadedCurrentLayout);
        projectionDirty = true;
        structureVersion++;
        ensureProjection();
        if (ensureAnchoredVisible()) {
            save();
        } else if (rewriteMigratedLayout && !dockSession.isPersistenceBlocked()) {
            save();
        }
    }

    /** 视口变化（窗口缩放）时调用：只重算 transient 投影，不动持久化几何。 */
    public void updateViewport(int newScreenWidth, int newScreenHeight) {
        int newWidth = positiveViewport(newScreenWidth);
        int newHeight = positiveViewport(newScreenHeight);
        if (this.screenWidth == newWidth && this.screenHeight == newHeight) {
            return;
        }
        this.screenWidth = newWidth;
        this.screenHeight = newHeight;
        if (migrationContext != null) {
            migrationContext = new LegacyMigrationContext(
                    migrationContext.rootInsets(), migrationContext.dividerThickness(),
                    migrationContext.tileStartX(), migrationContext.tileStartY(), migrationContext.tileStep(),
                    newWidth, newHeight);
        }
        if (workspace() == null) {
            return;
        }
        relayoutFixedViewport();
    }

    /**
     * 固定五区的单附件拖动预览：只平移指定附件 root，主面/其他附件不动。
     * 松手时宿主把该附件的最终偏移写入 FixedTerminalOptions 并 save。
     */
    public void translateFixedSideRoot(String moduleId, int dx, int dy) {
        if (moduleId == null || (dx == 0 && dy == 0) || viewportWorkspace == null) {
            return;
        }
        String rootId = fixedAttachmentRootId(moduleId);
        if (rootId == null) {
            return;
        }
        DockWorkspace base = viewportWorkspace;
        List<FloatingRoot> roots = new ArrayList<FloatingRoot>();
        for (FloatingRoot root : base.roots()) {
            if (!rootId.equals(root.rootId())) {
                roots.add(root);
                continue;
            }
            DockRect b = root.bounds();
            int x = Math.max(0, Math.min(screenWidth - b.width(), b.x() + dx));
            int y = Math.max(0, Math.min(screenHeight - b.height(), b.y() + dy));
            roots.add(root.withBounds(new DockRect(x, y, b.width(), b.height())));
        }
        viewportWorkspace = base.withRoots(roots);
        projectionDirty = true;
        ensureProjection();
    }

    public void refreshFixedViewport() {
        relayoutFixedViewport();
        flushPanelLayouts();
    }

    private void relayoutFixedViewport() {
        if (persistenceCatalog == null || migrationContext == null || workspace() == null) {
            return;
        }
        LegacyMigrationContext geometry = new LegacyMigrationContext(
                migrationContext.rootInsets(), migrationContext.dividerThickness(),
                migrationContext.tileStartX(), migrationContext.tileStartY(), migrationContext.tileStep(),
                screenWidth, screenHeight);
        DockWorkspace defaults = host.createDefaultWorkspace(
                persistenceCatalog, geometry, UnaryOperator.identity());
        // 固定五区的可见性权威是 FixedTerminalOptions（defaults 已由宿主按 options 生成）。
        // 不能再拿旧 canonical workspace 的 policy 覆盖：用户刚在设置里打开 viewcell 时，
        // 旧 policy 仍是 false，会在 relayout 时把刚打开的附件又关掉。
        Map<String, ModuleLayoutPolicy> policies =
                new LinkedHashMap<String, ModuleLayoutPolicy>(defaults.policies());
        viewportWorkspace = fitRootsToViewport(
                clampWorkspaceToViewport(defaults.withPolicies(policies)));
        projectionDirty = true;
        ensureProjection();
    }

    public int structureVersionForTest() {
        return structureVersion;
    }

    /** Stable module-registration order, independent of floating-root Z order. */
    public List<ModulePanel> panelsForTest() {
        return panelsView;
    }

    private DockWorkspace fitRootsToViewport(DockWorkspace source) {
        return viewportFitter().fit(source);
    }

    /** 当前投影（必要时重建缓存）。渲染与命中测试之外，测试也用它观察"缓存是否被复用"。 */
    public LayoutProjection projectionForTest() {
        ensureProjection();
        return projection;
    }

    // --- 投影缓存 ----------------------------------------------------------------

    private ViewportFitter viewportFitter() {
        return new ViewportFitter(screenWidth, screenHeight, DockInsets.NONE, editor, layoutEngine);
    }

    public DockWorkspace workspaceSnapshot() {
        return workspace();
    }

    private void ensureProjection() {
        if (!projectionDirty || workspace() == null || viewportWorkspace == null || layoutEngine == null) {
            return;
        }
        leavesCache.clear();
        LayoutProjection next = layoutEngine.project(viewportWorkspace);
        for (FloatingRoot root : viewportWorkspace.roots()) {
            int visibleLeaves = 0;
            for (LeafNode leaf : LayoutTrees.leaves(root.content())) {
                if (next.visibleLeaf(leaf.nodeId()).isPresent()) {
                    visibleLeaves++;
                }
            }
            boolean composite = visibleLeaves > 1;
            DockRect window = composite ? root.bounds() : null;
            for (LeafNode leaf : LayoutTrees.leaves(root.content())) {
                ModulePanel panel = panelsByModuleId.get(leaf.moduleId());
                if (panel == null) {
                    continue;
                }
                Optional<LayoutProjection.LeafPlacement> placement = next.visibleLeaf(leaf.nodeId());
                boolean visible = placement.isPresent();
                if (placement.isPresent()) {
                    DockRect bounds = placement.get().bounds();
                    panel.x = bounds.x();
                    panel.y = bounds.y();
                    panel.width = bounds.width();
                    panel.height = bounds.height();
                }
                panel.visible = visible;
                panel.fixedContentOffsetY = 0;
                if ("repo".equals(panel.id()) || "interface_terminal".equals(panel.id())) {
                    panel.fixedContentOffsetY = 10;
                } else if ("crafting".equals(panel.id()) || "pattern".equals(panel.id())) {
                    panel.fixedContentOffsetY = 8;
                } else if ("playerinv".equals(panel.id())) {
                    panel.fixedContentOffsetY = 7;
                }
                panel.splicedWindow = window;
            }
        }
        projection = next;
        rootStack = new RootStack(viewportWorkspace, next, MAX_Z_BAND);
        projectionDirty = false;
    }

    public void flushPanelLayouts() {
        ensureProjection();
        panelLayoutReconciler.reconcile(projection, panels);
    }

    /** 本轮布局是否有可见的固定（非浮动）窗口；工具栏类 chrome 依赖该不变量。 */
    public boolean hasVisibleAnchored() {
        return hasVisibleAnchored(workspace());
    }

    private boolean hasVisibleAnchored(DockWorkspace candidate) {
        if (catalog == null || candidate == null) {
            return true;
        }
        for (FloatingRoot root : candidate.roots()) {
            if (!root.floating() && hasVisibleModule(candidate, root)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasVisibleModule(DockWorkspace candidate, FloatingRoot root) {
        for (LeafNode leaf : LayoutTrees.leaves(root.content())) {
            if (candidate.policyFor(leaf.moduleId()).visible()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Saved layouts from before the anchored-group rule can leave every visible window floating,
     * which hides the toolbar (and any anchored chrome). Recover by pinning one panel back.
     *
     * @return true 表示本次调用修改了布局（调用方应落盘）
     */
    public boolean ensureAnchoredVisible() {
        if (workspace() == null || hasVisibleAnchored()) {
            return false;
        }
        ModulePanel pick = null;
        for (ModulePanel panel : panels) {
            if (workspace().policyFor(panel.id()).visible()) {
                pick = panel;
                break;
            }
        }
        if (pick == null && !panels.isEmpty()) {
            pick = panels.get(0);
        }
        if (pick == null) {
            return false;
        }
        LeafNode leaf = leafForPanel(pick);
        DockWorkspace next = workspace();
        if (!next.policyFor(pick.id()).visible()) {
            next = editor.setLeafVisible(next, leaf.nodeId(), true, null, null, null);
        }
        next = editor.setRootMode(next, rootContainingNode(next, leaf.nodeId()).rootId(), false, false);
        replaceWorkspace(next, true, false);
        return hasVisibleAnchored();
    }

    // --- 工作区替换与持久化编排 ---------------------------------------------------

    private void replaceWorkspace(DockWorkspace changed, boolean structural, boolean userEdit) {
        if (changed.equals(workspace())) {
            return;
        }
        dockSession.replace(changed);
        viewportWorkspace = clampWorkspaceToViewport(changed);
        dockSession.markChanged(userEdit);
        projectionDirty = true;
        if (structural) {
            structureVersion++;
            host.requestRedraw();
        }
        ensureProjection();
    }

    private DockWorkspace clampWorkspaceToViewport(DockWorkspace source) {
        return viewportFitter().clamp(source);
    }

    public void save() {
        dockSession.save(workspace());
    }

    // --- 模块可见性 -------------------------------------------------------

    /** 当前可见的模块 id 集合（按注册顺序）。 */
    public Set<String> visibleModuleIds() {
        ensureProjection();
        Set<String> ids = new LinkedHashSet<String>();
        for (ModulePanel panel : panelsView) {
            if (workspace() != null && workspace().policyFor(panel.id()).visible()) {
                ids.add(panel.id());
            }
        }
        return ids;
    }

    public boolean isModuleVisible(String moduleId) {
        ensureProjection();
        return workspace() != null && panelsByModuleId.containsKey(moduleId)
                && workspace().policyFor(moduleId).visible();
    }

    /** 工具栏与服务端同步只调整可见性，不解除只读恢复状态。 */
    public boolean syncModuleVisible(String moduleId, boolean visible) {
        ModulePanel panel = panelsByModuleId.get(moduleId);
        if (panel == null) {
            return false;
        }
        ensureProjection();
        LeafNode leaf = leafForPanel(panel);
        boolean currentlyVisible = workspace().policyFor(moduleId).visible();
        if (currentlyVisible == visible) {
            return false;
        }
        if (!visible) {
            if (!panel.closable()) {
                return false;
            }
            DockWorkspace candidate = editor.setLeafVisible(workspace(), leaf.nodeId(), false, null, null, null);
            if (!hasVisibleAnchored(candidate)) {
                return false;
            }
        }
        DockRect previousBounds = currentlyVisible ? projectionBounds(leaf.nodeId()) : null;
        replaceWorkspace(
                editor.setLeafVisible(workspace(), leaf.nodeId(), visible, previousBounds, null, previousBounds),
                false, false);
        save();
        host.onModuleVisibilityChanged();
        return true;
    }

    /**
     * 按服务端给定的集合批量同步可见性。
     *
     * @return 是否至少改动了一项
     */
    public boolean applyVisibleModules(Collection<String> visibleModuleIds) {
        Set<String> desired = visibleModuleIds == null
                ? Collections.<String>emptySet() : new LinkedHashSet<String>(visibleModuleIds);
        boolean changed = false;
        for (String moduleId : new ArrayList<String>(panelsByModuleId.keySet())) {
            changed |= syncModuleVisible(moduleId, desired.contains(moduleId));
        }
        return changed;
    }

    public boolean isEffectivelyVisible(ModulePanel panel) {
        if (workspace() == null || panel == null || panelsByModuleId.get(panel.id()) != panel) {
            return false;
        }
        ensureProjection();
        LeafNode leaf = leafForPanel(panel);
        return projection.isEffectivelyVisible(leaf.nodeId());
    }

    private LeafNode leafForPanel(ModulePanel panel) {
        if (panel == null || panelsByModuleId.get(panel.id()) != panel) {
            throw new IllegalArgumentException("panel is not registered with this dock");
        }
        for (FloatingRoot root : workspace().roots()) {
            for (LeafNode leaf : LayoutTrees.leaves(root.content())) {
                if (leaf.moduleId().equals(panel.id())) {
                    return leaf;
                }
            }
        }
        throw new IllegalStateException("workspace is missing module " + panel.id());
    }

    private static FloatingRoot rootContainingNode(DockWorkspace source, String nodeId) {
        for (FloatingRoot root : source.roots()) {
            if (LayoutTrees.contains(root.content(), nodeId)) {
                return root;
            }
        }
        throw new IllegalArgumentException("unknown node: " + nodeId);
    }

    // --- 交互：点击 / 拖拽 / 释放 --------------------------------------------------

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        ModulePanel leaf = topLeafAt(mouseX, mouseY);
        if (leaf == null || !leaf.containsContent(mouseX, mouseY)) {
            return false;
        }
        if (leaf.scrollbarPressed(mouseX, mouseY)) {
            scrollbarDragPanel = leaf;
            return true;
        }
        return leaf.mouseClicked(mouseX, mouseY, button);
    }

    public boolean mouseDragged(double mouseX, double mouseY) {
        return scrollbarDragPanel != null && scrollbarDragPanel.scrollbarDragged(mouseX, mouseY);
    }

    public boolean releaseScrollbar() {
        if (scrollbarDragPanel == null) {
            return false;
        }
        scrollbarDragPanel.scrollbarReleased();
        scrollbarDragPanel = null;
        return true;
    }
    /**
     * 滚轮：路由给光标下<strong>最上层且命中内容区</strong>的叶子面板（MEST 由屏幕层做同样的事情）。
     *
     * <p>只认内容区：标题栏上的滚轮属于窗口 chrome，不该被列表吞掉。</p>
     */
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        ModulePanel leaf = topLeafAt(mouseX, mouseY);
        if (leaf == null || !leaf.containsContent(mouseX, mouseY)) {
            return false;
        }
        return leaf.mouseScrolled(mouseX, mouseY, scrollY);
    }

    /** 是否有面板正在拖拽自己的滚动条（宿主可据此跳过 AE2 的槽位拖拽逻辑）。 */
    public boolean isScrollbarDraggingForTest() {
        return scrollbarDragPanel != null;
    }

    /**
     * Returns a leaf in the topmost floating root at the point. On a divider, returns a representative
     * leaf from that root so the host still blocks click-through.
     */
    public ModulePanel topPanelAt(double mouseX, double mouseY) {
        ensureProjection();
        FloatingRoot root = topRootAt(mouseX, mouseY);
        if (root == null) {
            return null;
        }
        ModulePanel exact = leafAt(root, mouseX, mouseY);
        if (exact != null) {
            return exact;
        }
        for (LeafNode leaf : leavesOf(root)) {
            if (projection.visibleLeaf(leaf.nodeId()).isPresent()) {
                return panelsByModuleId.get(leaf.moduleId());
            }
        }
        return null;
    }

    public ModulePanel topLeafAt(double mouseX, double mouseY) {
        ensureProjection();
        FloatingRoot root = topRootAt(mouseX, mouseY);
        return root == null ? null : leafAt(root, mouseX, mouseY);
    }

    /**
     * 面板所在根的绘制 z。
     *
     * <p>宿主在 {@code dock.render} 之外自绘某个面板的内容（例如 repo 的搜索框）时，必须把这一层
     * 平移过去：1.12.2 的 GUI 开着深度测试，z 比本窗口小的绘制会被本窗口背景挡掉。</p>
     */
    public float paintZOf(ModulePanel panel) {
        if (panel == null) {
            return 0.0F;
        }
        ensureProjection();
        LeafNode leaf = leafForPanel(panel);
        FloatingRoot host = rootContainingNode(viewportWorkspace, leaf.nodeId());
        return host == null ? 0.0F : paintZOf(host);
    }

    /** 根的 chrome z（= 重叠带号 × {@link #ROOT_LAYER_Z}）。 */
    public float paintZOf(FloatingRoot root) {
        return zBandOf(root) * ROOT_LAYER_Z;
    }

    /**
     * 根所在的"重叠带"：不重叠的窗口共用一条带，互相重叠的窗口按绘制顺序逐带递增。
     *
     * <p>带号 = 绘制顺序里"与它重叠且画得更早"的根的最大带号 + 1，因此对任意一对重叠的根，
     * 后画的带号一定更大 —— 与 {@link #paintOrderRoots()} 的 z 序（以及点击命中的最上层判定）
     * 完全一致，不会出现"看着在上面、点着却在下面"。</p>
     *
     * <p>用重叠关系而不是"绘制序号"分配带，是为了不浪费 z 预算：1.12.2 的 GUI 只有 ±1000，
     * 而槽位内容自带 ~250 的内部偏移（见 {@link #ROOT_LAYER_Z}），按序号分配的话 4 个窗口就超界；
     * 按重叠关系分配时，平铺的默认布局只占 1 条带。</p>
     */
    private int zBandOf(FloatingRoot target) {
        ensureProjection();
        return rootStack.bandOf(target.rootId());
    }

    /**
     * Whether an area owned by a panel is fully inside its visible leaf and not covered by any higher
     * floating root.
     *
     * <p>阶段 2 接入原生控件（物品格、滚动条等）时，凡是渲染在 dock 之后的控件都要先问这里，
     * 否则它会穿透到上一层窗口之上。</p>
     */
    public boolean isAreaUnobscured(ModulePanel panel, DockRect area) {
        ensureProjection();
        LeafNode leaf = leafForPanel(panel);
        LayoutProjection.LeafPlacement placement = projection.visibleLeaf(leaf.nodeId()).orElse(null);
        if (placement == null || !contains(placement.bounds(), area)) {
            return false;
        }
        String ownerRootId = rootContainingNode(viewportWorkspace, leaf.nodeId()).rootId();
        return rootStack.isAreaUnobscured(ownerRootId, area);
    }
    private List<FloatingRoot> paintOrderRoots() {
        ensureProjection();
        return rootStack.roots();
    }

    // --- 渲染 --------------------------------------------------------------------

    /**
     * 背景层：按绘制顺序画每个根的外框、面板内容和槽位。
     *
     * <p>Z 序：每个根占一条"重叠带"（{@link #paintZOf(FloatingRoot)} = 带号 × {@link #ROOT_LAYER_Z}），
     * 同一根内部再按固定偏移分层；带内则靠调用顺序（后画的在上）。{@link #paintOrderRoots()} 的
     * 绘制顺序与带号对重叠的窗口是一致的。</p>
     *
     * <p><b>槽位内容必须在这里画</b>（{@code slotRenderer} 非空时）：原版的"压平通道"
     * （{@code GuiContainer.drawScreen} 里对每个 slot 调一次 {@code drawSlot}）会把所有窗口的物品
     * 按槽位顺序画在<b>所有</b>窗口 chrome 之上，抬升/遮挡窗口后层级就错了。宿主因此改为
     * 按 root 顺序、在 chrome 之后立刻画本窗口的槽位内容，并把压平通道对终端槽位静音。</p>
     *
     * @param slotRenderer 宿主传入的槽位内容绘制回调（按 root 顺序调用）；无槽位传 {@code null}
     */
    public void render(int mouseX, int mouseY, float partialTicks, float zLevel,
            ModulePanel.PanelSlotRenderer slotRenderer) {
        ensureProjection();
        ModulePanel hoveredLeaf = topLeafAt(mouseX, mouseY);
        List<FloatingRoot> paintOrder = paintOrderRoots();
        for (FloatingRoot root : paintOrder) {
            float rootZ = zLevel + paintZOf(root);
            boolean composite = visibleLeafCount(root) > 1;
            if (composite) {
                for (LeafNode leaf : leavesOf(root)) {
                    ModulePanel panel = panelsByModuleId.get(leaf.moduleId());
                    if (panel == null || !projection.visibleLeaf(leaf.nodeId()).isPresent()) {
                        continue;
                    }
                    panel.renderUnderlay(routedMouse(panel, hoveredLeaf, mouseX), routedMouse(panel, hoveredLeaf, mouseY),
                            partialTicks, rootZ);
                }
            }
            if ("fixed-main".equals(root.rootId())) {
                com.github.aeddddd.ae2enhanced.client.gui.terminal.FixedTerminalChrome.drawMain(
                        root.bounds(), host.fixedOptions(), rootZ);
            } else if ("fixed-footer".equals(root.rootId())) {
                com.github.aeddddd.ae2enhanced.client.gui.terminal.FixedTerminalChrome.drawFooter(
                        root.bounds(), host.fixedOptions(), rootZ);
            }
            for (LeafNode leaf : paintLeaves(root)) {
                if (!projection.visibleLeaf(leaf.nodeId()).isPresent()) {
                    continue;
                }
                ModulePanel panel = panelsByModuleId.get(leaf.moduleId());
                if (panel == null) {
                    continue;
                }
                int routedX = routedMouse(panel, hoveredLeaf, mouseX);
                int routedY = routedMouse(panel, hoveredLeaf, mouseY);
                if (!composite) {
                    panel.renderUnderlay(routedX, routedY, partialTicks, rootZ);
                }
                panel.renderBackgroundContent(routedX, routedY, partialTicks, rootZ);
            }
            if (slotRenderer != null) {
                // 物品通道与 chrome 严格分离：只有这里开 GUI 物品光照，画完立即关掉。
                Ae2ModernArt.prepareItemLighting();
                try {
                    for (LeafNode leaf : leavesOf(root)) {
                        if (!projection.visibleLeaf(leaf.nodeId()).isPresent()) {
                            continue;
                        }
                        ModulePanel panel = panelsByModuleId.get(leaf.moduleId());
                        if (panel != null) {
                            panel.renderSlots(mouseX, mouseY, partialTicks, slotRenderer, rootZ + SLOT_CONTENT_Z);
                        }
                    }
                } finally {
                    Ae2ModernArt.finishItemLighting();
                }
            }
        }
    }

    /**
     * 前景层：叶子的前景内容，Z 高于同根背景 {@link #FOREGROUND_Z}；只有光标下的叶子收到真实坐标。
     */
    public void renderForeground(int mouseX, int mouseY, float partialTicks, float zLevel) {
        ensureProjection();
        FloatingRoot hoveredRoot = topRootAt(mouseX, mouseY);
        ModulePanel hoveredLeaf = topLeafAt(mouseX, mouseY);
        for (FloatingRoot root : paintOrderRoots()) {
            float rootZ = zLevel + paintZOf(root) + FOREGROUND_Z;
            for (LeafNode leaf : leavesOf(root)) {
                if (!projection.visibleLeaf(leaf.nodeId()).isPresent()) {
                    continue;
                }
                ModulePanel panel = panelsByModuleId.get(leaf.moduleId());
                if (panel == null) {
                    continue;
                }
                boolean hover = root == hoveredRoot && panel == hoveredLeaf;
                panel.renderForegroundContent(
                        hover ? mouseX : Integer.MIN_VALUE,
                        hover ? mouseY : Integer.MIN_VALUE,
                        partialTicks,
                        rootZ);
            }
        }
    }

    /** 只有光标下最上层的叶子收到真实坐标，避免下层窗口也画 hover 高亮。 */
    private static int routedMouse(ModulePanel panel, ModulePanel hoveredLeaf, int coordinate) {
        return panel == hoveredLeaf ? coordinate : Integer.MIN_VALUE;
    }

    // --- 内部查询 ----------------------------------------------------------------

    /** Cached equivalent of {@code LayoutTrees.leaves(root.content())} for hot paths. */
    private List<LeafNode> leavesOf(FloatingRoot root) {
        List<LeafNode> cached = leavesCache.get(root.rootId());
        if (cached == null) {
            cached = LayoutTrees.leaves(root.content());
            leavesCache.put(root.rootId(), cached);
        }
        return cached;
    }

    /** 同一根内按从上到下的顺序绘制面板。 */
    private List<LeafNode> paintLeaves(FloatingRoot root) {
        List<LeafNode> leaves = leavesOf(root);
        if (leaves.size() < 2) {
            return leaves;
        }
        List<LeafNode> ordered = new ArrayList<LeafNode>(leaves);
        ordered.sort(Comparator.comparingInt(leaf -> {
            ModulePanel panel = panelsByModuleId.get(leaf.moduleId());
            return panel == null ? 0 : panel.y;
        }));
        return ordered;
    }

    private FloatingRoot topRootAt(double mouseX, double mouseY) {
        List<FloatingRoot> order = paintOrderRoots();
        for (int i = order.size() - 1; i >= 0; i--) {
            FloatingRoot root = order.get(i);
            if (!rootEffectivelyVisible(root.rootId())) {
                continue;
            }
            if (contains(root.bounds(), mouseX, mouseY)) {
                return root;
            }
        }
        return null;
    }

    private ModulePanel leafAt(FloatingRoot root, double mouseX, double mouseY) {
        LeafNode leaf = leafNodeAt(root, mouseX, mouseY);
        return leaf == null ? null : panelsByModuleId.get(leaf.moduleId());
    }

    private LeafNode leafNodeAt(FloatingRoot root, double mouseX, double mouseY) {
        List<LeafNode> leaves = leavesOf(root);
        for (int i = leaves.size() - 1; i >= 0; i--) {
            LeafNode leaf = leaves.get(i);
            LayoutProjection.LeafPlacement placement = projection.visibleLeaf(leaf.nodeId()).orElse(null);
            if (placement == null) {
                continue;
            }
            if (contains(placement.bounds(), mouseX, mouseY)) {
                return leaf;
            }
        }
        return null;
    }

    private int visibleLeafCount(FloatingRoot root) {
        int count = 0;
        for (LeafNode leaf : leavesOf(root)) {
            if (projection.visibleLeaf(leaf.nodeId()).isPresent()) {
                count++;
            }
        }
        return count;
    }

    private boolean rootEffectivelyVisible(String rootId) {
        for (LayoutProjection.RootPlacement root : projection.roots()) {
            if (root.rootId().equals(rootId)) {
                return root.effectivelyVisible();
            }
        }
        return false;
    }

    private DockRect projectionBounds(String nodeId) {
        ensureProjection();
        return projection.boundsFor(nodeId).orElse(null);
    }

    private static boolean contains(DockRect bounds, double mouseX, double mouseY) {
        return mouseX >= bounds.x()
                && mouseX < bounds.x() + (double) bounds.width()
                && mouseY >= bounds.y()
                && mouseY < bounds.y() + (double) bounds.height();
    }

    private static boolean contains(DockRect outer, DockRect inner) {
        return inner.x() >= outer.x()
                && inner.y() >= outer.y()
                && inner.right() <= outer.right()
                && inner.bottom() <= outer.bottom();
    }

    private static int positiveViewport(int extent) {
        return Math.max(1, extent);
    }

    private static ModuleCatalog createCatalog(List<ModulePanel> source, DockInsets excludedInsets) {
        Map<String, ModuleMetrics> entries = new LinkedHashMap<String, ModuleMetrics>();
        for (ModulePanel panel : source) {
            int minimumWidth = Math.max(1, panel.minWidth() - excludedInsets.horizontal());
            int minimumHeight = Math.max(1, panel.minHeight() - excludedInsets.vertical());
            int defaultWidth = Math.max(minimumWidth, panel.defaultWidth() - excludedInsets.horizontal());
            int defaultHeight = Math.max(minimumHeight, panel.defaultHeight() - excludedInsets.vertical());
            entries.put(
                    panel.id(),
                    new ModuleMetrics(
                            new DockSize(minimumWidth, minimumHeight),
                            new DockSize(defaultWidth, defaultHeight),
                            panel.expandsVertically(),
                            panel.defaults()));
        }
        return new ModuleCatalog(entries);
    }
}

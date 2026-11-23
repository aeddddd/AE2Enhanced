package com.github.aeddddd.ae2enhanced.client.gui.terminal;

import com.github.aeddddd.ae2enhanced.client.gui.panel.*;
import com.github.aeddddd.ae2enhanced.container.SplicedTermModules;
import com.github.aeddddd.ae2enhanced.dock.model.*;
import com.github.aeddddd.ae2enhanced.dock.workspace.DockWorkspaceDefaults;
import com.github.aeddddd.ae2enhanced.dock.workspace.LegacyMigrationContext;

import java.util.*;
import java.util.function.UnaryOperator;

/**
 * 五区固定终端的唯一 Profile 构造器；不生成可拖拽的 MEST 分窗布局。
 *
 * <p>根窗口不是 union 大矩形，而是四个互不覆盖的矩形：</p>
 * <ul>
 *   <li>{@code fixed-main}：标题 + LIST，宽 {@code 195 + extraColumns*18}，高 {@code 17 + rows*18}；</li>
 *   <li>{@code fixed-footer}：工作区 + 玩家背包，恒宽 195，高 180（无工作区时 99）；</li>
 *   <li>右侧附件各占一个精确尺寸的根：升级 1×5 / 合成状态 1×5 并排，3×3 存储与网络工具并排。</li>
 * </ul>
 * <p>附件不参与 LIST 的宽度分配，{@link LayoutEngine} 也就没有机会把 1×5 或 3×3 横向拉长。</p>
 */
public final class SplicedTermDefaultLayout {

    /** 主面与右栏之间的固定间隔。 */
    public static final int RIGHT_GAP = 2;
    /** 升级卡与合成状态列必须无缝贴合：两者直接相邻，不插入间隙。 */
    public static final int ATTACHMENT_GAP = 0;
    /** 1×5 上排与 3×3 下排之间的间隔。 */
    public static final int ATTACHMENT_ROW_GAP = 2;
    /** 主面基线宽度（19.x 终端宽度）。 */
    public static final int MAIN_WIDTH = 195;
    /** footer bottom 条带真正不透明的宽度；x=176..194 是 19.x 原生右边距。 */
    public static final int FOOTER_BODY_WIDTH = 176;
    /** footer 顶部 mode-tab 竖条高度（index 0..2，22px 高、21px 步长）。 */
    public static final int MODE_TAB_STRIP_HEIGHT = 70;
    /** 工作区基线高度。 */
    public static final int WORKSPACE_HEIGHT = 81;
    /** 玩家背包区基线高度。 */
    public static final int PLAYER_HEIGHT = 99;
    /** 1×5 升级 / 状态列的固定尺寸（含右侧 7px 滚动条）。 */
    public static final int COLUMN_WIDTH = ExtraPanelMetrics.COLUMN_WIDTH;
    public static final int COLUMN_TOTAL_WIDTH = ExtraPanelMetrics.COLUMN_TOTAL_WIDTH;
    public static final int COLUMN_HEIGHT = ExtraPanelMetrics.columnHeight(5);
    /** 3×3 附件的固定尺寸（存储含滚动条与上方动作栏，网络工具不含）。 */
    public static final int GRID_WIDTH = ExtraPanelMetrics.GRID_WIDTH;
    public static final int GRID_TOTAL_WIDTH = ExtraPanelMetrics.GRID_TOTAL_WIDTH;
    public static final int GRID_HEIGHT = ExtraPanelMetrics.GRID_HEIGHT;
    public static final int STORAGE_HEIGHT = ExtraPanelMetrics.STORAGE_HEIGHT;
    /** 右栏总宽：升级+状态并排 60；存储 66；启用 viewcell 时 85。 */
    public static final int RIGHT_WIDTH = GRID_TOTAL_WIDTH;
    /** 右栏总高：上排 102 + 2 + 存储 76（含动作栏）+ 2 + 网络工具 66。 */
    public static final int RIGHT_HEIGHT = COLUMN_HEIGHT + ATTACHMENT_ROW_GAP + STORAGE_HEIGHT
            + ATTACHMENT_ROW_GAP + GRID_HEIGHT;

    private SplicedTermDefaultLayout() {
    }

    public static DockWorkspace create(ModuleCatalog catalog, LegacyMigrationContext geometry,
            UnaryOperator<DockWorkspace> shellFit) {
        return create(catalog, geometry, shellFit, FixedTerminalOptions.defaults());
    }

    public static DockWorkspace create(ModuleCatalog catalog, LegacyMigrationContext geometry,
            UnaryOperator<DockWorkspace> shellFit, FixedTerminalOptions options) {
        FixedTerminalOptions actual = options == null ? FixedTerminalOptions.defaults() : options;
        Map<String, ModuleLayoutPolicy> policies = policies(catalog, actual);

        int listHeight = 17 + actual.rows() * 18;
        int bottomHeight = actual.workspace() == FixedTerminalOptions.WorkspaceMode.NONE
                ? PLAYER_HEIGHT : WORKSPACE_HEIGHT + PLAYER_HEIGHT;
        int mainWidth = actual.mainWidth();
        int mainHeight = listHeight + bottomHeight;

        LayoutNode list = new SplitNode("fixed.main.list", DockAxis.HORIZONTAL, 0.5D,
                leaf(RepoPanel.MODULE_ID), leaf(SplicedTermModules.INTERFACE_TERMINAL_ID));
        // 即使工作区隐藏也保留叶子：WorkspaceValidator 要求模块集合与 catalog 完全一致，
        // 隐藏只由 policy 表达；垂直 split 在首子不可见时会自动整块给背包。
        LayoutNode footer = new SplitNode("fixed.footer.split", DockAxis.VERTICAL,
                ratio(WORKSPACE_HEIGHT, WORKSPACE_HEIGHT + PLAYER_HEIGHT),
                workspace(), leaf(PlayerInvPanel.MODULE_ID));

        int rightWidth = Math.max(COLUMN_TOTAL_WIDTH * 2 + ATTACHMENT_GAP,
                actual.viewCells() ? COLUMN_TOTAL_WIDTH * 2 + COLUMN_WIDTH + ATTACHMENT_GAP * 2 : 0);
        rightWidth = Math.max(rightWidth, GRID_TOTAL_WIDTH);
        // 主体（195/扩列后的主面）按普通终端的方式单独居中；右栏附件只是挂在主体右侧，
        // 不参与主面居中基准。否则附件越宽，主面越被推向左，与原版居中对不齐。
        int originX = Math.max(0, (geometry.viewportWidth() - mainWidth) / 2);
        int originY = Math.max(0, (geometry.viewportHeight() - Math.max(mainHeight, RIGHT_HEIGHT)) / 2);
        int footerY = originY + listHeight;
        int rightX = originX + mainWidth + RIGHT_GAP;
        int rightTop = originY;

        List<FloatingRoot> roots = new ArrayList<FloatingRoot>();
        roots.add(new FloatingRoot("fixed-main",
                new DockRect(originX, originY, mainWidth, listHeight), list));
        roots.add(new FloatingRoot("fixed-footer",
                new DockRect(originX, footerY, MAIN_WIDTH, bottomHeight), footer));

        AttachmentOffset upgradeOffset = actual.offset(UpgradePanel.MODULE_ID);
        AttachmentOffset statusOffset = actual.offset(CraftingManagementPanel.MODULE_ID);
        AttachmentOffset viewcellOffset = actual.offset(ViewCellPanel.MODULE_ID);
        AttachmentOffset storageOffset = actual.offset(StoragePanel.MODULE_ID);
        AttachmentOffset toolboxOffset = actual.offset(DockWorkspaceDefaults.NETWORK_TOOLKIT_MODULE);

        int statusX = rightX + COLUMN_TOTAL_WIDTH + ATTACHMENT_GAP;
        roots.add(new FloatingRoot("fixed-upgrade",
                new DockRect(rightX + upgradeOffset.x(), rightTop + upgradeOffset.y(),
                        COLUMN_TOTAL_WIDTH, COLUMN_HEIGHT), leaf(UpgradePanel.MODULE_ID)));
        roots.add(new FloatingRoot("fixed-status",
                new DockRect(statusX + statusOffset.x(), rightTop + statusOffset.y(),
                        COLUMN_TOTAL_WIDTH, COLUMN_HEIGHT), leaf(CraftingManagementPanel.MODULE_ID)));
        int viewcellX = statusX + COLUMN_TOTAL_WIDTH + ATTACHMENT_GAP;
        roots.add(new FloatingRoot("fixed-viewcell",
                new DockRect(viewcellX + viewcellOffset.x(), rightTop + viewcellOffset.y(),
                        COLUMN_WIDTH, COLUMN_HEIGHT), leaf(ViewCellPanel.MODULE_ID)));

        // 3×3 存储/网络工具贴着 footer 右缘、与 footer 顶对齐：
        // 扩列后 LIST 会比 footer 宽，若仍按 mainWidth 定位，footer 与存储之间会留下
        // 一条无功能竖条。存储/工具是真实附件，应填在这条竖条所在的 footer 侧，
        // 而不是用 PLATE 补一条假柱。
        // 3×3 附件填在 footer 原生右边距/overhang 上：左缘贴 footer 的 176px
        // 不透明主体右缘，顶部从 mode-tab 竖条（footer.y+6..+70）之下开始。
        // 这样 workspace→storage 之间不再留下无功能空白，也不与 1×5 列重叠。
        // 小视口（guiScale 2 的 240px 高）放不下“tab 竖条 + 存储/工具”完整高度，
        // 强行下移会被 shell 回弹并造成 storage/toolbox 重叠；此时退回主面右缘的
        // 独立右栏。正常 480px 视口使用 footer 右缘 dock 布局，消除空白竖条。
        boolean dockRightRailToFooter = geometry.viewportHeight() >= 300;
        int gridX = dockRightRailToFooter ? originX + FOOTER_BODY_WIDTH : rightX;
        int gridY = dockRightRailToFooter ? footerY + MODE_TAB_STRIP_HEIGHT
                : rightTop + COLUMN_HEIGHT + ATTACHMENT_ROW_GAP;
        // 240px 小视口放不下 76px 动作栏：存储回退 66px 紧凑面板（按钮浮在顶栏），
        // 工具仍竖向堆叠，整列 238px 才能留在 240px 视口内。
        int storageHeight = dockRightRailToFooter ? STORAGE_HEIGHT : GRID_HEIGHT;
        roots.add(new FloatingRoot("fixed-storage",
                new DockRect(gridX + storageOffset.x(), gridY + storageOffset.y(),
                        GRID_TOTAL_WIDTH, storageHeight), leaf(StoragePanel.MODULE_ID)));
        roots.add(new FloatingRoot("fixed-toolbox",
                new DockRect(gridX + toolboxOffset.x(),
                        gridY + storageHeight + ATTACHMENT_ROW_GAP + toolboxOffset.y(),
                        GRID_WIDTH, GRID_HEIGHT), leaf(DockWorkspaceDefaults.NETWORK_TOOLKIT_MODULE)));

        return new DockWorkspace(roots, policies,
                Collections.<String, DockSize>emptyMap(),
                Collections.<String, ContentOffset>emptyMap(), actual);
    }

    private static LayoutNode workspace() {
        return new SplitNode("fixed.footer.workspace", DockAxis.HORIZONTAL, 0.5D,
                leaf(CraftingPanel.MODULE_ID), leaf(PatternEncodingPanel.MODULE_ID));
    }

    private static double ratio(int first, int total) {
        return total <= 0 ? 0.5D : Math.max(0.01D, Math.min(0.99D, first / (double) total));
    }

    private static LeafNode leaf(String moduleId) {
        return new LeafNode(DockWorkspaceDefaults.leafNodeId(moduleId), moduleId, true);
    }

    private static Map<String, ModuleLayoutPolicy> policies(ModuleCatalog catalog, FixedTerminalOptions options) {
        Map<String, ModuleLayoutPolicy> result = new LinkedHashMap<String, ModuleLayoutPolicy>();
        for (String id : catalog.moduleIds()) {
            result.put(id, ModuleLayoutPolicy.fixed().withVisible(visible(id, options)));
        }
        return result;
    }

    private static boolean visible(String id, FixedTerminalOptions options) {
        if (id.equals(RepoPanel.MODULE_ID)) {
            return options.listMode() == FixedTerminalOptions.ListMode.REPO;
        }
        if (id.equals(SplicedTermModules.INTERFACE_TERMINAL_ID)) {
            return options.listMode() == FixedTerminalOptions.ListMode.INTERFACE;
        }
        if (id.equals(CraftingPanel.MODULE_ID)) {
            return options.workspace() == FixedTerminalOptions.WorkspaceMode.CRAFTING;
        }
        if (id.equals(PatternEncodingPanel.MODULE_ID)) {
            return options.workspace() == FixedTerminalOptions.WorkspaceMode.PATTERN_CRAFTING
                    || options.workspace() == FixedTerminalOptions.WorkspaceMode.PATTERN_PROCESSING;
        }
        return options.moduleVisible(id);
    }
}

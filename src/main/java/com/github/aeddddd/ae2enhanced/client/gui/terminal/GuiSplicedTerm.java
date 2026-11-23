package com.github.aeddddd.ae2enhanced.client.gui.terminal;

import appeng.api.config.ActionItems;
import appeng.api.config.ItemSubstitution;
import appeng.api.config.SearchBoxMode;
import appeng.api.config.Settings;
import appeng.api.storage.ITerminalHost;
import appeng.api.util.IConfigManager;
import appeng.api.util.IConfigurableObject;
import appeng.client.ActionKey;
import appeng.client.gui.AEBaseGui;
import appeng.client.gui.GuiNull;
import appeng.client.gui.widgets.GuiImgButton;
import appeng.client.gui.widgets.GuiScrollbar;
import appeng.client.gui.widgets.ISortSource;
import appeng.client.me.InternalSlotME;
import appeng.container.interfaces.IJEIGhostIngredients;
import appeng.core.AEConfig;
import appeng.core.AELog;
import appeng.core.AppEng;
import appeng.core.localization.GuiText;
import appeng.core.sync.GuiBridge;
import appeng.core.sync.network.NetworkHandler;
import appeng.core.sync.packets.PacketSwitchGuis;
import appeng.core.sync.packets.PacketValueConfig;
import appeng.util.IConfigManagerHost;
import appeng.util.Platform;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.client.JEISearchKeyHandler;
import com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt;
import com.github.aeddddd.ae2enhanced.client.gui.dock.DockHost;
import com.github.aeddddd.ae2enhanced.client.gui.dock.DockManager;
import com.github.aeddddd.ae2enhanced.client.gui.dock.ModulePanel;
import com.github.aeddddd.ae2enhanced.client.gui.dock.workspace.AtomicFileDockLayoutStore;
import com.github.aeddddd.ae2enhanced.client.gui.dock.workspace.DockLayoutPersistence;
import com.github.aeddddd.ae2enhanced.client.gui.dock.workspace.TerminalNbtDockLayoutStore;
import com.github.aeddddd.ae2enhanced.client.gui.jei.GhostIngredientTarget;
import com.github.aeddddd.ae2enhanced.client.gui.panel.*;
import com.github.aeddddd.ae2enhanced.client.gui.terminal.access.IGuiMEMonitorableAccessor;
import com.github.aeddddd.ae2enhanced.client.gui.widget.Ae2TextField;
import com.github.aeddddd.ae2enhanced.client.gui.widget.ModernImgButton;
import com.github.aeddddd.ae2enhanced.client.gui.widget.ModernTabButton;
import com.github.aeddddd.ae2enhanced.client.me.OmniItemRepo;
import com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm;
import com.github.aeddddd.ae2enhanced.container.SplicedTermModules;
import com.github.aeddddd.ae2enhanced.container.slot.RCSlotFakeCraftingMatrix;
import com.github.aeddddd.ae2enhanced.container.slot.RCSlotPatternOutputs;
import com.github.aeddddd.ae2enhanced.dock.model.*;
import com.github.aeddddd.ae2enhanced.dock.workspace.DockLayoutCodec;
import com.github.aeddddd.ae2enhanced.dock.workspace.LegacyMigrationContext;
import com.github.aeddddd.ae2enhanced.network.packet.PacketOmniLayout;
import com.github.aeddddd.ae2enhanced.network.packet.PacketOmniPageResult;
import com.github.aeddddd.ae2enhanced.network.packet.PacketOmniTermAction;
import mezz.jei.api.gui.IGhostIngredientHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.common.Loader;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * 固定五区全能无线终端，由 {@code DockManager} 提供面板投影与输入分发。
 *
 * <p>主 LIST、工作区、背包、左侧功能栏和右侧附件由 {@link FixedTerminalOptions} 决定；
 * 不提供主面拖动、分窗或 MEST 编辑器。{@code OmniItemRepo} 与搜索框在构造器创建，
 * 避免首个分页包早于 {@code initGui} 到达时丢失。槽位点击仍走 AE2 原生交互。</p>
 *
 * <p>布局持久化以终端物品 NBT 为权威并由服务端做上限校验；本地布局兜底与预设按
 * {@code storageId} 隔离在 {@code config/ae2enhanced/spliced_terminal/terminals/<storageId>/}，
 * 新终端不会继承另一把终端的布局或活动预设。</p>
 *
 * <h3>为什么父类是 {@link GuiNull} 而不是 {@link AEBaseGui}（关键，勿改回去）</h3>
 * <p>本项目的编译类路径是"混合映射"：MC/Forge 是 MCP 名，而 AE2-UEL 的 jar 保留 SRG 名
 * （{@code AEBaseGui.func_146976_a}）。于是 javac 眼里 {@code GuiContainer} 的抽象方法
 * {@code drawGuiContainerBackgroundLayer} 在 AE2 层次里<strong>没有实现</strong>，javac 会要求
 * 具体子类自己实现它；可 AE2 在 dev（重映射为 MCP 名）与生产（reobf 后同为
 * {@code func_146976_a}）两个运行时里，那个方法都是 <b>final</b>，真去实现就是
 * {@code VerifyError: overrides final method}（本终端阶段 5 首次实机冒烟就是这么炸的）。</p>
 *
 * <p>绕开这个死结的唯一干净办法是让<strong>直接父类是 AE2 里的具体类</strong>：javac 对"父类已是
 * 具体类"的情形不再追问继承来的抽象方法（它假定二进制类自身完整），而运行时用的是 AE2 自己的
 * final 实现（它会回调本类的 {@code drawBG}/{@code drawFG}）。{@code GuiNull} 是 AE2 里唯一一个
 * 构造函数只收 {@link net.minecraft.inventory.Container}、且除两个空 {@code drawFG/drawBG} 外
 * 不带任何额外字段/行为的 {@code AEBaseGui} 具体子类，因此选它当基类。
 * 项目里其它 GUI 都靠 GuiMEMonitorable/GuiUpgradeable 这类具体父类绕开同一问题；本终端要避开
 * 它们带来的 ItemRepo/搜索框/按钮等全套 UI，所以用 GuiNull 这种"空壳"具体类最合适。
 * 换成 GuiMEMonitorable/GuiUpgradeable 会重新引入 AE2 自身的 repo 与控件（与 R3 分页终端冲突）。</p>
 */
public class GuiSplicedTerm extends GuiNull
        implements IOmniTerminalGui, IConfigManagerHost, ISortSource, IJEIGhostIngredients {

    /**
     * 面板/槽位绘制的 z 基线。
     *
     * <p>注意 1.12.2 的 GUI <b>是</b>开着深度测试的（{@code setupOverlayRendering} 只清深度缓冲，
     * 不禁用深度测试），所以"谁压谁"由 z 决定，见 {@link DockManager#ROOT_LAYER_Z}。基线上再叠
     * 每个窗口的"重叠带"z。</p>
     */
    private static final float DOCK_Z = 0.0F;

    /**
     * 是否正处在"按 root 顺序画槽位内容"的通道里。
     *
     * <p>见 {@link #drawSlot}：dock 自己按窗口顺序画完某扇窗的槽位后，原版的压平通道必须跳过
     * 这些槽位，否则所有窗口的物品都会被重画在所有窗口 chrome 之上（层级全错）。</p>
     */
    private boolean drawingRootSlots;
    /** 统计用：压平通道里被跳过的终端槽位次数（harness 用它证明接管生效）。 */
    private int flatPassSkipped;

    private static final int SEARCH_FIELD_HEIGHT = 11;
    /** 搜索框记忆最大长度（与旧终端一致）。 */
    private static final int SEARCH_FIELD_MAX_LENGTH = 35;

    private final ContainerSplicedTerm omniContainer;
    private final List<ModulePanel> dockPanels = new ArrayList<ModulePanel>();
    private final DockManager dock;
    private final IConfigManager configSrc;

    private boolean dockInitialized;
    /** 固定五区里由 {@link FixedTerminalOptions} 表达显隐的附件模块（顺序与设置面板一致）。 */
    private static final String[] ATTACHMENT_MODULE_IDS = {
            UpgradePanel.MODULE_ID, CraftingManagementPanel.MODULE_ID, ViewCellPanel.MODULE_ID,
            StoragePanel.MODULE_ID, com.github.aeddddd.ae2enhanced.dock.workspace.DockWorkspaceDefaults
                    .NETWORK_TOOLKIT_MODULE};
    private FixedTerminalOptions fixedOptions = FixedTerminalOptions.defaults();

    // --- 物品仓库：repo 在构造器创建（防首包丢失），搜索框原地更新几何，滚动条面板自持 ---
    private final OmniItemRepo repo;
    private final GuiScrollbar repoScrollBar = new GuiScrollbar();
    private final RepoPanel repoPanel;
    /** 编码区自持滚动条（与 repo 一样不注册到 AEBaseGui.setScrollBar）。 */
    private final GuiScrollbar patternScrollBar = new GuiScrollbar();
    private final PatternEncodingPanel patternPanel;
    private final InterfaceTerminalPanel interfaceTerminalPanel;
    private final Ae2TextField searchField;
    private final PanelMaskSync panelMaskSync = new PanelMaskSync(this::sendPanelMask,
            this::applyRemotePanelMask);
    private final RepoQueryController repoQuery;
    private final SplicedTermWidgetLayer widgetLayer;
    private ModernTabButton craftingStatusBtn;
    private ModernImgButton clearCraftBtn;
    private ModernTabButton patternCraftTabBtn;
    private ModernTabButton patternProcessTabBtn;
    private ModernImgButton substituteEnabledBtn;
    private ModernImgButton substituteDisabledBtn;
    private ModernImgButton clearPatternBtn;
    private ModernImgButton encodeBtn;
    private ModernImgButton sortByBtn;

    private final RepoModuleSwitchHost moduleSwitchHost = new RepoModuleSwitchHost();
    private ModernImgButton viewModeBtn;
    private ModernImgButton sortDirBtn;
    private ModernImgButton searchModeBtn;
    private SplicedTermWidgetLayer.PatternWidgets patternWidgets;
    private ModernTabButton workspaceCraftTabBtn;
    private ModernTabButton workspaceReturnCraftBtn;
    private com.github.aeddddd.ae2enhanced.client.gui.widget.ModernGuiButton listSwitchBtn;
    private com.github.aeddddd.ae2enhanced.client.gui.widget.ModernGuiButton autoCollapseBtn;
    private com.github.aeddddd.ae2enhanced.client.gui.widget.ModernGuiButton settingsBtn;
    private com.github.aeddddd.ae2enhanced.client.gui.widget.ModernGuiButton fluidSubstituteBtn;
    private ModernImgButton mergeOutputsEnabledBtn;
    private ModernImgButton mergeOutputsDisabledBtn;
    private boolean settingsOpen;
    /** dev harness：tooltip 探针期间记录 drawHoveringText 调用次数与文本。 */
    private boolean harnessTooltipProbe;
    private int harnessTooltipDraws;
    private String harnessTooltipText = "";
    private int settingsOffsetX;
    private int settingsOffsetY;
    private boolean settingsDragging;
    private int settingsDragLastX;
    private int settingsDragLastY;
    private boolean sideDragging;
    private String sideDragModuleId;
    private int sideDragLastX;
    private int sideDragLastY;
    private int sideDragOffsetX;
    private int sideDragOffsetY;
    private int currentMouseX;
    private int currentMouseY;

    // dev harness 专用：强制修饰键状态（null = 用真实键盘）。正常玩家路径永远为 null。
    private Boolean harnessAltOverride;
    private Boolean harnessControlOverride;
    private Boolean harnessShiftOverride;

    public GuiSplicedTerm(InventoryPlayer inventoryPlayer, ITerminalHost host) {
        // 与 GuiOmniTerm:96-109 相同的构造模式：客户端自建容器并持有其引用
        super(new ContainerSplicedTerm(inventoryPlayer, host));
        this.omniContainer = (ContainerSplicedTerm) this.inventorySlots;
        this.configSrc = ((IConfigurableObject) this.omniContainer).getConfigManager();
        this.omniContainer.setGui(this);

        // R3：滚动条/repo 在构造器就绪（首包可能早于 initGui）。
        // 滚动条由 RepoPanel 自持（绘制/点击/拖拽都在面板内），因此不注册到 AEBaseGui.setScrollBar，
        // 避免 AE2 的单滚动条路径把滚动条画在所有窗口之上。
        this.repo = new OmniItemRepo(this.repoScrollBar, this);
        this.repo.bindContainer(this.omniContainer);

        this.searchField = createSearchField(0, 0, 90);

        // 面板在构造器里建立：R3 首个分页包可能早于 initGui 到达，面板必须已经存在
        this.repoPanel = new RepoPanel(this.omniContainer, this.repo, this.repoScrollBar, this);
        this.repoQuery = new RepoQueryController(this.repo, this.repoPanel, this.searchField,
                this.repoScrollBar, this.omniContainer, this.configSrc, this::searchBoxMode);
        this.repoPanel.setScrollListener(this.repoQuery::applyScroll);
        this.dockPanels.add(this.repoPanel);
        this.dockPanels.add(new PlayerInvPanel(omniContainer));
        this.dockPanels.add(new ViewCellPanel(omniContainer));
        this.dockPanels.add(new CraftingPanel(omniContainer));
        this.dockPanels.add(new StoragePanel(omniContainer));
        this.dockPanels.add(new UpgradePanel(omniContainer));
        this.dockPanels.add(new NetworkToolkitPanel(omniContainer));
        this.patternPanel = new PatternEncodingPanel(this.omniContainer, this.patternScrollBar, this);
        this.patternPanel.setScrollListener(this::onPatternPageChanged);
        this.dockPanels.add(this.patternPanel);
        this.dockPanels.add(new CraftingManagementPanel(this.omniContainer));
        this.interfaceTerminalPanel = new InterfaceTerminalPanel(this.omniContainer);
        this.dockPanels.add(this.interfaceTerminalPanel);
        this.dock = new DockManager(new TerminalDockHost());
        this.widgetLayer = new SplicedTermWidgetLayer(this.dock);
        this.repoPanel.setModuleSwitchHost(this.moduleSwitchHost);
    }

    /** 布局持久化读取源：本终端绑定的物品栈的客户端副本（零同步）。 */
    private ItemStack terminalItemStack() {
        return this.omniContainer.getTerminalItemStack();
    }

    /** 布局持久化写入通道：服务端校验后写进物品 NBT。 */
    private void uploadLayout(String layoutJson) {
        if (!com.github.aeddddd.ae2enhanced.container.OmniTerminalLayoutNbt.isAcceptable(layoutJson)) {
            AE2Enhanced.LOGGER.warn("[AE2E] Omni layout too large to upload ({} chars)",
                    layoutJson == null ? -1 : layoutJson.length());
            return;
        }
        AE2Enhanced.network.sendToServer(new PacketOmniLayout(layoutJson));
    }

    private static Ae2TextField createSearchField(int x, int y, int width) {
        Ae2TextField field = new Ae2TextField(0, Minecraft.getMinecraft().fontRenderer, x, y, width);
        field.setMaxStringLength(SEARCH_FIELD_MAX_LENGTH);
        field.setVisible(true);
        return field;
    }

    @Override
    public void initGui() {
        // AEBaseGui.initGui 会按 getMeSlots() 重建尾部的 SlotME（用的就是 repo 面板的网格）
        super.initGui();
        // 全屏对话框语义：GUI 原点在屏幕左上角，槽位坐标＝绝对屏幕坐标
        this.guiLeft = 0;
        this.guiTop = 0;
        this.xSize = 0;
        this.ySize = 0;
        Keyboard.enableRepeatEvents(true);

        if (!dockInitialized) {
            dock.init(dockPanels);
            dockInitialized = true;
        } else {
            dock.updateViewport(width, height);
        }
        FixedTerminalOptions persisted = this.dock.workspaceSnapshot().fixedOptions();
        if (persisted != null) {
            this.fixedOptions = persisted;
        }
        this.fixedOptions = clampOptionsToViewport(enforceToolboxAvailability(this.fixedOptions));
        this.sideDragModuleId = null;
        this.settingsDragging = false;
        this.sideDragging = false;
        dock.flushPanelLayouts();
        dock.refreshFixedViewport();
        enforceToolboxAvailability(this.fixedOptions);
        sendCraftModeForWorkspace();

        createButtons();
        layoutPanelButtons();
        layoutSearchField();
        this.repoQuery.init();
    }

    private DockWorkspace buildDefaultLayout(ModuleCatalog catalog, LegacyMigrationContext geometry,
            UnaryOperator<DockWorkspace> shellFit) {
        return SplicedTermDefaultLayout.create(catalog, geometry, shellFit, this.fixedOptions);
    }

    /** 设置小面板只提交固定配置；不存在 MEST 分窗编辑器入口。 */
    private void applyFixedOptions(FixedTerminalOptions next) {
        boolean workspaceChanged = next.workspace() != this.fixedOptions.workspace();
        this.fixedOptions = clampOptionsToViewport(enforceToolboxAvailability(next));
        this.dock.resetLayout();
        this.dock.save();
        this.dock.flushPanelLayouts();
        // 先让服务端拿到新的可见模块掩码，否则紧接着的 CraftMode 会被
        // SplicedActionRouter 以“pattern 面板不可见”拒绝，UI 永远停在另一编码页。
        pushPanelMask(localPanelMask());
        // 工作区模式是容器状态的一部分：切到处理样板时必须同时切 patternCraftMode，
        // 否则 UI 仍停在合成编码页，合并输出等处理模式控件永远不会出现。
        if (workspaceChanged) {
            sendCraftModeForWorkspace();
        }
    }

    /**
     * 把 dock 的模块显隐回写到 {@link FixedTerminalOptions}，不做任何布局重建。
     *
     * <p>模块开关行、panelMask 远端回同步都只改 dock 的 policy；固定五区的 viewport 会在
     * 拖动附件（{@code commitSideDrag}）、窗口缩放或重开界面时按 options 重建。两者不同步时，
     * 用户刚打开的 viewcell 会在下一次重建里被静默关掉。</p>
     */
    private void syncFixedOptionsFromDock() {
        if (this.dock == null) {
            return;
        }
        FixedTerminalOptions next = this.fixedOptions;
        for (String moduleId : ATTACHMENT_MODULE_IDS) {
            next = next.withModule(moduleId, this.dock.isModuleVisible(moduleId));
        }
        this.fixedOptions = enforceToolboxAvailability(next);
    }

    /** 背包里没有真实网络工具时不显示网络工具栏，也不让设置把它打开（不占位、不留空附件）。 */
    private boolean networkToolAvailable() {
        return this.omniContainer != null && !this.omniContainer.networkToolSlots().isEmpty();
    }

    private FixedTerminalOptions enforceToolboxAvailability(FixedTerminalOptions options) {
        if (options == null) {
            return null;
        }
        if (networkToolAvailable()) {
            return options;
        }
        String id = com.github.aeddddd.ae2enhanced.dock.workspace.DockWorkspaceDefaults
                .NETWORK_TOOLKIT_MODULE;
        if (this.dock != null && this.dock.isModuleVisible(id)) {
            // 读档回来的 canonical 布局可能仍带着上一局的工具栏；这里用真实可见性入口同步，
            // 避免出现 options=false 而 workspace policy=true 的撕裂状态。
            this.dock.setModuleVisible(id, false);
        }
        return options.withModule(id, false);
    }

    /** 行数不能把 footer 顶出屏幕；超出时只在当前 LIST 上钳制。 */
    private FixedTerminalOptions clampOptionsToViewport(FixedTerminalOptions options) {
        int bottom = options.workspace() == FixedTerminalOptions.WorkspaceMode.NONE ? 99 : 180;
        int maxRows = Math.max(2, Math.min(20, (height - bottom - 17 - 8) / 18));
        if (options.rows() <= maxRows) {
            return options;
        }
        return options.withRows(maxRows);
    }

    /** 工作区模式是容器状态的一部分；任何切换都必须同步，不能只同步 pattern 两种模式。 */
    private void sendCraftModeForWorkspace() {
        boolean processing = this.fixedOptions.workspace()
                == FixedTerminalOptions.WorkspaceMode.PATTERN_PROCESSING;
        AE2Enhanced.network.sendToServer(new PacketOmniTermAction("CraftMode", processing ? "1" : "0"));
    }

    /** dev harness：走与设置面板相同的固定工作区切换路径。 */
    public void harnessSetWorkspace(FixedTerminalOptions.WorkspaceMode mode) {
        applyFixedOptions(this.fixedOptions.withWorkspace(mode));
    }

    private DockRect settingsRect() {
        int x = 8;
        int y = 32;
        for (FloatingRoot root : this.dock.workspaceSnapshot().roots()) {
            if ("fixed-main".equals(root.rootId())) {
                // 右侧留出 26px 给左缘工具条，默认不遮挡排序/搜索/设置按钮。
                x = root.bounds().x() - 202;
                y = root.bounds().y() + 32;
                break;
            }
        }
        x += settingsOffsetX;
        y += settingsOffsetY;
        x = Math.max(4, Math.min(Math.max(4, width - 180), x));
        y = Math.max(4, Math.min(Math.max(4, height - 168), y));
        return new DockRect(x, y, 176, 164);
    }

    private void drawSettingsPanel(int mouseX, int mouseY) {
        if (!settingsOpen) return;
        DockRect rect = settingsRect();
        boolean pushed = com.github.aeddddd.ae2enhanced.client.gui.dock.NinePatch.pushZLevel(900.0F);
        try {
            com.github.aeddddd.ae2enhanced.client.gui.dock.NinePatch.draw(
                    rect.x(), rect.y(), rect.width(), rect.height(), 0.0F);
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            GlStateManager.disableLighting();
            int x = rect.x();
            int y = rect.y();
            this.fontRenderer.drawString(I18n.format("gui.ae2enhanced.spliced_term.settings"),
                    x + 8, y + 6, Ae2ModernArt.OUTLINE, false);

            drawSettingRow(x, y + 26, mouseX, mouseY,
                    I18n.format("gui.ae2enhanced.spliced_term.settings.rows"),
                    Integer.toString(fixedOptions.rows()), 0);
            drawSettingRow(x, y + 50, mouseX, mouseY,
                    I18n.format("gui.ae2enhanced.spliced_term.settings.columns"),
                    Integer.toString(fixedOptions.extraColumns()), 1);
            drawSettingButton(x + 8, y + 74, 160, mouseX, mouseY,
                    I18n.format("gui.ae2enhanced.spliced_term.settings.list_mode."
                            + fixedOptions.listMode().name().toLowerCase(java.util.Locale.ROOT)));
            drawSettingButton(x + 8, y + 96, 160, mouseX, mouseY,
                    I18n.format("gui.ae2enhanced.spliced_term.settings.workspace."
                            + fixedOptions.workspace().name().toLowerCase(java.util.Locale.ROOT)));
            String[] moduleIds = {"upgrade", "crafting_management", "storage", "network_toolkit", "viewcell"};
            for (int index = 0; index < moduleIds.length; index++) {
                int mx = x + 8 + (index % 2) * 92;
                int my = y + 120 + (index / 2) * 14;
                boolean available = !"network_toolkit".equals(moduleIds[index]) || networkToolAvailable();
                boolean on = available && fixedOptions.moduleVisible(moduleIds[index]);
                boolean hovered = available && mouseX >= mx && mouseY >= my && mouseX < mx + 72 && mouseY < my + 12;
                com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt.drawButton(
                        mx, my, 10, 10, hovered, available, 0.0F);
                net.minecraft.client.gui.Gui.drawRect(mx + 1, my + 1,
                        mx + (on ? 9 : 1), my + 9, on ? Ae2ModernArt.OUTLINE : Ae2ModernArt.LINE);
                String text = I18n.format("gui.ae2enhanced.spliced_term.settings.module."
                        + moduleIds[index]) + ": "
                        + I18n.format("gui.ae2enhanced.spliced_term.settings."
                        + (on ? "enabled" : "disabled"));
                this.fontRenderer.drawString(this.fontRenderer.trimStringToWidth(text, 70),
                        mx + 13, my + 1, available && on ? Ae2ModernArt.OUTLINE : Ae2ModernArt.MUTED, false);
            }
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        } finally {
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            com.github.aeddddd.ae2enhanced.client.gui.dock.NinePatch.popZLevel(pushed);
        }
    }

    private void drawSettingRow(int x, int y, int mouseX, int mouseY, String label, String value, int row) {
        this.fontRenderer.drawString(label, x + 8, y + 4, Ae2ModernArt.OUTLINE, false);
        this.fontRenderer.drawString(value, x + 146, y + 4, Ae2ModernArt.OUTLINE, false);
        drawSmallButton(x + 100, y, mouseX, mouseY, "−");
        drawSmallButton(x + 120, y, mouseX, mouseY, "+");
    }

    private void drawSmallButton(int x, int y, int mouseX, int mouseY, String glyph) {
        boolean hovered = mouseX >= x && mouseY >= y && mouseX < x + 16 && mouseY < y + 16;
        com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt.drawButton(
                x, y, 16, 16, hovered, true, 0.0F);
        this.fontRenderer.drawString(glyph, x + 5, y + 4, Ae2ModernArt.OUTLINE, false);
    }

    private void drawSettingButton(int x, int y, int width, int mouseX, int mouseY, String label) {
        boolean hovered = mouseX >= x && mouseY >= y && mouseX < x + width && mouseY < y + 16;
        com.github.aeddddd.ae2enhanced.client.gui.dock.Ae2ModernArt.drawButton(
                x, y, width, 16, hovered, true, 0.0F);
        this.fontRenderer.drawString(this.fontRenderer.trimStringToWidth(label, width - 8),
                x + 4, y + 4, Ae2ModernArt.OUTLINE, false);
    }

    private boolean settingsMouseClicked(int mouseX, int mouseY) {
        if (!settingsOpen) return false;
        DockRect rect = settingsRect();
        if (!rect.contains(mouseX, mouseY)) {
            // 关闭 popover 的这一次点击必须被消费：否则它会穿透到下面的面板/槽位，
            // 产生“点空白处关设置却打开了别的窗口”的状态异常。
            settingsOpen = false;
            return true;
        }
        int localX = mouseX - rect.x();
        int localY = mouseY - rect.y();
        if (localY < 17) {
            // 标题条是设置 popover 自己的拖动区，不参与下面的控件命中。
            settingsDragging = true;
            settingsDragLastX = mouseX;
            settingsDragLastY = mouseY;
            return true;
        }
        if (localY >= 24 && localY < 42 && localX >= 100 && localX < 140) {
            applyFixedOptions(fixedOptions.withRows(fixedOptions.rows() + (localX >= 120 ? 1 : -1)));
            return true;
        }
        if (localY >= 48 && localY < 66 && localX >= 100 && localX < 140) {
            applyFixedOptions(fixedOptions.withExtraColumns(fixedOptions.extraColumns() + (localX >= 120 ? 1 : -1)));
            return true;
        }
        if (localY >= 72 && localY < 90) {
            applyFixedOptions(fixedOptions.withListMode(
                    fixedOptions.listMode() == FixedTerminalOptions.ListMode.REPO
                            ? FixedTerminalOptions.ListMode.INTERFACE : FixedTerminalOptions.ListMode.REPO));
            return true;
        }
        if (localY >= 94 && localY < 112) {
            FixedTerminalOptions.WorkspaceMode[] modes = FixedTerminalOptions.WorkspaceMode.values();
            applyFixedOptions(fixedOptions.withWorkspace(modes[(fixedOptions.workspace().ordinal() + 1) % modes.length]));
            return true;
        }
        if (localY >= 118 && localY < 160) {
            int row = (localY - 118) / 14;
            int column = localX >= 90 ? 1 : 0;
            int index = row * 2 + column;
            String[] ids = {"upgrade", "crafting_management", "storage", "network_toolkit", "viewcell"};
            if (index >= 0 && index < ids.length
                    && (!"network_toolkit".equals(ids[index]) || networkToolAvailable())) {
                applyFixedOptions(fixedOptions.withModule(ids[index], !fixedOptions.moduleVisible(ids[index])));
            }
            return true;
        }
        return true;
    }

    // ==================== 生命周期 ====================

    private void createButtons() {
        // GuiScreen.initGui 已清空 buttonList，这里重建全部原生按钮
        this.craftingStatusBtn = new ModernTabButton(4, 4, Ae2ModernArt.Icon.CRAFT_HAMMER,
                GuiText.CraftingStatus.getLocal(), this.itemRender);
        this.buttonList.add(this.craftingStatusBtn);

        // 4 个标准设置按钮（不含 TERMINAL_STYLE：可拼接终端没有"贴图高度"概念）
        this.sortByBtn = new ModernImgButton(0, 0, Settings.SORT_BY, this.configSrc.getSetting(Settings.SORT_BY));
        this.viewModeBtn = new ModernImgButton(0, 0, Settings.VIEW_MODE,
                this.configSrc.getSetting(Settings.VIEW_MODE));
        this.sortDirBtn = new ModernImgButton(0, 0, Settings.SORT_DIRECTION,
                this.configSrc.getSetting(Settings.SORT_DIRECTION));
        this.searchModeBtn = new ModernImgButton(0, 0, Settings.SEARCH_MODE, searchBoxMode());
        this.buttonList.add(this.sortByBtn);
        this.buttonList.add(this.viewModeBtn);
        this.buttonList.add(this.sortDirBtn);
        this.buttonList.add(this.searchModeBtn);
        this.settingsBtn = new com.github.aeddddd.ae2enhanced.client.gui.widget.ModernGuiButton(
                10, 0, 0, 16, 16, "");
        this.settingsBtn.setToolbarStyle(true).setIcon(Ae2ModernArt.Icon.COG)
                .setTooltip(I18n.format("gui.ae2enhanced.spliced_term.settings"));
        this.buttonList.add(this.settingsBtn);
        this.listSwitchBtn = new com.github.aeddddd.ae2enhanced.client.gui.widget.ModernGuiButton(
                13, 0, 0, 16, 16, "P").setToolbarStyle(true)
                .setTooltip(I18n.format("gui.ae2enhanced.spliced_term.list.switch_to_interface"));
        this.buttonList.add(this.listSwitchBtn);
        this.autoCollapseBtn = new com.github.aeddddd.ae2enhanced.client.gui.widget.ModernGuiButton(
                14, 0, 0, 16, 16, "").setToolbarStyle(true)
                .setIcon(Ae2ModernArt.Icon.INVALID)
                .setTooltip(I18n.format("gui.ae2enhanced.spliced_term.interface_terminal.auto_collapse"));
        this.buttonList.add(this.autoCollapseBtn);

        // 合成台：清空（旧终端的 Clear 按钮，动作名 ClearCrafting）
        this.clearCraftBtn = new ModernImgButton(0, 0, Settings.ACTIONS, ActionItems.CLOSE);
        this.clearCraftBtn.setHalfSize(true);
        this.buttonList.add(this.clearCraftBtn);
        this.workspaceCraftTabBtn = new ModernTabButton(0, 0,
                new ItemStack(net.minecraft.init.Blocks.CRAFTING_TABLE),
                I18n.format("gui.ae2enhanced.spliced_term.workspace.crafting"), this.itemRender)
                .setTabSize(22, 22);
        this.buttonList.add(this.workspaceCraftTabBtn);
        this.workspaceReturnCraftBtn = new ModernTabButton(0, 0,
                new ItemStack(net.minecraft.init.Blocks.CRAFTING_TABLE),
                I18n.format("gui.ae2enhanced.spliced_term.workspace.crafting"), this.itemRender);
        this.buttonList.add(this.workspaceReturnCraftBtn);

        // 编码区：模式 tab。编码合成用 encoded pattern 图标，避免与直接合成的
        // crafting table 页签看起来重复。
        ItemStack patternIcon = appeng.api.AEApi.instance().definitions().items()
                .encodedPattern().maybeStack(1).orElse(ItemStack.EMPTY);
        this.patternCraftTabBtn = new ModernTabButton(0, 0, patternIcon,
                I18n.format("gui.ae2enhanced.spliced_term.pattern.mode.crafting"), this.itemRender)
                .setTabSize(22, 22);
        this.patternProcessTabBtn = new ModernTabButton(0, 0, new ItemStack(net.minecraft.init.Blocks.FURNACE),
                I18n.format("gui.ae2enhanced.spliced_term.pattern.mode.processing"), this.itemRender)
                .setTabSize(22, 22);
        this.buttonList.add(this.patternCraftTabBtn);
        this.buttonList.add(this.patternProcessTabBtn);

        // 编码区：Substitute（两颗，按状态切换可见性）
        this.substituteEnabledBtn = new ModernImgButton(0, 0, Settings.ACTIONS, ItemSubstitution.ENABLED);
        this.substituteDisabledBtn = new ModernImgButton(0, 0, Settings.ACTIONS, ItemSubstitution.DISABLED);
        this.clearPatternBtn = new ModernImgButton(0, 0, Settings.ACTIONS, ActionItems.CLOSE);
        this.clearPatternBtn.setHalfSize(true);
        this.substituteEnabledBtn.setHalfSize(true);
        this.substituteDisabledBtn.setHalfSize(true);
        this.encodeBtn = new ModernImgButton(0, 0, Settings.ACTIONS, ActionItems.ENCODE);
        // 转移目标提示：JEI [+] 直接点击 = 编码；Ctrl+点击 = 直接合成（工作台）或拉取到侧边存储（处理配方）。
        String encodeMessage = this.encodeBtn.getMessage();
        this.encodeBtn.setTooltip((encodeMessage == null || encodeMessage.isEmpty()
                ? "" : encodeMessage + "\n")
                + I18n.format("gui.ae2enhanced.spliced_term.transfer.hint_encoding"));
        this.fluidSubstituteBtn = new com.github.aeddddd.ae2enhanced.client.gui.widget.ModernGuiButton(
                11, 0, 0, 8, 8, "");
        this.fluidSubstituteBtn.setIcon(Ae2ModernArt.Icon.S_FLUID_SUBSTITUTION_ENABLED)
                .setTooltip(I18n.format("gui.ae2enhanced.spliced_term.pattern.fluid_substitute"));
        this.mergeOutputsEnabledBtn = new ModernImgButton(0, 0, Settings.ACTIONS, ItemSubstitution.ENABLED);
        this.mergeOutputsDisabledBtn = new ModernImgButton(0, 0, Settings.ACTIONS, ItemSubstitution.DISABLED);
        this.mergeOutputsEnabledBtn.setHalfSize(true);
        this.mergeOutputsDisabledBtn.setHalfSize(true);
        this.mergeOutputsEnabledBtn.setTooltip(I18n.format("gui.ae2enhanced.spliced_term.pattern.merge_outputs"));
        this.mergeOutputsDisabledBtn.setTooltip(I18n.format("gui.ae2enhanced.spliced_term.pattern.merge_outputs"));
        this.buttonList.add(this.substituteEnabledBtn);
        this.buttonList.add(this.substituteDisabledBtn);
        this.buttonList.add(this.clearPatternBtn);
        this.buttonList.add(this.encodeBtn);
        this.buttonList.add(this.fluidSubstituteBtn);
        this.buttonList.add(this.mergeOutputsEnabledBtn);
        this.buttonList.add(this.mergeOutputsDisabledBtn);

        // 1.21 的编码面板没有倍率按钮（数量交给数量弹窗），这里不再创建这些按钮。
        this.patternWidgets = new SplicedTermWidgetLayer.PatternWidgets(this.patternCraftTabBtn,
                this.patternProcessTabBtn, this.substituteEnabledBtn, this.substituteDisabledBtn,
                this.clearPatternBtn, this.encodeBtn);
    }

    @Override
    public void onGuiClosed() {
        if (sideDragging) {
            commitSideDrag();
        }
        dock.finishPendingGesture();
        dock.save();
        // 与旧终端共用 GuiMEMonitorable 的 static memoryText，让搜索词在两种终端间保持
        IGuiMEMonitorableAccessor.ae2e$setMemoryText(this.searchField.getText());
        Keyboard.enableRepeatEvents(false);
        super.onGuiClosed();
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }

    // ==================== 按钮 ====================

    private void layoutPanelButtons() {
        ModulePanel activeList = fixedOptions.listMode() == FixedTerminalOptions.ListMode.REPO
                ? this.repoPanel : this.interfaceTerminalPanel;
        this.widgetLayer.layoutList(activeList, this.sortByBtn, this.viewModeBtn, this.sortDirBtn,
                this.searchModeBtn, this.craftingStatusBtn);
        this.widgetLayer.layoutCrafting(panelById(CraftingPanel.MODULE_ID), this.clearCraftBtn);
        ModulePanel playerPanel = panelById(PlayerInvPanel.MODULE_ID);
        int footerX = playerPanel == null ? 0 : playerPanel.x;
        int footerY = playerPanel == null ? 0 : playerPanel.y
                - (this.fixedOptions.workspace() == FixedTerminalOptions.WorkspaceMode.NONE
                ? 0 : SplicedTermDefaultLayout.WORKSPACE_HEIGHT);
        this.widgetLayer.layoutPattern(this.patternPanel, footerX, footerY, this.omniContainer,
                this.patternWidgets, this.fixedOptions.workspace());
        int railX = Math.max(0, activeList.x - 16);
        int railTop = activeList.y + 3;
        boolean repoList = fixedOptions.listMode() == FixedTerminalOptions.ListMode.REPO;
        // 左栏固定顺序：切换 LIST → SORT_BY → VIEW_MODE → SORT_DIRECTION → SEARCH → 设置。
        // 切换按钮必须在屏幕内稳定可见，不能再用 panel.y - 22 这种越界位置。
        this.listSwitchBtn.x = railX;
        this.listSwitchBtn.y = railTop;
        this.listSwitchBtn.visible = activeList.visible;
        this.settingsBtn.x = railX;
        this.settingsBtn.y = railTop + 5 * 22;
        this.settingsBtn.visible = activeList.visible;
        this.listSwitchBtn.displayString = "";
        this.listSwitchBtn.setIcon(repoList
                ? Ae2ModernArt.Icon.VIEW_MODE_STORED : Ae2ModernArt.Icon.BACKGROUND_BLANK_PATTERN);
        this.listSwitchBtn.setTooltip(I18n.format(repoList
                ? "gui.ae2enhanced.spliced_term.list.switch_to_interface"
                : "gui.ae2enhanced.spliced_term.list.switch_to_repo"));
        this.autoCollapseBtn.x = railX;
        this.autoCollapseBtn.y = railTop + 6 * 22;
        this.autoCollapseBtn.visible = activeList.visible && !repoList;
        this.autoCollapseBtn.setIcon(this.interfaceTerminalPanel.isAutoCollapse()
                ? Ae2ModernArt.Icon.S_SUBSTITUTION_ENABLED : Ae2ModernArt.Icon.INVALID);
        this.autoCollapseBtn.setTooltip(I18n.format("gui.ae2enhanced.spliced_term.interface_terminal.auto_collapse"));
        this.craftingStatusBtn.x = activeList.x + activeList.width - 24;
        this.craftingStatusBtn.y = activeList.y - 5;
        this.craftingStatusBtn.visible = activeList.visible;
        this.widgetLayer.layoutWorkspaceCraft((CraftingPanel) panelById(CraftingPanel.MODULE_ID),
                this.workspaceCraftTabBtn, this.fixedOptions.workspace() == FixedTerminalOptions.WorkspaceMode.CRAFTING);
        boolean returnCraft = this.fixedOptions.workspace() == FixedTerminalOptions.WorkspaceMode.PATTERN_CRAFTING
                || this.fixedOptions.workspace() == FixedTerminalOptions.WorkspaceMode.PATTERN_PROCESSING
                || this.fixedOptions.workspace() == FixedTerminalOptions.WorkspaceMode.NONE;
        if (returnCraft && playerPanel != null) {
            // 返回直接合成是原生 mode-tab 第 0 格，不能挂在 LIST 末行右端。
            this.workspaceReturnCraftBtn.x = footerX + 8 + PatternEncodingPanel.MODE_TAB_X;
            this.workspaceReturnCraftBtn.y = footerY + 15 + PatternEncodingPanel.MODE_TAB_Y;
            this.workspaceReturnCraftBtn.setTabSize(22, 22);
            this.workspaceReturnCraftBtn.setSelected(false);
            this.workspaceReturnCraftBtn.setPaintZ(750.0F);
            this.workspaceReturnCraftBtn.visible = playerPanel.visible;
        } else {
            this.workspaceReturnCraftBtn.visible = false;
            this.workspaceReturnCraftBtn.x = this.workspaceReturnCraftBtn.y = -1000;
        }
        this.fluidSubstituteBtn.x = this.patternPanel.fluidActionX();
        this.fluidSubstituteBtn.y = this.patternPanel.actionY(0);
        this.fluidSubstituteBtn.visible = this.patternPanel.visible && this.omniContainer.isPatternCraftMode();
        this.fluidSubstituteBtn.setSelected(this.omniContainer.isFluidSubstitute());
        this.fluidSubstituteBtn.setIcon(this.omniContainer.isFluidSubstitute()
                ? Ae2ModernArt.Icon.S_FLUID_SUBSTITUTION_ENABLED
                : Ae2ModernArt.Icon.S_FLUID_SUBSTITUTION_DISABLED);
        boolean mergeVisible = this.patternPanel.visible && !this.omniContainer.isPatternCraftMode();
        this.mergeOutputsEnabledBtn.x = this.patternPanel.cycleActionX();
        this.mergeOutputsEnabledBtn.y = this.patternPanel.actionY(0);
        this.mergeOutputsDisabledBtn.x = this.mergeOutputsEnabledBtn.x;
        this.mergeOutputsDisabledBtn.y = this.mergeOutputsEnabledBtn.y;
        this.mergeOutputsEnabledBtn.visible = mergeVisible && this.fixedOptions.mergeSameOutputs();
        this.mergeOutputsDisabledBtn.visible = mergeVisible && !this.fixedOptions.mergeSameOutputs();
        if (!this.fluidSubstituteBtn.visible) this.fluidSubstituteBtn.x = this.fluidSubstituteBtn.y = -1000;
        if (!this.mergeOutputsEnabledBtn.visible) {
            this.mergeOutputsEnabledBtn.x = this.mergeOutputsEnabledBtn.y = -1000;
        }
        if (!this.mergeOutputsDisabledBtn.visible) {
            this.mergeOutputsDisabledBtn.x = this.mergeOutputsDisabledBtn.y = -1000;
        }
    }

    private void layoutSearchField() {
        int[] bounds = this.repoPanel.searchFieldBounds();
        this.searchField.setBounds(bounds[0], bounds[1], bounds[2]);
    }

    private ModulePanel panelById(String moduleId) {
        for (ModulePanel panel : dockPanels) {
            if (panel.id().equals(moduleId)) {
                return panel;
            }
        }
        return null;
    }

    public String harnessInterfaceReport() {
        return "providers=" + this.interfaceTerminalPanel.harnessProviderCount()
                + " slots=" + this.interfaceTerminalPanel.harnessDynamicSlotCount()
                + " patterns=" + this.interfaceTerminalPanel.harnessEncodedPatternCount();
    }

    @Override
    public void actionPerformed(GuiButton button) throws IOException {
        if (button == this.craftingStatusBtn) {
            NetworkHandler.instance().sendToServer(new PacketSwitchGuis(GuiBridge.GUI_CRAFTING_STATUS));
            return;
        }
        if (button == this.settingsBtn) {
            this.settingsOpen = !this.settingsOpen;
            return;
        }
        if (button == this.workspaceCraftTabBtn || button == this.workspaceReturnCraftBtn) {
            applyFixedOptions(this.fixedOptions.withWorkspace(FixedTerminalOptions.WorkspaceMode.CRAFTING));
            return;
        }
        if (button == this.listSwitchBtn) {
            applyFixedOptions(this.fixedOptions.withListMode(
                    this.fixedOptions.listMode() == FixedTerminalOptions.ListMode.REPO
                            ? FixedTerminalOptions.ListMode.INTERFACE : FixedTerminalOptions.ListMode.REPO));
            return;
        }
        if (button == this.autoCollapseBtn) {
            this.interfaceTerminalPanel.toggleAutoCollapse();
            return;
        }
        if (button == this.fluidSubstituteBtn) {
            AE2Enhanced.network.sendToServer(new PacketOmniTermAction("FluidSubstitute", "toggle"));
            return;
        }
        if (button == this.mergeOutputsEnabledBtn || button == this.mergeOutputsDisabledBtn) {
            applyFixedOptions(this.fixedOptions.withMergeSameOutputs(!this.fixedOptions.mergeSameOutputs()));
            return;
        }
        if (handleTerminalActionButton(button)) {
            return;
        }
        if (button instanceof GuiImgButton) {
            GuiImgButton imgBtn = (GuiImgButton) button;
            if (imgBtn.getSetting() != Settings.ACTIONS) {
                boolean backwards = Mouse.isButtonDown(1);
                Enum currentValue = imgBtn.getCurrentValue();
                Enum next = Platform.rotateEnum(currentValue, backwards,
                        imgBtn.getSetting().getPossibleValues());
                if (button == this.searchModeBtn) {
                    AEConfig.instance().getConfigManager().putSetting(imgBtn.getSetting(), next);
                } else {
                    try {
                        NetworkHandler.instance()
                                .sendToServer(new PacketValueConfig(imgBtn.getSetting().name(), next.name()));
                    } catch (IOException e) {
                        AELog.debug(e);
                    }
                }
                imgBtn.set(next);
                if (next.getClass() == SearchBoxMode.class) {
                    // 搜索模式决定自动聚焦/记忆行为，需要重建按钮与搜索框状态
                    reinitalize();
                }
                return;
            }
        }
        super.actionPerformed(button);
    }

    /**
     * 终端功能按钮 → {@code PacketOmniTermAction}。
     *
     * <p>全部走服务端已有的动作名（CraftMode / Encode / ClearCrafting / ClearPattern /
     * MultiplyByTwo... / Substitute），本阶段只新增 PanelVisibility。</p>
     *
     * @return true 表示已处理（调用方应直接返回）
     */
    private boolean handleTerminalActionButton(GuiButton button) {
        String action = null;
        String value = "1";
        if (button == this.clearCraftBtn) {
            action = "ClearCrafting";
        } else if (button == this.patternCraftTabBtn || button == this.patternProcessTabBtn) {
            applyFixedOptions(this.fixedOptions.withWorkspace(button == this.patternProcessTabBtn
                    ? FixedTerminalOptions.WorkspaceMode.PATTERN_PROCESSING
                    : FixedTerminalOptions.WorkspaceMode.PATTERN_CRAFTING));
            action = "CraftMode";
            value = button == this.patternProcessTabBtn ? "1" : "0";
        } else if (button == this.substituteEnabledBtn || button == this.substituteDisabledBtn) {
            action = "Substitute";
            value = button == this.substituteEnabledBtn ? "0" : "1";
        } else if (button == this.clearPatternBtn) {
            action = "ClearPattern";
        } else if (button == this.encodeBtn) {
            action = "Encode";
            boolean shift = Keyboard.isKeyDown(Keyboard.KEY_LSHIFT) || Keyboard.isKeyDown(Keyboard.KEY_RSHIFT);
            boolean merge = this.fixedOptions.mergeSameOutputs();
            value = shift ? (merge ? "4" : "2") : (merge ? "3" : "1");
        }
        if (action == null) {
            return false;
        }
        AE2Enhanced.network.sendToServer(new PacketOmniTermAction(action, value));
        return true;
    }

    /** 编码区页号变化（面板自持滚动条）→ 通知服务端，服务端的操作（multiply/encode）按页号定位。 */
    private void onPatternPageChanged(int offset) {
        AE2Enhanced.network.sendToServer(new PacketOmniTermAction("Scroll", Integer.toString(offset)));
    }

    /** 与 GuiMEMonitorable 一致：清空按钮表后整体重新初始化。 */
    private void reinitalize() {
        this.buttonList.clear();
        this.initGui();
    }

    @Override
    public void updateSetting(IConfigManager manager, Enum settingName, Enum newValue) {
        if (this.sortByBtn != null) {
            this.sortByBtn.set(this.configSrc.getSetting(Settings.SORT_BY));
        }
        if (this.sortDirBtn != null) {
            this.sortDirBtn.set(this.configSrc.getSetting(Settings.SORT_DIRECTION));
        }
        if (this.viewModeBtn != null) {
            this.viewModeBtn.set(this.configSrc.getSetting(Settings.VIEW_MODE));
        }
        if (this.searchModeBtn != null) {
            this.searchModeBtn.set(searchBoxMode());
        }
        // R3：排序/视图模式变化 → 重新下发查询参数（搜索模式只影响客户端行为）
        if (settingName == Settings.SORT_BY || settingName == Settings.SORT_DIRECTION
                || settingName == Settings.VIEW_MODE) {
            pushRepoQuery();
        }
    }

    // ==================== 渲染分层 ====================

    /**
     * 背景层（AE2 规定可覆写的 {@code drawBG} 钩子）。
     *
     * <p><b>绝对不要覆写 {@code drawGuiContainerBackgroundLayer}：</b>AE2-UEL 的 {@code AEBaseGui}
     * 把它实现成 <b>final</b>（jar 里是 SRG 名 {@code func_146976_a}）。javac 只在编译类路径上看到
     * {@code GuiContainer} 的抽象版本，看不到这个 final，于是"能编译、必崩"：
     * dev 运行时 AE2 被重映射为 MCP 名 → {@code VerifyError}；生产 reobf 之后我们的方法同样变成
     * {@code func_146976_a} → 一样 {@code VerifyError}。</p>
     *
     * <p>AE2 的 final 实现会先把 {@code drawBG} 调回来（所以这里照常生效），再替"需要 AE2 代画底图"
     * 的 {@code IOptionalSlot}（{@code isRenderDisabled() == true}）与 {@code GuiCustomSlot} 补底图。
     * 本终端不受影响：{@code ContainerOmniTerm.setupPatternArea} 对 {@code RCSlotPatternOutputs}
     * 调了 {@code setRenderDisabled(false)}（与旧终端 {@code GuiOmniTerm} 完全一致），
     * 其余槽位都由各模块自绘（{@code PlayerInvPanel.drawSlotBand} 等），{@code guiSlots} 为空。</p>
     */
    @Override
    public void drawBG(int offsetX, int offsetY, int mouseX, int mouseY) {
        // offsetX/offsetY == guiLeft/guiTop == 0
        // 槽位内容交给 dock 按 root 顺序画（每扇窗画完自己的 chrome 就画自己的槽位），
        // 这样任意抬升/遮挡组合下物品层级都正确；压平通道由 drawSlot 静音。
        //
        // chrome 必须在“无光照”状态绘制：GUI 条带是普通纹理，若在
        // RenderHelper.enableGUIStandardItemLighting() 之下 blit，会被 GL_LIGHTING 压暗。
        // 以前的代码在 dock.render 之前全局开启物品光照，导致暗/亮取决于窗口绘制顺序，
        // 抬升窗口（点击任意区域）后整片界面变黑。物品光照现在只在 DockManager 的槽位通道里开关。
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ZERO);
        GlStateManager.disableLighting();
        GlStateManager.disableRescaleNormal();
        drawingRootSlots = true;
        try {
            dock.render(mouseX, mouseY, 0.0F, DOCK_Z, this::drawPanelSlot);
        } finally {
            drawingRootSlots = false;
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            GlStateManager.disableLighting();
            GlStateManager.disableRescaleNormal();
        }
        // 搜索框属于 repo 面板内容，面板本身不画它（需要 MEGuiTextField 的光标/选区状态）。
        // 底色用 AE2 19.x 的 text_field.png（聚焦态换条带），否则搜索框是"裸字"。
        if (this.repoPanel.visible) {
            int[] bounds = this.repoPanel.searchFieldBounds();
            if (bounds != null && bounds[2] > 0 && bounds[3] > 0) {
                // 搜索框属于 repo 面板：必须画在 repo 所在根的 z 上，否则窗口背景（同根 z）会挡住它
                boolean pushed = com.github.aeddddd.ae2enhanced.client.gui.dock.NinePatch
                        .pushZLevel(dock.paintZOf(this.repoPanel));
                try {
                    this.searchField.drawTextBox();
                    GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
                } finally {
                    com.github.aeddddd.ae2enhanced.client.gui.dock.NinePatch.popZLevel(pushed);
                }
            }
        }
    }

    /**
     * 槽位内容绘制（dock 按 root 顺序回调；{@code zLevel} 是本窗口的槽位 z）。
     *
     * <p>直接复用 AE2-UEL 的 {@code AEBaseGui.func_146977_a}：ME 槽位的大数字（{@code StackSizeRenderer}）、
     * 断电变暗、图标槽、流体槽等分支都在里面，不能自己重写一遍。它的物品绘制自带
     * {@code +250} 的内部 z（见 {@link DockManager#ROOT_LAYER_Z}），所以这里的 {@code zLevel} 是
     * "根 z + {@code SLOT_CONTENT_Z}"，与压住本窗的那扇窗的根 z 仍差 {@code ROOT_LAYER_Z - 250 > 0}。</p>
     */
    private void drawPanelSlot(net.minecraft.inventory.Slot slot, int mouseX, int mouseY,
            float partialTicks, float zLevel) {
        if (!slot.isEnabled()) {
            return;
        }
        boolean pushed = com.github.aeddddd.ae2enhanced.client.gui.dock.NinePatch.pushZLevel(zLevel);
        try {
            // 原版槽位循环在每个槽位前都保证颜色是白的；AE2 的断电暗色（0x66111111）等
            // GlStateManager 状态会留在上一个槽位上，不复位会让后面的物品/图标整体变暗。
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            drawSlotContents(slot);
        } finally {
            com.github.aeddddd.ae2enhanced.client.gui.dock.NinePatch.popZLevel(pushed);
        }
    }

    /**
     * 单个槽位的"内容"（物品 + 数量 + ME 槽位特化）。
     *
     * <p>调用 AE2-UEL 的实现（SRG 名 {@code func_146977_a}，因为 AE2 的 AT 把
     * {@code GuiContainer.drawSlot} 放宽成了公开方法，AE2 自己也是覆写它）。</p>
     */
    private void drawSlotContents(net.minecraft.inventory.Slot slot) {
        super.func_146977_a(slot);
    }

    /**
     * 原版压平槽位通道的钩子：终端自己的槽位一律<b>跳过</b>（它们的绘制已经由 dock 按 root 顺序接管）。
     *
     * <p><b>为什么这里能覆写</b>：1.12.2 的 {@code GuiContainer.drawSlot} 本身是 private，
     * 但 AE2-UEL 通过自带的 access transformer（{@code appliedenergistics2_at.cfg}：
     * {@code public ... GuiContainer func_146977_a(Slot)V}）在运行时把它放宽为 public，AE2 的
     * {@code AEBaseGui} 正是靠这一点覆写它；本类沿用同一机制（reobf 后同样叫 {@code func_146977_a}）。
     * 编译期它仍是 private，因此不能加 {@code @Override}，也不能用 MCP 名调 {@code super}。</p>
     *
     * <p>不归终端管的槽位（例如 AE2 的不可达槽 {@code SlotInaccessible}）保持原版行为。</p>
     */
    public void drawSlot(net.minecraft.inventory.Slot slot) {   // overrides GuiContainer.drawSlot via AE2's AT
        if (!drawingRootSlots && dockOwnsSlot(slot)) {
            flatPassSkipped++;
            return;
        }
        drawSlotContents(slot);
    }

    /** 该槽位是否归终端的模块面板所有（dock 会按 root 顺序画它）。 */
    private boolean dockOwnsSlot(net.minecraft.inventory.Slot slot) {
        for (ModulePanel panel : this.dockPanels) {
            if (panel.ownsSlot(slot)) {
                return true;
            }
        }
        return false;
    }

    /** harness：压平通道里被跳过的终端槽位次数（> 0 证明 per-root 槽位接管真的生效）。 */
    public int harnessFlatPassSkippedSlots() {
        return flatPassSkipped;
    }

    /** harness：设置搜索框文本（走与手输完全相同的 pushRepoQuery 路径）。 */
    public void harnessSetSearchText(String text) {
        if (this.searchField == null) {
            return;
        }
        this.searchField.setText(text == null ? "" : text);
        pushRepoQuery();
    }

    /** harness：当前搜索框文本。 */
    public String harnessSearchText() {
        return this.searchField == null ? "" : this.searchField.getText();
    }

    /** harness：搜索模式设置名（用于核对 JEI 系模式的取词/记忆行为）。 */
    public String harnessSearchModeName() {
        Enum mode = searchBoxMode();
        return mode == null ? "null" : mode.name();
    }

    /** harness：本次打开时是否处于 JEI 系搜索模式。 */
    public boolean harnessSearchModeIsJei() {
        return isSearchModeJei(searchBoxMode());
    }

    /** harness：共用搜索记忆（GuiMEMonitorable 的 static memoryText）。 */
    public String harnessMemoryText() {
        return IGuiMEMonitorableAccessor.ae2e$getMemoryText();
    }

    /**
     * harness：各面板"承接的槽位数 / 交给 dock 绘制的槽位数" + 供电状态。
     *
     * <p>这两个数必须一致：压平通道按 {@code ownsSlot} 判断归属，per-root 通道按
     * {@code slotsToRender()} 取槽，两者不一致的槽位会彻底不渲染（修 RepoPanel 前实测：ME 槽
     * owned=140 而渲染=0 → 仓库整片空白）。</p>
     */
    public String harnessSlotRenderReport() {
        StringBuilder sb = new StringBuilder();
        sb.append("repo.hasPower=").append(this.repo.hasPower())
                .append(" container.isPowered=").append(this.omniContainer.isPowered());
        for (ModulePanel panel : this.dockPanels) {
            int owned = 0;
            for (net.minecraft.inventory.Slot slot : this.omniContainer.inventorySlots) {
                if (panel.ownsSlot(slot)) {
                    owned++;
                }
            }
            sb.append(" | ").append(panel.id()).append(panel.visible ? "" : "(hidden)")
                    .append(" owned=").append(owned)
                    .append(" render=").append(panel.renderedSlotCount());
        }
        return sb.toString();
    }

    /** harness：某个模块所在根的绘制 z（重叠带 × ROOT_LAYER_Z）。 */
    public float harnessRootZ(String moduleId) {
        ModulePanel panel = harnessPanel(moduleId);
        return panel == null ? -1.0F : this.dock.paintZOf(panel);
    }

    public String harnessCraftingSlotReport() {
        ModulePanel panel = panelById(CraftingPanel.MODULE_ID);
        StringBuilder report = new StringBuilder(panel == null ? "panel=missing"
                : "content=" + panel.contentLeft() + "," + panel.contentTop());
        List<Slot> slots = this.omniContainer.craftingMatrixSlots();
        for (int index = 0; index < slots.size(); index++) {
            Slot slot = slots.get(index);
            report.append(' ').append(index).append(':').append(slot.xPos).append(',').append(slot.yPos)
                    .append('=').append(slot.getStack().isEmpty() ? "empty"
                            : slot.getStack().getItem().getRegistryName() + "x" + slot.getStack().getCount());
        }
        Slot output = this.omniContainer.craftingOutputSlot();
        report.append(" output=").append(output == null || output.getStack().isEmpty() ? "empty"
                : output.getStack().getItem().getRegistryName() + "x" + output.getStack().getCount());
        return report.toString();
    }

    public boolean harnessNativeButtonLayersValid() {
        ModulePanel crafting = panelById(CraftingPanel.MODULE_ID);
        return this.sortByBtn.paintZ() > dock.paintZOf(this.repoPanel)
                && this.craftingStatusBtn.paintZ() > dock.paintZOf(this.repoPanel)
                && this.encodeBtn.paintZ() > dock.paintZOf(this.patternPanel)
                && this.clearCraftBtn.paintZ() > dock.paintZOf(crafting);
    }

    @Override
    public void updateScreen() {
        super.updateScreen();

        // 断电 / 合成置顶 心跳
        this.repo.setPower(this.omniContainer.isPowered());
        // AE2 原生的置顶合成行必须保留：输出物品的 "Craft" 是 StackSizeRenderer 的
        // craftable 标记（stackSize==0 && isCraftable），不是数量错误。
        this.repo.setActiveCrafting(this.omniContainer.getClientActiveCrafting());

        this.repo.tick();
        this.searchField.updateCursorCounter();
        this.dock.flushPanelLayouts();

        // 编码区：模式/页号可能被容器（@GuiSync 回放 / 服务端 Scroll）改过 → 面板重新摆位
        this.patternPanel.tick();
        this.repoPanel.tick();
        this.interfaceTerminalPanel.tick();

        this.repoQuery.tick();
        layoutPanelButtons();
        layoutSearchField();
        syncPanelMask();
    }

    /**
     * harness：按 JEI 看到的"GUI 本体矩形"口径重算一遍并输出（面板并集 + 各面板矩形）。
     *
     * <p>这里不引用 JEI 的 {@code IGuiProperties}（那会让验收 harness 依赖 JEI 才能加载），
     * 只是把同一份并集算出来，方便和截图里的 HEI 物品列表/书签位置对照。</p>
     */
    public String harnessJeiGuiRectReport() {
        java.util.List<java.awt.Rectangle> areas = getJEIExclusionArea();
        if (areas.isEmpty()) {
            return "GUI 矩形=无可见面板 排除区=0";
        }
        int left = Integer.MAX_VALUE;
        int top = Integer.MAX_VALUE;
        int right = Integer.MIN_VALUE;
        int bottom = Integer.MIN_VALUE;
        for (java.awt.Rectangle area : areas) {
            left = Math.min(left, (int) area.getMinX());
            top = Math.min(top, (int) area.getMinY());
            right = Math.max(right, (int) area.getMaxX());
            bottom = Math.max(bottom, (int) area.getMaxY());
        }
        int x = Math.max(0, Math.min(left, Math.max(0, this.width - 1)));
        int y = Math.max(0, Math.min(top, Math.max(0, this.height - 1)));
        int w = Math.max(1, Math.min(right, this.width) - x);
        int h = Math.max(1, Math.min(bottom, this.height) - y);
        return "GUI 矩形=[" + x + "," + y + " " + w + "x" + h + "]"
                + "（物品列表应落在 x=" + (x + w + 2) + " 右侧、书签区宽 " + Math.max(0, x - 4) + "）"
                + " 排除区=" + areas.size() + " 块 屏=" + this.width + "x" + this.height;
    }

    @Override
    public void drawFG(int offsetX, int offsetY, int mouseX, int mouseY) {
        dock.renderForeground(mouseX, mouseY, 0.0F, DOCK_Z);
        drawSettingsPanel(mouseX, mouseY);
    }

    @Override
    protected boolean isPowered() {
        // AE2 的 drawSlot 用它给断电的 SlotME 压一层暗色
        return this.repo.hasPower();
    }

    // ==================== 心跳 ====================

    /**
     * 可见性同步。
     *
     * <p>客户端是布局的权威来源：本地开关 → 立即推给服务端；服务端回同步值若与本地不同
     * （例如被 {@code SplicedTermModules.sanitize} 归一化），则采纳服务端值把本地拉齐。
     * 收敛后双方每个 tick 都相等，不会来回抖。</p>
     */
    private void syncPanelMask() {
        this.panelMaskSync.tick(localPanelMask(),
                SplicedTermModules.sanitize(this.omniContainer.getPanelMask()));
    }

    // ==================== panelMask（可见性同步到服务端） ====================

    private void pushPanelMask(int mask) {
        this.panelMaskSync.push(SplicedTermModules.sanitize(mask));
    }

    /** 本地（布局树）算出的可见模块掩码。 */
    private int localPanelMask() {
        int mask = SplicedTermModules.ALWAYS_VISIBLE;
        for (String moduleId : this.dock.visibleModuleIds()) {
            mask = SplicedTermModules.withVisibility(mask, moduleId, true);
        }
        return SplicedTermModules.sanitize(mask);
    }

    private void sendPanelMask(int mask) {
        AE2Enhanced.network.sendToServer(new PacketOmniTermAction("PanelVisibility", Integer.toString(mask)));
    }

    private void applyRemotePanelMask(int mask) {
        this.dock.applyVisibleModules(SplicedTermModules.visibleModuleIds(mask));
    }

    @Override
    public void handlePageResult(PacketOmniPageResult packet) {
        this.repoQuery.handlePageResult(packet);
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        this.currentMouseX = mouseX;
        this.currentMouseY = mouseY;
        if (settingsMouseClicked(mouseX, mouseY)) {
            return;
        }
        if (this.interfaceTerminalPanel.visible
                && this.interfaceTerminalPanel.mouseClickedHeader(mouseX, mouseY, mouseButton)) {
            return;
        }
        if (beginSideDrag(mouseX, mouseY)) {
            return;
        }

        // 标题栏上的原生按钮优先于窗口拖动（否则按下就会被 dock 当成拖动起点）
        if (isOverNativeButton(mouseX, mouseY)) {
            super.mouseClicked(mouseX, mouseY, mouseButton);
            return;
        }

        if (this.repoPanel.visible) {
            this.searchField.mouseClicked(mouseX, mouseY, mouseButton);
            if (mouseButton == 1 && this.searchField.isMouseIn(mouseX, mouseY)) {
                // 右键清空搜索（与旧终端一致）
                this.searchField.setText("");
                this.repo.setSearchString("");
                refreshRepoScrollRange();
            }
        }

        // 两段式：先抬升光标下的窗口（待提交），再交给 dock 手势或原生槽位/按钮
        dock.beginPanelInteraction(mouseX, mouseY);
        boolean consumed = dock.mouseClicked(mouseX, mouseY, mouseButton);
        if (!consumed && !nativeButtonCoveredAt(mouseX, mouseY)) {
            super.mouseClicked(mouseX, mouseY, mouseButton);
        }
        dock.commitPanelInteraction();
        dock.flushPanelLayouts();
        layoutPanelButtons();
        layoutSearchField();
    }

    // ==================== JEI ghost 拖放（编码区假槽位） ====================

    private final Map<IGhostIngredientHandler.Target<?>, Object> ghostTargetSlots =
            new HashMap<IGhostIngredientHandler.Target<?>, Object>();

    /**
     * JEI/HEI 的 ghost 拖放目标 = 当前可见的编码假槽位。
     *
     * <p>坐标用面板写好的绝对屏幕坐标（新终端 guiLeft/guiTop 恒为 0），因此目标矩形随面板
     * 拖拽自动跟随，无需重算。只上报 {@code visible} 的槽位：屏幕外的 72 个输入槽不该接东西。</p>
     */
    @Override
    public List<IGhostIngredientHandler.Target<?>> getPhantomTargets(Object ingredient) {
        this.ghostTargetSlots.clear();
        List<IGhostIngredientHandler.Target<?>> targets =
                new ArrayList<IGhostIngredientHandler.Target<?>>();
        for (ModulePanel panel : this.dockPanels) {
            if (!(panel instanceof PatternEncodingPanel) || !panel.visible) {
                continue;
            }
            for (Slot slot : this.omniContainer.patternSlots()) {
                boolean visible = slot instanceof RCSlotFakeCraftingMatrix
                        ? ((RCSlotFakeCraftingMatrix) slot).visible
                        : slot instanceof RCSlotPatternOutputs && ((RCSlotPatternOutputs) slot).visible;
                if (!visible || slot.xPos <= -1000 || slot.yPos <= -1000) {
                    continue;
                }
                GhostIngredientTarget target = new GhostIngredientTarget(0, 0, slot);
                targets.add(target);
                this.ghostTargetSlots.putIfAbsent(target, slot);
            }
        }
        return targets;
    }

    @Override
    public Map<IGhostIngredientHandler.Target<?>, Object> getFakeSlotTargetMap() {
        return this.ghostTargetSlots;
    }

    // ==================== R3 分页契约 ====================

    @Override
    public void handleUpdateNotify() {
        this.repoQuery.handleUpdateNotify();
    }

    @Override
    public void postUpdate(net.minecraft.nbt.NBTTagCompound data) {
        this.interfaceTerminalPanel.postUpdate(data);
    }

    /** dev harness 专用：累计收到多少次服务端"存储变化"通知（{@code PacketOmniUpdateNotify}，R3 增量更新）。 */
    public int harnessUpdateNotifyCount() {
        return this.repoQuery.updateNotifyCount();
    }

    private void pushRepoQuery() {
        this.repoQuery.pushQuery();
    }

    private void pushSearchText() {
        this.repoQuery.pushSearchText();
    }

    private void applyRepoScroll() {
        this.repoQuery.applyScroll();
    }

    private Enum searchBoxMode() {
        return AEConfig.instance().getConfigManager().getSetting(Settings.SEARCH_MODE);
    }

    /** JEI 系搜索模式（与 JEI/HEI 搜索框同步的那几种）。 */
    private static boolean isSearchModeJei(Enum searchMode) {
        return searchMode == SearchBoxMode.JEI_AUTOSEARCH
                || searchMode == SearchBoxMode.JEI_MANUAL_SEARCH
                || searchMode == SearchBoxMode.JEI_AUTOSEARCH_KEEP
                || searchMode == SearchBoxMode.JEI_MANUAL_SEARCH_KEEP;
    }

    // ==================== 滚动 / 视图 ====================

    private void refreshRepoScrollRange() {
        this.repoQuery.refreshScrollRange();
    }

    /** 光标下的原生按钮是否被更高 root 的附件盖住；盖住时点击/释放必须让给附件。 */
    private boolean nativeButtonCoveredAt(int mouseX, int mouseY) {
        for (GuiButton button : this.buttonList) {
            if (!button.enabled || !button.visible) {
                continue;
            }
            if (mouseX >= button.x && mouseY >= button.y
                    && mouseX < button.x + button.width && mouseY < button.y + button.height
                    && buttonCoveredByHigherRoot(button, mouseX, mouseY)) {
                return true;
            }
        }
        return false;
    }

    // ==================== 事件转发：dock 优先，未消费则交回 AE2 ====================

    @Override
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (this.interfaceTerminalPanel.keyTyped(typedChar, keyCode)) {
            return;
        }
        if (dock.keyPressed(keyCode)) {
            return;
        }
        if (!checkHotbarKeys(keyCode)) {
            // F 键：把 JEI/HEI 悬停物品的名称填入搜索框（旧终端同款行为）
            if (keyCode == Keyboard.KEY_F && !this.searchField.isFocused()) {
                JEISearchKeyHandler.performSearch(this.searchField, this.repo, this::afterExternalSearch,
                        this.currentMouseX, this.currentMouseY);
                return;
            }
            if (AppEng.proxy.isActionKey(ActionKey.TOGGLE_FOCUS, keyCode)) {
                this.searchField.setFocused(!this.searchField.isFocused());
                return;
            }
            if (this.searchField.isFocused() && keyCode == 28) {
                this.searchField.setFocused(false);
                return;
            }
            if (typedChar == ' ' && this.searchField.getText().isEmpty()) {
                return;
            }
            boolean mouseInRepo = this.repoPanel.visible
                    && this.repoPanel.contains(this.currentMouseX, this.currentMouseY);
            boolean wasFocused = this.searchField.isFocused();
            if (this.repoQuery.autoFocusSearch() && !wasFocused && mouseInRepo) {
                this.searchField.setFocused(true);
            }
            if (this.searchField.textboxKeyTyped(typedChar, keyCode)) {
                pushSearchText();
                return;
            }
            if (!wasFocused) {
                this.searchField.setFocused(false);
            }
        }
        super.keyTyped(typedChar, keyCode);
    }

    private boolean isOverNativeButton(int mouseX, int mouseY) {
        for (GuiButton button : this.buttonList) {
            if (!button.enabled || !button.visible) {
                continue;
            }
            if (mouseX >= button.x && mouseX < button.x + button.width
                    && mouseY >= button.y && mouseY < button.y + button.height
                    && !buttonCoveredByHigherRoot(button, mouseX, mouseY)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 按钮被更高 root 的附件盖住时，点击/tooltip 必须让给附件，不能串按钮。
     * 同一 root 内的叶子按原有 z 规则处理，不在这里禁止接近。
     */
    private boolean buttonCoveredByHigherRoot(GuiButton button, int mouseX, int mouseY) {
        ModulePanel hovered = this.dock.topPanelAt(mouseX, mouseY);
        ModulePanel owner = buttonOwner(button);
        if (hovered == null || owner == null || hovered == owner) {
            return false;
        }
        return this.dock.paintZOf(hovered) > this.dock.paintZOf(owner);
    }

    private ModulePanel buttonOwner(GuiButton button) {
        if (button == this.sortByBtn || button == this.viewModeBtn || button == this.sortDirBtn
                || button == this.searchModeBtn || button == this.settingsBtn
                || button == this.listSwitchBtn || button == this.autoCollapseBtn
                || button == this.craftingStatusBtn) {
            return this.fixedOptions.listMode() == FixedTerminalOptions.ListMode.REPO
                    ? this.repoPanel : this.interfaceTerminalPanel;
        }
        if (button == this.workspaceCraftTabBtn || button == this.clearCraftBtn) {
            return panelById(CraftingPanel.MODULE_ID);
        }
        if (button == this.workspaceReturnCraftBtn) {
            return panelById(PlayerInvPanel.MODULE_ID);
        }
        if (button == this.patternCraftTabBtn || button == this.patternProcessTabBtn
                || button == this.substituteEnabledBtn || button == this.substituteDisabledBtn
                || button == this.clearPatternBtn || button == this.encodeBtn
                || button == this.fluidSubstituteBtn || button == this.mergeOutputsEnabledBtn
                || button == this.mergeOutputsDisabledBtn) {
            return this.patternPanel;
        }
        return null;
    }

    @Override
    protected void mouseClickMove(int mouseX, int mouseY, int clickedMouseButton, long timeSinceLastClick) {
        if (settingsDragging) {
            settingsOffsetX += mouseX - settingsDragLastX;
            settingsOffsetY += mouseY - settingsDragLastY;
            settingsDragLastX = mouseX;
            settingsDragLastY = mouseY;
            return;
        }
        if (sideDragging) {
            int dx = mouseX - sideDragLastX;
            int dy = mouseY - sideDragLastY;
            sideDragLastX = mouseX;
            sideDragLastY = mouseY;
            sideDragOffsetX += dx;
            sideDragOffsetY += dy;
            dock.translateFixedSideRoot(sideDragModuleId, dx, dy);
            layoutPanelButtons();
            return;
        }
        if (!dock.mouseDragged(mouseX, mouseY)) {
            super.mouseClickMove(mouseX, mouseY, clickedMouseButton, timeSinceLastClick);
        }
    }

    @Override
    protected void mouseReleased(int mouseX, int mouseY, int state) {
        if (settingsDragging) {
            settingsDragging = false;
            return;
        }
        if (sideDragging) {
            commitSideDrag();
            return;
        }
        dock.mouseReleased(mouseX, mouseY, state);
        if (!nativeButtonCoveredAt(mouseX, mouseY)) {
            super.mouseReleased(mouseX, mouseY, state);
        }
    }

    private boolean beginSideDrag(int mouseX, int mouseY) {
        if (!fixedOptions.listMode().equals(FixedTerminalOptions.ListMode.REPO)
                && !fixedOptions.listMode().equals(FixedTerminalOptions.ListMode.INTERFACE)) {
            return false;
        }
        ModulePanel[] attachments = {
                panelById(UpgradePanel.MODULE_ID), panelById(CraftingManagementPanel.MODULE_ID),
                panelById(ViewCellPanel.MODULE_ID), panelById(StoragePanel.MODULE_ID),
                panelById(NetworkToolkitPanel.MODULE_ID)};
        for (ModulePanel panel : attachments) {
            if (panel == null || !panel.visible || !panel.contains(mouseX, mouseY)) {
                continue;
            }
            // 额外存储栏顶部的 8px 动作按钮优先于“顶部 7px 拖动条”，否则按钮永远点不到。
            if (panel instanceof com.github.aeddddd.ae2enhanced.client.gui.panel.StoragePanel
                    && ((com.github.aeddddd.ae2enhanced.client.gui.panel.StoragePanel) panel)
                    .isOverActionButton(mouseX, mouseY)) {
                return false;
            }
            // 滚动条轨道与顶部 7px 拖动条在右上角重叠：活动滚动条优先，避免拖动窗口抢走滑块。
            if (panel.scrollbarHit(mouseX, mouseY)) {
                return false;
            }
            // 只从附件顶部 7px 的边框拖动，避免吞掉槽位/物品点击。
            if (mouseY >= panel.y && mouseY < panel.y + ExtraPanelMetrics.SLOT_ORIGIN_Y) {
                sideDragging = true;
                sideDragModuleId = panel.id();
                sideDragLastX = mouseX;
                sideDragLastY = mouseY;
                AttachmentOffset offset = fixedOptions.offset(panel.id());
                sideDragOffsetX = offset.x();
                sideDragOffsetY = offset.y();
                return true;
            }
        }
        return false;
    }

    private void commitSideDrag() {
        sideDragging = false;
        if (sideDragModuleId != null) {
            applyFixedOptions(fixedOptions.withAttachmentOffset(
                    sideDragModuleId, sideDragOffsetX, sideDragOffsetY));
        }
        sideDragModuleId = null;
        sideDragOffsetX = 0;
        sideDragOffsetY = 0;
    }

    @Override
    protected void renderHoveredToolTip(int mouseX, int mouseY) {
        if (this.settingsOpen && settingsRect().contains(mouseX, mouseY)) {
            return;
        }
        String titleTooltip = this.dock.titleBarTooltipAt(mouseX, mouseY);
        if (titleTooltip != null) {
            this.drawHoveringText(java.util.Collections.singletonList(titleTooltip), mouseX, mouseY);
            return;
        }
        for (GuiButton button : this.buttonList) {
            if (!button.enabled || !button.visible || mouseX < button.x || mouseY < button.y
                    || mouseX >= button.x + button.width || mouseY >= button.y + button.height
                    || buttonCoveredByHigherRoot(button, mouseX, mouseY)) {
                continue;
            }
            String text = button instanceof ModernImgButton
                    ? ((ModernImgButton) button).tooltip()
                    : button instanceof com.github.aeddddd.ae2enhanced.client.gui.widget.ModernGuiButton
                    ? ((com.github.aeddddd.ae2enhanced.client.gui.widget.ModernGuiButton) button).tooltip()
                    : button instanceof appeng.client.gui.widgets.ITooltip
                    ? ((appeng.client.gui.widgets.ITooltip) button).getMessage()
                    : button.displayString;
            if (text != null && !text.isEmpty()) {
                this.drawButtonTooltip(text, mouseX, mouseY);
            }
            return;
        }
        if (renderModuleSwitchTooltip(mouseX, mouseY)) {
            return;
        }
        ModulePanel hovered = this.dock.topLeafAt(mouseX, mouseY);
        if (hovered != null && !hovered.containsContent(mouseX, mouseY)) {
            return;
        }
        Slot slot = this.getSlot(mouseX, mouseY);
        if (slot == null) {
            return;
        }
        // 合成输出格：物品 tooltip + "转移到合成"提示（Ctrl 点击 JEI [+] 直接合成）。
        if (slot == this.omniContainer.craftingOutputSlot()) {
            java.util.List<String> lines = new java.util.ArrayList<String>();
            if (!slot.getStack().isEmpty()) {
                lines.addAll(this.getItemToolTip(slot.getStack()));
            }
            lines.add(I18n.format("gui.ae2enhanced.spliced_term.transfer.hint_crafting"));
            this.drawHoveringText(lines, mouseX, mouseY);
            return;
        }
        // 只走 super 这一条：MixinGuiContainerTooltip 会在 func_191948_b 的 HEAD 调
        // TerminalTooltipBridge.onRenderSlotTooltip。这里再显式调一次会让特殊资源 tooltip 画两遍。
        super.renderHoveredToolTip(mouseX, mouseY);
    }

    @Override
    public void handleMouseInput() throws IOException {
        this.currentMouseX = Mouse.getEventX() * width / this.mc.displayWidth;
        this.currentMouseY = height - Mouse.getEventY() * height / this.mc.displayHeight - 1;
        int delta = Mouse.getEventDWheel();
        if (delta != 0 && dock.mouseScrolled(currentMouseX, currentMouseY, delta / 120.0D)) {
            // 面板消费了滚轮（repo 列表 / 阶段 3 的编码区滚动条）：不再触发 AE2 的槽位滚轮与滚动条
            return;
        }
        super.handleMouseInput();
    }

    @Override
    protected void drawHoveringText(java.util.List<String> lines, int x, int y,
            net.minecraft.client.gui.FontRenderer font) {
        if (this.harnessTooltipProbe) {
            this.harnessTooltipDraws++;
            this.harnessTooltipText = String.join(" / ", lines);
        }
        super.drawHoveringText(lines, x, y, font);
    }

    /**
     * dev harness：在给定坐标调用真实的 {@link #renderHoveredToolTip(int, int)}，
     * 返回 {自绘 tooltip 帧数, 仍会走 AEBaseGui 原生 ITooltip 通道的悬停按钮数, 文本}。
     *
     * <p>正确状态应为 {@code 1|native=0}：我们的漏斗只画一帧，且所有 {@code GuiImgButton}/
     * {@code GuiTabButton} 子类的 {@code ITooltip.isVisible()} 都已关闭。</p>
     */
    public String harnessProbeTooltip(int mouseX, int mouseY) {
        int nativeHovered = 0;
        for (GuiButton button : this.buttonList) {
            if (!(button instanceof appeng.client.gui.widgets.ITooltip) || !button.visible) {
                continue;
            }
            appeng.client.gui.widgets.ITooltip tooltip = (appeng.client.gui.widgets.ITooltip) button;
            if (!tooltip.isVisible()) {
                continue;
            }
            if (mouseX >= button.x && mouseY >= button.y
                    && mouseX < button.x + button.width && mouseY < button.y + button.height) {
                nativeHovered++;
            }
        }
        this.harnessTooltipProbe = true;
        this.harnessTooltipDraws = 0;
        this.harnessTooltipText = "";
        try {
            renderHoveredToolTip(mouseX, mouseY);
        } finally {
            this.harnessTooltipProbe = false;
        }
        return this.harnessTooltipDraws + "|native=" + nativeHovered + "|" + this.harnessTooltipText;
    }

    /**
     * 唯一的按钮 tooltip 出口。
     *
     * <p>AE2 的 {@code GuiImgButton#getMessage()} 用 {@code \n} 分隔“设置名/取值”，
     * 原生 {@code AEBaseGui.drawTooltip} 会拆行；这里走自家漏斗时也必须拆行，
     * 否则同一个框里会出现未解析的换行符。</p>
     */
    private void drawButtonTooltip(String text, int mouseX, int mouseY) {
        java.util.List<String> lines = new java.util.ArrayList<String>();
        for (String line : text.split("\\n")) {
            lines.add(line);
        }
        this.drawHoveringText(lines, mouseX, mouseY);
    }

    /** JEI 搜索写入搜索框后的收尾（repo 已由 JEI handler 更新，这里刷新滚动条范围）。 */
    private void afterExternalSearch() {
        refreshRepoScrollRange();
    }

    // ==================== 槽位命中：被更高窗口遮住的槽位不可点 ====================

    /**
     * AE2 的 {@code getSlot(int,int)} 用在拖拽/滚轮等自有路径上，父类默认按坐标命中所有槽位。
     * 全屏终端里必须叠加"该槽位所在窗口没有被更高窗口盖住"的判定。
     */
    @Override
    protected Slot getSlot(int mouseX, int mouseY) {
        Slot slot = super.getSlot(mouseX, mouseY);
        return isSlotReachable(slot) ? slot : null;
    }

    /**
     * vanilla 的点击路径（{@code GuiContainer.mouseClicked} 内部的私有命中测试）无法覆写，
     * 因此在最终的点击漏斗处再过滤一次。
     */
    @Override
    protected void handleMouseClick(Slot slot, int slotId, int mouseButton, ClickType clickType) {
        if (slot != null && !isSlotReachable(slot)) {
            return;
        }
        super.handleMouseClick(slot, slotId, mouseButton, clickType);
    }

    private boolean isSlotReachable(Slot slot) {
        if (slot == null) {
            return true;
        }
        for (ModulePanel panel : dockPanels) {
            if (!panel.ownsSlot(slot)) {
                continue;
            }
            // SlotME（repo 物品格）与背包/view cell 一视同仁：面板可见且没有被更高窗口盖住才能点
            return this.dock.isAreaUnobscured(panel, new DockRect(slot.xPos, slot.yPos, 16, 16));
        }
        // 不属于任何面板（已被清扫到屏幕外）：不可交互
        return false;
    }

    @Override
    protected boolean hasClickedOutside(int mouseX, int mouseY, int guiLeft, int guiTop) {
        // 全屏语义下 xSize/ySize 为 0，父类会把任何点击都判成"界外"，从而把携带中的物品丢到世界上。
        // 这里改为：只有落在所有可见窗口之外的空桌面才算界外。
        return this.dock.topPanelAt(mouseX, mouseY) == null;
    }

    public int[] harnessInterfaceSlotPos(boolean encodedPattern) {
        for (Slot slot : this.inventorySlots.inventorySlots) {
            if (!(slot instanceof appeng.client.me.SlotDisconnected) || slot.xPos < 0 || slot.yPos < 0) {
                continue;
            }
            boolean encoded = slot.getStack().getItem() instanceof appeng.items.misc.ItemEncodedPattern;
            if (encoded == encodedPattern) {
                return new int[] {slot.xPos + 8, slot.yPos + 8};
            }
        }
        return null;
    }

    @Override
    public List<Rectangle> getJEIExclusionArea() {
        // 每个可见窗口单独上报（取代旧 GUI 手算的固定矩形），repo/背包/view cell 都覆盖到
        List<Rectangle> areas = new ArrayList<Rectangle>();
        for (ModulePanel panel : this.dockPanels) {
            if (!panel.visible) {
                continue;
            }
            areas.add(new Rectangle(panel.x - 2, panel.y - 2, panel.width + 4, panel.height + 4));
        }
        return areas;
    }

    /**
     * dev harness 专用：聚焦搜索框后逐字符走真实 {@link #keyTyped} 链路输入。
     *
     * <p>与 {@link #harnessSetSearch} 的区别是经过 {@code textboxKeyTyped}，
     * 覆盖"玩家真的敲键盘"这条路径（含 autoFocus、按键消费判断）。</p>
     */
    public void harnessTypeSearch(String text) {
        this.searchField.setText("");
        this.searchField.setFocused(true);
        for (char typed : (text == null ? "" : text).toCharArray()) {
            try {
                keyTyped(typed, 0);
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** 模块开关的悬浮提示（名称 + 当前状态 + 点击后果）。 */
    private boolean renderModuleSwitchTooltip(int mouseX, int mouseY) {
        if (!this.repoPanel.visible) {
            return false;
        }
        if (this.repoPanel.editorButtonAt(mouseX, mouseY)) {
            this.drawHoveringText(java.util.Arrays.asList(
                    this.moduleSwitchHost.editorButtonTooltip()), mouseX, mouseY);
            return true;
        }
        int index = this.repoPanel.moduleSwitchAt(mouseX, mouseY);
        if (index < 0) {
            return false;
        }
        String stateKey = this.moduleSwitchHost.isSwitchOn(index)
                ? "gui.ae2enhanced.spliced_term.module_switch.on"
                : "gui.ae2enhanced.spliced_term.module_switch.off";
        this.drawHoveringText(java.util.Arrays.asList(
                this.moduleSwitchHost.switchTooltip(index), I18n.format(stateKey)), mouseX, mouseY);
        return true;
    }

    // ==================== 内部 ====================

    @Override
    protected List<InternalSlotME> getMeSlots() {
        // ME 展示槽位由 repo 面板按当前列/行维护，AEBaseGui.initGui 直接用它重建尾部 SlotME
        return this.repoPanel.meSlots();
    }

    /** 供阶段 2b/调试使用：当前 dock 运行时。 */
    public DockManager dock() {
        return this.dock;
    }

    // ==================== ISortSource ====================

    @Override
    public Enum getSortBy() {
        return this.configSrc.getSetting(Settings.SORT_BY);
    }

    @Override
    public Enum getSortDir() {
        return this.configSrc.getSetting(Settings.SORT_DIRECTION);
    }

    @Override
    public Enum getSortDisplay() {
        return this.configSrc.getSetting(Settings.VIEW_MODE);
    }

    // ==================== dev 自检 harness 入口 ====================
    // 仅供 SplicedTermTestHarness 在配置开关（splicedTerminalTestHarness）打开时调用，
    // 用于在无鼠标键盘的环境下驱动 GUI。玩家正常操作路径完全不经过这些方法。

    /**
     * dev harness 专用：模拟在搜索框里输入文本。
     *
     * <p>走与 {@code keyTyped} 完全相同的收尾路径（{@link #pushSearchText()}），
     * 因此触发的服务端分页请求与真实输入一致。</p>
     */
    public void harnessSetSearch(String text) {
        this.searchField.setText(text == null ? "" : text);
        pushSearchText();
    }

    /** dev harness：像点击视图按钮一样切换视图模式（触发真实的 updateSetting→pushRepoQuery）。 */
    public void harnessSetViewMode(appeng.api.config.ViewItems mode) {
        this.configSrc.putSetting(Settings.VIEW_MODE, mode);
    }

    /** dev harness：当前缓存页里数量 0 且可合成的条目数（原生 Craft 标记来源）。 */
    public int harnessRepoCraftableZeroCount() {
        return ((com.github.aeddddd.ae2enhanced.client.me.OmniItemRepo) this.repo)
                .harnessCraftableZeroCount();
    }

    /** dev harness：上述条目的第一个样例名。 */
    public String harnessRepoCraftableZeroSample() {
        return ((com.github.aeddddd.ae2enhanced.client.me.OmniItemRepo) this.repo)
                .harnessCraftableZeroSample();
    }

    /** dev harness：SORT_BY 按钮中心（tooltip 单路径探针用）。 */
    public int[] harnessSortButtonPoint() {
        return this.sortByBtn != null && this.sortByBtn.visible
                ? new int[] {this.sortByBtn.x + this.sortByBtn.width / 2,
                        this.sortByBtn.y + this.sortByBtn.height / 2}
                : null;
    }

    /**
     * dev harness 专用：模拟滚轮滚动物品仓库（正数 = 向下）。
     *
     * <p>{@link GuiScrollbar#wheel(int)} 会把增量夹成 ±1 个 pageSize，所以逐格调用，
     * 每次都走面板监听器 {@link #applyRepoScroll()}，与真实滚轮一致。</p>
     *
     * @return 滚动后的滚动条位置
     */
    public int harnessScroll(int notches) {
        for (int i = 0; i < Math.abs(notches); i++) {
            this.repoScrollBar.wheel(notches > 0 ? -1 : 1);
            applyRepoScroll();
        }
        return this.repoScrollBar.getCurrentScroll();
    }

    /** dev harness 专用：一页能显示多少格（仓库面板列数 × 行数）。 */
    public int harnessPageCapacity() {
        return this.repoPanel.columns() * this.repoPanel.rows();
    }

    /** dev harness 专用：当前列表需要多少行滚动（0 = 一页放得下，滚动不可用）。 */
    public int harnessMaxScrollRows() {
        boolean pinned = !this.omniContainer.getClientActiveCrafting().isEmpty();
        return RepoPanel.maxScrollRows(this.repo.size(), this.repoPanel.columns(), this.repoPanel.rows(), pinned);
    }

    /**
     * dev harness 专用：模拟点击排序按钮一次（走真实 {@code PacketValueConfig} 链路）。
     *
     * @return {@code "旧值 -> 新值"} 形式的描述
     */

    /** dev harness：标题栏合成状态页签中心（GuiTabButton 的 ITooltip 通道也必须关闭）。 */
    public int[] harnessCraftingStatusPoint() {
        return this.craftingStatusBtn != null && this.craftingStatusBtn.visible
                ? new int[] {this.craftingStatusBtn.x + this.craftingStatusBtn.width / 2,
                        this.craftingStatusBtn.y + this.craftingStatusBtn.height / 2}
                : null;
    }

    public void harnessToggleSettings() {
        if (this.settingsBtn != null) {
            try {
                actionPerformed(this.settingsBtn);
            } catch (IOException e) {
                AELog.debug(e);
            }
        }
    }

    public String harnessCycleSort() {
        if (this.sortByBtn == null) {
            return "n/a";
        }
        String before = String.valueOf(this.sortByBtn.getCurrentValue());
        try {
            actionPerformed(this.sortByBtn);
        } catch (IOException e) {
            AELog.debug(e);
            return before + " -> (failed)";
        }
        return before + " -> " + this.sortByBtn.getCurrentValue();
    }

    /** dev harness 专用：服务端已确认的仓库总数（搜索过滤后的条数）。 */
    public int harnessRepoSize() {
        return this.repo.size();
    }

    public String harnessQueryState() {
        return this.repo.harnessQueryState();
    }

    /** dev harness 专用：终端物品 NBT 上的 {@code omni_layout}（服务端写入后经容器同步回客户端的副本）。 */
    public String harnessTerminalItemLayoutJson() {
        return com.github.aeddddd.ae2enhanced.container.OmniTerminalLayoutNbt.read(terminalItemStack());
    }

    /**
     * dev harness 专用：仓库面板里第一个匹配关键字的 ME 展示槽。
     *
     * @return {@code {槽位号, 点击中心 x, 点击中心 y}}；找不到返回 {@code null}
     */
    public int[] harnessRepoSlotPos(String keyword) {
        for (appeng.client.me.SlotME slot : this.repoPanel.slotObjects()) {
            if (matchesItemName(slot.getStack(), keyword)) {
                return new int[] {slot.slotNumber, slot.xPos + 8, slot.yPos + 8};
            }
        }
        return null;
    }

    /** dev harness 专用：仓库面板第一个非空 ME 展示槽的注册名与 metadata（分页/排序换页的观测点）。 */
    public String harnessRepoFirstItem() {
        for (appeng.client.me.SlotME slot : this.repoPanel.slotObjects()) {
            ItemStack stack = slot.getStack();
            if (!stack.isEmpty() && stack.getItem().getRegistryName() != null) {
                return stack.getItem().getRegistryName().toString() + "@" + stack.getMetadata()
                        + " x" + stack.getCount();
            }
        }
        return "空";
    }

    /** dev harness 专用：玩家快捷栏第 {@code hotbarIndex} 格（0~8）的槽位号，找不到返回 -1。 */
    public int harnessHotbarSlotNumber(int hotbarIndex) {
        for (Slot slot : this.inventorySlots.inventorySlots) {
            if (slot instanceof appeng.container.slot.SlotPlayerHotBar && slot.getSlotIndex() == hotbarIndex) {
                return slot.slotNumber;
            }
        }
        return -1;
    }

    /**
     * dev harness 专用：任意槽位的点击中心（屏幕坐标）。
     *
     * <p>本终端是全屏对话框（{@code guiLeft = guiTop = 0}），所以槽位坐标就是屏幕坐标。</p>
     *
     * @return {@code {x, y}}；槽位号不存在返回 {@code null}
     */
    public int[] harnessSlotPos(int slotNumber) {
        for (Slot slot : this.inventorySlots.inventorySlots) {
            if (slot.slotNumber == slotNumber) {
                return new int[] {slot.xPos + 8, slot.yPos + 8};
            }
        }
        return null;
    }

    private static boolean matchesItemName(ItemStack stack, String keyword) {
        if (stack == null || stack.isEmpty() || stack.getItem().getRegistryName() == null) {
            return false;
        }
        return stack.getItem().getRegistryName().getPath().contains(keyword);
    }

    // ==================== dev harness 专用：合成输入注入 ====================
    // 这些方法把"合成事件"送进与真实鼠标/键盘完全相同的处理链
    // （mouseClicked / mouseClickMove / mouseReleased / keyTyped），因此能连同
    // GuiSplicedTerm 的事件转发一起验证，而不是绕过 GUI 直接调 dock。

    /** dev harness 专用：合成一次鼠标按下（走 {@code GuiSplicedTerm.mouseClicked}）。 */
    public void harnessMousePressed(int mouseX, int mouseY, int button) {
        try {
            mouseClicked(mouseX, mouseY, button);
        } catch (IOException e) {
            AELog.debug(e);
        }
    }

    /** dev harness 专用：合成一次拖拽中间帧（走 {@code GuiSplicedTerm.mouseClickMove}）。 */
    public void harnessMouseDragged(int mouseX, int mouseY, long sinceLastEventMs) {
        mouseClickMove(mouseX, mouseY, 0, sinceLastEventMs);
    }

    /** dev harness 专用：合成一次鼠标松开（走 {@code GuiSplicedTerm.mouseReleased}）。 */
    public void harnessMouseReleased(int mouseX, int mouseY, int button) {
        mouseReleased(mouseX, mouseY, button);
    }

    /** dev harness 专用：合成一次按键（走 {@code GuiSplicedTerm.keyTyped}）。 */
    public void harnessKeyTyped(char typedChar, int keyCode) {
        try {
            keyTyped(typedChar, keyCode);
        } catch (IOException e) {
            AELog.debug(e);
        }
    }

    /** dev harness 专用：合成一次 GUI 内左键点击（按下+松开，同一坐标）。 */
    public void harnessClick(int mouseX, int mouseY) {
        harnessMousePressed(mouseX, mouseY, 0);
        harnessMouseReleased(mouseX, mouseY, 0);
    }

    /**
     * dev harness 专用：对指定槽位做一次 shift-click（走 {@code handleMouseClick} 的 QUICK_MOVE 分支，
     * 与真实 shift+左键完全同路）。
     *
     * @return 是否找到了该槽位
     */
    public boolean harnessShiftClickSlot(int slotIndex) {
        for (Slot slot : this.inventorySlots.inventorySlots) {
            if (slot.slotNumber == slotIndex) {
                handleMouseClick(slot, slot.slotNumber, 0, ClickType.QUICK_MOVE);
                return true;
            }
        }
        return false;
    }

    public long harnessInterfaceProviderId() {
        for (Slot slot : this.inventorySlots.inventorySlots) {
            if (slot instanceof appeng.client.me.SlotDisconnected) {
                return ((appeng.client.me.SlotDisconnected) slot).getSlot().getId();
            }
        }
        return 0L;
    }

    public boolean harnessShiftClickAt(int mouseX, int mouseY) {
        Slot slot = getSlot(mouseX, mouseY);
        if (slot == null) {
            return false;
        }
        handleMouseClick(slot, slot.slotNumber, 0, ClickType.QUICK_MOVE);
        return true;
    }

    /** dev harness 专用：panelMask 同步的内部状态（本地/远端/上次推送/在途/等待 tick）。 */
    public String harnessMaskSyncState() {
        return "local=0x" + Integer.toHexString(localPanelMask())
                + " remote=0x" + Integer.toHexString(SplicedTermModules.sanitize(this.omniContainer.getPanelMask()))
                + this.panelMaskSync.diagnose();
    }

    /** dev harness 专用：等同点击"合成状态"按钮（走 {@code actionPerformed} → PacketSwitchGuis）。 */
    public void harnessClickCraftingStatus() {
        if (this.craftingStatusBtn == null) {
            return;
        }
        try {
            actionPerformed(this.craftingStatusBtn);
        } catch (IOException e) {
            AELog.debug(e);
        }
    }

    public boolean harnessSettingsOpen() {
        return this.settingsOpen;
    }

    /** dev harness：设置小面板的当前矩形（面板会随行/列变化重新居中）。 */
    public int[] harnessSettingsRect() {
        DockRect rect = settingsRect();
        return new int[] {rect.x(), rect.y(), rect.width(), rect.height()};
    }

    /**
     * dev harness：设置面板内某个控件的点击中心。
     * 0/1=行数减/加，2/3=列数减/加，4=LIST 切换，5=工作区切换，6..10=附件开关。
     */
    public int[] harnessSettingsControl(int control) {
        DockRect rect = settingsRect();
        switch (control) {
            case 0:
                return new int[] {rect.x() + 108, rect.y() + 32};
            case 1:
                return new int[] {rect.x() + 128, rect.y() + 32};
            case 2:
                return new int[] {rect.x() + 108, rect.y() + 56};
            case 3:
                return new int[] {rect.x() + 128, rect.y() + 56};
            case 4:
                return new int[] {rect.x() + 88, rect.y() + 82};
            case 5:
                return new int[] {rect.x() + 88, rect.y() + 104};
            default:
                int index = Math.max(0, Math.min(4, control - 6));
                return new int[] {rect.x() + 13 + (index % 2) * 84,
                        rect.y() + 125 + (index / 2) * 14};
        }
    }

    /** dev harness：附件顶部边框上的拖动点。 */
    public int[] harnessSideDragPoint(String moduleId) {
        ModulePanel panel = panelById(moduleId);
        if (panel == null || !panel.visible) {
            return null;
        }
        return new int[] {panel.x + Math.min(5, panel.width - 1), panel.y + 2};
    }

    /** dev harness：从编码工作区返回直接合成的按钮中心。 */
    public int[] harnessWorkspaceReturnCraftPoint() {
        return this.workspaceReturnCraftBtn != null && this.workspaceReturnCraftBtn.visible
                ? new int[] {this.workspaceReturnCraftBtn.x + 11, this.workspaceReturnCraftBtn.y + 11}
                : null;
    }

    /** dev harness：模式工作区的“返回直接合成”页签矩形（{x,y,w,h}）。 */
    public int[] harnessWorkspaceReturnTabBounds() {
        return this.workspaceReturnCraftBtn != null && this.workspaceReturnCraftBtn.visible
                ? new int[] {this.workspaceReturnCraftBtn.x, this.workspaceReturnCraftBtn.y,
                        this.workspaceReturnCraftBtn.width, this.workspaceReturnCraftBtn.height}
                : null;
    }

    /** dev harness：直接合成页签的矩形（{x,y,w,h}），不可见返回 null。 */
    public int[] harnessWorkspaceCraftTabBounds() {
        return this.workspaceCraftTabBtn != null && this.workspaceCraftTabBtn.visible
                ? new int[] {this.workspaceCraftTabBtn.x, this.workspaceCraftTabBtn.y,
                        this.workspaceCraftTabBtn.width, this.workspaceCraftTabBtn.height}
                : null;
    }

    public int[] harnessMergePoint() {
        if (this.mergeOutputsEnabledBtn != null && this.mergeOutputsEnabledBtn.visible) {
            return new int[] {this.mergeOutputsEnabledBtn.x + 4, this.mergeOutputsEnabledBtn.y + 4};
        }
        if (this.mergeOutputsDisabledBtn != null && this.mergeOutputsDisabledBtn.visible) {
            return new int[] {this.mergeOutputsDisabledBtn.x + 4, this.mergeOutputsDisabledBtn.y + 4};
        }
        return null;
    }

    /** dev harness：直接写入附件偏移（与拖动 commit 走同一 applyFixedOptions 路径）。 */
    public void harnessSetAttachmentOffset(String moduleId, int x, int y) {
        applyFixedOptions(this.fixedOptions.withAttachmentOffset(moduleId, x, y));
    }

    public int[] harnessAttachmentOffset(String moduleId) {
        AttachmentOffset offset = this.fixedOptions.offset(moduleId);
        return new int[] {offset.x(), offset.y()};
    }

    public void harnessLoadRecipe(byte mode, boolean crafting, int gridSize,
            java.util.Map<Integer, ItemStack> inputs, java.util.Map<Integer, ItemStack> outputs) {
        AE2Enhanced.network.sendToServer(new com.github.aeddddd.ae2enhanced.network.packet.PacketLoadOmniRecipe(
                mode, crafting, gridSize, inputs, outputs));
    }

    public int harnessPatternInputCount() {
        int count = 0;
        for (net.minecraft.inventory.Slot slot : this.omniContainer.patternSlots()) {
            if (slot instanceof RCSlotFakeCraftingMatrix && !slot.getStack().isEmpty()) {
                count++;
            }
        }
        return count;
    }

    public int harnessPatternOutputCount() {
        int count = 0;
        for (int group = 0; group < 9; group++) {
            for (RCSlotPatternOutputs slot : this.omniContainer.getPatternOutputGroup(group)) {
                if (!slot.getStack().isEmpty()) {
                    count++;
                }
            }
        }
        return count;
    }

    public boolean harnessMergeSameOutputs() {
        return this.fixedOptions.mergeSameOutputs();
    }

    public boolean harnessPatternCraftMode() {
        return this.omniContainer.isPatternCraftMode();
    }

    public void harnessToggleMergeOutputs() {
        applyFixedOptions(this.fixedOptions.withMergeSameOutputs(!this.fixedOptions.mergeSameOutputs()));
    }

    public int[] harnessListSwitchPoint() {
        return this.listSwitchBtn != null && this.listSwitchBtn.visible
                ? new int[] {this.listSwitchBtn.x + 8, this.listSwitchBtn.y + 8}
                : null;
    }

    public int[] harnessAutoCollapsePoint() {
        return this.autoCollapseBtn != null && this.autoCollapseBtn.visible
                ? new int[] {this.autoCollapseBtn.x + 8, this.autoCollapseBtn.y + 8}
                : null;
    }

    public boolean harnessAutoCollapse() {
        return this.interfaceTerminalPanel.isAutoCollapse();
    }

    public int[] harnessInterfaceSearchPoint() {
        return this.interfaceTerminalPanel.visible ? this.interfaceTerminalPanel.harnessSearchPoint() : null;
    }

    public int[] harnessInterfaceProviderPoint() {
        return this.interfaceTerminalPanel.visible
                ? this.interfaceTerminalPanel.harnessFirstProviderHeader() : null;
    }

    public String harnessInterfaceSearchText() {
        return this.interfaceTerminalPanel.harnessSearchText();
    }

    public void harnessSetInterfaceSearch(String text) {
        this.interfaceTerminalPanel.harnessSetSearchText(text);
    }

    public void harnessSetInterfaceSearchScope(String scope) {
        this.interfaceTerminalPanel.harnessSetSearchScope(scope);
    }

    public String harnessInterfaceSearchScope() {
        return this.interfaceTerminalPanel.harnessSearchScope();
    }

    public int harnessInterfaceVisibleProviders() {
        return this.interfaceTerminalPanel.harnessVisibleProviderCount();
    }

    public String harnessInterfaceProviderNames() {
        return this.interfaceTerminalPanel.harnessProviderNames();
    }

    /** dev harness：指定 provider 名称的标题行点击点。 */
    public int[] harnessInterfaceProviderPoint(String name) {
        return this.interfaceTerminalPanel.harnessProviderHeaderPoint(name);
    }

    /** dev harness：编码按钮中心（转移提示 tooltip 探针用）；不可见返回 null。 */
    public int[] harnessEncodeButtonPoint() {
        return this.encodeBtn != null && this.encodeBtn.visible && this.encodeBtn.enabled
                ? new int[] {this.encodeBtn.x + this.encodeBtn.width / 2,
                        this.encodeBtn.y + this.encodeBtn.height / 2} : null;
    }

    /** dev harness：合成输出槽中心（转移提示 tooltip 探针用）；不可见返回 null。 */
    public int[] harnessCraftingOutputPoint() {
        net.minecraft.inventory.Slot output = this.omniContainer.craftingOutputSlot();
        if (output == null || output.xPos < 0 || output.yPos < 0 || !isSlotReachable(output)) {
            return null;
        }
        return new int[] {output.xPos + 8, output.yPos + 8};
    }

    /** dev harness：两个转移目标的提示文本（与 GUI 实际绘制/提示共用同一批 lang key）。 */
    public String harnessTransferHints() {
        return I18n.format("gui.ae2enhanced.spliced_term.transfer.hint_crafting")
                + " || " + I18n.format("gui.ae2enhanced.spliced_term.transfer.hint_encoding");
    }

    /** dev harness：NAE2 是否在场（不在场时 Ctrl 合成请求走本终端 mode 2）。 */
    public boolean harnessNae2Available() {
        return com.github.aeddddd.ae2enhanced.integration.nae2.Nae2CraftIntegration.isAvailable();
    }

    /** dev harness：provider 标题行“显示位置”按钮中心。 */
    public int[] harnessInterfaceLocatePoint(String name) {
        return this.interfaceTerminalPanel.visible
                ? this.interfaceTerminalPanel.harnessProviderLocatePoint(name) : null;
    }

    /** dev harness：provider 标题行“传送”按钮中心。 */
    public int[] harnessInterfaceTeleportPoint(String name) {
        return this.interfaceTerminalPanel.visible
                ? this.interfaceTerminalPanel.harnessProviderTeleportPoint(name) : null;
    }

    /** dev harness：终端升级栏里是否真的装了接口传送卡。 */
    public boolean harnessHasTeleportCard() {
        return this.omniContainer.hasInterfaceTeleportCard();
    }

    /** dev harness：向指定面板派发真实滚轮（正数 = 向上/回到前页，负数 = 向下）。 */
    public boolean harnessScrollPanel(String moduleId, int notches) {
        ModulePanel panel = harnessPanel(moduleId);
        if (panel == null || !panel.visible || notches == 0) {
            return false;
        }
        return panel.mouseScrolled(panel.x + panel.width / 2, panel.y + panel.height / 2, -notches);
    }

    /** dev harness：额外存储栏的 36 个真实槽位。 */
    public java.util.List<net.minecraft.inventory.Slot> harnessStorageSlots() {
        return this.omniContainer.storageSlots();
    }

    /** dev harness：额外存储栏两个 8px 动作按钮中心（提取到物品栏、存入 AE）。 */
    public int[][] harnessStorageActionPoints() {
        java.util.List<int[]> rects = this.storagePanel().harnessActionButtons();
        int[][] points = new int[rects.size()][];
        for (int index = 0; index < rects.size(); index++) {
            int[] rect = rects.get(index);
            points[index] = new int[] {rect[0] + rect[2] / 2, rect[1] + rect[2] / 2};
        }
        return points;
    }

    private com.github.aeddddd.ae2enhanced.client.gui.panel.StoragePanel storagePanel() {
        return (com.github.aeddddd.ae2enhanced.client.gui.panel.StoragePanel) harnessPanel("storage");
    }

    /** dev harness：背包里真实网络工具的槽位数（0 = 工具栏应当隐藏）。 */
    public int harnessNetworkToolSlotCount() {
        return this.omniContainer.networkToolSlots().size();
    }

    /** dev harness：容器认定的玩家背包槽位（36 个，含快捷栏）。 */
    public java.util.List<net.minecraft.inventory.Slot> harnessPlayerInventorySlots() {
        return this.omniContainer.playerInventorySlots();
    }

    /** dev harness：升级栏前 N 个可见槽位的中心点（不可见返回 null）。 */
    public java.util.List<int[]> harnessUpgradeSlotPoints() {
        java.util.List<int[]> points = new java.util.ArrayList<int[]>();
        for (net.minecraft.inventory.Slot slot : this.omniContainer.upgradeSlots()) {
            if (slot.xPos < 0 || slot.yPos < 0 || !isSlotReachable(slot)) {
                continue;
            }
            points.add(new int[] {slot.xPos + 8, slot.yPos + 8});
        }
        return points;
    }

    /** dev harness：指定 provider 的方块位置 {@code [dim,x,y,z]}；未知返回 null（传送落点断言用）。 */
    public int[] harnessInterfaceProviderBlock(String name) {
        return this.interfaceTerminalPanel.harnessProviderBlock(name);
    }

    /** dev harness：provider 列表滚动偏移（服务端/客户端布局对拍用）。 */
    public int harnessInterfaceScrollOffset() {
        return this.interfaceTerminalPanel.harnessScrollOffset();
    }

    /** dev harness：当前过滤结果里的 provider 名（不是全部 provider）。 */
    public String harnessInterfaceVisibleNames() {
        return this.interfaceTerminalPanel.harnessVisibleProviderNames();
    }

    /** dev harness：指定 provider 的真实样板库存摘要（动态改写前后对比用）。 */
    public String harnessInterfaceProviderDigest(String name) {
        return this.interfaceTerminalPanel.harnessProviderPatternDigest(name);
    }

    /** dev harness：可见 provider 槽位的真实位置快照（名@x,y）。 */
    public String harnessInterfaceSlotLayout() {
        return this.interfaceTerminalPanel.harnessProviderSlotLayout();
    }

    /** dev harness：指定 provider/样板槽的中心点；不可见返回 null。 */
    public int[] harnessInterfaceProviderSlotPoint(String providerName, int slotIndex) {
        return this.interfaceTerminalPanel.harnessProviderSlotPoint(providerName, slotIndex);
    }

    /** dev harness：对指定 provider 的样板槽做真实 shift-click（按槽对象，不用可能为 0 的 slotNumber）。 */
    public boolean harnessShiftClickProviderSlot(String providerName, int slotIndex) {
        int[] point = this.interfaceTerminalPanel.harnessProviderSlotPoint(providerName, slotIndex);
        if (point == null) {
            return false;
        }
        net.minecraft.inventory.Slot slot = getSlot(point[0], point[1]);
        if (!(slot instanceof appeng.client.me.SlotDisconnected)) {
            return false;
        }
        handleMouseClick(slot, slot.slotNumber, 0, net.minecraft.inventory.ClickType.QUICK_MOVE);
        return true;
    }

    /** dev harness：指定 provider/样板槽的容器槽位号。 */
    public int harnessInterfaceProviderSlotNumber(String providerName, int slotIndex) {
        return this.interfaceTerminalPanel.harnessProviderSlotNumber(providerName, slotIndex);
    }

    /** dev harness：逐槽的 provider 归属/物品/ClientDCInternalInv 身份 dump。 */
    public String harnessInterfaceSlotDump() {
        return this.interfaceTerminalPanel.harnessProviderSlotDump();
    }

    public String harnessInterfaceSlotDump(String providerName) {
        return this.interfaceTerminalPanel.harnessProviderSlotDump(providerName);
    }

    /** dev harness：接口搜索的真实命中（provider 名 + 命中样板槽数）。 */
    public String harnessInterfaceSearchResult() {
        return "visible=" + this.interfaceTerminalPanel.harnessVisibleProviderCount()
                + " names=" + this.interfaceTerminalPanel.harnessVisibleProviderNames()
                + " matchedSlots=" + this.interfaceTerminalPanel.harnessMatchedSlotCount();
    }

    public String harnessInterfaceSearchDebug() {
        return this.interfaceTerminalPanel.harnessSearchDebug();
    }

    /** dev harness：玩家背包槽位坐标/间隔报告（对齐 19.x 纹理用）。 */
    public String harnessPlayerSlotReport() {
        ModulePanel player = panelById(PlayerInvPanel.MODULE_ID);
        if (player == null || !player.visible) {
            return "hidden";
        }
        java.util.List<net.minecraft.inventory.Slot> slots = this.omniContainer.playerInventorySlots();
        if (slots.isEmpty()) {
            return "empty";
        }
        StringBuilder sb = new StringBuilder();
        for (int index : new int[] {0, 9, 18, 27, 35}) {
            if (index >= slots.size()) {
                continue;
            }
            net.minecraft.inventory.Slot slot = slots.get(index);
            if (sb.length() > 0) {
                sb.append(" | ");
            }
            sb.append(index).append('=').append(slot.xPos).append(',').append(slot.yPos);
        }
        return sb.toString();
    }

    /** dev harness：当前固定五区配置。 */
    public FixedTerminalOptions fixedOptionsForHarness() {
        return this.fixedOptions;
    }

    /** dev harness：右栏附件几何快照（用于断言精确尺寸与互不重叠）。 */
    public String harnessRightRailReport() {
        String[] ids = {"upgrade", "crafting_management", "viewcell", "storage", "network_toolkit"};
        StringBuilder sb = new StringBuilder();
        for (String id : ids) {
            ModulePanel panel = panelById(id);
            if (panel == null) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(" | ");
            }
            sb.append(id).append(panel.visible ? "" : "(hidden)")
                    .append('=').append(panel.x).append(',').append(panel.y)
                    .append(' ').append(panel.width).append('x').append(panel.height);
        }
        return sb.toString();
    }

    /** dev harness 专用：某个侧栏附件的滚动条轨道几何 {x, y, height}；不可见返回 null。 */
    public int[] harnessPanelScrollbarTrack(String moduleId) {
        ModulePanel panel = panelById(moduleId);
        if (panel == null || !panel.visible) {
            return null;
        }
        if (panel instanceof StoragePanel) {
            return ((StoragePanel) panel).harnessScrollbarTrack();
        }
        if (panel instanceof UpgradePanel) {
            return ((UpgradePanel) panel).harnessScrollbarTrack();
        }
        if (panel instanceof CraftingManagementPanel) {
            return ((CraftingManagementPanel) panel).harnessScrollbarTrack();
        }
        return null;
    }

    /** dev harness 专用：等同点击"编码"按钮（走 {@code actionPerformed} → PacketOmniTermAction）。 */
    public void harnessClickEncode() {
        if (this.encodeBtn == null) {
            return;
        }
        try {
            actionPerformed(this.encodeBtn);
        } catch (IOException e) {
            AELog.debug(e);
        }
    }

    /** dev harness 专用：强制 Alt 状态（{@code null} = 回落到真实键盘）。 */
    public void harnessSetAltOverride(Boolean down) {
        this.harnessAltOverride = down;
    }

    /** dev harness 专用：强制 Ctrl 状态（{@code null} = 回落到真实键盘）。 */
    public void harnessSetControlOverride(Boolean down) {
        this.harnessControlOverride = down;
    }

    /** dev harness 专用：强制 Shift 状态（{@code null} = 回落到真实键盘）。 */
    public void harnessSetShiftOverride(Boolean down) {
        this.harnessShiftOverride = down;
    }

    /** dev harness 专用：dock 的面板列表（几何断言用；面板 x/y/width/height 与投影一致）。 */
    public List<com.github.aeddddd.ae2enhanced.client.gui.dock.ModulePanel> harnessPanels() {
        return this.dock.panels();
    }

    /** dev harness 专用：按 id 找面板（找不到返回 null）。 */
    public com.github.aeddddd.ae2enhanced.client.gui.dock.ModulePanel harnessPanel(String moduleId) {
        for (com.github.aeddddd.ae2enhanced.client.gui.dock.ModulePanel panel : this.dock.panels()) {
            if (panel.id().equals(moduleId)) {
                return panel;
            }
        }
        return null;
    }

    /**
     * dev harness 专用：某个槽位当前是否"可达"。
     *
     * <p>与点击漏斗（{@link #handleMouseClick} → {@link #isSlotReachable}）同一判据：
     * 面板可见且没有被更高层窗口盖住。被盖住的槽位客户端会直接丢弃点击（不发包），
     * 所以验收里遇到"点了没反应"时先看这个值。</p>
     */
    public boolean harnessSlotReachable(int slotNumber) {
        for (Slot slot : this.inventorySlots.inventorySlots) {
            if (slot.slotNumber == slotNumber) {
                return isSlotReachable(slot);
            }
        }
        return false;
    }

    /** dev harness 专用：某个侧栏附件当前的滚动偏移；不支持/不可见返回 -1。 */
    public int harnessPanelScrollOffset(String moduleId) {
        ModulePanel panel = panelById(moduleId);
        if (panel == null) {
            return -1;
        }
        if (panel instanceof StoragePanel) {
            return ((StoragePanel) panel).harnessScrollOffset();
        }
        if (panel instanceof UpgradePanel) {
            return ((UpgradePanel) panel).harnessScrollOffset();
        }
        if (panel instanceof CraftingManagementPanel) {
            return ((CraftingManagementPanel) panel).harnessScrollOffset();
        }
        return -1;
    }

    /** dev harness 专用：某个侧栏附件的最大滚动量；不支持/不可见返回 -1。 */
    public int harnessPanelMaxScroll(String moduleId) {
        ModulePanel panel = panelById(moduleId);
        if (panel == null) {
            return -1;
        }
        if (panel instanceof StoragePanel) {
            return ((StoragePanel) panel).harnessMaxScroll();
        }
        if (panel instanceof UpgradePanel) {
            return ((UpgradePanel) panel).harnessMaxScroll();
        }
        if (panel instanceof CraftingManagementPanel) {
            return ((CraftingManagementPanel) panel).harnessMaxScroll();
        }
        return -1;
    }

    /** dev harness 专用：合成状态面板里的真实任务快照（名称/剩余/开始/ratio）。 */
    public String harnessCraftingJobReport() {
        StringBuilder report = new StringBuilder();
        java.util.List<com.github.aeddddd.ae2enhanced.container.CraftingStatus> jobs =
                this.omniContainer.getClientActiveCrafting();
        for (com.github.aeddddd.ae2enhanced.container.CraftingStatus job : jobs) {
            if (report.length() > 0) {
                report.append('|');
            }
            report.append(job.output == null ? "?"
                            : job.output.getDefinition().getDisplayName())
                    .append(" remaining=").append(job.remaining)
                    .append(" start=").append(job.start)
                    .append(" ratio=").append(String.format(java.util.Locale.ROOT, "%.3f", job.getRatio()));
        }
        return report.length() == 0 ? "none" : report.toString();
    }

    /** dev harness 专用：合成状态面板第 N 行可见任务中心点；无任务返回 null。 */
    public int[] harnessCraftingJobPoint(int row) {
        ModulePanel panel = panelById(CraftingManagementPanel.MODULE_ID);
        if (!(panel instanceof CraftingManagementPanel) || !panel.visible) {
            return null;
        }
        int index = ((CraftingManagementPanel) panel).harnessScrollOffset() + row;
        if (index >= this.omniContainer.getClientActiveCrafting().size()) {
            return null;
        }
        return new int[] {panel.contentLeft() + 8, panel.contentTop() + row * 18 + 8};
    }

    /** dev harness：切换“自动折叠空 provider”并返回新状态。 */
    public boolean harnessToggleAutoCollapse() {
        this.interfaceTerminalPanel.toggleAutoCollapse();
        return this.interfaceTerminalPanel.isAutoCollapse();
    }

    /** dev harness：接口面板滚轮（真实 mouseScrolled 路径），返回滚动后的可见 provider 与槽 dump。 */
    public String harnessInterfaceScroll(int notches) {
        this.interfaceTerminalPanel.mouseScrolled(
                this.interfaceTerminalPanel.x + 20, this.interfaceTerminalPanel.y + 40, notches);
        return "names=" + this.interfaceTerminalPanel.harnessVisibleProviderNames()
                + " dump=" + this.interfaceTerminalPanel.harnessProviderSlotDump();
    }

    /** dev harness 专用：用给定坐标真实调用 dock.renderForeground，捕获面板自绘 tooltip。 */
    public String harnessProbePanelTooltip(int mouseX, int mouseY) {
        this.harnessTooltipProbe = true;
        this.harnessTooltipDraws = 0;
        this.harnessTooltipText = "";
        try {
            this.dock.renderForeground(mouseX, mouseY, 0.0F, DOCK_Z);
        } finally {
            this.harnessTooltipProbe = false;
        }
        return this.harnessTooltipDraws + "|" + this.harnessTooltipText;
    }

    /** dev harness：真实设置路径设置模块可见性（写入 FixedTerminalOptions 并重排）。 */
    public boolean harnessSetModuleOption(String moduleId, boolean visible) {
        applyFixedOptions(this.fixedOptions.withModule(moduleId, visible));
        return harnessModuleVisible(moduleId);
    }

    /** dev harness：真实设置路径同时设置 interfaceRows 并切到接口列表。 */
    public void harnessSetInterfaceLayout(int rows) {
        applyFixedOptions(this.fixedOptions.withRows(rows)
                .withListMode(FixedTerminalOptions.ListMode.INTERFACE));
    }

    /** dev harness 专用：按真实用户路径切换 listMode（REPO/INTERFACE 互斥）。 */
    public void harnessSetListMode(String mode) {
        applyFixedOptions(this.fixedOptions.withListMode(
                "INTERFACE".equalsIgnoreCase(mode)
                        ? FixedTerminalOptions.ListMode.INTERFACE
                        : FixedTerminalOptions.ListMode.REPO));
    }

    /** dev harness：所有 root 的 hidden/bounds/leaf policy 快照。 */
    public String harnessRootReport() {
        StringBuilder report = new StringBuilder();
        for (com.github.aeddddd.ae2enhanced.dock.model.FloatingRoot root
                : this.dock.viewportSnapshot().roots()) {
            if (report.length() > 0) {
                report.append('|');
            }
            report.append(root.rootId()).append(root.hidden() ? "(hidden)" : "")
                    .append('[').append(root.bounds().x()).append(',').append(root.bounds().y())
                    .append(' ').append(root.bounds().width()).append('x')
                    .append(root.bounds().height()).append("]{");
            for (com.github.aeddddd.ae2enhanced.dock.model.LeafNode leaf
                    : com.github.aeddddd.ae2enhanced.dock.model.LayoutTrees.leaves(root.content())) {
                report.append(leaf.moduleId()).append('=')
                        .append(this.dock.viewportSnapshot().policyFor(leaf.moduleId()).visible())
                        .append(',');
            }
            report.append('}');
        }
        return report.toString();
    }

    /** dev harness：fixed-main 根窗口矩形 {x,y,w,h}；找不到返回 null。 */
    public int[] harnessFixedMainBounds() {
        for (com.github.aeddddd.ae2enhanced.dock.model.FloatingRoot root
                : this.dock.viewportSnapshot().roots()) {
            if ("fixed-main".equals(root.rootId())) {
                return new int[] {root.bounds().x(), root.bounds().y(),
                        root.bounds().width(), root.bounds().height()};
            }
        }
        return null;
    }

    /** dev harness：某个模块面板的矩形 {x,y,w,h}；不可见返回 null。 */
    public int[] harnessPanelBounds(String moduleId) {
        ModulePanel panel = panelById(moduleId);
        if (panel == null || !panel.visible) {
            return null;
        }
        return new int[] {panel.x, panel.y, panel.width, panel.height};
    }

    /** dev harness：接口面板的可见动态槽是否全部落在面板矩形内。 */
    public boolean harnessInterfaceSlotsInsidePanel() {
        return this.interfaceTerminalPanel.harnessSlotsInsidePanel();
    }

    /** dev harness：接口面板第一个空槽中心（用于 framebuffer 槽井取色）；没有返回 null。 */
    public int[] harnessInterfaceEmptySlotPoint() {
        return this.interfaceTerminalPanel.harnessFirstEmptySlotPoint();
    }

    /** dev harness：模块面板字段是否可见（投影层，不是 policy 层）。 */
    public boolean harnessPanelVisible(String moduleId) {
        com.github.aeddddd.ae2enhanced.client.gui.dock.ModulePanel panel = harnessPanel(moduleId);
        return panel != null && panel.visible;
    }

    /** dev harness 专用：包含指定模块的 root 的右下握把点（{@code {x, y}}，找不到返回 null）。 */
    public int[] harnessRootCornerOf(String moduleId) {
        for (com.github.aeddddd.ae2enhanced.dock.model.FloatingRoot root
                : this.dock.viewportSnapshot().roots()) {
            for (com.github.aeddddd.ae2enhanced.dock.model.LeafNode leaf
                    : com.github.aeddddd.ae2enhanced.dock.model.LayoutTrees.leaves(root.content())) {
                if (leaf.moduleId().equals(moduleId)) {
                    com.github.aeddddd.ae2enhanced.dock.model.DockRect b = root.bounds();
                    return new int[] { b.right() - 4, b.bottom() - 4 };
                }
            }
        }
        return null;
    }

    /** dev harness 专用：某个模块当前是否可见（dock 策略层，等于 panelMask 的服务端视图）。 */
    public boolean harnessModuleVisible(String moduleId) {
        return this.dock.isModuleVisible(moduleId);
    }

    public String harnessRootBoundsOf(String moduleId) {
        for (com.github.aeddddd.ae2enhanced.dock.model.FloatingRoot root
                : this.dock.viewportSnapshot().roots()) {
            for (com.github.aeddddd.ae2enhanced.dock.model.LeafNode leaf
                    : com.github.aeddddd.ae2enhanced.dock.model.LayoutTrees.leaves(root.content())) {
                if (leaf.moduleId().equals(moduleId)) {
                    com.github.aeddddd.ae2enhanced.dock.model.DockRect b = root.bounds();
                    return b.x() + "," + b.y() + " " + b.width() + "x" + b.height();
                }
            }
        }
        return "none";
    }

    /** dev harness 专用：容器上的 panelMask（{@code @GuiSync(90)} 服务端权威，回同步到客户端）。 */
    public int harnessPanelMask() {
        return this.omniContainer.getPanelMask();
    }

    /** dev harness 专用：本机按面板可见性算出的 mask（与 panelMask 同步前的本地值）。 */
    public int harnessLocalPanelMask() {
        return localPanelMask();
    }

    /** dev harness 专用：当前打开的根窗口数量。 */
    public int harnessRootCount() {
        return this.dock.workspaceSnapshot().roots().size();
    }

    /** dev harness 专用：当前 workspace 的 root/leaf id 快照（排障 A22 布局回滚用）。 */
    public String harnessRootIds() {
        StringBuilder sb = new StringBuilder();
        for (FloatingRoot root : this.dock.workspaceSnapshot().roots()) {
            sb.append(root.rootId()).append('{');
            for (LeafNode leaf : LayoutTrees.leaves(root.content())) {
                sb.append(leaf.moduleId()).append('=').append(leaf.nodeId()).append(' ');
            }
            sb.append("} ");
        }
        return sb.toString();
    }

    /** dev harness 专用：dock 手态势诊断串（调试布局手势用，见 DockManager#diagnoseGesture）。 */
    public String harnessGestureState() {
        return this.dock.diagnoseGesture();
    }

    /** dev harness 专用：当前 root 的 bounds（多个 root 时返回最上层那个）。 */
    public String harnessTopRootBounds() {
        List<com.github.aeddddd.ae2enhanced.dock.model.FloatingRoot> roots =
                this.dock.workspaceSnapshot().roots();
        if (roots.isEmpty()) {
            return "none";
        }
        com.github.aeddddd.ae2enhanced.dock.model.FloatingRoot root = roots.get(roots.size() - 1);
        com.github.aeddddd.ae2enhanced.dock.model.DockRect b = root.bounds();
        return b.x() + "," + b.y() + " " + b.width() + "x" + b.height();
    }

    /** dev harness 专用：包含某个模块的 root 的 bounds（{@code "x,y wxh"}；找不到返回 {@code "none"}）。 */

    /** dev harness：{@code fixed-footer} 根窗口矩形（{x,y,w,h}），找不到返回 null。 */
    public int[] harnessFooterRootBounds() {
        for (com.github.aeddddd.ae2enhanced.dock.model.FloatingRoot root
                : this.dock.viewportSnapshot().roots()) {
            if ("fixed-footer".equals(root.rootId())) {
                com.github.aeddddd.ae2enhanced.dock.model.DockRect b = root.bounds();
                return new int[] {b.x(), b.y(), b.width(), b.height()};
            }
        }
        return null;
    }

    /**
     * dev harness 专用：同一 tick 的模块可见性链路快照。
     *
     * <p>可见性要经过四层才落到屏幕上：canonical workspace policy →
     * viewport workspace policy → root/leaf 投影 → 面板字段。任一层不同步都会出现
     * "policy=true 但 panel.visible=false"，只打印 canonical root 看不出断点，所以这里
     * 把四层连同 {@link FixedTerminalOptions} 一起打出来。</p>
     */
    public String harnessModuleGateReport(String moduleId) {
        DockWorkspace canonical = this.dock.workspaceSnapshot();
        DockWorkspace viewport = this.dock.viewportSnapshot();
        boolean workspacePolicy = canonical != null && canonical.policyFor(moduleId).visible();
        boolean viewportPolicy = viewport.policyFor(moduleId).visible();
        String rootId = "none";
        boolean rootHidden = true;
        String nodeId = "none";
        boolean projectionLeaf = false;
        for (FloatingRoot root : viewport.roots()) {
            for (LeafNode leaf : LayoutTrees.leaves(root.content())) {
                if (!leaf.moduleId().equals(moduleId)) {
                    continue;
                }
                rootId = root.rootId();
                rootHidden = root.hidden();
                nodeId = leaf.nodeId();
                projectionLeaf = this.dock.projection().visibleLeaf(leaf.nodeId()).isPresent();
            }
        }
        com.github.aeddddd.ae2enhanced.client.gui.dock.ModulePanel panel = harnessPanel(moduleId);
        return "module=" + moduleId
                + " options=" + this.fixedOptions.moduleVisible(moduleId)
                + " workspacePolicy=" + workspacePolicy
                + " viewportPolicy=" + viewportPolicy
                + " root=" + rootId + " rootHidden=" + rootHidden
                + " node=" + nodeId + " projectionLeaf=" + projectionLeaf
                + " panelVisible=" + (panel != null && panel.visible)
                + " panel=" + harnessPanelRect(moduleId)
                + " listMode=" + this.fixedOptions.listMode()
                + " viewport=" + this.width + "x" + this.height;
    }

    /** repo 面板上的模块开关（最小显隐入口；布局编辑器留给阶段 4）。 */
    private final class RepoModuleSwitchHost implements RepoPanel.ModuleSwitchHost {
        @Override
        public int switchCount() {
            return SplicedTermModules.moduleIds().size();
        }

        @Override
        public String switchLabel(int index) {
            String title = switchTitle(index);
            if (title.isEmpty()) {
                return "?";
            }
            // W3：按模块 id 给固定缩写（首两字母会出现两个 ST：Storage Repo / Storage）。
            // 面板按钮已加宽到 22px，tooltip 仍显示全名（switchTooltip）。
            String moduleId = com.github.aeddddd.ae2enhanced.container.SplicedTermModules.moduleIdAt(index);
            if ("repo".equals(moduleId)) {
                return "RE";
            }
            if ("playerinv".equals(moduleId)) {
                return "IN";
            }
            if ("viewcell".equals(moduleId)) {
                return "VC";
            }
            if ("crafting".equals(moduleId)) {
                return "CR";
            }
            if ("storage".equals(moduleId)) {
                return "SG";
            }
            if ("upgrade".equals(moduleId)) {
                return "UP";
            }
            if ("pattern".equals(moduleId)) {
                return "PA";
            }
            int first = title.codePointAt(0);
            int cut = title.offsetByCodePoints(0, 1);
            String label = new String(Character.toChars(first));
            if (cut < title.length()) {
                label = label + new String(Character.toChars(title.codePointAt(cut)));
            }
            return label.toUpperCase(java.util.Locale.ROOT);
        }

        @Override
        public String switchTooltip(int index) {
            return switchTitle(index);
        }

        @Override
        public boolean isSwitchOn(int index) {
            String moduleId = SplicedTermModules.moduleIdAt(index);
            return moduleId != null && dock.isModuleVisible(moduleId);
        }

        @Override
        public void toggleSwitch(int index) {
            String moduleId = SplicedTermModules.moduleIdAt(index);
            if (moduleId == null) {
                return;
            }
            boolean next = !dock.isModuleVisible(moduleId);
            if (dock.setModuleVisible(moduleId, next)) {
                pushPanelMask(localPanelMask());
            }
        }

        @Override
        public boolean hasEditorButton() {
            return false;
        }

        @Override
        public String editorButtonLabel() {
            return "";
        }

        @Override
        public String editorButtonTooltip() {
            return I18n.format("gui.ae2enhanced.spliced_term.settings");
        }

        @Override
        public void onEditorButton() {
            settingsOpen = !settingsOpen;
        }

        private String switchTitle(int index) {
            String moduleId = SplicedTermModules.moduleIdAt(index);
            if (moduleId == null) {
                return "";
            }
            ModulePanel panel = panelById(moduleId);
            return panel != null ? panel.title() : moduleId;
        }
    }

    /** dev harness 专用：某个模块在投影里的矩形（{@code "x,y wxh"}，不可见返回 {@code "hidden"}）。 */
    public String harnessPanelRect(String moduleId) {
        com.github.aeddddd.ae2enhanced.client.gui.dock.ModulePanel panel = harnessPanel(moduleId);
        if (panel == null) {
            return "missing";
        }
        return panel.x + "," + panel.y + " " + panel.width + "x" + panel.height;
    }

    /** 宿主的 dock 适配层：MC 单例只出现在这里。 */
    private final class TerminalDockHost implements DockHost {
        @Override
        public int screenWidth() {
            return width;
        }

        @Override
        public int screenHeight() {
            return height;
        }

        @Override
        public boolean fixedLayout() {
            return true;
        }

        @Override
        public FixedTerminalOptions fixedOptions() {
            return fixedOptions;
        }

        /**
         * Alt：把拼接窗口里的一片"拆"成独立窗口（{@code DockManager.shouldDetachJoinedLeaf}）。
         *
         * <p>这个覆写此前漏了 —— {@link DockHost} 的默认实现一律返回 {@code false}，
         * 于是 A9（Alt+拖标题栏拆分）在实机里永远进不了 PENDING_LEAF_DRAG 分支，
         * 拼接窗口只能整块移动。</p>
         */
        @Override
        public boolean altDown() {
            return harnessAltOverride != null ? harnessAltOverride
                    : Keyboard.isKeyDown(Keyboard.KEY_LMENU) || Keyboard.isKeyDown(Keyboard.KEY_RMENU);
        }

        /** Ctrl：拖标题条时移动整个窗口（而不是把分片拖出去）。 */
        @Override
        public boolean controlDown() {
            return harnessControlOverride != null ? harnessControlOverride
                    : Keyboard.isKeyDown(Keyboard.KEY_LCONTROL) || Keyboard.isKeyDown(Keyboard.KEY_RCONTROL);
        }

        /** Shift：拖动右下握把时按比例缩放窗口。 */
        @Override
        public boolean shiftDown() {
            return harnessShiftOverride != null ? harnessShiftOverride
                    : Keyboard.isKeyDown(Keyboard.KEY_LSHIFT) || Keyboard.isKeyDown(Keyboard.KEY_RSHIFT);
        }

        /**
         * 本地可见性变化（标题栏关闭按钮等）后立刻把 panelMask 推给服务端。
         *
         * <p>漏了这一步，服务端旧 mask 会在下一次 {@code syncPanelMask()} 里把刚关掉的模块还原。</p>
         *
         * <p>固定五区的可见性权威是 {@link FixedTerminalOptions}：模块开关行走的是
         * {@code dock.setModuleVisible}（不经过设置面板的 {@code applyFixedOptions}），
         * 若不在这里回写，下一次布局重建（拖动附件的 {@code commitSideDrag}、窗口缩放、
         * 重开界面）会按旧 options 把刚打开的附件又关掉。</p>
         */
        @Override
        public void onModuleVisibilityChanged() {
            syncFixedOptionsFromDock();
            pushPanelMask(localPanelMask());
        }

        @Override
        public DockLayoutPersistence createPersistence(DockLayoutCodec codec) {
            // 物品 NBT 是权威；本地崩溃兜底与预设也按终端身份隔离，禁止跨终端继承布局。
            java.util.UUID storageId = com.github.aeddddd.ae2enhanced.item.ItemOmniWirelessTerminal
                    .getStorageId(terminalItemStack());
            AtomicFileDockLayoutStore backup = storageId.getMostSignificantBits() == 0L
                    && storageId.getLeastSignificantBits() == 0L ? null
                    : new AtomicFileDockLayoutStore(new File(terminalWorkspaceDir(), "layout.json").toPath(), codec);
            return new TerminalNbtDockLayoutStore(codec, GuiSplicedTerm.this::terminalItemStack,
                    GuiSplicedTerm.this::uploadLayout, backup);
        }

        @Override
        public java.nio.file.Path configDir() {
            return terminalWorkspaceDir().toPath();
        }

        private File terminalWorkspaceDir() {
            java.util.UUID storageId = com.github.aeddddd.ae2enhanced.item.ItemOmniWirelessTerminal
                    .getStorageId(terminalItemStack());
            String identity = storageId.getMostSignificantBits() == 0L && storageId.getLeastSignificantBits() == 0L
                    ? "unassigned-" + Integer.toHexString(System.identityHashCode(terminalItemStack()))
                    : storageId.toString();
            return new File(Loader.instance().getConfigDir(),
                    "ae2enhanced/spliced_terminal/terminals/" + identity);
        }

        @Override
        public DockWorkspace createDefaultWorkspace(ModuleCatalog catalog, LegacyMigrationContext geometry,
                UnaryOperator<DockWorkspace> shellFit) {
            return buildDefaultLayout(catalog, geometry, shellFit);
        }
    }

    /** dev harness 专用：布局 JSON（断言持久化/结构用）。 */
    public String harnessLayoutJson() {
        return this.dock.exportLayoutJson();
    }

    /**
     * dev harness 专用：描述某个屏幕坐标上的 chrome 命中情况（布局手势排障用，只读）。
     *
     * <p>把"这一点到底被谁吃掉了"一次性说清楚：原生按钮、面板矩形、标题栏/标题栏控件/关闭按钮，
     * 以及 dock 当前的手势状态。</p>
     */
    public String harnessDescribeHit(int x, int y) {
        StringBuilder sb = new StringBuilder();
        sb.append("screen=").append(this.width).append('x').append(this.height);
        sb.append(" nativeButton=").append(isOverNativeButton(x, y));
        for (GuiButton button : this.buttonList) {
            if (!button.enabled || !button.visible) {
                continue;
            }
            if (x >= button.x && x < button.x + button.width && y >= button.y && y < button.y + button.height) {
                sb.append(" hitBtn=#").append(button.id).append('/').append(button.displayString);
            }
        }
        com.github.aeddddd.ae2enhanced.client.gui.dock.ModulePanel panel = null;
        for (com.github.aeddddd.ae2enhanced.client.gui.dock.ModulePanel candidate : this.dock.panels()) {
            if (!candidate.visible) {
                continue;
            }
            if (x >= candidate.x && x < candidate.x + candidate.width
                    && y >= candidate.y && y < candidate.y + candidate.height) {
                panel = candidate;
            }
        }
        if (panel == null) {
            sb.append(" panel=none");
        } else {
            sb.append(" panel=").append(panel.id()).append('[').append(panel.x).append(',').append(panel.y)
                    .append(' ').append(panel.width).append('x').append(panel.height).append(']');
            sb.append(" titleBar=").append(panel.inTitleBar(x, y));
            sb.append(" titleControls=").append(panel.inTitleBarControls(x, y));
            sb.append(" close=").append(panel.inCloseButton(x, y));
            sb.append(" pin=").append(panel.inPinButton(x, y));
            sb.append(" float=").append(panel.inFloatButton(x, y));
            sb.append(" resizeHandle=").append(panel.inResizeHandle(x, y));
            sb.append(" content=").append(panel.containsContent(x, y));
        }
        sb.append(" gesture=").append(this.dock.diagnoseGesture());
        return sb.toString();
    }

    /** dev harness 专用：标题栏里"可拖动安全区"的一个点（避开标题栏控件与原生按钮）。 */
    public int[] harnessTitleDragPoint(String moduleId) {
        com.github.aeddddd.ae2enhanced.client.gui.dock.ModulePanel panel = harnessPanel(moduleId);
        if (panel == null) {
            return null;
        }
        // 标题栏左侧（标题文字附近）永远是安全区：控件都在右端，原生按钮也在右侧
        int y = panel.y + com.github.aeddddd.ae2enhanced.client.gui.dock.ModulePanel.TITLE_BAR_HEIGHT / 2;
        for (int candidateX = panel.x + 4; candidateX < panel.x + panel.width; candidateX += 4) {
            if (panel.inTitleBar(candidateX, y) && !isOverNativeButton(candidateX, y)) {
                return new int[] {candidateX, y};
            }
        }
        return null;
    }
}

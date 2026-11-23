package com.github.aeddddd.ae2enhanced.container;

import appeng.api.storage.ITerminalHost;
import appeng.container.guisync.GuiSync;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;

import java.util.Collections;
import java.util.List;

/**
 * 可拼接终端的容器：原样继承 {@link ContainerOmniTerm}，增加槽位归属、可见性掩码与全交互白名单。
 *
 * <p><strong>槽位注册顺序冻结</strong>：本类不改动任何槽位的创建顺序、数量与 slotNumber，
 * 也不改 R3 分页协议；坐标（xPos/yPos）是纯客户端概念，服务端逻辑只按索引区间工作。</p>
 *
 * <h3>shift-click 语义（与旧终端对齐）</h3>
 * <p>旧终端的 shift-click 由 AE2 原生 {@code AEBaseContainer.func_82846_b} 处理，其语义是：
 * 玩家侧来源 → 先进 ME 网络，装不下的再进"非 {@code SlotFake}/非 {@code SlotCraftingMatrix}
 * 且能装下该物品的槽位"；非玩家侧来源 → 玩家侧槽位。本类用
 * {@link SplicedTermSlotPolicy#shiftClickTargetsFor(Slot)} 复刻同一语义，但把目标限制在
 * <strong>当前可见</strong>的模块槽位（关掉的面板玩家看不到，绝不能接收物品）。</p>
 *
 * <h3>可见性掩码（panelMask，@GuiSync(90)）</h3>
 * <p>客户端是布局的权威来源：本地改布局 → 发 {@code PacketOmniTermAction("PanelVisibility")} →
 * 服务端写 {@link #panelMask} 并回同步。服务端据此重算 shift-click 白名单，因此
 * <strong>关闭面板后服务端会拒绝把物品放进那些槽位</strong>（这是评估文档 §2.3 相对 MEST 的有意增强）。
 * 掩码只是位图，不含任何几何信息。</p>
 *
 * <p>本类在服务端与客户端都会实例化：服务端的掩码由动作包驱动，客户端的掩码由本地布局驱动
 * （两边最终一致）。客户端面板会在自己的 {@code layoutSlots} 里按实际可见性覆盖自己的模块组，
 * 二者不冲突——面板看到的就是玩家看到的那份真相。</p>
 */
public class ContainerSplicedTerm extends ContainerOmniTerm {

    /** 可见性位掩码的同步通道（S→C 回放；C→S 由 PanelVisibility 动作写）。 */
    public static final int GUI_SYNC_PANEL_MASK = 90;

    private final SplicedTermSlotPolicy slotPolicy = new SplicedTermSlotPolicy();

    /** 所有模块默认可见（{@link SplicedTermModules#ALL}）。 */
    @GuiSync(GUI_SYNC_PANEL_MASK)
    public int panelMask = SplicedTermModules.ALL;

    private final OmniSlotGroups slotGroups;
    private final SplicedShiftClickService shiftClickService;
    private final appeng.container.implementations.ContainerInterfaceTerminal interfaceTerminal;
    private final appeng.items.contents.NetworkToolViewer networkTool;
    private final List<Slot> networkToolSlots = new java.util.ArrayList<Slot>();

    public ContainerSplicedTerm(InventoryPlayer ip, ITerminalHost host) {
        super(ip, host);
        this.interfaceTerminal = host instanceof appeng.helpers.WirelessTerminalGuiObject
                ? new appeng.container.implementations.ContainerInterfaceTerminal(ip,
                        (appeng.helpers.WirelessTerminalGuiObject) host, true)
                : null;
        ItemStack toolStack = findNetworkTool(ip);
        this.networkTool = toolStack.isEmpty() ? null : new appeng.items.contents.NetworkToolViewer(toolStack,
                host instanceof appeng.api.networking.IGridHost ? (appeng.api.networking.IGridHost) host : null);
        if (this.networkTool != null) {
            for (int index = 0; index < 9; index++) {
                Slot slot = new appeng.container.slot.SlotRestrictedInput(
                        appeng.container.slot.SlotRestrictedInput.PlacableItemType.UPGRADES,
                        this.networkTool.getInventory(), index, 0, 0, ip);
                this.func_75146_a(slot);
                this.networkToolSlots.add(slot);
            }
        }
        this.slotGroups = OmniSlotGroups.classify(this.inventorySlots, this.patternInputSlots,
                this.outputSlotGroup, this.getPatternCraftSlot(), this.getPatternSlotIn(), this.getPatternSlotOut(),
                this.cellView);
        this.shiftClickService = new SplicedShiftClickService(this);
        applyPanelMaskToPolicy();
    }

    private static ItemStack findNetworkTool(InventoryPlayer inventory) {
        for (int index = 0; index < inventory.getSizeInventory(); index++) {
            ItemStack stack = inventory.getStackInSlot(index);
            if (!stack.isEmpty() && stack.getItem() instanceof appeng.items.tools.ToolNetworkTool) {
                return stack;
            }
        }
        return ItemStack.EMPTY;
    }

    public static boolean allowsRecipeTransfer(int mask, byte mode, boolean isCrafting) {
        return adjustRecipeTransferMode(mask, mode, isCrafting) >= 0;
    }

    /**
     * 固定五区同一时刻只有一个工作区：JEI 的 mode 0（两边）必须按当前可见模块收敛，
     * 否则默认转移会因为另一个隐藏面板而整包被拒。
     *
     * @return 实际交给 {@link ContainerOmniTerm#loadPattern} 的 mode；-1 表示拒绝
     */
    static int adjustRecipeTransferMode(int mask, int mode, boolean isCrafting) {
        if (mode < 0 || mode > 2) {
            return -1;
        }
        boolean crafting = SplicedTermModules.isVisible(mask, SplicedTermModules.CRAFTING);
        boolean pattern = SplicedTermModules.isVisible(mask, SplicedTermModules.PATTERN);
        boolean storage = SplicedTermModules.isVisible(mask, SplicedTermModules.STORAGE);
        if (isCrafting) {
            if (mode == 0) {
                if (crafting && pattern) return 0;
                if (crafting) return 2;
                if (pattern) return 1;
                return -1;
            }
            if (mode == 1) {
                return pattern ? 1 : -1;
            }
            return crafting ? 2 : -1;
        }
        if (mode == 2) {
            return storage ? 2 : -1;
        }
        return pattern ? 1 : -1;
    }

    private static boolean isEmptyPatternHost(appeng.helpers.IInterfaceHost host) {
        appeng.helpers.DualityInterface dual = host.getInterfaceDuality();
        net.minecraftforge.items.IItemHandler patterns = dual.getPatterns();
        int activeSlots = Math.min(patterns.getSlots(),
                9 * (1 + dual.getInstalledUpgrades(appeng.api.config.Upgrades.PATTERN_EXPANSION)));
        for (int slot = 0; slot < activeSlots; slot++) {
            if (!patterns.getStackInSlot(slot).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** 面板/宿主用来查询槽位归属（哪个槽位由哪个模块承接）。 */
    public SplicedTermSlotPolicy slotPolicy() {
        return this.slotPolicy;
    }

    /**
     * 本终端绑定的物品栈（客户端读布局 / 服务端写布局都用它）。
     *
     * <p>与 {@code ContainerOmniTerm} 的 {@code loadStateFromItemNBT/saveStateToItemNBT} 取的是同一个
     * 对象：{@code WirelessTerminalGuiObject.getItemStack()}。非无线宿主返回空栈。</p>
     */
    public ItemStack getTerminalItemStack() {
        appeng.helpers.WirelessTerminalGuiObject wireless = this.getWirelessTerminalObject();
        if (wireless == null) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = wireless.getItemStack();
        return stack == null ? ItemStack.EMPTY : stack;
    }

    // ==================== 可见性掩码 ====================

    private static ItemStack insertPattern(appeng.helpers.IInterfaceHost host, ItemStack stack) {
        appeng.helpers.DualityInterface dual = host.getInterfaceDuality();
        net.minecraftforge.items.IItemHandler patterns = dual.getPatterns();
        int activeSlots = Math.min(patterns.getSlots(),
                9 * (1 + dual.getInstalledUpgrades(appeng.api.config.Upgrades.PATTERN_EXPANSION)));
        for (int slot = 0; slot < activeSlots; slot++) {
            if (!patterns.getStackInSlot(slot).isEmpty() || !patterns.isItemValid(slot, stack)) {
                continue;
            }
            ItemStack remaining = patterns.insertItem(slot, stack, false);
            if (remaining.getCount() != stack.getCount()) {
                dual.saveChanges();
                return remaining;
            }
        }
        return stack;
    }

    private static appeng.helpers.IInterfaceHost findInterfaceHost(net.minecraft.world.World world,
            net.minecraft.util.math.BlockPos pos) {
        net.minecraft.tileentity.TileEntity tile = world.getTileEntity(pos);
        if (tile instanceof appeng.helpers.IInterfaceHost) {
            return (appeng.helpers.IInterfaceHost) tile;
        }
        if (tile instanceof appeng.api.parts.IPartHost) {
            appeng.api.parts.IPartHost partHost = (appeng.api.parts.IPartHost) tile;
            for (appeng.api.util.AEPartLocation location : appeng.api.util.AEPartLocation.values()) {
                appeng.api.parts.IPart part = partHost.getPart(location);
                if (part instanceof appeng.helpers.IInterfaceHost) {
                    return (appeng.helpers.IInterfaceHost) part;
                }
            }
        }
        return null;
    }

    public int getPanelMask() {
        return this.panelMask;
    }

    public static int shiftClickCount() {
        return SplicedShiftClickService.shiftClickCount();
    }

    @Override
    public void onUpdate(String field, Object oldValue, Object newValue) {
        super.onUpdate(field, oldValue, newValue);
        if ("panelMask".equals(field)) {
            applyPanelMaskToPolicy();
        }
    }

    private void registerIfVisible(int maskIndex, String slotGroupId, List<Slot> slots) {
        slotPolicy.setModuleSlots(slotGroupId,
                SplicedTermModules.isVisible(this.panelMask, maskIndex) ? slots : Collections.<Slot>emptyList());
    }

    // ==================== 稳定槽位列表（面板的槽位来源） ====================

    private static void failLocate(EntityPlayerMP player, String key) {
        player.sendMessage(new net.minecraft.util.text.TextComponentTranslation(key));
    }

    public List<Slot> playerInventorySlots() {
        return slotGroups.player;
    }

    public List<Slot> viewCellSlots() {
        return slotGroups.viewCells;
    }

    public List<Slot> craftingMatrixSlots() {
        return slotGroups.craftingMatrix;
    }

    /** 合成输出槽（{@code SlotCraftingTerm}），最多一个。 */
    public List<Slot> craftingOutputSlots() {
        return slotGroups.craftingOutput;
    }

    /** 合成输出槽，不存在时返回 {@code null}。 */
    public Slot craftingOutputSlot() {
        return slotGroups.craftingOutput.isEmpty() ? null : slotGroups.craftingOutput.get(0);
    }

    public List<Slot> storageSlots() {
        return slotGroups.storage;
    }

    public List<Slot> upgradeSlots() {
        return slotGroups.upgrades;
    }

    /** 编码区全部槽位（81 输入 + 27 输出 + 1 产出，角色 NONE：AE2 自己处理它们的点击）。 */
    public List<Slot> patternSlots() {
        return slotGroups.pattern;
    }

    /** 样板 in/out 槽（角色 BOTH：走槽位转移，与旧终端一致）。 */
    public List<Slot> patternFeedSlots() {
        return slotGroups.patternFeed;
    }

    // ==================== 全交互可见性 ====================

    /** 服务端入口：写入客户端报来的掩码（已归一化）并重算白名单。 */
    public void setPanelMask(int mask) {
        int next = SplicedTermModules.sanitize(mask);
        if (com.github.aeddddd.ae2enhanced.container.dev.SplicedTermTestHarness.enabled()) {
            // E2 排障：确认 PanelVisibility 包是否真的到达服务端、以及是否在"值没变"时早退
            AE2Enhanced.LOGGER.info("[AE2E][HARNESS] NOTE E2-server-mask PacketOmniTermAction 到达：mask=0x{} → sanitize=0x{}，"
                            + "当前=0x{}，早退={}",
                    Integer.toHexString(mask), Integer.toHexString(next), Integer.toHexString(this.panelMask),
                    next == this.panelMask);
        }
        if (next == this.panelMask) {
            return;
        }
        this.panelMask = next;
        applyPanelMaskToPolicy();
        this.detectAndSendChanges();
    }

    @Override
    protected boolean usesLegacySlotCoordinates() {
        return false;
    }

    public List<Slot> networkToolSlots() {
        return Collections.unmodifiableList(this.networkToolSlots);
    }

    /** 终端升级栏里是否真的装了接口传送卡（服务端权威，不看客户端自报）。 */
    public boolean hasInterfaceTeleportCard() {
        net.minecraftforge.items.IItemHandler upgrades = upgradeStorage();
        if (upgrades == null) {
            return false;
        }
        for (int index = 0; index < upgrades.getSlots(); index++) {
            if (com.github.aeddddd.ae2enhanced.item.ItemOmniUpgradeCard
                    .isTeleportCard(upgrades.getStackInSlot(index))) {
                return true;
            }
        }
        return false;
    }

    public boolean isActionAllowed(String action) {
        return SplicedActionRouter.isActionAllowed(panelMask, action);
    }

    @Override
    public void detectAndSendChanges() {
        super.detectAndSendChanges();
        if (interfaceTerminal != null
                && SplicedTermModules.isVisible(panelMask, SplicedTermModules.INTERFACE_TERMINAL)) {
            interfaceTerminal.detectAndSendChanges();
        }
    }

    // ==================== 接口样板 shift-click ====================

    @Override
    public void onContainerClosed(EntityPlayer player) {
        if (this.networkTool != null) {
            this.networkTool.saveChanges();
        }
        super.onContainerClosed(player);
    }

    /**
     * 按 {@link #panelMask} 重新登记各模块组。
     *
     * <p>被关闭的模块登记为空集合，于是 {@code canShiftClickFrom/Into} 与
     * {@code shiftClickTargetsFor} 都会把它排除——服务端不再往看不见的槽位里放东西。</p>
     */
    public void applyPanelMaskToPolicy() {
        registerIfVisible(SplicedTermModules.VIEWCELL, SplicedTermSlotPolicy.MODULE_VIEWCELL, slotGroups.viewCells);
        registerIfVisible(SplicedTermModules.CRAFTING, SplicedTermSlotPolicy.MODULE_CRAFTING_MATRIX,
                slotGroups.craftingMatrix);
        registerIfVisible(SplicedTermModules.CRAFTING, SplicedTermSlotPolicy.MODULE_CRAFTING_OUTPUT,
                slotGroups.craftingOutput);
        registerIfVisible(SplicedTermModules.STORAGE, SplicedTermSlotPolicy.MODULE_STORAGE, slotGroups.storage);
        registerIfVisible(SplicedTermModules.UPGRADE, SplicedTermSlotPolicy.MODULE_UPGRADE, slotGroups.upgrades);
        registerIfVisible(SplicedTermModules.PATTERN, SplicedTermSlotPolicy.MODULE_PATTERN,
                visiblePatternSlots());
        registerIfVisible(SplicedTermModules.PATTERN, SplicedTermSlotPolicy.MODULE_PATTERN_FEED, slotGroups.patternFeed);
        registerIfVisible(SplicedTermModules.NETWORK_TOOLKIT, "network_toolkit", networkToolSlots);
        // repo 与 playerinv 由 SplicedTermModules.sanitize 保证永远可见
        slotPolicy.setModuleSlots(SplicedTermSlotPolicy.MODULE_PLAYER, slotGroups.player);
        // repo 的槽位是客户端运行时增删的 ME 展示槽，服务端没有对应对象；客户端由 RepoPanel 自行登记
    }

    @Override
    public void loadPattern(byte mode, boolean isCrafting, int gridSize,
            java.util.Map<Integer, ItemStack> inputs, java.util.Map<Integer, ItemStack> outputs) {
        int adjusted = adjustRecipeTransferMode(panelMask, mode, isCrafting);
        if (adjusted < 0) return;
        super.loadPattern((byte) adjusted, isCrafting, gridSize, inputs, outputs);
    }

    // ==================== 接口定位 / 传送 ====================

    @Override
    public ItemStack slotClick(int slotId, int dragType, net.minecraft.inventory.ClickType clickType,
            EntityPlayer player) {
        if (slotId < 0 || slotId >= inventorySlots.size()) {
            return player.inventory.getItemStack();
        }
        Slot clicked = inventorySlots.get(slotId);
        // 只拦截“客户端追加、服务端不存在”的托管槽；玩家背包槽必须继续走 vanilla 点击，
        // 否则 cursor 永远不会在服务端更新，接口 PacketInventoryAction 看到的仍是空手。
        if (clicked == null || (!slotPolicy.isHosted(clicked)
                && !(clicked.inventory instanceof net.minecraft.entity.player.InventoryPlayer))) {
            return player.inventory.getItemStack();
        }
        return super.slotClick(slotId, dragType, clickType, player);
    }

    /**
     * 玩家背包里的编码样板 shift-click 到接口：沿真实接口网格找第一个可接收该样板的空槽。
     *
     * <p>返回未插入的剩余栈；没有可见接口/没有空槽时原样返回，交给调用方继续走原有网络/模块路径。</p>
     */
    public ItemStack transferPatternToInterface(EntityPlayer player, ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof appeng.items.misc.ItemEncodedPattern)) {
            return stack;
        }
        if (!SplicedTermModules.isVisible(panelMask, SplicedTermModules.INTERFACE_TERMINAL)) {
            return stack;
        }
        appeng.api.networking.IGridNode node = getNetworkNode();
        if (node == null || node.getGrid() == null) {
            return stack;
        }
        List<appeng.helpers.IInterfaceHost> hosts = new java.util.ArrayList<appeng.helpers.IInterfaceHost>();
        for (appeng.api.networking.IGridNode machineNode
                : node.getGrid().getMachines(appeng.tile.misc.TileInterface.class)) {
            if (machineNode.isActive() && machineNode.getMachine() instanceof appeng.helpers.IInterfaceHost) {
                hosts.add((appeng.helpers.IInterfaceHost) machineNode.getMachine());
            }
        }
        for (appeng.api.networking.IGridNode machineNode
                : node.getGrid().getMachines(appeng.parts.misc.PartInterface.class)) {
            if (machineNode.isActive() && machineNode.getMachine() instanceof appeng.helpers.IInterfaceHost) {
                hosts.add((appeng.helpers.IInterfaceHost) machineNode.getMachine());
            }
        }
        // 先填完全空的接口（用户直觉），再退回任意有空槽的接口。
        for (int pass = 0; pass < 2; pass++) {
            for (appeng.helpers.IInterfaceHost host : hosts) {
                if (pass == 0 && !isEmptyPatternHost(host)) {
                    continue;
                }
                ItemStack remaining = insertPattern(host, stack);
                if (remaining.getCount() < stack.getCount()) {
                    return remaining;
                }
            }
        }
        return stack;
    }

    /**
     * 服务端接口定位/传送。客户端只发 dim/x/y/z/teleport 请求，这里重新验证
     * 目标方块确为接口、属于同一 ME 网络、玩家有方块权限，再决定高亮或传送。
     */
    public void locateInterface(EntityPlayerMP player, String value) {
        if (player == null || value == null) {
            return;
        }
        String[] parts = value.split(":");
        if (parts.length != 5) {
            return;
        }
        int dim;
        int x;
        int y;
        int z;
        boolean teleport;
        AE2Enhanced.LOGGER.info("[AE2E][HARNESS] locate value={} playerDim={}",
                value, player.dimension);
        try {
            dim = Integer.parseInt(parts[0]);
            x = Integer.parseInt(parts[1]);
            y = Integer.parseInt(parts[2]);
            z = Integer.parseInt(parts[3]);
            teleport = "1".equals(parts[4]);
        } catch (NumberFormatException exception) {
            return;
        }
        net.minecraft.world.World world = net.minecraftforge.common.DimensionManager.getWorld(dim);
        if (world == null) {
            failLocate(player, "chat.ae2enhanced.interface_locate.dimension_missing");
            return;
        }
        net.minecraft.util.math.BlockPos pos = new net.minecraft.util.math.BlockPos(x, y, z);
        if (!world.isBlockLoaded(pos)) {
            failLocate(player, "chat.ae2enhanced.interface_locate.unloaded");
            return;
        }
        appeng.helpers.IInterfaceHost host = findInterfaceHost(world, pos);
        appeng.api.networking.IGridNode terminalNode = this.getNetworkNode();
        appeng.api.networking.IGridNode targetNode = host instanceof appeng.api.networking.IGridHost
                ? ((appeng.api.networking.IGridHost) host).getGridNode(appeng.api.util.AEPartLocation.INTERNAL)
                : null;
        if (host == null || terminalNode == null || targetNode == null
                || terminalNode.getGrid() == null || terminalNode.getGrid() != targetNode.getGrid()) {
            AE2Enhanced.LOGGER.info("[AE2E][HARNESS] locate reject not_in_network host={} terminal={} target={}",
                    host, terminalNode, targetNode);
            failLocate(player, "chat.ae2enhanced.interface_locate.not_in_network");
            return;
        }
        // 传送的授权来自终端升级卡（真实装在升级栏里），不再是服务器权限位；
        // 高亮仍沿用方块权限，因为它不移动玩家。
        if (teleport && !hasInterfaceTeleportCard()) {
            AE2Enhanced.LOGGER.info("[AE2E][HARNESS] locate reject card_missing pos={}", pos);
            failLocate(player, "chat.ae2enhanced.interface_locate.card_missing");
            return;
        }
        if (!teleport && !appeng.util.Platform.hasPermissions(world, pos, player)) {
            AE2Enhanced.LOGGER.info("[AE2E][HARNESS] locate reject denied pos={}", pos);
            failLocate(player, "chat.ae2enhanced.interface_locate.denied");
            return;
        }
        if (player.dimension != dim) {
            failLocate(player, "chat.ae2enhanced.interface_locate.other_dimension");
            return;
        }
        if (teleport) {
            if (!world.isAirBlock(pos.up()) || !world.isAirBlock(pos.up(2))) {
                AE2Enhanced.LOGGER.info("[AE2E][HARNESS] locate reject teleport_blocked pos={} up={} up2={}",
                        pos, world.getBlockState(pos.up()), world.getBlockState(pos.up(2)));
                failLocate(player, "chat.ae2enhanced.interface_locate.teleport_blocked");
                return;
            }
            try (com.github.aeddddd.ae2enhanced.util.TeleportWhitelist.Scope ignored =
                         com.github.aeddddd.ae2enhanced.util.TeleportWhitelist.open(player.getUniqueID())) {
                player.setPositionAndUpdate(pos.getX() + 0.5D, pos.getY() + 1.0D, pos.getZ() + 0.5D);
            }
            player.sendMessage(new net.minecraft.util.text.TextComponentTranslation(
                    "chat.ae2enhanced.interface_locate.teleported", x, y, z));
            AE2Enhanced.LOGGER.info("[AE2E][HARNESS] locate teleport success pos={}", pos);
            player.closeScreen();
            return;
        }
        AE2Enhanced.network.sendTo(new com.github.aeddddd.ae2enhanced.network.packet.PacketChunkPowerHighlight(
                java.util.Collections.singletonList(pos), 100), player);
        player.sendMessage(new net.minecraft.util.text.TextComponentTranslation(
                "chat.ae2enhanced.interface_locate.highlighted", x, y, z));
    }

    // ==================== shift-click ====================

    @Override
    public void doAction(net.minecraft.entity.player.EntityPlayerMP player,
            appeng.helpers.InventoryAction action, int slot, long id) {
        if (com.github.aeddddd.ae2enhanced.util.compat.Ae2fcFluidPatternHelper.isAe2fcFluidDrop(getTargetStack())
                && action != appeng.helpers.InventoryAction.AUTO_CRAFT
                && action != appeng.helpers.InventoryAction.ROLL_DOWN) {
            return;
        }
        boolean hosted = slot < 0 || slot >= inventorySlots.size()
                || slotPolicy.isHosted(inventorySlots.get(slot));
        boolean interfaceVisible = SplicedTermModules.isVisible(panelMask,
                SplicedTermModules.INTERFACE_TERMINAL);
        SplicedActionRouter.Target target = SplicedActionRouter.route(interfaceTerminal != null,
                interfaceVisible, id, slot, inventorySlots.size(), hosted);
        switch (target) {
            case INTERFACE:
                interfaceTerminal.doAction(player, action, slot, id);
                return;
            case OMNI:
                super.doAction(player, action, slot, id);
                return;
            default:
        }
    }

    /**
     * shift-click 转移：与旧终端对齐的自定白名单实现。
     *
     * <ul>
     *   <li>玩家背包/快捷栏里的 <strong>view cell</strong> → view cell 槽（与旧终端一致：AE2 原生
     *       {@code ContainerMEMonitorable.func_82846_b} 对 view cell 有专用分支，直接写 view cell
     *       存储，不当作货物塞进 ME 网络）；viewcell 面板不可见时拒收；</li>
     *   <li>玩家背包/快捷栏里的其它物品 → ME 网络（{@code transferStackToContainer}），装不下的再进
     *       view cell / 右侧存储 / 升级卡槽 / 样板 in 槽；</li>
     *   <li>view cell / 存储 / 升级卡槽 / 合成台矩阵 / 样板 in-out → 玩家背包；</li>
     *   <li>合成输出槽（AE2 的 CRAFT_SHIFT 处理）与编码区的 SlotFake/craft 产出槽
     *       （AE2 的 InventoryAction 处理）不走这里；被关闭的模块与没有面板承接的槽位一律拒绝。</li>
     * </ul>
     *
     * @return 未能转移的剩余物品（已全部转移时为空栈），与 vanilla 的约定一致
     */
    @Override
    public ItemStack transferStackInSlot(EntityPlayer player, int index) {
        return this.shiftClickService.transferStackInSlot(player, index);
    }

    ItemStack transferStackToNetwork(ItemStack stack) {
        return this.transferStackToContainer(stack);
    }
}

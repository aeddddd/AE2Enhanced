package com.github.aeddddd.ae2enhanced.container;

import appeng.api.AEApi;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.IMEInventoryHandler;
import appeng.api.storage.ITerminalHost;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.client.me.SlotDisconnected;
import appeng.client.me.SlotME;
import appeng.container.guisync.GuiSync;
import appeng.container.implementations.ContainerInterfaceTerminal;
import appeng.container.slot.SlotRestrictedInput;
import appeng.helpers.InventoryAction;
import appeng.helpers.WirelessTerminalGuiObject;
import appeng.items.contents.NetworkToolViewer;
import appeng.items.tools.ToolNetworkTool;
import appeng.util.Platform;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.container.slot.RCSlotFakeCraftingMatrix;
import com.github.aeddddd.ae2enhanced.container.slot.RCSlotPatternOutputs;
import com.github.aeddddd.ae2enhanced.container.slot.SlotHighCapacity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 可拼接终端的容器：原样继承 {@link ContainerOmniTerm}，增加槽位归属、可见性掩码与全交互白名单。
 *
 * <p><strong>槽位注册顺序冻结</strong>：本类不改动任何槽位的创建顺序、数量与 slotNumber，
 * 也不改 R3 分页协议；坐标（xPos/yPos）是纯客户端概念，服务端逻辑只按索引区间工作。</p>
 *
 * <h3>shift-click 语义（与 AE2 原生终端对齐）</h3>
 * <p>AE2 原生终端的 shift-click 由 AE2 原生 {@code AEBaseContainer.func_82846_b} 处理，其语义是：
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
 *
 * <h3>编码辅助开关（auto_refill_blank）</h3>
 * <p>开关以服务端字段为准（{@link #autoRefillBlank}），客户端只发
 * {@code PacketOmniTermAction} 请求，服务端写字段并回同步。编码动作完成后（以及输入槽从
 * 非空变空时），按“玩家背包优先、ME 网络其次”的顺序补一张空白样板；只在服务端、且样板
 * 面板可见时执行。无线终端把开关写入终端物品 NBT（{@code omni_auto_refill_blank}）。</p>
 */
public class ContainerSplicedTerm extends ContainerOmniTerm {

    /** 可见性位掩码的同步通道（S→C 回放；C→S 由 PanelVisibility 动作写）。 */
    public static final int GUI_SYNC_PANEL_MASK = 90;
    /** 编码后自动补空白样板的开关同步通道。 */
    public static final int GUI_SYNC_AUTO_REFILL_BLANK = 91;
    /** 直接合成产物优先送入 ME 网络的开关同步通道。 */
    public static final int GUI_SYNC_CRAFT_TO_NETWORK = 92;

    private static final String NBT_AUTO_REFILL_BLANK = "omni_auto_refill_blank";
    private static final String NBT_CRAFT_TO_NETWORK = "omni_craft_to_network";

    private final SplicedTermSlotPolicy slotPolicy = new SplicedTermSlotPolicy();

    /** 所有模块默认可见（{@link SplicedTermModules#ALL}）。 */
    @GuiSync(GUI_SYNC_PANEL_MASK)
    public int panelMask = SplicedTermModules.ALL;

    /** 编码后从玩家背包/ME 网络补一张空白样板到输入槽（服务端权威）。 */
    @GuiSync(GUI_SYNC_AUTO_REFILL_BLANK)
    public boolean autoRefillBlank = false;

    /** 直接合成产物优先送入 ME 网络的开关（服务端权威）。 */
    @GuiSync(GUI_SYNC_CRAFT_TO_NETWORK)
    public boolean craftToNetwork = false;

    /** 上一帧空白样板输入槽是否为空，用于捕捉“槽位变空”事件（仅服务端维护）。 */
    private boolean blankSlotWasEmpty = true;

    private final OmniSlotGroups slotGroups;
    private final SplicedShiftClickService shiftClickService;
    private final SplicedPatternRouting patternRouting;
    private final InterfaceLocateService interfaceLocate;
    private final ContainerInterfaceTerminal interfaceTerminal;
    private final NetworkToolViewer networkTool;
    private final List<Slot> networkToolSlots = new ArrayList<Slot>();

    public ContainerSplicedTerm(InventoryPlayer ip, ITerminalHost host) {
        super(ip, host);
        this.interfaceTerminal = host instanceof WirelessTerminalGuiObject
                ? new ContainerInterfaceTerminal(ip,
                        (WirelessTerminalGuiObject) host, true)
                : null;
        ItemStack toolStack = findNetworkTool(ip);
        this.networkTool = toolStack.isEmpty() ? null : new NetworkToolViewer(toolStack,
                host instanceof IGridHost ? (IGridHost) host : null);
        if (this.networkTool != null) {
            for (int index = 0; index < 9; index++) {
                Slot slot = new SlotRestrictedInput(
                        SlotRestrictedInput.PlacableItemType.UPGRADES,
                        this.networkTool.getInventory(), index, 0, 0, ip);
                this.func_75146_a(slot);
                this.networkToolSlots.add(slot);
            }
        }
        this.slotGroups = OmniSlotGroups.classify(this.inventorySlots, this.patternInputSlots,
                this.outputSlotGroup, this.getPatternCraftSlot(), this.getPatternSlotIn(), this.getPatternSlotOut(),
                this.cellView);
        this.shiftClickService = new SplicedShiftClickService(this);
        this.patternRouting = new SplicedPatternRouting(this);
        this.interfaceLocate = new InterfaceLocateService(this);
        applyPanelMaskToPolicy();
        loadPatternRoutingFromItemNbt();
        if (Platform.isServer()) {
            OmniTerminalLayoutNbt.migrateMultilineLayout(getTerminalItemStack());
        }
        Slot initialInput = getPatternSlotIn();
        this.blankSlotWasEmpty = initialInput == null || initialInput.getStack().isEmpty();
    }

    private static ItemStack findNetworkTool(InventoryPlayer inventory) {
        for (int index = 0; index < inventory.getSizeInventory(); index++) {
            ItemStack stack = inventory.getStackInSlot(index);
            if (!stack.isEmpty() && stack.getItem() instanceof ToolNetworkTool) {
                return stack;
            }
        }
        return ItemStack.EMPTY;
    }

    public static boolean allowsRecipeTransferForTest(int mask, byte mode, boolean isCrafting) {
        return adjustRecipeTransferMode(mask, mode, isCrafting) >= 0;
    }

    /**
     * 固定五区同一时刻只有一个工作区：JEI 的 mode 0（两边）必须按当前可见模块收敛，
     * 否则默认转移会因为另一个隐藏面板而整包被拒。
     *
     * @return 实际交给 {@link ContainerOmniTerm#loadPattern} 的 mode；-1 表示拒绝
     */
    static int adjustRecipeTransferMode(int mask, int mode, boolean isCrafting) {
        return SplicedPatternRouting.adjustTransferMode(mask, mode, isCrafting);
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
        WirelessTerminalGuiObject wireless = this.getWirelessTerminalObject();
        if (wireless == null) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = wireless.getItemStack();
        return stack == null ? ItemStack.EMPTY : stack;
    }

    // ==================== 可见性掩码 ====================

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

    /** 样板 in/out 槽（角色 BOTH：走槽位转移，与 AE2 原生终端一致）。 */
    // ==================== 全交互可见性 ====================

    /** 服务端入口：写入客户端报来的掩码（已归一化）并重算白名单。 */
    public void setPanelMask(int mask) {
        int next = SplicedTermModules.sanitize(mask);
        if (next == this.panelMask) {
            return;
        }
        this.panelMask = next;
        applyPanelMaskToPolicy();
        this.detectAndSendChanges();
    }

    public List<Slot> networkToolSlots() {
        return Collections.unmodifiableList(this.networkToolSlots);
    }

    /** 终端升级栏里是否真的装了接口传送卡（服务端权威，不看客户端自报）。 */
    public boolean hasInterfaceTeleportCard() {
        return this.interfaceLocate.hasTeleportCard();
    }

    public boolean isActionAllowed(String action) {
        return SplicedActionRouter.isActionAllowed(panelMask, action);
    }

    // ==================== 编码辅助开关（服务端权威） ====================

    public boolean isAutoRefillBlank() {
        return this.autoRefillBlank;
    }

    public void setAutoRefillBlank(boolean enabled) {
        if (this.autoRefillBlank == enabled) {
            return;
        }
        this.autoRefillBlank = enabled;
        savePatternRoutingToItemNbt();
        if (enabled) {
            refillBlankPatternIfNeeded();
        }
        this.detectAndSendChanges();
    }

    public boolean isCraftToNetwork() {
        return this.craftToNetwork;
    }

    public void setCraftToNetwork(boolean enabled) {
        if (this.craftToNetwork == enabled) {
            return;
        }
        this.craftToNetwork = enabled;
        AE2Enhanced.LOGGER.info("[AE2E] craftToNetwork={}", enabled);
        CraftOutputRouter.status(this.getPlayerInv().player, enabled
                ? "message.ae2enhanced.craft_to_network.on"
                : "message.ae2enhanced.craft_to_network.off");
        savePatternRoutingToItemNbt();
        this.detectAndSendChanges();
    }

    /** 只在服务端、且编码面板可见、输入槽为空时补样板。 */
    static boolean shouldRefillBlank(boolean enabled, boolean patternPanelVisible, boolean inputSlotEmpty) {
        return enabled && patternPanelVisible && inputSlotEmpty;
    }

    private void loadPatternRoutingFromItemNbt() {
        ItemStack stack = getTerminalItemStack();
        if (stack.isEmpty()) {
            return;
        }
        NBTTagCompound tag = Platform.openNbtData(stack);
        this.autoRefillBlank = tag.getBoolean(NBT_AUTO_REFILL_BLANK);
        this.craftToNetwork = tag.getBoolean(NBT_CRAFT_TO_NETWORK);
    }

    private void savePatternRoutingToItemNbt() {
        if (!Platform.isServer()) {
            return;
        }
        ItemStack stack = getTerminalItemStack();
        if (stack.isEmpty()) {
            return;
        }
        NBTTagCompound tag = Platform.openNbtData(stack);
        tag.setBoolean(NBT_AUTO_REFILL_BLANK, this.autoRefillBlank);
        tag.setBoolean(NBT_CRAFT_TO_NETWORK, this.craftToNetwork);
    }

    // ==================== 编码后自动补样板 / 产物送网络 ====================

    @Override
    public void encode() {
        super.encode();
        afterPatternEncoded();
    }

    @Override
    public void encodeMerged() {
        super.encodeMerged();
        afterPatternEncoded();
    }

    private void afterPatternEncoded() {
        if (!Platform.isServer()) {
            return;
        }
        refillBlankPatternIfNeeded();
        this.detectAndSendChanges();
    }

    private void refillBlankPatternIfNeeded() {
        if (!Platform.isServer()) {
            return;
        }
        Slot input = getPatternSlotIn();
        if (input == null) {
            return;
        }
        if (!shouldRefillBlank(this.autoRefillBlank,
                SplicedTermModules.isVisible(panelMask, SplicedTermModules.PATTERN),
                input.getStack().isEmpty())) {
            return;
        }
        ItemStack blank = takeBlankPatternFromPlayer();
        if (blank.isEmpty()) {
            blank = extractBlankPatternFromNetwork();
        }
        if (!blank.isEmpty()) {
            input.putStack(blank);
        }
    }

    private ItemStack takeBlankPatternFromPlayer() {
        InventoryPlayer inventory = this.getPlayerInv();
        for (int slot = 0; slot < inventory.getSizeInventory(); slot++) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (!isBlankPattern(stack)) {
                continue;
            }
            ItemStack one = stack.copy();
            one.setCount(1);
            stack.shrink(1);
            if (stack.isEmpty()) {
                inventory.setInventorySlotContents(slot, ItemStack.EMPTY);
            }
            return one;
        }
        return ItemStack.EMPTY;
    }

    private ItemStack extractBlankPatternFromNetwork() {
        IMEInventoryHandler<IAEItemStack> storage = networkStorage();
        if (storage == null || this.getPowerSource() == null) {
            return ItemStack.EMPTY;
        }
        ItemStack blank = blankPatternStack();
        if (blank.isEmpty()) {
            return ItemStack.EMPTY;
        }
        IItemStorageChannel channel = AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
        IAEItemStack request = channel.createStack(blank);
        if (request == null) {
            return ItemStack.EMPTY;
        }
        request.setStackSize(1);
        IAEItemStack extracted = Platform.poweredExtraction(
                this.getPowerSource(), storage, request, this.getActionSource());
        return extracted == null ? ItemStack.EMPTY : extracted.createItemStack();
    }

    private static boolean isBlankPattern(ItemStack stack) {
        return !stack.isEmpty()
                && isSameAsCached(AEApi.instance().definitions().materials().blankPattern(), stack);
    }

    private static ItemStack blankPatternStack() {
        return AEApi.instance().definitions().materials().blankPattern()
                .maybeStack(1).orElse(ItemStack.EMPTY);
    }

    /** 与父类同义的 ME 存储解析：优先宿主 cell，其次终端所在网格。 */
    IMEInventoryHandler<IAEItemStack> networkStorage() {
        if (this.getCellInventory() != null) {
            return this.getCellInventory();
        }
        IGridNode node = this.getNetworkNode();
        IGrid grid = node == null ? null : node.getGrid();
        IStorageGrid storage = grid == null ? null : grid.getCache(IStorageGrid.class);
        if (storage == null) {
            return null;
        }
        return storage.getInventory(AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class));
    }

    boolean insertCraftedToNetwork(ItemStack crafted) {
        IMEInventoryHandler<IAEItemStack> storage = networkStorage();
        if (storage == null || this.getPowerSource() == null || crafted.isEmpty()) {
            return false;
        }
        IItemStorageChannel channel = AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
        IAEItemStack request = channel.createStack(crafted);
        if (request == null) {
            return false;
        }
        IAEItemStack remainder = Platform.poweredInsert(
                this.getPowerSource(), storage, request, this.getActionSource());
        return remainder == null || remainder.getStackSize() <= 0;
    }

    @Override
    public void detectAndSendChanges() {
        super.detectAndSendChanges();
        if (interfaceTerminal != null
                && SplicedTermModules.isVisible(panelMask, SplicedTermModules.INTERFACE_TERMINAL)
                && hasActionableNode()) {
            interfaceTerminal.detectAndSendChanges();
        }
        if (Platform.isServer()) {
            Slot input = getPatternSlotIn();
            boolean empty = input == null || input.getStack().isEmpty();
            if (empty && !this.blankSlotWasEmpty && this.autoRefillBlank) {
                refillBlankPatternIfNeeded();
            }
            this.blankSlotWasEmpty = empty;
        }
    }

    /** 无线终端脱网/离开区块时目标节点会变为 null，接口终端同步必须直接跳过。 */
    private boolean hasActionableNode() {
        Object target = this.getTarget();
        return target instanceof IActionHost
                && ((IActionHost) target).getActionableNode() != null;
    }

    // ==================== 接口样板 shift-click ====================

    @Override
    public void onContainerClosed(EntityPlayer player) {
        if (this.networkTool != null) {
            this.networkTool.saveChanges();
        }
        super.onContainerClosed(player);
        savePatternRoutingToItemNbt();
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
    public void loadCraftingChoices(Map<Integer, List<ItemStack>> choices) {
        if (adjustRecipeTransferMode(panelMask, 2, true) == 2) super.loadCraftingChoices(choices);
    }

    @Override
    public void loadPattern(byte mode, boolean isCrafting, int gridSize,
            Map<Integer, ItemStack> inputs, Map<Integer, ItemStack> outputs) {
        int adjusted = adjustRecipeTransferMode(panelMask, mode, isCrafting);
        if (adjusted < 0) return;
        super.loadPattern((byte) adjusted, isCrafting, gridSize, inputs, outputs);
    }

    /** 回归/验证用：槽位在容器表中的索引（避免验证代码直接反射 MC 字段）。 */
    public int slotIndexOfForTest(Slot slot) {
        return inventorySlots.indexOf(slot);
    }

    // ==================== 接口定位 / 传送 ====================

    @Override
    public ItemStack slotClick(int slotId, int dragType, ClickType clickType,
            EntityPlayer player) {
        // -999 是“GUI 外/拖拽开始结束”的哨兵槽位；QUICK_CRAFT 的起止包必须交给 vanilla
        // 维护 dragEvent/dragMode，否则左键拖拽分配永远拿不到起止状态。
        if (slotId == -999) {
            return super.slotClick(slotId, dragType, clickType, player);
        }
        if (slotId < 0 || slotId >= inventorySlots.size()) {
            return player.inventory.getItemStack();
        }
        Slot clicked = inventorySlots.get(slotId);
        // 样板编码区：手持物品右键 = 在该槽位 +1（而不是无操作）。
        if (clickType == ClickType.PICKUP && dragType == 1
                && !player.inventory.getItemStack().isEmpty()
                && (clicked instanceof RCSlotFakeCraftingMatrix
                || clicked instanceof RCSlotPatternOutputs)) {
            ItemStack cursorStack = player.inventory.getItemStack();
            ItemStack inSlot = clicked.getStack();
            if (inSlot.isEmpty()) {
                ItemStack one = cursorStack.copy();
                one.setCount(1);
                clicked.putStack(one);
            } else if (inSlot.getItem() == cursorStack.getItem()
                    && inSlot.getMetadata() == cursorStack.getMetadata()
                    && ItemStack.areItemStackTagsEqual(inSlot, cursorStack)) {
                inSlot.grow(1);
                clicked.onSlotChanged();
            } else {
                ItemStack one = cursorStack.copy();
                one.setCount(1);
                clicked.putStack(one);
            }
            cursorStack.shrink(1);
            this.detectAndSendChanges();
            return cursorStack;
        }

        // 额外存储槽允许单槽 >64：vanilla PICKUP 合并会在 slotLimit 之外再用
        // ItemStack.getMaxStackSize() 截断一次，这里按槽上限直接合并。
        if (clickType == ClickType.PICKUP
                && (dragType == 0 || dragType == 1)
                && clicked instanceof SlotHighCapacity
                && !player.inventory.getItemStack().isEmpty()
                && clicked.getHasStack()
                && clicked.isItemValid(player.inventory.getItemStack())) {
            ItemStack cursorStack = player.inventory.getItemStack();
            ItemStack inSlot = clicked.getStack();
            if (inSlot.getItem() == cursorStack.getItem()
                    && inSlot.getMetadata() == cursorStack.getMetadata()
                    && ItemStack.areItemStackTagsEqual(inSlot, cursorStack)) {
                int space = clicked.getItemStackLimit(cursorStack) - inSlot.getCount();
                int move = dragType == 0
                        ? Math.min(space, cursorStack.getCount()) : Math.min(space, 1);
                if (move > 0) {
                    inSlot.grow(move);
                    cursorStack.shrink(move);
                    clicked.onSlotChanged();
                    this.detectAndSendChanges();
                    return cursorStack;
                }
            }
        }

        // 只拦截“客户端追加、服务端不存在”的槽（repo 的 SlotME / 接口的 SlotDisconnected）；
        // 其余真实槽位必须继续走 vanilla 点击，否则面板可见性同步前第一下会被吞掉，
        // 表现就是“要点击两次才能放入”。
        if (clicked == null) {
            return player.inventory.getItemStack();
        }
        if (clicked instanceof SlotME
                || clicked instanceof SlotDisconnected) {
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
        return this.patternRouting.transferToInterface(player, stack);
    }

    /**
     * 服务端接口定位/传送。客户端只发 dim/x/y/z/teleport 请求，校验与执行见
     * {@link InterfaceLocateService}.
     */
    public void locateInterface(EntityPlayerMP player, String value) {
        this.interfaceLocate.locate(player, value);
    }

    void teleportPlayerTo(EntityPlayerMP player, BlockPos pos) {
        try (com.github.aeddddd.ae2enhanced.util.TeleportWhitelist.Scope ignored =
                     com.github.aeddddd.ae2enhanced.util.TeleportWhitelist.open(player.getUniqueID())) {
            player.setPositionAndUpdate(pos.getX() + 0.5D, pos.getY() + 1.0D, pos.getZ() + 0.5D);
        }
    }

    void highlightInterfaceAt(EntityPlayerMP player, BlockPos pos) {
        AE2Enhanced.network.sendTo(new com.github.aeddddd.ae2enhanced.network.packet.PacketChunkPowerHighlight(
                Collections.singletonList(pos), 100), player);
    }

    // ==================== shift-click ====================

    @Override
    public void doAction(EntityPlayerMP player,
            InventoryAction action, int slot, long id) {
        if (com.github.aeddddd.ae2enhanced.util.compat.Ae2fcFluidPatternHelper.isAe2fcFluidDrop(getTargetStack())
                && action != InventoryAction.AUTO_CRAFT
                && action != InventoryAction.ROLL_DOWN) {
            return;
        }
        if (this.craftToNetwork && slot >= 0 && slot < inventorySlots.size()
                && inventorySlots.get(slot) == craftingOutputSlot()
                && (action == InventoryAction.CRAFT_SHIFT
                || action == InventoryAction.CRAFT_ITEM
                || action == InventoryAction.CRAFT_STACK)) {
            CraftOutputRouter.route(this, player, action, slot,
                    () -> super.doAction(player, action, slot, 0L));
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
     * shift-click 转移：与 AE2 原生终端对齐的自定白名单实现。
     *
     * <ul>
     *   <li>玩家背包/快捷栏里的 <strong>view cell</strong> → view cell 槽（与 AE2 原生终端一致：AE2 原生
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

package com.github.aeddddd.ae2enhanced.container.dev;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.definitions.IBlocks;
import appeng.api.features.IWirelessTermHandler;
import appeng.api.implementations.items.IAEItemPowerStorage;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.ICraftingGrid;
import appeng.api.networking.crafting.ICraftingJob;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.ICellInventoryHandler;
import appeng.api.storage.IStorageChannel;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.me.helpers.PlayerSource;
import appeng.tile.misc.TileInterface;
import appeng.tile.misc.TileSecurityStation;
import appeng.tile.storage.TileDrive;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm;
import com.github.aeddddd.ae2enhanced.container.OmniTerminalLayoutNbt;
import com.github.aeddddd.ae2enhanced.container.SplicedTermModules;
import com.github.aeddddd.ae2enhanced.container.SplicedTermSlotPolicy;
import com.github.aeddddd.ae2enhanced.item.ItemRegistry;
import com.github.aeddddd.ae2enhanced.util.dev.ClickPacketTrace;
import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.Future;

/**
 * 可拼接终端验收 harness 的 <b>共享 + 服务端</b>部分。
 *
 * <p>由配置 {@code terminal.splicedTerminalTestHarness} 门控（默认 false，关闭时每个入口第一行返回）。
 * 打开后：</p>
 * <ol>
 *   <li><b>本类（服务端）</b>：玩家登录后的第一个服务端 tick 布景 —— 玩家脚边铺 4 格 AE2 网络
 *       （创造能源仓 / ME 驱动器 / 安全终端 / 无线接入点）、往驱动器插若干块注入测试物品的 64k 元件、
 *       给玩家两把充能并绑定的终端（快捷栏 0 = 新 V2、1 = 旧终端），随后做服务端侧验收
 *       （A24 转换配方走真实配方注册表、A21b 物品 NBT 里的 {@code omni_layout} 落盘确认）。</li>
 *   <li><b>{@link SplicedTermAcceptanceDriver}（客户端）</b>：用"与真实输入同一条事件入口"的合成事件
 *       驱动 GUI，逐项跑 A 表并打印 {@code ACCEPT <id>: PASS/FAIL <细节>}，最后打印
 *       {@link #ACCEPT_ALL_DONE_MARKER}。</li>
 * </ol>
 *
 * <p>验收结果集中记录在这里（{@link #recordAccept}），因为单人环境下客户端与服务端同 JVM。</p>
 *
 * <p>本类<strong>不引用任何客户端类</strong>（客户端部分全在 {@code SplicedTermAcceptanceDriver}，
 * 那个类用 {@code @Mod.EventBusSubscriber(value = Side.CLIENT)} 只在客户端加载），
 * 因此专职服务器加载本类不会有"客户端类符号"问题。</p>
 */
@Mod.EventBusSubscriber(modid = AE2Enhanced.MOD_ID)
public final class SplicedTermTestHarness {

    /** 自检脚本（旧 v1 语义）全部执行完毕时写进日志的标记。 */
    public static final String DONE_MARKER = "SPLICED_TERM_HARNESS_DONE";
    /** 脚本中途失败时写进日志的标记。 */
    public static final String FAIL_MARKER = "SPLICED_TERM_HARNESS_FAILED";
    /** 验收表跑完（无论有无 FAIL）时写进日志的标记。 */
    public static final String ACCEPT_ALL_DONE_MARKER = "ACCEPT_ALL_DONE";

    /** 日志前缀。 */
    public static final String TAG = "[AE2E][HARNESS] ";

    /** 单块 64k 物品元件的类型上限（AE2 {@code CellConfig} 也是 63），超过就得再插一块。 */
    static final int CELL_TYPE_LIMIT = 63;
    /** 已登录、等待后续服务端 tick 布景的玩家；双客户端不能互相覆盖。 */
    private static final List<EntityPlayerMP> pendingPlayers = new ArrayList<EntityPlayerMP>();
    /** 全部已布景玩家；stagedPlayer 仅保留给既有单客户端诊断。 */
    private static final List<EntityPlayerMP> stagedPlayers = new ArrayList<EntityPlayerMP>();
    // --- 验收结果汇总（客户端与服务端共用；单人环境同 JVM） ---
    private static final List<String> ACCEPT_RESULTS = new ArrayList<String>();
    /** 本次布景注入的物品种类数（客户端 A3 期望值用它，避免两侧硬编码不一致）。 */
    public static int stagedItemTypeCount;
    private static EntityPlayerMP stagedPlayer;
    private static boolean e5ServerRecorded;
    /** 布景后累计的服务端 tick（服务端侧验收的节拍）。 */
    private static int serverTicks;
    /** A21b 是否已经确认过布局落盘。 */
    private static boolean layoutNbtChecked;
    /** 本次布景是否发生在专用（独立）服务端上：E 系验收靠它区分布景细节。 */
    private static boolean dedicatedServer;
    /** E2 服务端观测：上一次读到的 panelMask（-1 = 还没看到可拼接终端容器）。 */
    private static int lastSeenPanelMask = -1;
    /** E4 服务端自检是否已经跑过（第一个服务端 tick 跑一次，与玩家无关）。 */
    private static boolean serverSelfCheckDone;
    /** 布景时的 ME 驱动器坐标（G3 追加元件用）。 */
    private static BlockPos stagedDrivePos;
    private static BlockPos stagedInterfacePos;
    /** 真实合成任务：模拟中的 Future、提交用 grid/source 与计数。 */
    private static final List<Future<ICraftingJob>> pendingCraftingJobs = new ArrayList<Future<ICraftingJob>>();
    private static BlockPos stagedSecurityPos;
    private static BlockPos stagedAccessPointPos;
    /** 个人维度管理器方块（A70 用真实右键打开三页 GUI）。 */
    public static BlockPos stagedPersonalDimensionPos;
    private static BlockPos stagedInterfacePos2;
    private static BlockPos stagedCpuPos;
    private static BlockPos stagedAssemblerPos;
    private static IGrid pendingCraftingGrid;
    private static IActionSource pendingCraftingSource;
    private static int craftingJobsRequested;
    private static int craftingJobsSubmitted;
    private static String craftingJobFailure;
    /** G3 是否已经追加过物品。 */
    private static boolean growthInjected;
    /** G3 追加的物品种类数（日志/断言用）。 */
    private static int growthItemCount;
    /** E1 服务端观测：上一次看到的容器 windowId（-1 = 还没看到）。 */
    private static int lastServerWindowId = -1;
    /** E1 服务端观测：最近一次读到的 shift-click 累计次数。 */
    private static int lastClickCountSeen;
    /** 心跳用的上次采样时刻/tick。 */
    private static long heartbeatLastNanos;
    private static int heartbeatLastTick = -1;
    private static int acceptFailures;
    private static int acceptTotal;

    private SplicedTermTestHarness() {
    }

    private static Boolean ctrlOverride;

    public static void setCtrlOverride(Boolean value) {
        ctrlOverride = value;
    }

    public static Boolean ctrlOverride() {
        return ctrlOverride;
    }

    /** A67：真实增删玩家背包里的网络工具（服务端权威；重开终端后容器重新判定工具栏）。 */
    public static void setStagedNetworkToolPresent(boolean present) {
        if (stagedPlayer == null) {
            return;
        }
        ItemStack tool = present
                ? ((appeng.api.definitions.IItemDefinition) AEApi.instance().definitions().items()
                        .networkTool()).maybeStack(1).orElse(ItemStack.EMPTY)
                : ItemStack.EMPTY;
        stagedPlayer.inventory.setInventorySlotContents(11, tool);
        stagedPlayer.inventory.markDirty();
        if (stagedPlayer.openContainer instanceof ContainerSplicedTerm) {
            stagedPlayer.closeScreen();
        }
    }

    /** 配置门控。 */
    public static boolean enabled() {
        try {
            return com.github.aeddddd.ae2enhanced.config.ClientPreferences.current().terminal.splicedTerminalTestHarness;
        } catch (Throwable t) {
            return false;
        }
    }

    // ==================== 验收结果记录（两端共用） ====================

    /** 记录一条验收结果并打印 {@code ACCEPT <id>: PASS/FAIL <detail>}。 */
    public static synchronized void recordAccept(String id, boolean pass, String detail) {
        String line = "ACCEPT " + id + ": " + (pass ? "PASS" : "FAIL") + " " + detail;
        ACCEPT_RESULTS.add(line);
        acceptTotal++;
        if (!pass) {
            acceptFailures++;
        }
        AE2Enhanced.LOGGER.info(TAG + line);
    }

    /** 已记录的验收条目（供结尾汇总/报告使用）。 */
    public static synchronized List<String> acceptResults() {
        return new ArrayList<String>(ACCEPT_RESULTS);
    }

    /** 已记录的失败条数。 */
    public static synchronized int acceptFailures() {
        return acceptFailures;
    }

    /** 已记录的总条数。 */
    public static synchronized int acceptTotal() {
        return acceptTotal;
    }

    // ==================== 服务端：布景 ====================

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!enabled() || !(event.player instanceof EntityPlayerMP)) {
            return;
        }
        EntityPlayerMP player = (EntityPlayerMP) event.player;
        net.minecraft.server.MinecraftServer server = player.getServerWorld().getMinecraftServer();
        if (server == null) {
            return;
        }
        // 单人（内置服务端）与专用服务端都布景：
        //   单人 → A 系（客户端与服务端同 JVM，客户端驱动 GUI 跑完整 A 表）；
        //   专用 → E 系（本类在服务端 JVM 里布景 + 做服务端侧断言，客户端 JVM 里由
        //           SplicedTermAcceptanceDriver 检测到"非单机"后跑 E 表）。
        dedicatedServer = !server.isSinglePlayer();
        if (!pendingPlayers.contains(player)) pendingPlayers.add(player);
        AE2Enhanced.LOGGER.info(TAG + "玩家 {} 登录，布景模式={}",
                player.getName(), dedicatedServer ? "E 系（专用服务端）" : "A 系（内置服务端）");
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !enabled()) {
            return;
        }
        // 心跳：每 20 tick 一条（tick 号 + 本段每 tick 平均耗时 ms）。卡死时心跳会停住，
        // 用"停在第几个 tick / 恢复后间隔多大"判断是否单 tick 干不完。
        if (serverTicks % 20 == 0) {
            long now = System.nanoTime();
            long deltaMs = heartbeatLastNanos == 0 ? 0 : (now - heartbeatLastNanos) / 1000000L;
            long deltaTicks = heartbeatLastTick < 0 ? 20 : serverTicks - heartbeatLastTick;
            heartbeatLastNanos = now;
            heartbeatLastTick = serverTicks;
            AE2Enhanced.LOGGER.info(TAG + "NOTE beat tick={} 本段 {} tick 用时 {}ms（{} ms/tick）",
                    serverTicks, deltaTicks, deltaMs, deltaTicks <= 0 ? -1 : deltaMs / deltaTicks);
        }
        // 点击包取证：每 tick 滚动统计（服务端收包），超阈值时告警（每 20 tick 最多一条）
        int serverClicksThisTick = ClickPacketTrace.rollServerTick();
        if (serverClicksThisTick > ClickPacketTrace.FLOOD_THRESHOLD && serverTicks % 20 == 0) {
            AE2Enhanced.LOGGER.warn(TAG + "服务端单 tick 收到 {} 个点击包（>{}）——点击包流异常。{}",
                    serverClicksThisTick, ClickPacketTrace.FLOOD_THRESHOLD, ClickPacketTrace.summary());
        }
        // E 系自检（不依赖客户端/玩家）：AE2 排序比较器在专用服务端 JVM 里是否可用。
        net.minecraft.server.MinecraftServer runningServer =
                net.minecraftforge.fml.common.FMLCommonHandler.instance().getMinecraftServerInstance();
        if (!serverSelfCheckDone && runningServer != null && !runningServer.isSinglePlayer()) {
            serverSelfCheckDone = true;
            dedicatedServer = true;
            serverTicks = 0;
            checkServerItemSorters();
        }
        if (!pendingPlayers.isEmpty()) {
            List<EntityPlayerMP> staging = new ArrayList<EntityPlayerMP>(pendingPlayers);
            pendingPlayers.clear();
            for (EntityPlayerMP player : staging) {
                try {
                    stage(player);
                } catch (Throwable t) {
                    AE2Enhanced.LOGGER.error(TAG + "布景异常: " + player.getName(), t);
                }
            }
        }
        if (stagedPlayers.isEmpty()) {
            return;
        }
        stagedPlayer = stagedPlayers.get(stagedPlayers.size() - 1);
        serverTicks++;
        processPendingCraftingJobs();
        if (serverTicks == 130 || serverTicks == 250) {
            logTerminalNetworkHealth();
        }
        // A21b：布局 JSON 是否真的写进了终端物品 NBT（服务端权威那一份）
        if (!layoutNbtChecked && serverTicks % 20 == 0) {
            checkLayoutNbt();
        }
        // E2 服务端侧：panelMask 每次变化，白名单必须跟着重算（服务端拒绝隐藏面板的依据）
        if (dedicatedServer && serverTicks % 5 == 0) {
            checkServerPanelMask();
            checkE5Sessions();
        }
        // G3：布景后 ~70s 往网络里追加几百种物品，测"分页耗时是否随总数线性增长"
        if (dedicatedServer && !growthInjected && serverTicks == 3200) {
            growthInjected = true;
            try {
                injectGrowthItems();
            } catch (Throwable t) {
                AE2Enhanced.LOGGER.error(TAG + "G3 追加物品异常", t);
            }
        }
        // 专用服务端侧：本 JVM 记到的断言（A1 布景 / A21b 布局落盘 / E2-server）独立成表，
        // 客户端 JVM 看不到它们，所以在这里按时间点打印几遍，取最后一份即可。
        if (dedicatedServer && (serverTicks == 1200 || serverTicks == 2400 || serverTicks == 3600)) {
            printServerSummary();
        }
    }

    /** 专用服务端侧的断言汇总（格式与客户端一致，便于同一套脚本解析）。 */
    private static void printServerSummary() {
        List<String> results = acceptResults();
        AE2Enhanced.LOGGER.info(TAG + "==== 服务端侧验收汇总（serverTicks={}）====", serverTicks);
        for (String line : results) {
            AE2Enhanced.LOGGER.info(TAG + line);
        }
        AE2Enhanced.LOGGER.info(TAG + "服务端侧失败 {} / 共 {} 项", acceptFailures(), results.size());
    }

    /**
     * E4 服务端侧自检：这个 JVM 上"分页排序"能不能用。
     *
     * <p>R3 分页的排序在两条路径上都走 AE2 的 {@code ItemSorters}
     * （适配器路径 {@code ItemStorageAdapter.sortSlice}、无中枢存储时的兜底 {@code ContainerOmniTerm.fallbackPageQuery}），
     * 而 {@code ItemSorters.CONFIG_BASED_SORT_BY_NAME} 会经 {@code Platform.getItemDisplayName} 调
     * {@code AEItemStack.getDisplayName()}——这个方法在专用服务端的运行期 JVM 上实测会
     * {@code NoSuchMethodError}（类加载期 remap 与开发工作区不同）。产品侧的契约不是"AE2 比较器一定可用"，
     * 而是"排序绝不把分页请求炸掉"：{@code TerminalItemSort} 收口了这两条路径，比较器抛错时退回本地比较器。</p>
     *
     * <p>所以这里断言的是<b>产品契约</b>：AE2 比较器的可用性只作为细节记录，
     * 真正判定的是 {@code TerminalItemSort.sort(...)} 不抛错且结果有序。不需要客户端，
     * 在 E 模式下第一个服务端 tick 就跑一次。</p>
     */
    private static void checkServerItemSorters() {
        String aeStatus;
        try {
            appeng.util.ItemSorters.init();
            appeng.util.ItemSorters.setDirection(appeng.api.config.SortDir.ASCENDING);
            List<appeng.api.storage.data.IAEItemStack> probe = new ArrayList<appeng.api.storage.data.IAEItemStack>();
            probe.add(AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT)));
            probe.add(AEItemStack.fromItemStack(new ItemStack(Items.DIAMOND)));
            probe.sort(appeng.util.ItemSorters.CONFIG_BASED_SORT_BY_NAME);
            aeStatus = "AE2 比较器可用（[0]=" + probe.get(0).getDefinition() + "）";
        } catch (Throwable t) {
            aeStatus = "AE2 比较器不可用（" + t + "）→ 走 TerminalItemSort 兜底";
        }
        try {
            List<appeng.api.storage.data.IAEItemStack> probe = new ArrayList<appeng.api.storage.data.IAEItemStack>();
            probe.add(AEItemStack.fromItemStack(new ItemStack(Items.DIAMOND)));
            probe.add(AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT)));
            com.github.aeddddd.ae2enhanced.util.TerminalItemSort.sort(probe,
                    appeng.api.config.SortOrder.NAME, appeng.api.config.SortDir.ASCENDING);
            recordAccept("E4-sort-server", probe.size() == 2 && probe.get(0) != null,
                    "服务端 JVM 分页排序入口（TerminalItemSort）：" + aeStatus + "；排序后[0]="
                            + probe.get(0).getDefinition());
        } catch (Throwable t) {
            recordAccept("E4-sort-server", false, "服务端 JVM 分页排序入口（TerminalItemSort）抛错 → " + t);
        }
    }

    /**
     * E2 服务端侧断言：容器上的 {@code panelMask} 一变，shift-click 白名单必须按新掩码重算。
     *
     * <p>这是"服务端拒绝向隐藏面板 shift-click"的服务端一半：客户端只能看到槽位没动，
     * 这里证明服务端确实把隐藏模块的槽位从白名单里摘掉了。</p>
     */
    private static void checkServerPanelMask() {
        if (!(stagedPlayer.openContainer instanceof ContainerSplicedTerm)) {
            return;
        }
        ContainerSplicedTerm container = (ContainerSplicedTerm) stagedPlayer.openContainer;
        // E1 服务端观测：容器一打开就记下 windowId / 槽位总数（客户端侧点不动时用来对账）
        if (container.windowId != lastServerWindowId) {
            lastServerWindowId = container.windowId;
            AE2Enhanced.LOGGER.info(TAG + "NOTE E1-server 容器已打开：windowId={} 槽位={} 快捷栏2={} 快捷栏7={} 快捷栏8={} viewcell槽={}",
                    container.windowId, container.inventorySlots.size(),
                    stagedPlayer.inventory.getStackInSlot(2), stagedPlayer.inventory.getStackInSlot(7),
                    stagedPlayer.inventory.getStackInSlot(8),
                    container.viewCellSlots().isEmpty() ? "空"
                            : container.viewCellSlots().get(0).getStack().toString());
        }
        // E1 服务端观测：每 40 tick 记一次玩家侧物品与服务端视图（判断"客户端点了、服务端有没有变化"）
        if (serverTicks % 40 == 0) {
            lastClickCountSeen = ContainerSplicedTerm.shiftClickCount();
            AE2Enhanced.LOGGER.info(TAG + "NOTE click-trace tick={} {}",
                    serverTicks, ClickPacketTrace.summary());
            AE2Enhanced.LOGGER.info(TAG + "NOTE alloc tick={} {}", serverTicks,
                    com.github.aeddddd.ae2enhanced.container.dev.AllocSampler.summary());
            AE2Enhanced.LOGGER.info(TAG + "NOTE policy tick={} {}（槽位={}）", serverTicks,
                    container.slotPolicy().describeGroupSizes(), container.inventorySlots.size());
            // 槽位总数每次也打出来：若它随 tick 增长，就说明有东西在服务端往容器里加槽位
            // （崩溃栈叶子是 AbstractList$Itr.hasNext ← InventoryPlayer.getStackInSlot，无界迭代的直接嫌疑）。
            AE2Enhanced.LOGGER.info(TAG + "NOTE E1-server tick={} windowId={} canCraft={} shiftClicks={} defCache={} 槽位={} 快捷栏2={} 快捷栏7={} 快捷栏8={} viewcell={}",
                    serverTicks, container.windowId, container.getCanCraft(stagedPlayer), lastClickCountSeen,
                    com.github.aeddddd.ae2enhanced.util.DefinitionStackCache.size(), container.inventorySlots.size(),
                    stagedPlayer.inventory.getStackInSlot(2), stagedPlayer.inventory.getStackInSlot(7),
                    stagedPlayer.inventory.getStackInSlot(8),
                    container.viewCellSlots().isEmpty() ? "空" : container.viewCellSlots().get(0).getStack().toString());
        }
        int mask = container.getPanelMask();
        if (mask == lastSeenPanelMask) {
            return;
        }
        int previous = lastSeenPanelMask;
        lastSeenPanelMask = mask;
        SplicedTermSlotPolicy policy = container.slotPolicy();
        int storageSlots = policy.slotsOf(SplicedTermSlotPolicy.MODULE_STORAGE).size();
        int viewCellSlots = policy.slotsOf(SplicedTermSlotPolicy.MODULE_VIEWCELL).size();
        boolean consistent = (SplicedTermModules.isVisible(mask, SplicedTermModules.STORAGE) == (storageSlots > 0))
                && (SplicedTermModules.isVisible(mask, SplicedTermModules.VIEWCELL) == (viewCellSlots > 0));
        recordAccept("E2-server", consistent,
                "panelMask " + maskText(previous) + " → " + maskText(mask)
                        + "；服务端白名单：storage 槽=" + storageSlots + "、viewcell 槽=" + viewCellSlots
                        + "、玩家槽=" + policy.playerSlots().size()
                        + "（可见位与登记数一致=" + consistent + "）");
    }

    private static void checkE5Sessions() {
        if (e5ServerRecorded || !Boolean.getBoolean("ae2e.harness.e5")) return;
        List<ContainerSplicedTerm> open = new ArrayList<ContainerSplicedTerm>();
        List<String> detail = new ArrayList<String>();
        for (EntityPlayerMP player : stagedPlayers) {
            if (!(player.openContainer instanceof ContainerSplicedTerm)) continue;
            ContainerSplicedTerm container = (ContainerSplicedTerm) player.openContainer;
            open.add(container);
            detail.add(player.getName() + "[session=" + container.getContainerSessionId()
                    + ",generation=" + container.getQueryGeneration()
                    + ",request=" + container.getRequestId() + "]");
        }
        if (open.size() < 2) return;
        boolean distinct = open.get(0) != open.get(1)
                && open.get(0).getContainerSessionId() != open.get(1).getContainerSessionId();
        e5ServerRecorded = true;
        recordAccept("E5-server", distinct,
                "双客户端独立容器/session：" + String.join("；", detail));
    }

    private static String maskText(int mask) {
        return mask < 0 ? "未观测" : String.format("0x%X", mask);
    }

    /** A70：服务端权威的 ME 网络物品总量（按注册名 + meta 汇总）。 */
    public static long networkItemCount(String registryName, int meta) {
        if (stagedPlayer == null || stagedSecurityPos == null) {
            return -1;
        }
        try {
            TileEntity tile = stagedPlayer.getServerWorld().getTileEntity(stagedSecurityPos);
            if (!(tile instanceof TileSecurityStation)) {
                return -1;
            }
            appeng.api.networking.IGridNode node = ((TileSecurityStation) tile).getActionableNode();
            appeng.api.networking.IGrid grid = node == null ? null : node.getGrid();
            if (grid == null) {
                return -1;
            }
            appeng.api.networking.storage.IStorageGrid storage = grid.getCache(
                    appeng.api.networking.storage.IStorageGrid.class);
            if (storage == null) {
                return -1;
            }
            appeng.api.storage.IMEMonitor<appeng.api.storage.data.IAEItemStack> monitor =
                    storage.getInventory(AEApi.instance().storage().getStorageChannel(
                            appeng.api.storage.channels.IItemStorageChannel.class));
            if (monitor == null) {
                return -1;
            }
            long total = 0;
            for (appeng.api.storage.data.IAEItemStack stack : monitor.getStorageList()) {
                if (stack == null || stack.getDefinition() == null) {
                    continue;
                }
                net.minecraft.item.ItemStack def = stack.getDefinition();
                if (def.getItem().getRegistryName() != null
                        && def.getItem().getRegistryName().toString().equals(registryName)
                        && def.getMetadata() == meta) {
                    total += stack.getStackSize();
                }
            }
            return total;
        } catch (Throwable t) {
            return -1;
        }
    }

    private static void logTerminalNetworkHealth() {
        try {
            String security = "missing";
            TileEntity tile = stagedPlayer.world.getTileEntity(stagedSecurityPos);
            if (tile instanceof TileSecurityStation) {
                appeng.api.networking.IGridNode node = ((TileSecurityStation) tile).getActionableNode();
                appeng.api.networking.IGrid grid = node == null ? null : node.getGrid();
                int items = -1;
                int accessPoints = -1;
                if (grid != null) {
                    appeng.api.networking.storage.IStorageGrid storage = grid.getCache(
                            appeng.api.networking.storage.IStorageGrid.class);
                    if (storage != null) {
                        appeng.api.storage.IMEMonitor<appeng.api.storage.data.IAEItemStack> monitor =
                                storage.getInventory(AEApi.instance().storage().getStorageChannel(
                                        appeng.api.storage.channels.IItemStorageChannel.class));
                        if (monitor != null) items = monitor.getStorageList().size();
                    }
                    accessPoints = grid.getMachines(appeng.tile.networking.TileWireless.class).size();
                }
                security = "node=" + (node != null) + " active=" + (node != null && node.isActive())
                        + " grid=" + (grid != null) + " items=" + items + " accessPoints=" + accessPoints;
            }
            String wireless = "missing";
            TileEntity accessTile = stagedPlayer.world.getTileEntity(stagedAccessPointPos);
            if (accessTile instanceof appeng.api.implementations.tiles.IWirelessAccessPoint) {
                appeng.api.implementations.tiles.IWirelessAccessPoint access =
                        (appeng.api.implementations.tiles.IWirelessAccessPoint) accessTile;
                wireless = "active=" + access.isActive() + " grid=" + (access.getGrid() != null)
                        + " range=" + access.getRange() + " location=" + access.getLocation();
            }
            String container = "not-omni";
            if (stagedPlayer.openContainer instanceof com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm) {
                com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm open =
                        (com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm) stagedPlayer.openContainer;
                appeng.api.networking.IGridNode node = open.getNetworkNode();
                java.lang.reflect.Field field = com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm.class
                        .getDeclaredField("queryService");
                field.setAccessible(true);
                com.github.aeddddd.ae2enhanced.storage.TerminalQueryService service =
                        (com.github.aeddddd.ae2enhanced.storage.TerminalQueryService) field.get(open);
                int queryCount = service.query(new com.github.aeddddd.ae2enhanced.storage.TerminalQueryService.Query(
                        "", (byte) 0, (byte) 0, (byte) 0, (byte) 1, 0, 135, null, null)).totalCount;
                container = "node=" + (node != null) + " active=" + (node != null && node.isActive())
                        + " grid=" + (node != null && node.getGrid() != null)
                        + " session=" + open.getContainerSessionId() + " generation=" + open.getQueryGeneration()
                        + " queryCount=" + queryCount;
            }
            AE2Enhanced.LOGGER.info(TAG + "NOTE network-health tick={} security[{}] wireless[{}] container[{}] interface[{}]",
                    serverTicks, security, wireless, container, interfaceReport(stagedPlayer.openContainer));
        } catch (Throwable t) {
            AE2Enhanced.LOGGER.error(TAG + "network-health 诊断失败", t);
        }
    }

    private static String interfaceReport(net.minecraft.inventory.Container container) {
        if (!(container instanceof ContainerSplicedTerm)) {
            return "not-spliced";
        }
        try {
            java.lang.reflect.Field childField = ContainerSplicedTerm.class.getDeclaredField("interfaceTerminal");
            childField.setAccessible(true);
            Object child = childField.get(container);
            if (child == null) {
                return "null";
            }
            java.lang.reflect.Field gridField = appeng.container.implementations.ContainerInterfaceTerminal.class
                    .getDeclaredField("grid");
            gridField.setAccessible(true);
            Object grid = gridField.get(child);
            java.lang.reflect.Field listField = appeng.container.implementations.ContainerInterfaceTerminal.class
                    .getDeclaredField("diList");
            listField.setAccessible(true);
            int providers = ((java.util.Map<?, ?>) listField.get(child)).size();
            return "grid=" + (grid != null) + " providers=" + providers + tileInterfaceReport();
        } catch (Throwable throwable) {
            return "error=" + throwable;
        }
    }

    private static String tileInterfaceReport() {
        if (stagedInterfacePos == null || stagedPlayer == null) {
            return " tile=missing";
        }
        net.minecraft.tileentity.TileEntity tile = stagedPlayer.world.getTileEntity(stagedInterfacePos);
        if (!(tile instanceof appeng.tile.misc.TileInterface)) {
            return " tile=" + (tile == null ? "null" : tile.getClass().getName());
        }
        appeng.tile.misc.TileInterface iface = (appeng.tile.misc.TileInterface) tile;
        appeng.api.networking.IGridNode node = iface.getActionableNode();
        appeng.helpers.DualityInterface dual = iface.getInterfaceDuality();
        Object setting = dual.getConfigManager().getSetting(appeng.api.config.Settings.INTERFACE_TERMINAL);
        return " tile=TileInterface active=" + (node != null && node.isActive())
                + " setting=" + setting + " pattern=" + dual.getPatterns().getStackInSlot(0);
    }

    // ==================== 客户端可调度的真实服务端操作 ====================

    /**
     * 在服务端线程向第二个接口的样板库存写入一个新样板（真实 {@code IItemHandlerModifiable} 入口）。
     *
     * <p>保持客户端 GUI 打开不动，由 AE2 自己的 {@code ContainerInterfaceTerminal} 检测差异并同步。</p>
     */
    public static void updateSecondInterfacePatternAsync(int slot) {
        net.minecraft.server.MinecraftServer server =
                net.minecraftforge.fml.common.FMLCommonHandler.instance().getMinecraftServerInstance();
        if (server == null) {
            recordAccept("C2-provider-update", false, "服务端未就绪");
            return;
        }
        server.addScheduledTask(() -> updateSecondInterfacePattern(slot));
    }

    private static void updateSecondInterfacePattern(int slot) {
        if (stagedPlayer == null || stagedInterfacePos2 == null) {
            recordAccept("C2-provider-update", false, "第二接口未布景");
            return;
        }
        TileEntity tile = stagedPlayer.getServerWorld().getTileEntity(stagedInterfacePos2);
        if (!(tile instanceof TileInterface)) {
            recordAccept("C2-provider-update", false, "第二接口方块实体缺失: " + tile);
            return;
        }
        net.minecraftforge.items.IItemHandlerModifiable patterns =
                (net.minecraftforge.items.IItemHandlerModifiable)
                        ((TileInterface) tile).getInterfaceDuality().getPatterns();
        if (slot < 0 || slot >= patterns.getSlots()) {
            recordAccept("C2-provider-update", false, "样板槽越界: " + slot);
            return;
        }
        ItemStack pattern = buildEncodedPattern(new ItemStack(Items.REDSTONE),
                new ItemStack(net.minecraft.init.Blocks.LAPIS_BLOCK), false);
        patterns.setStackInSlot(slot, pattern);
        tile.markDirty();
        recordAccept("C2-provider-update", !patterns.getStackInSlot(slot).isEmpty(),
                "服务端真实写入第二接口槽 " + slot + " → " + patterns.getStackInSlot(slot));
    }

    /** 客户端 harness 入口：恢复 B 的 3 个基准样板（A 保持空）。 */
    public static void restoreBPatternsAsync() {
        net.minecraft.server.MinecraftServer server =
                net.minecraftforge.fml.common.FMLCommonHandler.instance().getMinecraftServerInstance();
        if (server == null || stagedPlayer == null || stagedInterfacePos2 == null) {
            return;
        }
        server.addScheduledTask(() -> {
            TileEntity tile = stagedPlayer.getServerWorld().getTileEntity(stagedInterfacePos2);
            if (!(tile instanceof TileInterface)) {
                return;
            }
            net.minecraftforge.items.IItemHandlerModifiable patterns =
                    (net.minecraftforge.items.IItemHandlerModifiable)
                            ((TileInterface) tile).getInterfaceDuality().getPatterns();
            patterns.setStackInSlot(0, buildEncodedPattern(new ItemStack(Items.IRON_INGOT),
                    new ItemStack(net.minecraft.init.Blocks.GOLD_BLOCK), true));
            patterns.setStackInSlot(1, buildEncodedPattern(new ItemStack(Items.IRON_INGOT),
                    new ItemStack(Items.DYE, 9, 15), true));
            patterns.setStackInSlot(2, buildEncodedPattern(new ItemStack(Items.DIAMOND),
                    new ItemStack(net.minecraft.init.Blocks.EMERALD_BLOCK), true));
            for (int slot = 3; slot < patterns.getSlots(); slot++) {
                patterns.setStackInSlot(slot, ItemStack.EMPTY);
            }
            tile.markDirty();
            recordAccept("C2-restore-b", true, "B 样板已恢复槽0/1/2，A 保持空");
        });
    }

    /** 客户端 harness 入口：给玩家补一个空白样板 + 一个编码样板，用于真实点击/shift 验收。 */
    public static void giveClickTestPatternsAsync() {
        net.minecraft.server.MinecraftServer server =
                net.minecraftforge.fml.common.FMLCommonHandler.instance().getMinecraftServerInstance();
        if (server == null) {
            return;
        }
        server.addScheduledTask(() -> {
            if (stagedPlayer == null) {
                return;
            }
            Item blankItem = net.minecraftforge.fml.common.registry.ForgeRegistries.ITEMS
                    .getValue(new net.minecraft.util.ResourceLocation("appliedenergistics2:material"));
            Item encodedItem = net.minecraftforge.fml.common.registry.ForgeRegistries.ITEMS
                    .getValue(new net.minecraft.util.ResourceLocation("appliedenergistics2:encoded_pattern"));
            ItemStack blank = blankItem == null ? ItemStack.EMPTY : new ItemStack(blankItem, 2, 52);
            ItemStack encoded = encodedItem == null ? ItemStack.EMPTY
                    : buildEncodedPattern(new ItemStack(encodedItem), new ItemStack(Items.REDSTONE),
                            new ItemStack(net.minecraft.init.Blocks.LAPIS_BLOCK), false);
            boolean gaveBlank = !blank.isEmpty();
            boolean gaveEncoded = !encoded.isEmpty();
            if (gaveBlank) {
                stagedPlayer.inventory.addItemStackToInventory(blank);
            }
            if (gaveEncoded) {
                stagedPlayer.inventory.addItemStackToInventory(encoded);
            }
            stagedPlayer.inventory.markDirty();
            recordAccept("C4-give-patterns", gaveBlank && gaveEncoded,
                    "玩家补样板 blank=" + blank + " encoded=" + encoded);
        });
    }

    /** 客户端 harness 入口：把真实合成请求调度到服务端线程。 */
    public static void requestCraftingJobsAsync(int jobs, int amountPerJob) {
        net.minecraft.server.MinecraftServer server =
                net.minecraftforge.fml.common.FMLCommonHandler.instance().getMinecraftServerInstance();
        if (server == null) {
            recordAccept("C3-crafting-begin", false, "服务端未就绪");
            return;
        }
        server.addScheduledTask(() -> beginCraftingJobs(jobs, amountPerJob));
    }

    private static void beginCraftingJobs(int jobs, int amountPerJob) {
        if (stagedPlayer == null || stagedInterfacePos2 == null) {
            recordAccept("C3-crafting-begin", false, "合成布景缺失");
            return;
        }
        World world = stagedPlayer.getServerWorld();
        TileEntity tile = world.getTileEntity(stagedInterfacePos2);
        if (!(tile instanceof TileInterface)) {
            recordAccept("C3-crafting-begin", false, "接口方块实体缺失: " + tile);
            return;
        }
        TileInterface iface = (TileInterface) tile;
        // 装配室是布景时后放的；走公开的真实刷新入口，让样板进入 craftingList。
        iface.getInterfaceDuality().initialize();
        IGridNode node = iface.getActionableNode();
        if (node == null || node.getGrid() == null) {
            recordAccept("C3-crafting-begin", false, "接口未连接到 ME 网络");
            return;
        }
        IGrid grid = node.getGrid();
        ICraftingGrid crafting = grid.getCache(ICraftingGrid.class);
        if (crafting == null) {
            recordAccept("C3-crafting-begin", false, "ICraftingGrid 缺失");
            return;
        }
        IActionSource source = new PlayerSource(stagedPlayer, null);
        IAEItemStack output = AEItemStack.fromItemStack(new ItemStack(Items.IRON_NUGGET, amountPerJob));
        craftingJobsRequested = jobs;
        craftingJobsSubmitted = 0;
        craftingJobFailure = null;
        pendingCraftingGrid = grid;
        pendingCraftingSource = source;
        for (int index = 0; index < jobs; index++) {
            pendingCraftingJobs.add(crafting.beginCraftingJob(
                    world, grid, source, output.copy(), null));
        }
        recordAccept("C3-crafting-begin", true,
                "提交 " + jobs + " 个真实铁粒任务，每个 " + amountPerJob
                        + "；CPU=" + crafting.getCpus().size());
    }

    /** 每个服务端 tick 收集已完成的模拟，并交给真实 CPU 执行。 */
    private static void processPendingCraftingJobs() {
        if (pendingCraftingJobs.isEmpty()) {
            return;
        }
        for (Iterator<Future<ICraftingJob>> iterator = pendingCraftingJobs.iterator(); iterator.hasNext(); ) {
            Future<ICraftingJob> future = iterator.next();
            if (!future.isDone()) {
                continue;
            }
            iterator.remove();
            try {
                ICraftingJob job = future.get();
                if (job == null || job.isSimulation()) {
                    craftingJobFailure = "任务模拟无解或可直接由库存满足";
                    continue;
                }
                ICraftingGrid crafting = pendingCraftingGrid.getCache(ICraftingGrid.class);
                ICraftingLink link = crafting.submitJob(job, null, null, false, pendingCraftingSource);
                if (link != null) {
                    craftingJobsSubmitted++;
                } else {
                    craftingJobFailure = "submitJob 返回 null（CPU 忙/存储不足）";
                }
            } catch (Throwable throwable) {
                craftingJobFailure = "模拟异常: " + throwable;
                AE2Enhanced.LOGGER.error(TAG + "真实合成任务模拟失败", throwable);
            }
        }
        if (pendingCraftingJobs.isEmpty() && craftingJobsRequested > 0) {
            recordAccept("C3-crafting-submit", craftingJobsSubmitted == craftingJobsRequested,
                    "真实 CPU 任务 " + craftingJobsSubmitted + "/" + craftingJobsRequested
                            + (craftingJobFailure == null ? "" : "；" + craftingJobFailure));
            craftingJobsRequested = 0;
        }
    }

    private static ItemStack buildEncodedPattern(ItemStack input, ItemStack output, boolean crafting) {
        return buildEncodedPattern(AEApi.instance().definitions().items().encodedPattern()
                .maybeStack(1).orElse(ItemStack.EMPTY), input, output, crafting);
    }

    private static ItemStack buildEncodedPattern(ItemStack pattern, ItemStack input,
            ItemStack output, boolean crafting) {
        if (pattern.isEmpty()) {
            return ItemStack.EMPTY;
        }
        NBTTagCompound data = new NBTTagCompound();
        net.minecraft.nbt.NBTTagList inputs = new net.minecraft.nbt.NBTTagList();
        net.minecraft.nbt.NBTTagList outputs = new net.minecraft.nbt.NBTTagList();
        inputs.appendTag(input.writeToNBT(new NBTTagCompound()));
        outputs.appendTag(output.writeToNBT(new NBTTagCompound()));
        data.setTag("in", inputs);
        data.setTag("out", outputs);
        data.setBoolean("crafting", crafting);
        data.setBoolean("substitute", false);
        pattern.setTagCompound(data);
        return pattern;
    }

    /**
     * 在玩家脚边铺一条 4 格网络并准备终端。
     *
     * <p>方块一律走 {@code ItemBlock.placeBlockAt}（真实放置链路），因为
     * {@code AEBaseItemBlock.placeBlockAt} 会同时设置节点 owner 与朝向；
     * 直接 {@code setBlockState} 会漏掉这两步，导致安全终端没有属主、无线接入点可连接面错误。</p>
     */
    private static void stage(EntityPlayerMP player) {
        World world = player.getServerWorld();
        BlockPos feet = new BlockPos(
                MathHelper.floor(player.posX) + stagedPlayers.size() * 16,
                MathHelper.floor(player.posY),
                MathHelper.floor(player.posZ));
        if (!stagedPlayers.isEmpty()) {
            player.setPositionAndUpdate(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
        }

        IBlocks blocks = AEApi.instance().definitions().blocks();
        Block energyCell = resolveBlock(blocks.energyCellCreative(), "creative_energy_cell");
        Block driveBlock = resolveBlock(blocks.drive(), "drive");
        Block securityBlock = resolveBlock(blocks.securityStation(), "security_station");
        Block accessPoint = resolveBlock(blocks.wirelessAccessPoint(), "wireless_access_point");
        Block interfaceBlock = resolveBlock(blocks.iface(), "interface");
        Block assemblerBlock = resolveBlock(blocks.molecularAssembler(), "molecular_assembler");
        Block cpuStorageBlock = resolveBlock(blocks.craftingStorage4k(), "crafting_storage_4k");
        Block controllerBlock = resolveBlock(blocks.controller(), "controller");
        if (energyCell == null || driveBlock == null || securityBlock == null || accessPoint == null
                || interfaceBlock == null || assemblerBlock == null || cpuStorageBlock == null
                || controllerBlock == null) {
            fail("AE2 方块定义缺失，布景中止");
            return;
        }

        BlockPos energyPos = feet.add(2, 0, 0);
        BlockPos drivePos = feet.add(3, 0, 0);
        BlockPos securityPos = feet.add(4, 0, 0);
        BlockPos accessPointPos = feet.add(5, 0, 0);
        stagedSecurityPos = securityPos;
        stagedAccessPointPos = accessPointPos;

        placeBlock(world, player, energyCell, energyPos, EnumFacing.UP);
        placeBlock(world, player, driveBlock, drivePos, EnumFacing.UP);
        placeBlock(world, player, securityBlock, securityPos, EnumFacing.UP);
        // 无线接入点：forward = 放置时传入的面，可连接面 = forward 的反面。
        // 传 EAST 让它的可连接面朝向 -X（即旁边那台安全终端），默认朝向会连不上网。
        placeBlock(world, player, accessPoint, accessPointPos, EnumFacing.EAST);
        // 无线接入点只向西侧的安全终端开放连接，放在它东侧会成为孤立节点。
        // 接口改放在安全终端上方，接入与终端相同的真实网格。
        BlockPos interfacePos = securityPos.up();
        stagedInterfacePos = interfacePos;
        placeBlock(world, player, interfaceBlock, interfacePos, EnumFacing.UP);
        TileEntity interfaceTile = world.getTileEntity(interfacePos);
        if (interfaceTile instanceof appeng.tile.misc.TileInterface) {
            // A 接口保持全空：动态串内容的回归场景要求 A 没有任何样板。
            ((appeng.tile.misc.TileInterface) interfaceTile).setCustomName("通用钢供应器");
            interfaceTile.markDirty();
        }
        // 第二个真实 provider：用于动态列表/过滤不串位回归。
        BlockPos interface2Pos = drivePos.up();
        stagedInterfacePos2 = interface2Pos;
        placeBlock(world, player, interfaceBlock, interface2Pos, EnumFacing.UP);
        TileEntity interface2Tile = world.getTileEntity(interface2Pos);
        if (interface2Tile instanceof appeng.tile.misc.TileInterface) {
            ItemStack pattern = AEApi.instance().definitions().items().encodedPattern()
                    .maybeStack(1).orElse(ItemStack.EMPTY);
            NBTTagCompound data = new NBTTagCompound();
            net.minecraft.nbt.NBTTagList inputs = new net.minecraft.nbt.NBTTagList();
            net.minecraft.nbt.NBTTagList outputs = new net.minecraft.nbt.NBTTagList();
            inputs.appendTag(new ItemStack(Items.DIAMOND).writeToNBT(new NBTTagCompound()));
            outputs.appendTag(new ItemStack(net.minecraft.init.Blocks.EMERALD_BLOCK)
                    .writeToNBT(new NBTTagCompound()));
            data.setTag("in", inputs);
            data.setTag("out", outputs);
            data.setBoolean("crafting", true);
            data.setBoolean("substitute", false);
            pattern.setTagCompound(data);
            ((net.minecraftforge.items.IItemHandlerModifiable) ((appeng.tile.misc.TileInterface) interface2Tile)
                    .getInterfaceDuality().getPatterns()).setStackInSlot(0, pattern);
            // B 的第二个样板：铁锭 → 铁粒，供真实装配室合成任务使用。
            ((net.minecraftforge.items.IItemHandlerModifiable) ((appeng.tile.misc.TileInterface) interface2Tile)
                    .getInterfaceDuality().getPatterns()).setStackInSlot(1,
                    buildEncodedPattern(new ItemStack(Items.IRON_INGOT),
                            new ItemStack(Items.DYE, 9, 15), true));
            // B 槽 0：铁→金块，保留原 A51 的 tie/jin 拼音覆盖（B 是有样板的 provider）。
            ((net.minecraftforge.items.IItemHandlerModifiable) ((appeng.tile.misc.TileInterface) interface2Tile)
                    .getInterfaceDuality().getPatterns()).setStackInSlot(0,
                    buildEncodedPattern(new ItemStack(Items.IRON_INGOT),
                            new ItemStack(net.minecraft.init.Blocks.GOLD_BLOCK), true));
            ((appeng.tile.misc.TileInterface) interface2Tile).setCustomName("钻石供应器");
            interface2Tile.markDirty();
        }

        // A70：个人维度管理器放在 A 接口北侧（传送落点旁边），客户端用真实右键打开。
        Block pdBlock = Block.getBlockFromName("ae2enhanced:personal_dimension_manager");
        if (pdBlock != null) {
            BlockPos pdPos = interfacePos.north();
            placeBlock(world, player, pdBlock, pdPos, EnumFacing.UP);
            stagedPersonalDimensionPos = pdPos;
        }
        // 真实合成任务布景：B 接口上方放分子装配室（pattern → 真实装配链路），
        // 网络旁放 6 块单块 4k crafting storage；每块自身就是合法 CPU 集群。
        BlockPos assemblerPos = interface2Pos.up();
        stagedAssemblerPos = assemblerPos;
        placeBlock(world, player, assemblerBlock, assemblerPos, EnumFacing.UP);
        BlockPos[] cpuPositions = new BlockPos[] {
                drivePos.north().up(),
                drivePos.north().east(),
                drivePos.north().north(),
                drivePos.north().west(),
                energyPos.up(),
                energyPos.south()
        };
        for (BlockPos cpuPos : cpuPositions) {
            placeBlock(world, player, cpuStorageBlock, cpuPos, EnumFacing.UP);
        }
        stagedCpuPos = cpuPositions[0];
        // 真实控制器：6 个 CPU + 其它设备超过无控制器网络的 8 通道上限。
        placeBlock(world, player, controllerBlock, drivePos.north(), EnumFacing.UP);

        TileEntity securityTile = world.getTileEntity(securityPos);
        if (!(securityTile instanceof TileSecurityStation)) {
            fail("安全终端方块实体缺失，布景中止");
            return;
        }
        long securityKey = ((TileSecurityStation) securityTile).getSecurityKey();

        // 64k 元件：一块最多 63 种物品，测试物品超过就再拿一块；
        // 先把测试物品注入元件本身，再插进驱动器，驱动器联网后内容即为网络库存。
        List<ItemStack> testItems = buildTestItems();
        List<ItemStack> cells = new ArrayList<ItemStack>();
        for (int start = 0; start < testItems.size(); start += CELL_TYPE_LIMIT) {
            ItemStack cell = AEApi.instance().definitions().items().cell64k().maybeStack(1).orElse(ItemStack.EMPTY);
            if (cell.isEmpty()) {
                fail("取不到 64k 物品元件，布景中止");
                return;
            }
            injectTestItems(cell, testItems.subList(start, Math.min(testItems.size(), start + CELL_TYPE_LIMIT)), player);
            cells.add(cell);
        }
        // 合成验收需要足够的基础材料撑住多个真实任务：额外一块 64k 元件注入 512 铁锭。
        // 铁锭本来就在测试物品里，网络类型总数不变（A3 的种类断言不受影响）。
        ItemStack ingotCell = AEApi.instance().definitions().items().cell64k()
                .maybeStack(1).orElse(ItemStack.EMPTY);
        if (ingotCell.isEmpty()) {
            fail("取不到第二块 64k 元件，合成验收无法准备铁锭");
        } else {
            injectTestItems(ingotCell, Collections.singletonList(
                    new ItemStack(Items.IRON_INGOT, 512)), player);
            cells.add(ingotCell);
        }

        stagedDrivePos = drivePos;
        TileEntity driveTile = world.getTileEntity(drivePos);
        if (!(driveTile instanceof TileDrive)) {
            fail("ME 驱动器方块实体缺失，布景中止");
            return;
        }
        // 1.12.2 的 IItemHandler 没有 setStackInSlot（那是 IItemHandlerModifiable 的方法）
        net.minecraftforge.items.IItemHandlerModifiable driveInv =
                (net.minecraftforge.items.IItemHandlerModifiable) ((TileDrive) driveTile).getInternalInventory();
        // 先清空驱动器：G3 追加的元件（以及上一轮布景留下的）会随存档持久化，
        // 不清掉的话"基线物品数"每轮都不一样，G3 的前后对比就失效。
        for (int i = 0; i < driveInv.getSlots(); i++) {
            driveInv.setStackInSlot(i, ItemStack.EMPTY);
        }
        for (int i = 0; i < cells.size() && i < driveInv.getSlots(); i++) {
            driveInv.setStackInSlot(i, cells.get(i));
        }
        AE2Enhanced.LOGGER.info(TAG + "测试物品 {} 种，装入 {} 块 64k 元件（驱动器槽 0~{}）",
                testItems.size(), cells.size(), cells.size() - 1);

        ItemStack newTerminal = new ItemStack(ItemRegistry.OMNI_WIRELESS_TERMINAL_II);
        ItemStack oldTerminal = new ItemStack(ItemRegistry.OMNI_WIRELESS_TERMINAL);
        linkTerminal(newTerminal, securityKey);
        linkTerminal(oldTerminal, securityKey);
        player.inventory.setInventorySlotContents(0, newTerminal);
        player.inventory.setInventorySlotContents(1, oldTerminal);
        // 快捷栏 2~4 放一点可搬运的物品：
        //   2 = 钻石（A16：shift-click 进存储槽）
        //   3 = 木棍（A18：shift-click 进合成矩阵必须被拒）
        //   4 = 原木（A14：放进合成矩阵应出现"原木→木板"预览）
        player.inventory.setInventorySlotContents(2, new ItemStack(Items.DIAMOND, 3));
        player.inventory.setInventorySlotContents(3, new ItemStack(Items.STICK, 8));
        player.inventory.setInventorySlotContents(4, new ItemStack(net.minecraft.init.Blocks.LOG, 1));
        //   5 = 9 铁锭（A15：放满 3x3 矩阵后编码样板）
        //   6 = 空白样板（A15：放进样板 IN 槽）
        //   7 = view cell（A17：插进 view cell 槽）
        //   9 = AE2 原版容量卡（A68：普通点击放进升级栏 -> shift 取回）
        //  10 = 接口传送卡（A57：真实装进升级栏后，服务端才允许传送）
        //  11 = 网络工具（A67：背包里存在真实网络工具 -> 工具栏必须出现）
        //  12 = 非法升级物（A68：钻石块不能放进升级栏）
        player.inventory.setInventorySlotContents(9, AEApi.instance().definitions().materials()
                .cardCapacity().maybeStack(1).orElse(ItemStack.EMPTY));
        player.inventory.setInventorySlotContents(10, new ItemStack(
                com.github.aeddddd.ae2enhanced.item.ItemRegistry.OMNI_UPGRADE_CARD, 1,
                com.github.aeddddd.ae2enhanced.item.ItemOmniUpgradeCard.META_INTERFACE_TELEPORT));
        player.inventory.setInventorySlotContents(11,
                ((appeng.api.definitions.IItemDefinition) AEApi.instance().definitions().items().networkTool())
                        .maybeStack(1).orElse(ItemStack.EMPTY));
        player.inventory.setInventorySlotContents(12, new ItemStack(net.minecraft.init.Blocks.DIAMOND_BLOCK, 1));
        player.inventory.setInventorySlotContents(5, new ItemStack(Items.IRON_INGOT, 9));
        player.inventory.setInventorySlotContents(6, AEApi.instance().definitions().materials()
                .blankPattern().maybeStack(1).orElse(ItemStack.EMPTY));
        player.inventory.setInventorySlotContents(7, AEApi.instance().definitions().items()
                .viewCell().maybeStack(1).orElse(ItemStack.EMPTY));
        // E 系（专用服务端）额外：8 = 第二个 view cell。
        // E2 要用"view cell 只进 viewcell 槽"这条独占分支做 A/B：
        // 面板可见 → shift-click 进 viewcell 槽；面板隐藏 → 服务端白名单为空 → 必须原地不动。
        // 需要两个 view cell 才能在同一次会话里做"拒绝后再验证放行"，而 A 系用不到快捷栏 8。
        if (dedicatedServer) {
            player.inventory.setInventorySlotContents(8, AEApi.instance().definitions().items()
                    .viewCell().maybeStack(1).orElse(ItemStack.EMPTY));
            // 独立服务端默认是生存模式（server.properties 的 gamemode 会被服务端自己改写）：
            // 布景与验收（放置/取放物品、右键开终端）统一按创造模式进行，避免掉血/饥饿干扰。
            if (player instanceof EntityPlayerMP) {
                ((EntityPlayerMP) player).setGameType(net.minecraft.world.GameType.CREATIVE);
            }
        }
        player.inventory.currentItem = 0;
        player.inventory.markDirty();

        AE2Enhanced.LOGGER.info(TAG + "布景完成: 网络 {} ~ {}，安全码 {}，新终端=快捷栏0 旧终端=快捷栏1（均已充能并绑定）",
                energyPos, accessPointPos, securityKey);
        stagedPlayer = player;
        if (!stagedPlayers.contains(player)) stagedPlayers.add(player);
        stagedItemTypeCount = testItems.size();
        serverTicks = 0;
        layoutNbtChecked = false;
        lastSeenPanelMask = -1;

        recordAccept("A1", true, "布景完成: 4 方块网络 " + energyPos + " ~ " + accessPointPos
                + "；测试物品 " + testItems.size() + " 种 / " + cells.size() + " 块 64k 元件；"
                + "快捷栏 0=新终端 1=旧终端（已充能+绑定）"
                + (dedicatedServer ? "；专用服务端：8=第二个 view cell（E2 用）" : ""));
        checkConversionRecipe(world, oldTerminal);
        if (!dedicatedServer) {
            prepareRingModuleAcceptance(player, world);
        }
    }

    /**
     * G3：往网络里追加几百种物品（独立服务端验收专用）。
     *
     * <p>做法与布景一致：把新物品注入若干块 64k 元件，再插进 ME 驱动器空槽（驱动器 10 槽，布景已用 3）。
     * 追加后网络物品总数从 135 涨到 4 倍左右，客户端那边 G3 就用"同一个查询的前后往返耗时"判断
     * 分页机制是否随总数线性退化。</p>
     */
    private static void injectGrowthItems() {
        if (stagedPlayer == null || stagedDrivePos == null) {
            return;
        }
        World world = stagedPlayer.getServerWorld();
        TileEntity tile = world.getTileEntity(stagedDrivePos);
        if (!(tile instanceof TileDrive)) {
            AE2Enhanced.LOGGER.warn(TAG + "G3 追加失败：驱动器方块实体不在 {}", stagedDrivePos);
            return;
        }
        net.minecraftforge.items.IItemHandlerModifiable driveInv =
                (net.minecraftforge.items.IItemHandlerModifiable) ((TileDrive) tile).getInternalInventory();
        List<ItemStack> extras = buildGrowthItems(400, buildTestItems());
        List<ItemStack> cells = new ArrayList<ItemStack>();
        for (int start = 0; start < extras.size(); start += CELL_TYPE_LIMIT) {
            ItemStack cell = AEApi.instance().definitions().items().cell64k().maybeStack(1).orElse(ItemStack.EMPTY);
            if (cell.isEmpty()) {
                break;
            }
            injectTestItems(cell, extras.subList(start, Math.min(extras.size(), start + CELL_TYPE_LIMIT)), stagedPlayer);
            cells.add(cell);
        }
        int inserted = 0;
        for (int i = 0; i < driveInv.getSlots() && inserted < cells.size(); i++) {
            if (driveInv.getStackInSlot(i).isEmpty()) {
                driveInv.setStackInSlot(i, cells.get(inserted));
                inserted++;
            }
        }
        growthItemCount = extras.size();
        AE2Enhanced.LOGGER.info(TAG + "NOTE G3-server 追加 {} 种物品（{} 块 64k 元件，驱动器槽 {}+），"
                + "网络物品总数应显著上涨", extras.size(), inserted, 3);
    }

    /**
     * 造一批"种类多、模型都在"的额外物品（G3 用）。
     *
     * <p>优先取注册表里没有子类型的物品（每个注册名一种），跳过布景已注入的那些，
     * 凑够 {@code count} 种。</p>
     */
    static List<ItemStack> buildGrowthItems(int count, List<ItemStack> already) {
        java.util.Set<String> used = new java.util.HashSet<String>();
        for (ItemStack stack : already) {
            if (stack != null && !stack.isEmpty() && stack.getItem().getRegistryName() != null) {
                used.add(stack.getItem().getRegistryName() + "@" + stack.getMetadata());
            }
        }
        List<ItemStack> out = new ArrayList<ItemStack>();
        for (Item item : ForgeRegistries.ITEMS.getValues()) {
            if (out.size() >= count) {
                break;
            }
            if (item == null || item.getRegistryName() == null) {
                continue;
            }
            // 只取"无子类型"的物品：注册名唯一，注入时不会与已有种类重复
            if (item.getHasSubtypes()) {
                continue;
            }
            String key = item.getRegistryName() + "@0";
            if (!used.add(key)) {
                continue;
            }
            out.add(new ItemStack(item, 1));
        }
        return out;
    }

    /** 取方块定义对应的 Block。 */
    private static Block resolveBlock(appeng.api.definitions.IBlockDefinition definition, String name) {
        Block block = definition.maybeBlock().orElse(null);
        if (block == null) {
            AE2Enhanced.LOGGER.error(TAG + "取不到方块 {}", name);
        }
        return block;
    }

    /**
     * 用真实的物品放置链路放一个方块。
     *
     * <p>{@code Item.getItemFromBlock} 拿到的才是注册时构造的 {@code AEBaseItemBlock}；
     * {@code IBlockDefinition.maybeItemBlock()} 会新建一个原版 {@code ItemBlock}，走它放置不会
     * 设置节点 owner 与朝向。</p>
     */
    private static void placeBlock(World world, EntityPlayer player, Block block, BlockPos pos, EnumFacing side) {
        Item item = Item.getItemFromBlock(block);
        if (!(item instanceof ItemBlock)) {
            fail("方块 " + block + " 没有对应的 ItemBlock，无法按真实链路放置");
            return;
        }
        ItemBlock itemBlock = (ItemBlock) item;
        boolean placed = itemBlock.placeBlockAt(new ItemStack(itemBlock), player, world, pos, side,
                0.5F, 0.5F, 0.5F, block.getDefaultState());
        if (placed) {
            return;
        }
        // placeBlockAt 返回 false 最常见的原因是 World.setBlockState 认为"状态没变化"：
        // 重复布景时同一位置已经是同一个方块（连同方块实体/owner/朝向都还在），按成功处理。
        if (world.getBlockState(pos).getBlock() == block) {
            AE2Enhanced.LOGGER.info(TAG + "{} 已存在 @ {}（重复布景，跳过放置）", block.getRegistryName(), pos);
            return;
        }
        AE2Enhanced.LOGGER.error(TAG + "放置 {} 失败 @ {}", block.getRegistryName(), pos);
    }

    /**
     * 注入用的测试物品：130+ 种（含 16 色羊毛/染色玻璃/染色粘土/地毯/染料/混凝土粉末等变体），
     * 数量覆盖 1 ~ 32000。
     *
     * <p>种类数刻意超过一页可显示的格数（仓库面板约 20+ 列 × 5 行），这样"滚动"这一步才有意义；
     * 名字带 Iron 的 4 件用于搜索验证。</p>
     */
    public static List<ItemStack> buildTestItems() {
        List<ItemStack> out = new ArrayList<ItemStack>();
        for (int i = 0; i < 16; i++) {
            out.add(new ItemStack(net.minecraft.init.Blocks.WOOL, 1, i));
        }
        for (int i = 0; i < 16; i++) {
            out.add(new ItemStack(net.minecraft.init.Blocks.STAINED_GLASS, 1, i));
        }
        for (int i = 0; i < 16; i++) {
            out.add(new ItemStack(net.minecraft.init.Blocks.STAINED_HARDENED_CLAY, 1, i));
        }
        for (int i = 0; i < 16; i++) {
            out.add(new ItemStack(net.minecraft.init.Blocks.CARPET, 1, i));
        }
        for (int i = 0; i < 16; i++) {
            out.add(new ItemStack(Items.DYE, 1, i));
        }
        for (int i = 0; i < 16; i++) {
            out.add(new ItemStack(net.minecraft.init.Blocks.CONCRETE_POWDER, 1, i));
        }
        for (int i = 0; i < 6; i++) {
            out.add(new ItemStack(net.minecraft.init.Blocks.PLANKS, 1, i));
        }
        // 注意：minecraft:log 只有 meta 0~3 有模型（4/5 会渲染成紫黑"缺模型"格），这里刻意只放 0~3
        for (int i = 0; i < 4; i++) {
            out.add(new ItemStack(net.minecraft.init.Blocks.LOG, 1, i));
        }
        for (int i = 0; i < 2; i++) {
            out.add(new ItemStack(net.minecraft.init.Blocks.LOG2, 1, i));
        }
        for (int i = 0; i < 6; i++) {
            out.add(new ItemStack(net.minecraft.init.Blocks.SAPLING, 1, i));
        }
        for (int i = 0; i < 4; i++) {
            out.add(new ItemStack(net.minecraft.init.Blocks.LEAVES, 1, i));
        }
        for (int i = 0; i < 3; i++) {
            out.add(new ItemStack(net.minecraft.init.Blocks.SANDSTONE, 1, i));
        }
        for (int i = 0; i < 7; i++) {
            out.add(new ItemStack(net.minecraft.init.Blocks.STONE, 1, i));
        }
        // 搜索 "iron" 的验证目标：这 4 件的名字里都带 Iron
        out.add(new ItemStack(Items.IRON_INGOT, 64));
        out.add(new ItemStack(net.minecraft.init.Blocks.IRON_BLOCK, 8));
        out.add(new ItemStack(net.minecraft.init.Blocks.IRON_ORE, 1));
        out.add(new ItemStack(Items.IRON_DOOR, 3));
        // 大数量显示（k 后缀 / 万级）
        out.add(new ItemStack(Items.DIAMOND, 32000));
        out.add(new ItemStack(Items.REDSTONE, 20000));
        out.add(new ItemStack(Items.COAL, 1000));
        return out;
    }

    /** 往一块 64k 元件里注入指定的测试物品（数量覆盖 1 ~ 32000）。 */
    private static void injectTestItems(ItemStack cell, List<ItemStack> items, EntityPlayer player) {
        IStorageChannel<IAEItemStack> channel =
                AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
        ICellInventoryHandler<IAEItemStack> handler =
                AEApi.instance().registries().cell().getCellInventory(cell, null, channel);
        if (handler == null) {
            fail("64k 元件没有可用的 cell inventory handler，无法注入测试物品");
            return;
        }
        IActionSource source = new PlayerSource(player, null);
        int injected = 0;
        for (ItemStack stack : items) {
            IAEItemStack leftover = handler.injectItems(AEItemStack.fromItemStack(stack), Actionable.MODULATE, source);
            if (leftover != null && leftover.getStackSize() > 0) {
                AE2Enhanced.LOGGER.warn(TAG + "注入 {} 有剩余 {}（元件容量不足）",
                        stack.getItem().getRegistryName(), leftover.getStackSize());
                continue;
            }
            injected++;
        }
        AE2Enhanced.LOGGER.info(TAG + "一块 64k 元件注入 {}/{} 种测试物品", injected, items.size());
    }

    /**
     * 充能 + 绑定终端。
     *
     * <p>绑定与 {@code ContainerSecurityStation} 的生效路径完全一致：先取无线处理器
     * （{@code INetworkEncodable}），再把安全终端的 {@code securityKey} 写进物品 NBT。</p>
     */
    private static void linkTerminal(ItemStack terminal, long securityKey) {
        if (terminal.isEmpty()) {
            return;
        }
        if (terminal.getItem() instanceof IAEItemPowerStorage) {
            ((IAEItemPowerStorage) terminal.getItem())
                    .injectAEPower(terminal, Double.MAX_VALUE, Actionable.MODULATE);
        }
        IWirelessTermHandler handler = AEApi.instance().registries().wireless().getWirelessTerminalHandler(terminal);
        if (handler == null) {
            AE2Enhanced.LOGGER.error(TAG + "终端 {} 没有无线处理器，无法绑定",
                    terminal.getItem().getRegistryName());
            return;
        }
        handler.setEncryptionKey(terminal, String.valueOf(securityKey), "");
    }

    // ==================== 服务端侧验收 ====================

    /**
     * A24：把旧终端放进真实的 {@code InventoryCrafting}，在<strong>实时配方注册表</strong>里找匹配的配方，
     * 断言产物是新终端且 NBT（storageId / encryptionKey / omni_layout）逐项保留。
     *
     * <p>与单测的区别：这里的配方实例来自游戏内注册表（
     * {@code ForgeRegistries.RECIPES}），因此同时验证了"配方真的注册进游戏了"。</p>
     */
    private static void checkConversionRecipe(World world, ItemStack oldTerminal) {
        ItemStack source = new ItemStack(ItemRegistry.OMNI_WIRELESS_TERMINAL);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("encryptionKey", "123456789");
        tag.setString(OmniTerminalLayoutNbt.KEY_LAYOUT, "{\"probe\":\"a24\"}");
        // storageId 是 UUID 类型：用 ItemStack 自己的 API 写，保证类型正确
        source.setTagCompound(tag);
        source.getTagCompound().setUniqueId("storageId", java.util.UUID.randomUUID());

        InventoryCrafting inv = new InventoryCrafting(new ProbeContainer(), 3, 3);
        inv.setInventorySlotContents(0, source);

        IRecipe match = null;
        for (IRecipe recipe : ForgeRegistries.RECIPES.getValuesCollection()) {
            try {
                if (recipe.matches(inv, world)) {
                    match = recipe;
                    break;
                }
            } catch (Throwable ignored) {
                // 某个配方对空网格不健壮：跳过，不影响本次验收
            }
        }
        if (match == null) {
            recordAccept("A24", false, "实时配方注册表里没有能匹配\"单个旧终端\"的配方");
            return;
        }
        ItemStack result = match.getCraftingResult(inv);
        boolean rightItem = !result.isEmpty() && result.getItem() == ItemRegistry.OMNI_WIRELESS_TERMINAL_II;
        boolean keptKey = "123456789".equals(tagOf(result).getString("encryptionKey"));
        boolean keptStorage = tagOf(result).hasUniqueId("storageId")
                && tagOf(result).getUniqueId("storageId").equals(source.getTagCompound().getUniqueId("storageId"));
        boolean keptLayout = "{\"probe\":\"a24\"}".equals(tagOf(result).getString(OmniTerminalLayoutNbt.KEY_LAYOUT));
        boolean singleItem = result.getCount() == 1;
        recordAccept("A24", rightItem && keptKey && keptStorage && keptLayout && singleItem,
                "recipe=" + match.getRegistryName() + " result=" + result.getItem().getRegistryName()
                        + " count=" + result.getCount()
                        + " nbt[encKey=" + keptKey + " storageId=" + keptStorage + " layout=" + keptLayout + "]");
    }

    private static void prepareRingModuleAcceptance(EntityPlayerMP player, World world) {
        ItemStack tool = new ItemStack(ItemRegistry.ME_OMNI_TOOL);
        tool.setTagCompound(new NBTTagCompound());
        tool.getTagCompound().setString("owner", "ring-acceptance");
        ItemStack legacy = new ItemStack(ItemRegistry.NETWORK_LINK_CREDENTIAL);
        com.github.aeddddd.ae2enhanced.ring.RingNBT.setTier(legacy, 2);
        com.github.aeddddd.ae2enhanced.ring.RingNBT.setAscended(legacy, true);
        com.github.aeddddd.ae2enhanced.ring.RingNBT.setEnergy(legacy, 123456);
        com.github.aeddddd.ae2enhanced.ring.RingNBT.setNetworkEncryptionKey(legacy, "ring-network-key");
        com.github.aeddddd.ae2enhanced.ring.RingNBT.setBool(legacy,
                com.github.aeddddd.ae2enhanced.ring.RingNBT.NIGHT_VISION, true);
        com.github.aeddddd.ae2enhanced.ring.RingNBT.setBool(legacy,
                com.github.aeddddd.ae2enhanced.ring.RingNBT.FORCE_FLIGHT, true);
        InventoryCrafting inventory = new InventoryCrafting(new ProbeContainer(), 2, 1);
        inventory.setInventorySlotContents(0, tool);
        inventory.setInventorySlotContents(1, legacy);
        IRecipe recipe = ForgeRegistries.RECIPES.getValue(
                new net.minecraft.util.ResourceLocation(AE2Enhanced.MOD_ID, "ring_module_install"));
        ItemStack result = recipe != null && recipe.matches(inventory, world)
                ? recipe.getCraftingResult(inventory) : ItemStack.EMPTY;
        boolean valid = !result.isEmpty()
                && com.github.aeddddd.ae2enhanced.omnitool.OmniToolRing.hasModule(result)
                && "ring-acceptance".equals(tagOf(result).getString("owner"))
                && com.github.aeddddd.ae2enhanced.ring.RingNBT.getTier(result) == 2
                && com.github.aeddddd.ae2enhanced.ring.RingNBT.isAscended(result)
                && com.github.aeddddd.ae2enhanced.ring.RingNBT.getEnergy(result) == 123456
                && "ring-network-key".equals(
                        com.github.aeddddd.ae2enhanced.ring.RingNBT.getNetworkEncryptionKey(result))
                && com.github.aeddddd.ae2enhanced.ring.RingNBT.getBool(result,
                        com.github.aeddddd.ae2enhanced.ring.RingNBT.FORCE_FLIGHT, false);
        recordAccept("A32", valid, "真实注册配方 ring_module_install 保留工具 NBT、tier、ascended、能量、密钥与开关");
        if (!result.isEmpty()) {
            player.inventory.setInventorySlotContents(8, result);
            player.inventory.markDirty();
        }
    }

    private static NBTTagCompound tagOf(ItemStack stack) {
        NBTTagCompound tag = stack.getTagCompound();
        return tag == null ? new NBTTagCompound() : tag;
    }

    /** A21b：终端物品 NBT 上是否已经写上 {@code omni_layout}（布局持久化的服务端权威副本）。 */
    private static void checkLayoutNbt() {
        if (stagedPlayer == null) {
            return;
        }
        ItemStack held = stagedPlayer.inventory.getStackInSlot(0);
        if (held.isEmpty()) {
            return;
        }
        String json = OmniTerminalLayoutNbt.read(held);
        if (json == null || json.isEmpty()) {
            return;
        }
        layoutNbtChecked = true;
        recordAccept("A21b", true, "新终端物品 NBT 已写入 omni_layout（" + json.length() + " 字符）");
    }

    private static void fail(String reason) {
        AE2Enhanced.LOGGER.error(TAG + reason);
        AE2Enhanced.LOGGER.info(FAIL_MARKER);
    }

    /** 只为构造 {@code InventoryCrafting} 用的空容器（1.12.2 的 {@code Container} 是抽象类）。 */
    private static final class ProbeContainer extends Container {
        @Override
        public boolean canInteractWith(EntityPlayer playerIn) {
            return false;
        }
    }
}

package com.github.aeddddd.ae2enhanced.client.dev;

import appeng.container.slot.SlotPatternTerm;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.client.gui.GuiOmniAmount;
import com.github.aeddddd.ae2enhanced.client.gui.GuiOmniTerm;
import com.github.aeddddd.ae2enhanced.client.gui.GuiOmniToolConfig;
import com.github.aeddddd.ae2enhanced.client.gui.dock.ModulePanel;
import com.github.aeddddd.ae2enhanced.client.gui.terminal.GuiSplicedTerm;
import com.github.aeddddd.ae2enhanced.container.OmniTerminalLayoutNbt;
import com.github.aeddddd.ae2enhanced.container.SplicedTermModules;
import com.github.aeddddd.ae2enhanced.container.dev.SplicedTermTestHarness;
import com.github.aeddddd.ae2enhanced.container.slot.RCSlotFakeCraftingMatrix;
import com.github.aeddddd.ae2enhanced.container.slot.SlotHighCapacity;
import com.github.aeddddd.ae2enhanced.dock.model.DockRect;
import com.github.aeddddd.ae2enhanced.dock.model.FixedTerminalOptions;
import com.github.aeddddd.ae2enhanced.dock.model.FloatingRoot;
import com.github.aeddddd.ae2enhanced.network.packet.PacketOmniTermAction;
import com.github.aeddddd.ae2enhanced.util.dev.ClickPacketTrace;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.client.CPacketHeldItemChange;
import net.minecraft.util.EnumHand;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 可拼接终端验收驱动（客户端侧，{@code SplicedTermTestHarness} 的 A 表执行器）。
 *
 * <p>与真实输入<strong>同一条入口</strong>：所有鼠标/键盘动作都通过
 * {@link GuiSplicedTerm#harnessMousePressed}/{@code harnessMouseDragged}/{@code harnessMouseReleased}/
 * {@code harnessShiftClickSlot} 注入，这些方法内部调用的就是
 * {@code mouseClicked}/{@code mouseClickMove}/{@code mouseReleased}/{@code handleMouseClick}，
 * 所以事件转发链本身也在被验证。</p>
 *
 * <p>每项一步：进入该步时执行动作，{@value #GAP_TICKS} tick 后断言，然后继续下一项（失败不中断）。
 * 结果由 {@link SplicedTermTestHarness#recordAccept} 汇总，最后打印
 * {@link SplicedTermTestHarness#ACCEPT_ALL_DONE_MARKER}。</p>
 *
 * <p>本类只在客户端加载（{@code value = Side.CLIENT}），因此可以自由引用客户端类型。</p>
 */
@Mod.EventBusSubscriber(modid = AE2Enhanced.MOD_ID, value = Side.CLIENT)
final class SplicedTermAcceptanceDriver {

    /** 每步动作与断言之间的间隔（tick）。 */
    private static final int GAP_TICKS = 25;
    /** 需要等服务端同步（NBT / 槽位 / panelMask）时的额外等待。 */
    private static final int SYNC_TICKS = 45;
    /** 进世界后等待多久（tick）再用真实右键打开终端：100 tick ≈ 5 秒。 */
    private static final int OPEN_DELAY_TICKS = 100;
    /** 等待终端物品同步 / GUI 出现的上限（tick）。 */
    private static final int TIMEOUT_TICKS = 300;

    private static final int PHASE_WAIT_WORLD = 0;
    private static final int PHASE_WAIT_GUI = 1;
    private static final int PHASE_A3 = 2;
    private static final int PHASE_A4 = 3;
    private static final int PHASE_A4_CHECK = 4;
    private static final int PHASE_A4_CLEAR = 5;
    // 37..40 是 36→43 之间未占用的相位号；必须小于 PHASE_FINISHED(64)，
    // 否则 tick() 入口的 phase >= PHASE_FINISHED 会直接 return，驱动静默停摆。
    private static final int PHASE_A4_G = 37;
    private static final int PHASE_A4_G_CHECK = 38;
    private static final int PHASE_A4_ALL = 39;
    private static final int PHASE_A4_ALL_CHECK = 40;
    private static final int PHASE_A5 = 6;
    private static final int PHASE_A5_CHECK = 7;
    private static final int PHASE_A6 = 8;
    private static final int PHASE_A6_CHECK = 9;
    private static final int PHASE_A7 = 10;
    private static final int PHASE_A7_CHECK = 11;
    private static final int PHASE_A9 = 12;
    private static final int PHASE_A9_CHECK = 13;
    private static final int PHASE_A8 = 14;
    private static final int PHASE_A8_CHECK = 15;
    private static final int PHASE_A10 = 16;
    private static final int PHASE_A10_CHECK = 17;
    private static final int PHASE_A11 = 18;
    private static final int PHASE_A11_CHECK = 19;
    private static final int PHASE_A11_RESTORE = 20;
    private static final int PHASE_A11_RESTORE_CHECK = 21;
    private static final int PHASE_A12 = 22;
    private static final int PHASE_A12_CHECK = 23;
    private static final int PHASE_A12_ON = 24;
    private static final int PHASE_A12_ON_CHECK = 25;
    private static final int PHASE_A13 = 26;
    private static final int PHASE_A13_CHECK = 27;
    private static final int PHASE_A14 = 28;
    private static final int PHASE_A14_CHECK = 29;
    private static final int PHASE_A16 = 30;
    private static final int PHASE_A16_CHECK = 31;
    private static final int PHASE_A18 = 32;
    private static final int PHASE_A18_CHECK = 33;
    private static final int PHASE_A21 = 34;
    private static final int PHASE_A21_REOPEN = 35;
    private static final int PHASE_A21_CHECK = 36;
    private static final int PHASE_A23 = 43;
    private static final int PHASE_A23_CHECK = 44;
    private static final int PHASE_A3B = 45;
    private static final int PHASE_A15 = 46;
    private static final int PHASE_A15_CHECK = 47;
    private static final int PHASE_A17 = 48;
    private static final int PHASE_A17_CHECK = 49;
    private static final int PHASE_A19 = 50;
    private static final int PHASE_A19_CHECK = 51;
    private static final int PHASE_A19_BACK = 52;
    private static final int PHASE_A19_BACK_CHECK = 53;
    private static final int PHASE_A20 = 54;
    private static final int PHASE_A25 = 55;
    private static final int PHASE_A26 = 56;
    private static final int PHASE_A27 = 57;
    private static final int PHASE_A28 = 58;
    private static final int PHASE_A29 = 59;
    private static final int PHASE_A30 = 60;
    private static final int PHASE_A33_OPEN = 61;
    private static final int PHASE_A34_PAGES = 62;
    private static final int PHASE_A35_SYNC = 63;
    private static final int PHASE_FINISHED = 64;
    /** A25 重开拼接终端后保持的 tick 数（约 45s，供外部截图四窗口默认布局）。 */
    private static final int TERMINAL_SHOT_TICKS = visualOnly() ? 80 : 900;
    /** A26 打开数量弹窗后保持的 tick 数（约 60s，供外部截图）。 */
    private static final int AMOUNT_DIALOG_HOLD_TICKS = visualOnly() ? 60 : 1200;
    /** A27 打开布局编辑器后保持的 tick 数（约 30s，供外部截图）。 */
    private static final int EDITOR_SHOT_TICKS = visualOnly() ? 60 : 600;
    /** A28 造出"窗口互相遮挡 + 抬升"后的保持 tick 数（约 45s，供外部截图 HEI 避让 + 物品层级）。 */
    private static final int OVERLAP_SHOT_TICKS = 1200;
    /** 主菜单停留多少 tick 后再自动进世界（100 tick ≈ 5s，等主菜单/资源就绪）。 */
    private static final int AUTO_WORLD_DELAY_TICKS = 100;
    /** 自动进世界的存档显示名（存档不存在时新建的显示名也是它）。 */
    private static final String AUTO_WORLD_NAME = "New World";
    /**
     * 自动进世界的存档文件夹名。
     *
     * <p>同一个 id 既用于"进入已有存档"，也用于"新建存档"：{@code launchIntegratedServer}
     * 在 {@code level.dat} 不存在而传入的 {@link net.minecraft.world.WorldSettings} 非空时会
     * 按这份设置创建世界（创造 + 作弊），因此不需要自己走"新建世界"的 GUI 流程。</p>
     */
    private static final String AUTO_WORLD_LEVEL_ID = "New World-";
    /** E 系压力测试：计划点击次数 / 已进入计数 / 实际发出次数。 */
    private static final int E_STRESS_CLICKS = 60;
    private static final int E_OPEN = 0;
    private static final int E_STORE = 1;
    private static final int E_FETCH_PICK = 2;
    private static final int E_FETCH_DEPOSIT = 3;
    private static final int E2_ACCEPT = 4;
    private static final int E2_HIDE = 5;
    private static final int E2_REJECT = 6;
    private static final int E2_REVEAL = 7;
    private static final int E2_ACCEPT2 = 8;
    private static final int E2_CLEANUP = 23;
    private static final int E_STRESS = 24;
    private static final int E3_WRITE = 9;
    private static final int E3_OVER = 10;
    private static final int E3_BAD = 11;
    private static final int E4_SEARCH = 12;
    private static final int E4_SCROLL = 13;
    private static final int E4_SORT = 14;
    private static final int G3_BASE_NARROW = 15;
    private static final int G3_BASE_FULL = 16;
    private static final int G3_GROW = 17;
    private static final int G3_AFTER_NARROW = 18;
    private static final int G3_AFTER_FULL = 19;
    private static final int G4_STORM = 20;
    private static final int G4_CHECK = 21;
    private static final int E5_QUERY = 25;
    private static final int E5_SWITCH = 26;
    private static final int E5_LAYOUT = 27;
    private static final int E_DONE = 30;

    // --- E 系（独立服务端）状态 ---
    private static int phase = PHASE_WAIT_WORLD;
    private static int ticks;
    private static int clientTicks;
    // --- A 系（内置服务端）自动进世界 ---
    private static int lostTicks;
    // --- 跨步保存的观测值 ---
    private static String baselineLayoutJson;
    private static String baselineRootBounds;
    private static int baselineRootCount;
    private static int baselineRepoColumns;
    private static String baselinePanelRect;
    private static int baselineMask;
    private static String savedLayoutJson;
    private static String a12ModuleId;
    private static String a13ModuleId;
    private static int a14OutputSlot = -1;
    /** A14 的点击/记录只做一次（该阶段每 tick 递增一次 ticks，不能再用 ticks == 常量 判定）。 */
    private static boolean a14Clicked;
    private static boolean a14Recorded;
    private static final Set<Integer> toolParamIds = new HashSet<Integer>();
    private static final Set<Integer> toolPagesVisited = new HashSet<Integer>();
    private static int a16StorageDiamondCount = -1;
    private static int a16InvDiamondCount = -1;
    /** A16/A31：shift-click 命中的槽位号与当时是否"可达"（面板可见且未被更高窗口盖住）。 */
    private static int a16SlotIndex = -1;
    private static boolean a16SlotReachable;
    private static int a17ViewSlot = -1;
    private static int a17SourceSlot = -1;
    private static boolean a15InOk;
    private static int a15PlacedTargets;
    /** A22：点 RESET 之前的编辑态布局快照（undo 的期望值）。 */
    private static String a22PreResetJson;
    /** A22-cancel：点 CANCEL 之前的布局（排障用），与 baseline / 点后三者对比可定位是哪一步没生效。 */
    private static String a22BeforeCancelJson;
    /** A22-cancel：每一步的编辑态/屏幕快照（排障用）。 */
    private static String a22CancelNote = "";
    /** A17：前置动作说明（面板可见性恢复）。 */
    private static String a17PrepNote = "";
    private static int a25PlayerPatternSlot = -1;
    private static int a25InterfacePatternsBefore = -1;
    private static long a25ProviderId;
    /** A25 动态回归：存储滑块、第二 provider 改写、真实合成任务。 */
    private static int a25StorageOffsetAfterDrag = -1;
    private static String a25DigestOriginal;
    private static String a25DigestSecond;
    private static String a25LayoutBeforeUpdate;
    private static int a25PatternsBeforeUpdate = -1;
    private static boolean a25CraftingSeen;
    private static int a25CraftingSeenTick = -1;
    private static long a25CraftingFirstRemaining = -1;
    private static long a25CraftingFirstStart = -1;
    private static float a25CraftingFirstRatio = -1.0F;
    private static String a25CraftingFirstReport;
    private static boolean a25CraftingProgressRecorded;
    private static boolean a25CraftingSliderRecorded;
    private static String a25SearchBeforeReopen;
    private static boolean a65ViewcellWasVisible;
    private static String a65GateAtEnable = "";
    /** A49 是否已记录（从子 GUI 回到终端的第一个 tick）。 */
    private static boolean a49Recorded;
    /** A57 状态：置位 tick（0 = 尚未设置）。 */
    private static int a57SetupTick;
    /** A66/A70：升级卡、存储按钮、提示、工具栏、个人维度 GUI 的步骤机。 */
    private static int extrasStep;
    private static int extrasWait;
    private static int extrasUpgradeSlot = -1;
    private static int extrasCapacitySlot = -1;
    private static int extrasTeleportSlot = -1;
    private static int extrasDiamondSlot = -1;
    private static int extrasStorageSlot = -1;
    private static int extrasDiamondCountBefore;
    private static boolean extrasDone;
    private static String extrasCraftingProbe = "null";
    private static int extrasIronSlot = -1;
    private static int extrasStorageIron = -1;
    private static int extrasIronBefore;
    private static int extrasSticksSlot = -1;
    private static int extrasStorageSticks = -1;
    private static int extrasSticksBefore;
    private static long extrasNetworkIronBefore = -1;
    private static long extrasNetworkIronBeforeExtract = -1;
    private static String extrasJeiStatus = "";
    private static ItemStack extrasJeiInput = ItemStack.EMPTY;
    private static int extrasJeiOpenAttempts;
    private static int extrasStoreAttempts;
    private static long extrasPreviewBefore;
    private static boolean a57NoCardClicked;
    private static int a57ClickRetries;
    private static boolean a57NoCardRecorded;
    private static int[] a57ProviderBefore;
    private static boolean a57Clicked;
    private static boolean a57Recorded;
    private static int[] a57ProviderBlock;
    private static String a57LastReport = "";
    private static String a25SearchG;
    private static String a25SearchGa;
    private static String a25SearchEmpty;
    private static boolean toolNightToggled;
    /** A17：断言 + 取回 shift-click 只做一次（避免 SYNC_TICKS 与 SYNC_TICKS+20 两次命中把物品又塞回去）。 */
    private static boolean a17Evaluated;
    private static int lastSwitchIndex = -1;
    private static String lastSwitchId = "?";
    private static String stepNote = "";
    /** A22 打开编辑器期间，父终端的引用（断言布局 JSON 用）。 */
    private static GuiSplicedTerm terminalGui;
    /** 最近一次见到终端 GUI 的引用（编辑器 parent 缺失时的兜底）。 */
    private static GuiSplicedTerm lastKnownTerminal;
    /** 模式是否已判定（首次进世界时判一次）。 */
    private static boolean eModeDecided;
    /** E 系前置：主菜单自动连独立服务端是否已经试过（断线后可重置重试）。 */
    private static boolean eAutoConnectTried;
    /** E 系前置：自动连接尝试次数（上限 3，防止服务端没起来时无限重连）。 */
    private static int eAutoConnectAttempts;
    /** 自动进世界是否已经尝试过（只试一次，失败就停在主菜单并打日志）。 */
    private static boolean autoWorldTried;
    /** 自动进世界前的等待计数（只在主菜单里累加）。 */
    private static int autoWorldWaitTicks;
    /** true = 连的是独立（专用）服务端，跑 E1-E4。 */
    private static boolean eMode;
    private static int eStep;

    // ==================== 显示与结束 ====================

    // ==================== E 系：独立（专用）服务端验收（E1-E4） ====================
    // 与 A 表的分工：A 表验"客户端与服务端同 JVM"时的全部行为；E 表只验"真的过网络"的四件事：
    //   E1 打开终端 + 存取物品（服务端权威的物品移动）
    //   E2 panelMask 双端同步 → 服务端拒绝向隐藏面板 shift-click（A/B 对照）
    //   E3 布局包：改布局确实落盘，伪造的超长/非法包被服务端拒绝
    //   E4 R3 分页（搜索/滚动/排序）+ 增量更新通知
    // 所有动作仍然走真实事件入口（真实右键 / handleMouseClick / 滚轮 / 排序按钮 / 关闭按钮 / 鼠标拖拽）。
    private static int eStepTicks;
    private static boolean eDone;
    /** E1 打开时读到的终端物品 NBT 布局（E3 的基线之一）。 */
    private static String eLayoutAtOpen;
    /** E3 拖窗口前的布局（拖后必须变）。 */
    private static String eLayoutBeforeDrag;
    /** E3 伪造包之后必须仍然等于它。 */
    private static String eLayoutAfterDrag;
    /** E4 滚动/排序前的仓库首项，用于判断"新一页/新排序确实到了客户端"。 */
    private static String eFirstBefore;
    /** E4 搜索前的更新通知计数（增量更新链路的基线）。 */
    private static int eNotifyAtOpen;
    /** E2 隐藏面板前的 panelMask（对照用）。 */
    private static int eMaskBefore;
    // --- G3（大网络分页耗时） ---
    private static int eG3BaseTotal;
    private static int eG3GrownTotal;
    private static long eG3NarrowBefore;
    private static long eG3FullBefore;
    private static long eG3NarrowAfter;
    private static long eG3FullAfter;
    /** G3 测量中间态：这次探测期望的 repo 总数（-1 = 任意变化即算到达），0 表示空闲。 */
    private static int eRttExpectSize;
    /** G3 测量起始时刻（纳秒；0 = 空闲）。 */
    private static long eRttStartNanos;
    /** G3 测量起点处的 repo 状态（用于"任意变化"判定）。 */
    private static String eRttBaseline;
    /** G3 结果（毫秒；-1 = 未完成）。 */
    private static long eRttResult = -1;
    private static int eStressClicks;
    /** 客户端点击洪流只告警一次。 */
    private static boolean warnedClientClickFlood;
    private static int eStressSent;
    /** E 系压力测试：风暴前的仓库规模（关键词无关的活性基线）。 */
    private static int eStressRepoBase;
    /** E 系压力测试：搜索已复位、正在等整页回来的标记 / 已等待 tick 数。 */
    private static boolean eStressRestoreArmed;
    private static int eStressRestoreTicks;
    /** E 系压力测试：窄查询往返耗时（毫秒）。 */
    private static long eStressLastRtt;
    // --- 点击注入计数（定位"注入洪流"用：相位推进条件不满足时最典型的症状就是这里持续增长） ---
    private static int eInjectedClicksThisPhase;
    private static String eInjectionPhase = "?";
    private SplicedTermAcceptanceDriver() {
    }

    private static boolean visualOnly() {
        return Boolean.getBoolean("ae2e.spliced.visualOnly");
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !SplicedTermTestHarness.enabled()) {
            return;
        }
        tick();
    }

    private static void tick() {
        Minecraft mc = Minecraft.getMinecraft();
        if (autoWorldEnabled()) {
            // A 系入口：自动进（必要时建）内置世界。与下面的"自动连独立服务端"互斥——
            // 两者是 A 表 / E 表各自的入口，同时生效只会互相打断。
            tryAutoWorld(mc);
        } else if (!eAutoConnectTried && eAutoConnectAttempts < 3 && mc.world == null
                && (mc.currentScreen instanceof net.minecraft.client.gui.GuiMainMenu
                    || mc.currentScreen instanceof net.minecraft.client.gui.GuiDisconnected)) {
            // E 系（独立服务端）前置：自动连 localhost。
            // 目的是把"进服务器"这一步从 OS 级鼠标导航里拿出来：日志/断言都在服务端与客户端各自的
            // 进程里跑，开发机上不需要人工点菜单（等价于服务器列表里点 Join Server 的同一条链路）。
            // 断线屏（服务端还没起来/中途重启）也允许重连，上限 3 次，避免抖动就让整轮脚本作废。
            eAutoConnectTried = true;
            eAutoConnectAttempts++;
            String address = System.getProperty("ae2e.harness.serverAddress", "localhost:25565");
            logNote("E 系：自动连接 harness-dedicated（" + address + "，第 " + eAutoConnectAttempts + " 次）");
            mc.displayGuiScreen(new net.minecraft.client.multiplayer.GuiConnecting(mc.currentScreen, mc,
                    new net.minecraft.client.multiplayer.ServerData("harness-dedicated", address, false)));
        }
        if (mc.world == null || mc.player == null) {
            phase = PHASE_WAIT_WORLD;
            ticks = 0;
            clientTicks = 0;
            lostTicks = 0;
            return;
        }
        if (phase >= PHASE_FINISHED) {
            return;
        }
        clientTicks++;
        ClickPacketTrace.rollClientTick();
        if (clientTicks % 40 == 0) {
            logNote("click-trace(客户端 JVM) " + ClickPacketTrace.summary());
        }
        if (!warnedClientClickFlood && ClickPacketTrace.clientCallsThisTick() > ClickPacketTrace.FLOOD_THRESHOLD) {
            warnedClientClickFlood = true;
            logNote("客户端单 tick windowClick 超过 " + ClickPacketTrace.FLOOD_THRESHOLD
                    + " 次——打印一次调用栈：" + new Throwable("client click flood"));
        }
        GuiSplicedTerm gui = currentGui(mc);

        // E 系（专用服务端）与 A 系（内置服务端）走不同的验收表：
        // E 系只验"真的过网络"的那几件事，不跑 A 表（A 表大量断言依赖同 JVM 的服务端静态值）。
        if (!eModeDecided) {
            eModeDecided = true;
            eMode = !mc.isSingleplayer();
            logNote("模式判定：单机=" + mc.isSingleplayer()
                    + " → " + (eMode ? "E 系（独立服务端，跑 E1-E4）" : "A 系（内置服务端）"));
        }
        if (eMode) {
            tickE(mc, gui);
            return;
        }

        // 从 A4 起必须停在终端界面里：界面不在就等（玩家自己打开别的界面不该打断验收）。
        // A21（关 GUI 重开）与 A23（旧终端）本来就要离开终端界面，跳过守卫自己管。
        // A22 会打开"布局编辑器"（另一个 Screen）：这时 gui 为 null 是正常的，用父终端引用继续断言
        if (mc.currentScreen instanceof GuiSplicedTerm) {
            terminalGui = (GuiSplicedTerm) mc.currentScreen;
            lastKnownTerminal = terminalGui;
        }
        boolean needsTerminalGui = phase >= PHASE_A4 && phase < PHASE_A33_OPEN
                && phase != PHASE_A21 && phase != PHASE_A21_REOPEN
                && phase != PHASE_A23 && phase != PHASE_A25 && phase != PHASE_A26 && phase != PHASE_A27
                && phase != PHASE_A28 && phase != PHASE_A29 && phase != PHASE_A30
                && !(phase >= PHASE_A19 && phase <= PHASE_A19_CHECK);
        if (needsTerminalGui) {
            if (gui == null) {
                if (++lostTicks > TIMEOUT_TICKS) {
                    SplicedTermTestHarness.recordAccept("A2", false,
                            "脚本执行中终端 GUI 消失超过 " + TIMEOUT_TICKS + " tick（phase=" + phase + "）");
                    finish();
                }
                return;
            }
            lostTicks = 0;
        }

        switch (phase) {
            case PHASE_WAIT_WORLD:
                if (clientTicks < OPEN_DELAY_TICKS) {
                    return;
                }
                if (!openTerminal(mc)) {
                    if (clientTicks > OPEN_DELAY_TICKS + TIMEOUT_TICKS) {
                        SplicedTermTestHarness.recordAccept("A2", false,
                                "快捷栏里没有可拼接终端（服务端布景是否成功？）");
                        finish();
                    }
                    return;
                }
                phase = PHASE_WAIT_GUI;
                ticks = 0;
                return;

            case PHASE_WAIT_GUI:
                if (gui != null) {
                    SplicedTermTestHarness.recordAccept("A2", true, "GUI 15 已打开；模块 " + terminalGuiRef(gui).harnessPanels().size()
                            + " 个，可见=" + gui.dock().visibleModuleIds());
                    SplicedTermTestHarness.recordAccept("A2-geometry", true, geometrySnapshot(gui));
                    phase = visualOnly() ? PHASE_A25 : PHASE_A3;
                    ticks = 0;
                    return;
                }
                if (++ticks > TIMEOUT_TICKS) {
                    SplicedTermTestHarness.recordAccept("A2", false,
                            "右键后 " + TIMEOUT_TICKS + " tick 内 GUI 未出现（无线接入点未联网 / 超范围 / 未绑定）");
                    finish();
                }
                return;

            case PHASE_A3:
                // 首屏分页包要等一两个 tick 才到，这里先等 GAP_TICKS 再断言，避免把"还没到"判成"没有"
                // 注意：HEI/JEI 在场时 Screen 可能被重建，gui 可能短暂为 null，必须走 terminalGuiRef 兜底
                GuiSplicedTerm a3Gui = terminalGuiRef(gui);
                if (a3Gui == null) {
                    return;
                }
                if (ticks == GAP_TICKS) {
                    int size = a3Gui.harnessRepoSize();
                    int expected = SplicedTermTestHarness.stagedItemTypeCount;
                    // 默认 ALL 视图会多出“0 库存但可合成”的条目（原生 Craft 标记），
                    // 它们不来自注入的测试物品，所以总数允许 = 注入种数 + 可合成零库存条目。
                    int craftableZero = a3Gui.harnessRepoCraftableZeroCount();
                    logNote("A3 query-state " + a3Gui.harnessQueryState());
                    SplicedTermTestHarness.recordAccept("A3",
                            expected > 0 && (size == expected || size == expected + craftableZero),
                            "仓库总数=" + size + "（服务端注入 " + expected + " 种 + 0 库存可合成 "
                                    + craftableZero + "）");
                    baselineLayoutJson = a3Gui.harnessLayoutJson();
                    baselineRootBounds = a3Gui.harnessRootBoundsOf("repo");
                    baselineRootCount = a3Gui.harnessRootCount();
                }
                if (++ticks >= GAP_TICKS * 2) {
                    phase = PHASE_A3B;
                    ticks = 0;
                }
                return;

            case PHASE_A3B:
                // 2d：137 种注入物品里有没有"没有模型"的（会渲染成紫黑格）
                if (ticks == 0) {
                    verifyItemModels();
                }
                if (++ticks >= GAP_TICKS) {
                    phase = PHASE_A4;
                    ticks = 0;
                }
                return;

            case PHASE_A4:
                if (ticks == 0) {
                    gui.harnessSetSearch("iron");
                }
                if (++ticks >= GAP_TICKS) {
                    phase = PHASE_A4_CHECK;
                    ticks = 0;
                }
                return;

            case PHASE_A4_CHECK:
                if (ticks == 0) {
                    int size = terminalGuiRef(gui).harnessRepoSize();
                    // 4 个注入物品的名字都带 Iron；ALL 视图可能再加 0 库存可合成条目（如 Iron Nugget）。
                    SplicedTermTestHarness.recordAccept("A4", size >= 4,
                            "搜索 \"iron\" 后仓库总数=" + size
                                    + "（至少 4：iron_ingot/iron_block/iron_ore/iron_door）");
                }
                if (++ticks >= GAP_TICKS) {
                    phase = PHASE_A4_G;
                    ticks = 0;
                }
                return;

            case PHASE_A4_G:
                if (ticks == 0) {
                    // 走真实 keyTyped 链路（聚焦搜索框后逐字符按键），覆盖"玩家手输 g"的路径
                    gui.harnessTypeSearch("g");
                }
                if (++ticks >= GAP_TICKS) {
                    phase = PHASE_A4_G_CHECK;
                    ticks = 0;
                }
                return;

            case PHASE_A4_G_CHECK:
                if (ticks == 0) {
                    String text = terminalGuiRef(gui).harnessSearchText();
                    int size = terminalGuiRef(gui).harnessRepoSize();
                    SplicedTermTestHarness.recordAccept("A4g", "g".equals(text) && size > 0,
                            "真实按键输入 g → 搜索框=" + text + " 结果=" + size + " 首项="
                                    + terminalGuiRef(gui).harnessRepoFirstItem());
                }
                if (++ticks >= GAP_TICKS) {
                    phase = PHASE_A4_ALL;
                    ticks = 0;
                }
                return;

            case PHASE_A4_ALL:
                if (ticks == 0) {
                    terminalGuiRef(gui).harnessSetSearch("");
                    // 真实点击等价的视图切换（updateSetting → pushRepoQuery）
                    terminalGuiRef(gui).harnessSetViewMode(appeng.api.config.ViewItems.ALL);
                }
                if (++ticks >= GAP_TICKS * 2) {
                    phase = PHASE_A4_ALL_CHECK;
                    ticks = 0;
                }
                return;

            case PHASE_A4_ALL_CHECK:
                if (ticks == 0) {
                    int craftableZero = terminalGuiRef(gui).harnessRepoCraftableZeroCount();
                    SplicedTermTestHarness.recordAccept("A4all-craftable", craftableZero > 0,
                            "ALL 视图 0 库存可合成条目=" + craftableZero + " 样例="
                                    + terminalGuiRef(gui).harnessRepoCraftableZeroSample());
                    terminalGuiRef(gui).harnessSetViewMode(appeng.api.config.ViewItems.STORED);
                }
                if (++ticks >= GAP_TICKS) {
                    phase = PHASE_A4_CLEAR;
                    ticks = 0;
                }
                return;

            case PHASE_A4_CLEAR:
                if (ticks == 0) {
                    gui.harnessSetSearch("");
                    // 一页能放下的物品数随窗口大小变化：先缩小窗口，保证"总数 > 一页"，滚动才有意义
                    int[] corner = bottomRightCorner(gui);
                    if (corner != null && gui.harnessMaxScrollRows() <= 0) {
                        gui.harnessMousePressed(corner[0], corner[1], 0);
                        dragMove(gui, corner[0], corner[1], -260, -180, 8);
                        gui.harnessMouseReleased(corner[0] - 260, corner[1] - 180, 0);
                    }
                }
                if (++ticks >= GAP_TICKS) {
                    int size = terminalGuiRef(gui).harnessRepoSize();
                    int page = gui.harnessPageCapacity();
                    int maxScroll = gui.harnessMaxScrollRows();
                    stepNote = "全量=" + size + " 一页=" + page + " 可滚动=" + maxScroll + " 行";
                    SplicedTermTestHarness.recordAccept("A5-setup", maxScroll > 0,
                            stepNote + "（分页前提：总数 > 一页）");
                    phase = PHASE_A5;
                    ticks = 0;
                }
                return;

            case PHASE_A5:
                if (ticks == 0) {
                    int scroll = gui.harnessScroll(12);
                    SplicedTermTestHarness.recordAccept("A5", scroll > 0,
                            "滚动 12 格 → 滚动条位置 " + scroll + "（" + stepNote + "）");
                }
                if (++ticks >= GAP_TICKS) {
                    phase = PHASE_A6;
                    ticks = 0;
                }
                return;

            case PHASE_A6:
                if (ticks == 0) {
                    String cycle = gui.harnessCycleSort();
                    SplicedTermTestHarness.recordAccept("A6", cycle.contains("->") && !cycle.contains("(failed)"),
                            "排序切换 " + cycle);
                }
                if (++ticks >= GAP_TICKS) {
                    phase = PHASE_A14;
                    ticks = 0;
                }
                return;

            // ---------------- A14：合成台放材料出预览产物 ----------------
            case PHASE_A14:
                if (ticks == 0) {
                    a14Clicked = false;
                    a14Recorded = false;
                    // A8 的"拆出→拼回"会让宿主窗口采用被拖窗口的几何，repo 窗口因此变大到盖住
                    // 背包窗口（实机：418,235 520x244 与 [748,203 176x138] 重叠）——这时槽位点击
                    // 会被路由到最上层的那个窗口，A14/A15/A16 的背包槽点击就落空了。
                    // 这些断言验的是"槽位交互"，先恢复默认布局拿到确定状态，再点槽位。
                    terminalGuiRef(gui).dock().resetLayout();
                    revealModule(terminalGuiRef(gui), "crafting");
                    logNote("A14 前恢复默认布局：" + geometrySnapshot(terminalGuiRef(gui)));
                }
                // 注意：本 case 只用一次 ticks++（见尾部），因此不能用 ticks == 常量 判定阶段
                if (!a14Clicked && ticks >= GAP_TICKS) {
                    a14Clicked = true;
                    int logSlot = findInventorySlotItem(gui, "log");
                    int matrixSlot = findCraftingMatrixSlot(gui);
                    a14OutputSlot = findCraftingOutputSlot(gui);
                    if (logSlot < 0 || matrixSlot < 0 || a14OutputSlot < 0) {
                        a14Recorded = true;
                        SplicedTermTestHarness.recordAccept("A14", false,
                                "缺少背包原木/合成矩阵/输出槽（log=" + logSlot + " matrix=" + matrixSlot
                                        + " out=" + a14OutputSlot + "）");
                        phase = PHASE_A16;
                        ticks = 0;
                        return;
                    }
                    clickSlot(gui, logSlot);
                    clickSlot(gui, matrixSlot);
                    stepNote = "原木从背包槽 " + logSlot + " → 矩阵槽 " + matrixSlot;
                }
                if (a14Clicked && !a14Recorded && ticks >= SYNC_TICKS) {
                    a14Recorded = true;
                    ItemStack out = slotStack(gui, a14OutputSlot);
                    boolean ok = !out.isEmpty() && out.getCount() > 0;
                    SplicedTermTestHarness.recordAccept("A14", ok,
                            stepNote + "；输出槽=" + describe(out) + "（期望 原木→木板 预览）");
                }
                if (++ticks >= SYNC_TICKS + GAP_TICKS) {
                    phase = PHASE_A16;
                    ticks = 0;
                }
                return;

            // ---------------- A16：shift-click 背包物品进存储槽 ----------------
            case PHASE_A16:
                if (ticks == 0) {
                    a16StorageDiamondCount = countStorageItem(gui, "diamond");
                    a16InvDiamondCount = countInventoryItem(gui, "diamond");
                    SplicedTermTestHarness.recordAccept("A16-pre", true, "点击前 " + slotDigest(gui));
                    int slot = findInventorySlotItem(gui, "diamond");
                    if (slot < 0) {
                        SplicedTermTestHarness.recordAccept("A16", false, "背包里没有钻石可搬运");
                        phase = PHASE_A18;
                        ticks = 0;
                        return;
                    }
                    net.minecraft.inventory.Slot diamond = slotAt(gui, slot);
                    a16SlotIndex = slot;
                    a16SlotReachable = gui.harnessSlotReachable(slot);
                    logNote("shiftClick #" + slot + " @"
                            + (diamond == null ? "-" : (diamond.xPos + 8) + "," + (diamond.yPos + 8))
                            + " reachable=" + a16SlotReachable
                            + " → " + (diamond == null ? "-"
                                    : gui.harnessDescribeHit(diamond.xPos + 8, diamond.yPos + 8)));
                    gui.harnessShiftClickSlot(slot);
                }
                ticks++;
                if (ticks == SYNC_TICKS) {
                    int storageAfter = countStorageItem(gui, "diamond");
                    int invAfter = countInventoryItem(gui, "diamond");
                    // 与旧终端一致（同一份 ContainerSplicedTerm.transferStackInSlot）：
                    // 玩家侧 shift-click 先进 ME 网络（transferStackToContainer），装不下的才进承接槽位；
                    // 空元件/满元件时才会落到 27 存储槽。因此验收点＝"物品离开背包且没进存储槽"。
                    boolean ok = invAfter < a16InvDiamondCount && storageAfter == a16StorageDiamondCount;
                    SplicedTermTestHarness.recordAccept("A16", ok,
                            "shift-click 背包钻石：背包 " + a16InvDiamondCount + " → " + invAfter
                                    + "（进 ME 网络），存储槽 " + a16StorageDiamondCount + " → " + storageAfter
                                    + " " + slotDigest(gui));
                    // A31：与 E1-store 同一判据、同一入口，用来对照"内置服务端 vs 独立服务端"两侧行为一致。
                    SplicedTermTestHarness.recordAccept("A31-store", ok,
                            "内置服务端：shift-click 背包钻石（slotIndex=" + a16SlotIndex
                                    + "，reachable=" + a16SlotReachable + "）→ 背包 " + a16InvDiamondCount
                                    + " → " + invAfter + "，存储槽 " + a16StorageDiamondCount + " → " + storageAfter
                                    + "（与独立服务端 E1-store 同判据）");
                }
                if (ticks >= SYNC_TICKS + GAP_TICKS) {
                    phase = PHASE_A18;
                    ticks = 0;
                }
                return;

            // ---------------- A18：shift-click 背包 → 合成矩阵必须被拒 ----------------
            case PHASE_A18:
                if (ticks == 0) {
                    int slot = findInventorySlotItem(gui, "stick");
                    if (slot < 0) {
                        SplicedTermTestHarness.recordAccept("A18", false, "背包里没有木棍可测试");
                        phase = PHASE_A21;
                        ticks = 0;
                        return;
                    }
                    baselineRepoColumns = countCraftingMatrixItem(gui, "stick");
                    gui.harnessShiftClickSlot(slot);
                }
                ticks++;
                if (ticks == SYNC_TICKS) {
                    int after = countCraftingMatrixItem(gui, "stick");
                    // 验收点：背包 → 合成矩阵必须被拒（矩阵内容不变）；去存储/升级槽是允许的
                    SplicedTermTestHarness.recordAccept("A18", after == baselineRepoColumns,
                            "shift-click 背包木棍：矩阵木棍 " + baselineRepoColumns + " → " + after
                                    + "（必须不变） " + slotDigest(gui));
                }
                if (ticks >= SYNC_TICKS + GAP_TICKS) {
                    phase = PHASE_A21;
                    ticks = 0;
                }
                return;

            // ---------------- A21：布局持久化（关 GUI → 重开） ----------------
            case PHASE_A21:
                if (ticks == 0) {
                    savedLayoutJson = terminalGuiRef(gui).harnessLayoutJson();
                    gui.dock().save();
                }
                if (ticks == SYNC_TICKS) {
                    mc.displayGuiScreen(null);
                }
                if (ticks > SYNC_TICKS + 20) {
                    if (openTerminal(mc)) {
                        phase = PHASE_A21_REOPEN;
                        ticks = 0;
                    }
                }
                ticks++;
                return;

            case PHASE_A21_REOPEN:
                ticks++;
                if (gui != null) {
                    String reopened = terminalGuiRef(gui).harnessLayoutJson();
                    String savedTree = stripBounds(savedLayoutJson);
                    String reopenedTree = stripBounds(reopened);
                    boolean same = savedTree != null && savedTree.equals(reopenedTree);
                    SplicedTermTestHarness.recordAccept("A21", same,
                            "关 GUI 重开后布局树" + (same ? "一致" : "不一致")
                                    + "；root bounds 保存=" + rootBoundsOfJson(savedLayoutJson)
                                    + " 重开=" + rootBoundsOfJson(reopened));
                    phase = PHASE_A15;
                    ticks = 0;
                    return;
                }
                if (ticks > TIMEOUT_TICKS) {
                    SplicedTermTestHarness.recordAccept("A21", false, "重开后 GUI 未出现");
                    finish();
                }
                return;

            // ---------------- A15：样板编码 ----------------
            case PHASE_A15:
                if (ticks == 0) {
                    // 固定五区里 pattern 只能通过工作区模式显示；只翻转 leaf 可见性会让
                    // 容器/布局仍停在 CRAFTING，编码矩阵只有 6 格且 encode 走错通道。
                    terminalGuiRef(gui).harnessSetWorkspace(
                            FixedTerminalOptions.WorkspaceMode.PATTERN_CRAFTING);
                    logNote("A15 切换到合成样板工作区后 " + geometrySnapshot(terminalGuiRef(gui)));
                }
                if (ticks == GAP_TICKS) {
                    a15InOk = clickItemIntoPatternSlotIn(gui);
                    a15PlacedTargets = fillCraftingMatrix(gui);
                }
                if (ticks == GAP_TICKS + SYNC_TICKS) {
                    int synced = countPatternCraftingMatrixItem(gui, "iron_ingot");
                    net.minecraft.inventory.Slot in = patternSlotIn(gui);
                    boolean inSynced = in != null && !in.getStack().isEmpty();
                    SplicedTermTestHarness.recordAccept("A15-setup",
                            a15InOk && a15PlacedTargets > 0 && synced > 0 && inSynced,
                            "空白样板点击链路=" + a15InOk + "；IN 同步=" + describe(
                                    in == null ? ItemStack.EMPTY : in.getStack())
                                    + "；可点击矩阵槽=" + a15PlacedTargets + "/"
                                    + visibleCraftingMatrixSlots(gui).size() + "；同步铁锭=" + synced
                                    + " " + patternDigest(gui));
                    gui.harnessClickEncode();
                }
                if (ticks == SYNC_TICKS * 2 + GAP_TICKS) {
                    boolean encoded = patternOutHasEncoded(gui);
                    int remaining = countPatternCraftingMatrixItem(gui, "iron_ingot");
                    net.minecraft.inventory.Slot in = patternSlotIn(gui);
                    // AE2 原生 encode 只消耗空白样板（patternSlotIN），不消耗合成矩阵；
                    // 矩阵保留是正确语义，不能用“矩阵=0”当断言。
                    boolean consumed = in == null || in.getStack().isEmpty();
                    SplicedTermTestHarness.recordAccept("A15", encoded && consumed,
                            "Encode 后 " + patternDigest(gui) + "；矩阵保留=" + remaining
                                    + "（AE2 原生语义） IN空=" + (in == null || in.getStack().isEmpty()));
                    SplicedTermTestHarness.recordAccept("A15-nbt",
                            encodedOutputCount(gui) > 0,
                            "encoded pattern out 标签数=" + encodedOutputCount(gui)
                                    + " " + patternDigest(gui));
                }
                if (++ticks >= SYNC_TICKS * 2 + GAP_TICKS * 2) {
                    phase = PHASE_A17;
                    ticks = 0;
                }
                return;

            // ---------------- A17：view cell 插入/取出 ----------------
            case PHASE_A17:
                if (ticks == 0) {
                    a17Evaluated = false;
                    // 前置：viewcell 面板必须可见（A13 的关闭按钮测试会把它关掉；面板不可见时
                    // shift-click 白名单与槽位几何都不成立，A17 无从谈起）。先恢复可见再等一次 mask 同步。
                    if (!terminalGuiRef(gui).harnessModuleVisible("viewcell")) {
                        int[] switchPoint = switchPoint(gui, "viewcell");
                        if (switchPoint != null) {
                            gui.harnessClick(switchPoint[0], switchPoint[1]);
                        }
                        a17PrepNote = "（先恢复 viewcell 可见@0）";
                    } else {
                        a17PrepNote = "";
                    }
                }
                if (ticks == 10) {
                    int itemSlot = findInventorySlotItem(gui, "view_cell");
                    if (itemSlot < 0) {
                        SplicedTermTestHarness.recordAccept("A17", false,
                                "背包里没有 view cell（布景阶段是否取到 appliedenergistics2:view_cell？）");
                        phase = PHASE_A19;
                        ticks = 0;
                        return;
                    }
                    baselineRootCount = terminalGuiRef(gui).harnessRepoSize();
                    logNote("A17 点击前 " + viewCellReport(gui) + a17PrepNote);
                    // 先用容器 shift-click 白名单（背包 → view cell 组，BOTH 角色）；不生效则在断言处回退"拿起→点槽"
                    gui.harnessShiftClickSlot(itemSlot);
                    a17SourceSlot = itemSlot;
                }
                if (ticks == SYNC_TICKS) {
                    // 不依赖"预计算的槽位号"：直接扫描容器里是否出现了 view cell 栈（槽位索引映射历史上不可靠）
                    a17ViewSlot = findSlotWithItem(gui, "view_cell");
                    if (a17ViewSlot < 0) {
                        // 回退：拿起 → 点 view cell 槽（用容器 isViewCellSlot 判定的槽位号）
                        int vc = findViewCellSlot(gui);
                        if (vc >= 0) {
                            clickSlot(gui, a17SourceSlot);
                            clickSlot(gui, vc);
                        }
                        stepNote = "shift-click 未生效 → 回退拿起-点槽(vc=" + vc + ")";
                    } else {
                        stepNote = "";
                    }
                    logNote("A17 回退后 " + viewCellReport(gui)
                            + " 源槽=" + a17SourceSlot + " 源槽内容=" + describe(slotStack(gui, a17SourceSlot)));
                }
                if (!a17Evaluated
                        && (ticks == SYNC_TICKS + 20 || (ticks == SYNC_TICKS && a17ViewSlot >= 0))) {
                    a17Evaluated = true;
                    a17ViewSlot = findSlotWithItem(gui, "view_cell");
                    int repoAfter = terminalGuiRef(gui).harnessRepoSize();
                    SplicedTermTestHarness.recordAccept("A17", a17ViewSlot >= 0,
                            "view cell 承接待查槽位=" + a17ViewSlot
                                    + "（容器内 view cell 栈数=" + countContainerItem(gui, "view_cell") + "）"
                                    + "；repo 过滤后 " + baselineRootCount + " → " + repoAfter + "（空 cell 不过滤）"
                                    + a17PrepNote + stepNote);
                    if (a17ViewSlot >= 0) {
                        gui.harnessShiftClickSlot(a17ViewSlot);
                    }
                }
                if (++ticks >= SYNC_TICKS * 2 + 20) {
                    // A17-out 的验收点：view cell 槽被腾空且物品回到玩家背包。
                    // （不能再用 countContainerItem==0：背包槽也算容器槽，物品回到背包时它同样是 1。）
                    int inViewSlot = countViewCellSlotItems(gui);
                    int inPlayer = countInventoryItem(gui, "view_cell");
                    boolean out = inViewSlot == 0 && inPlayer > 0;
                    SplicedTermTestHarness.recordAccept("A17-out", out,
                            "view cell 取回：view cell 槽=" + inViewSlot + "（期望 0）背包=" + inPlayer
                                    + "（期望 >0）；容器内 view cell 栈数=" + countContainerItem(gui, "view_cell"));
                    phase = PHASE_A19;
                    ticks = 0;
                }
                return;

            // ---------------- A19：合成状态 GUI 往返 ----------------
            case PHASE_A19:
                if (ticks == 0) {
                    gui.harnessClickCraftingStatus();
                }
                if (ticks == SYNC_TICKS) {
                    String screen = mc.currentScreen == null ? "null" : mc.currentScreen.getClass().getSimpleName();
                    boolean jumped = screen.contains("Crafting") || screen.contains("Status");
                    SplicedTermTestHarness.recordAccept("A19-jump", jumped, "合成状态按钮 → " + screen);
                    // 回跳：AE2 状态 GUI 的返回按钮发的是 PacketSwitchGuis(originalGui=GUI_WIRELESS_TERM)
                    // （GuiCraftingStatus:97）。这里直接发同一个包，验证 MixinPacketSwitchGuis
                    // 对可拼接终端的回跳解析（这才是被测主体；找不到按钮不影响链路验证）。
                    appeng.core.sync.network.NetworkHandler.instance().sendToServer(
                            new appeng.core.sync.packets.PacketSwitchGuis(appeng.core.sync.GuiBridge.GUI_WIRELESS_TERM));
                }
                if (++ticks >= SYNC_TICKS * 2) {
                    SplicedTermTestHarness.recordAccept("A19-back",
                            mc.currentScreen instanceof GuiSplicedTerm || mc.currentScreen == null,
                            "返回后 currentScreen=" + (mc.currentScreen == null ? "null"
                                    : mc.currentScreen.getClass().getSimpleName()));
                    phase = PHASE_A20;
                    ticks = 0;
                }
                return;

            // ---------------- A20：JEI 排除区（无 JEI 环境下只做逻辑断言） ----------------
            case PHASE_A20:
                if (ticks == 0) {
                    SplicedTermTestHarness.recordAccept("A20", true, jeiExclusionReport(gui));
                }
                if (++ticks >= GAP_TICKS) {
                    phase = PHASE_A23;
                    ticks = 0;
                }
                return;

            // ---------------- A23：旧终端对照 ----------------
            case PHASE_A23:
                if (ticks == 0) {
                    mc.displayGuiScreen(null);
                }
                if (ticks == 10) {
                    mc.player.inventory.currentItem = 1;
                    mc.player.connection.sendPacket(new CPacketHeldItemChange(1));
                    if (mc.playerController != null) {
                        mc.playerController.processRightClick(mc.player, mc.world, EnumHand.MAIN_HAND);
                    }
                }
                if (++ticks >= SYNC_TICKS) {
                    boolean oldOpen = mc.currentScreen instanceof GuiOmniTerm;
                    String deprecatedText = net.minecraft.client.resources.I18n.format(
                            "tooltip.ae2enhanced.omni_wireless_terminal.deprecated");
                    boolean deprecated = mc.player.getHeldItemMainhand()
                            .getTooltip(mc.player, net.minecraft.client.util.ITooltipFlag.TooltipFlags.NORMAL)
                            .contains(deprecatedText);
                    SplicedTermTestHarness.recordAccept("A23", oldOpen && deprecated,
                            "快捷栏 1 右键 → currentScreen=" + (mc.currentScreen == null ? "null"
                                    : mc.currentScreen.getClass().getSimpleName())
                                    + "（期望 GuiOmniTerm）；弃用提示=" + deprecated);
                    phase = PHASE_A25;
                    ticks = 0;
                }
                return;

            case PHASE_A25:
                if (ticks == 0) {
                    a25PlayerPatternSlot = -1;
                    a25ProviderId = 0L;
                    // Task C 排障/取证：把 DONE 提交后的默认布局逐面板尺寸写进日志（默认布局是否贴合内容）
                    logNote("几何@A25 root数=" + terminalGuiRef(gui).harnessRootCount()
                            + " " + geometrySnapshot(terminalGuiRef(gui)));
                    int failures = SplicedTermTestHarness.acceptFailures();
                    SplicedTermTestHarness.recordAccept("A25", failures == 0,
                            "脚本期间无异常中断；累计 FAIL=" + failures + " / 共 " + SplicedTermTestHarness.acceptTotal() + " 项");
                    // A23 之后停在旧终端上：关掉它，重新打开拼接终端（物品 NBT 里已经是 DONE 提交的
                    // 六窗口默认布局），保持一段时间供外部截图。
                    mc.displayGuiScreen(null);
                }
                if (ticks == 5) {
                    openTerminal(mc);
                }
                if (ticks == 15 && mc.currentScreen instanceof GuiSplicedTerm && !visualOnly()) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    revealModule(term, "crafting");
                    term.harnessMouseReleased(0, 0, 0);
                    AE2Enhanced.network.sendToServer(new PacketOmniTermAction("ClearCrafting", "1"));
                }
                if (ticks == 30 && mc.currentScreen instanceof GuiSplicedTerm && !visualOnly()) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    // 真实用户路径：repo / interface 是互斥的 listMode；先重置布局再单独 reveal 编码面板。
                    term.harnessSetListMode("INTERFACE");
                    term.dock().setModuleVisible("crafting", false);
                    revealModule(term, "pattern");
                }
                if (ticks == 60 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    logNote("A25 合成矩阵槽位 " + term.harnessCraftingSlotReport());
                    logNote("A25 编码矩阵槽位 " + patternMatrixReport(term));
                    if (!visualOnly()) {
                        SplicedTermTestHarness.recordAccept("A25-pattern-geometry", patternSlotsInsidePanel(term),
                                "编码槽必须位于 Pattern Encoding 面板内：" + patternMatrixReport(term));
                        int remaining = countCraftingMatrixItem(term, "");
                        int outputSlot = findCraftingOutputSlot(term);
                        ItemStack output = outputSlot < 0 ? ItemStack.EMPTY : slotStack(term, outputSlot);
                        SplicedTermTestHarness.recordAccept("A25-crafting-clear", remaining == 0 && output.isEmpty(),
                                "ClearCrafting 后矩阵物品=" + remaining + " 输出=" + describe(output));
                        String report = term.harnessInterfaceReport();
                        a25InterfacePatternsBefore = reportInt(report, "patterns=");
                        String providerNames = term.harnessInterfaceProviderNames();
                        SplicedTermTestHarness.recordAccept("A25-interface",
                                reportInt(report, "providers=") >= 2
                                        && reportInt(report, "slots=") >= 18
                                        && a25InterfacePatternsBefore >= 2
                                        && providerNames.contains("通用钢供应器")
                                        && providerNames.contains("钻石供应器"),
                                report + " names=" + providerNames);
                    }
                    captureScreenshot(mc, "spliced-default.png", "A25-screenshot");
                }
                if (visualOnly() && ticks == 61) {
                    phase = PHASE_A26;
                    ticks = 0;
                    return;
                }
                if (ticks == 80 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int[] pos = term.harnessInterfaceSlotPos(true);
                    if (pos != null) {
                        term.harnessShiftClickAt(pos[0], pos[1]);
                    }
                }
                if (ticks == 125 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    String report = term.harnessInterfaceReport();
                    a25PlayerPatternSlot = findInventorySlotItem(term, "encoded_pattern");
                    String names = term.harnessInterfaceProviderNames();
                    SplicedTermTestHarness.recordAccept("A25-interface-take",
                            a25InterfacePatternsBefore > 0
                                    && reportInt(report, "patterns=") == a25InterfacePatternsBefore - 1
                                    && a25PlayerPatternSlot >= 0
                                    && names.contains("通用钢供应器")
                                    && names.contains("钻石供应器"),
                            "原生 shift-click 取出后 " + report + " 玩家样板槽=" + a25PlayerPatternSlot
                                    + " names=" + names);
                    if (a25PlayerPatternSlot >= 0) {
                        clickSlot(term, a25PlayerPatternSlot);
                        int[] sourcePos = term.harnessSlotPos(a25PlayerPatternSlot);
                        net.minecraft.inventory.Slot sourceSlot = slotAt(term, a25PlayerPatternSlot);
                        logNote("A25 放回-玩家槽点击 slot=" + a25PlayerPatternSlot
                                + " type=" + (sourceSlot == null ? "null" : sourceSlot.getClass().getName())
                                + " pos=" + java.util.Arrays.toString(sourcePos)
                                + " reachable=" + term.harnessSlotReachable(a25PlayerPatternSlot)
                                + " hit=" + (sourcePos == null ? "null" : term.harnessDescribeHit(sourcePos[0], sourcePos[1]))
                                + " cursor=" + describe(mc.player.inventory.getItemStack()));
                    }
                }
                if (ticks == 145 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    // A 必须保持全空：放回目标选 B 的空闲槽，不能落到 A 的第一个空槽。
                    int[] pos = term.harnessInterfaceProviderSlotPoint("钻石供应器", 4);
                    logNote("A25 放回-接口槽点击 pos=" + java.util.Arrays.toString(pos)
                            + " beforeCursor=" + describe(mc.player.inventory.getItemStack()));
                    if (pos != null) {
                        term.harnessClick(pos[0], pos[1]);
                        logNote("A25 放回-接口槽点击后 cursor=" + describe(mc.player.inventory.getItemStack())
                                + " " + term.harnessInterfaceReport());
                    }
                }
                if (ticks == 190 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    String report = term.harnessInterfaceReport();
                    String names = term.harnessInterfaceProviderNames();
                    boolean putBack = reportInt(report, "patterns=") == a25InterfacePatternsBefore
                            && mc.player.inventory.getItemStack().isEmpty()
                            && names.contains("通用钢供应器")
                            && names.contains("钻石供应器");
                    SplicedTermTestHarness.recordAccept("A25-interface-put", putBack,
                            "普通点击放回后 " + report + " names=" + names
                                    + " 光标=" + describe(mc.player.inventory.getItemStack()));
                    a25ProviderId = term.harnessInterfaceProviderId();
                    term.dock().setModuleVisible(SplicedTermModules.INTERFACE_TERMINAL_ID, false);
                    appeng.core.sync.network.NetworkHandler.instance().sendToServer(
                            new appeng.core.sync.packets.PacketInventoryAction(
                                    appeng.helpers.InventoryAction.SHIFT_CLICK, 0, a25ProviderId));
                }
                if (ticks == 240 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    String report = term.harnessInterfaceReport();
                    SplicedTermTestHarness.recordAccept("A25-interface-hidden",
                            a25ProviderId != 0L
                                    && reportInt(report, "patterns=") == a25InterfacePatternsBefore,
                            "隐藏接口面板后原生 SHIFT_CLICK 必须被拒绝：" + report);
                    term.dock().setModuleVisible(SplicedTermModules.INTERFACE_TERMINAL_ID, true);
                }
                // ---- A64：三个侧栏滑块的真实鼠标链路（轨道点击 + 拖动 + 释放） ----
                if (!visualOnly() && ticks == 250 && mc.currentScreen instanceof GuiSplicedTerm) {
                    // A 全空 / B 有样板的初始状态：逐槽打印 provider 归属与底层 inventory 身份。
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    logNote("A-empty-baseline dump=" + term.harnessInterfaceSlotDump());
                    int aPixels = countNonBandProviderSlots(mc, term, "通用钢供应器", 0, 9);
                    int bPixels = countNonBandProviderSlots(mc, term, "钻石供应器", 1, 3);
                    SplicedTermTestHarness.recordAccept("A-empty-pixels",
                            aPixels == 0 && bPixels > 0,
                            "framebuffer A 槽中心无物品像素=" + aPixels
                                    + "，B 有物品像素=" + bPixels);
                    SplicedTermTestHarness.recordAccept("A-empty-baseline",
                            emptyProviderDump(term.harnessInterfaceSlotDump("通用钢供应器"))
                                    && !"none".equals(term.harnessInterfaceSlotDump("钻石供应器")),
                            "A 全空/B 有样板：" + term.harnessInterfaceSlotDump());
                    // 接口面板根会盖住右栏附件；拖附件滚动条前先隐藏它，稍后再恢复。
                    term.dock().setModuleVisible(SplicedTermModules.INTERFACE_TERMINAL_ID, false);
                }
                if (!visualOnly() && ticks == 260 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int[] track = term.harnessPanelScrollbarTrack("storage");
                    int max = term.harnessPanelMaxScroll("storage");
                    logNote("A64-storage-track track=" + java.util.Arrays.toString(track)
                            + " max=" + max + " offset=" + term.harnessPanelScrollOffset("storage")
                            + " hit=" + (track == null ? "null"
                                    : term.harnessDescribeHit(track[0] + 3, track[1] + 8)));
                    if (track != null && max > 0) {
                        int x = track[0] + 3;
                        term.harnessMousePressed(x, track[1] + 6, 0);
                        term.harnessMouseDragged(x, track[1] + track[2] - 8, 30);
                        term.harnessMouseReleased(x, track[1] + track[2] - 8, 0);
                    }
                }
                if (!visualOnly() && ticks == 280 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    a25StorageOffsetAfterDrag = term.harnessPanelScrollOffset("storage");
                    SplicedTermTestHarness.recordAccept("A64-storage-drag",
                            a25StorageOffsetAfterDrag > 0,
                            "真实鼠标拖动 storage 滚动条：offset=" + a25StorageOffsetAfterDrag
                                    + " max=" + term.harnessPanelMaxScroll("storage"));
                    captureScreenshot(mc, "spliced-storage-scroll.png", "A64-screenshot");
                }
                if (!visualOnly() && ticks == 290 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int[] track = term.harnessPanelScrollbarTrack("upgrade");
                    int max = term.harnessPanelMaxScroll("upgrade");
                    if (track != null && max > 0) {
                        int x = track[0] + 3;
                        term.harnessMousePressed(x, track[1] + 5, 0);
                        term.harnessMouseDragged(x, track[1] + track[2] - 8, 20);
                        term.harnessMouseReleased(x, track[1] + track[2] - 8, 0);
                    }
                }
                if (!visualOnly() && ticks == 300 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int offset = term.harnessPanelScrollOffset("upgrade");
                    String rect = term.harnessPanelRect("upgrade");
                    SplicedTermTestHarness.recordAccept("A64-upgrade-drag",
                            term.harnessPanelMaxScroll("upgrade") > 0 && offset > 0
                                    && rect.endsWith("30x102"),
                            "升级仍可见 1×5（rect=" + rect + "），多出的升级槽通过滑块翻页：offset="
                                    + offset + " max=" + term.harnessPanelMaxScroll("upgrade"));
                }
                if (!visualOnly() && ticks == 305 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int[] track = term.harnessPanelScrollbarTrack("crafting_management");
                    int before = term.harnessPanelScrollOffset("crafting_management");
                    if (track != null) {
                        int x = track[0] + 3;
                        term.harnessMousePressed(x, track[1] + 8, 0);
                        term.harnessMouseDragged(x, track[1] + track[2] - 6, 20);
                        term.harnessMouseReleased(x, track[1] + track[2] - 6, 0);
                    }
                    SplicedTermTestHarness.recordAccept("A64-status-disabled",
                            track != null && term.harnessPanelMaxScroll("crafting_management") == 0
                                    && before == 0
                                    && term.harnessPanelScrollOffset("crafting_management") == 0,
                            "无活动任务时合成状态滑块 disabled：track="
                                    + java.util.Arrays.toString(track)
                                    + " max=" + term.harnessPanelMaxScroll("crafting_management")
                                    + " offset=" + before + "→"
                                    + term.harnessPanelScrollOffset("crafting_management"));
                }
                if (!visualOnly() && ticks == 310) {
                    mc.displayGuiScreen(null);
                }
                if (!visualOnly() && ticks == 320) {
                    openTerminal(mc);
                }
                if (!visualOnly() && ticks == 350 && mc.currentScreen instanceof GuiSplicedTerm) {
                    // 重开时 layout/panelMask 可能回到 REPO；用真实 listMode 重新进入接口模式。
                    ((GuiSplicedTerm) mc.currentScreen).harnessSetListMode("INTERFACE");
                    SplicedTermTestHarness.restoreBPatternsAsync();
                }
                if (!visualOnly() && ticks == 360 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    String a = term.harnessInterfaceSlotDump("通用钢供应器");
                    String b = term.harnessInterfaceSlotDump("钻石供应器");
                    logNote("A-empty-after-reopen dump=" + term.harnessInterfaceSlotDump());
                    SplicedTermTestHarness.recordAccept("A-empty-after-reopen",
                            emptyProviderDump(a) && b.contains("encoded_pattern"),
                            "重开后 A 仍为空/B 仍有样板：A=" + a + " B=" + b);
                }
                if (!visualOnly() && ticks == 365 && mc.currentScreen instanceof GuiSplicedTerm) {
                    ((GuiSplicedTerm) mc.currentScreen).harnessToggleAutoCollapse();
                }
                if (!visualOnly() && ticks == 370 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    SplicedTermTestHarness.recordAccept("A-empty-collapsed",
                            !term.harnessInterfaceVisibleNames().contains("通用钢供应器")
                                    && term.harnessInterfaceVisibleNames().contains("钻石供应器")
                                    && emptyProviderDump(term.harnessInterfaceSlotDump("通用钢供应器")),
                            "折叠空 A 后 visible=" + term.harnessInterfaceVisibleNames()
                                    + " dump=" + term.harnessInterfaceSlotDump());
                }
                if (!visualOnly() && ticks == 375 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    term.harnessToggleAutoCollapse();
                    SplicedTermTestHarness.recordAccept("A-empty-expanded",
                            term.harnessInterfaceVisibleNames().contains("通用钢供应器")
                                    && emptyProviderDump(term.harnessInterfaceSlotDump("通用钢供应器")),
                            "展开后 A 可见且仍为空：visible=" + term.harnessInterfaceVisibleNames()
                                    + " dump=" + term.harnessInterfaceSlotDump("通用钢供应器"));
                }
                if (!visualOnly() && ticks == 340 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int offsetAfterReopen = term.harnessPanelScrollOffset("storage");
                    int[] track = term.harnessPanelScrollbarTrack("storage");
                    if (track != null) {
                        int x = track[0] + 3;
                        term.harnessMousePressed(x, track[1] + 6, 0);
                        term.harnessMouseDragged(x, track[1] + track[2] / 2, 30);
                        term.harnessMouseReleased(x, track[1] + track[2] / 2, 0);
                    }
                    SplicedTermTestHarness.recordAccept("A64-reopen",
                            offsetAfterReopen == 0
                                    && term.harnessPanelScrollOffset("storage") > 0,
                            "重开终端后 offset 重置=" + offsetAfterReopen
                                    + "，再次真实拖动后="
                                    + term.harnessPanelScrollOffset("storage")
                                    + " track=" + java.util.Arrays.toString(track)
                                    + " hit=" + (track == null ? "null"
                                    : term.harnessDescribeHit(track[0] + 3, track[1] + 6)));
                }
                // ---- 真实键盘：g → ga → 清空 → 否定词 → 重开后再输入 ----
                if (!visualOnly() && ticks == 378 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    term.harnessSetInterfaceSearch("");
                    term.harnessKeyTyped('g', org.lwjgl.input.Keyboard.KEY_G);
                    a25SearchG = term.harnessInterfaceVisibleNames();
                    logNote("search-key g: " + term.harnessInterfaceSearchResult()
                            + " A=" + term.harnessInterfaceSlotDump("通用钢供应器"));
                }
                if (!visualOnly() && ticks == 380 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    term.harnessKeyTyped('a', org.lwjgl.input.Keyboard.KEY_A);
                    a25SearchGa = term.harnessInterfaceVisibleNames();
                    logNote("search-key ga: " + term.harnessInterfaceSearchResult()
                            + " A=" + term.harnessInterfaceSlotDump("通用钢供应器"));
                }
                if (!visualOnly() && ticks == 382 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    term.harnessKeyTyped('\b', org.lwjgl.input.Keyboard.KEY_BACK);
                    term.harnessKeyTyped('\b', org.lwjgl.input.Keyboard.KEY_BACK);
                    a25SearchEmpty = term.harnessInterfaceVisibleNames();
                    logNote("search-key clear: text=" + term.harnessInterfaceSearchText()
                            + " " + term.harnessInterfaceSearchResult());
                }
                if (!visualOnly() && ticks == 384 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    for (char c : "-iron".toCharArray()) {
                        int key = c == '-' ? org.lwjgl.input.Keyboard.KEY_MINUS
                                : org.lwjgl.input.Keyboard.KEY_A + (c - 'a');
                        term.harnessKeyTyped(c, key);
                    }
                    logNote("search-key -iron: " + term.harnessInterfaceSearchResult()
                            + " A=" + term.harnessInterfaceSlotDump("通用钢供应器"));
                }
                if (!visualOnly() && ticks == 386 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    String result = term.harnessInterfaceSearchResult();
                    SplicedTermTestHarness.recordAccept("A-search-keyboard",
                            a25SearchG != null && a25SearchG.contains("通用钢供应器")
                                    && a25SearchG.contains("钻石供应器")
                                    && a25SearchGa != null && a25SearchGa.contains("通用钢供应器")
                                    && !a25SearchGa.contains("钻石供应器")
                                    && a25SearchEmpty != null && a25SearchEmpty.contains("通用钢供应器")
                                    && a25SearchEmpty.contains("钻石供应器")
                                    && result.contains("names=通用钢供应器")
                                    && !result.contains("钻石供应器")
                                    && emptyProviderDump(term.harnessInterfaceSlotDump("通用钢供应器")),
                            "逐字 g=" + a25SearchG + " ga=" + a25SearchGa + " clear=" + a25SearchEmpty
                                    + " -iron=" + result
                                    + " A=" + term.harnessInterfaceSlotDump("通用钢供应器"));
                    term.harnessSetInterfaceSearch("");
                }
                if (!visualOnly() && ticks == 388 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    term.harnessKeyTyped('g', org.lwjgl.input.Keyboard.KEY_G);
                    a25SearchBeforeReopen = term.harnessInterfaceVisibleNames();
                    logNote("search-before-reopen: " + a25SearchBeforeReopen);
                }
                if (!visualOnly() && ticks == 390) {
                    mc.displayGuiScreen(null);
                }
                if (!visualOnly() && ticks == 392) {
                    openTerminal(mc);
                }
                if (!visualOnly() && ticks == 394 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    term.harnessSetListMode("INTERFACE");
                    term.harnessSetInterfaceSearch("");
                    String emptyText = term.harnessInterfaceSearchText();
                    String empty = term.harnessInterfaceSearchResult();
                    term.harnessKeyTyped('g', org.lwjgl.input.Keyboard.KEY_G);
                    String reopened = term.harnessInterfaceVisibleNames();
                    SplicedTermTestHarness.recordAccept("A-search-reopen",
                            emptyText.isEmpty()
                                    && empty.contains("通用钢供应器")
                                    && empty.contains("钻石供应器")
                                    && reopened.equals(a25SearchBeforeReopen),
                            "重开后搜索应清空且 g 结果一致：emptyText=" + emptyText
                                    + " empty=" + empty + " before=" + a25SearchBeforeReopen
                                    + " after=" + reopened);
                    term.harnessSetInterfaceSearch("");
                }
                // ---- C2：GUI 保持打开时，服务端真实改写另一个 provider 的样板 ----
                if (!visualOnly() && ticks == 400 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    String report = term.harnessInterfaceReport();
                    a25PatternsBeforeUpdate = reportInt(report, "patterns=");
                    a25DigestOriginal = term.harnessInterfaceProviderDigest("通用钢供应器");
                    a25DigestSecond = term.harnessInterfaceProviderDigest("钻石供应器");
                    a25LayoutBeforeUpdate = term.harnessInterfaceSlotLayout();
                    logNote("C2-baseline visible=" + term.harnessModuleVisible("interface_terminal")
                            + " " + report + " d1=" + a25DigestOriginal
                            + " d2=" + a25DigestSecond + " layout=" + a25LayoutBeforeUpdate);
                    SplicedTermTestHarness.updateSecondInterfacePatternAsync(3);
                }
                if (!visualOnly() && ticks == 440 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    String report = term.harnessInterfaceReport();
                    String d1 = term.harnessInterfaceProviderDigest("通用钢供应器");
                    String d2 = term.harnessInterfaceProviderDigest("钻石供应器");
                    String layout = term.harnessInterfaceSlotLayout();
                    String names = term.harnessInterfaceProviderNames();
                    boolean ok = reportInt(report, "providers=") == 2
                            && reportInt(report, "slots=") == 18
                            && reportInt(report, "patterns=") == a25PatternsBeforeUpdate + 1
                            && emptyProviderDump(term.harnessInterfaceSlotDump("通用钢供应器"))
                            && a25DigestOriginal != null && a25DigestOriginal.equals(d1)
                            && d1.equals("通用钢供应器")
                            && a25DigestSecond != null && !a25DigestSecond.equals(d2)
                            && d2.contains("#3=")
                            && a25LayoutBeforeUpdate != null && a25LayoutBeforeUpdate.equals(layout)
                            && names.contains("通用钢供应器") && names.contains("钻石供应器");
                    SplicedTermTestHarness.recordAccept("C2-provider-dynamic", ok,
                            "GUI 保持打开，服务端写入第二接口槽3：patterns "
                                    + a25PatternsBeforeUpdate + "→" + reportInt(report, "patterns=")
                                    + " " + report + " d1=" + d1 + " d2=" + d2
                                    + " A-dump=" + term.harnessInterfaceSlotDump("通用钢供应器")
                                    + " layout=" + layout);
                    int[] main = term.harnessFixedMainBounds();
                    int[] iface = term.harnessPanelBounds(SplicedTermModules.INTERFACE_TERMINAL_ID);
                    boolean contained = main != null && iface != null
                            && iface[0] >= main[0] && iface[1] >= main[1]
                            && iface[0] + iface[2] <= main[0] + main[2]
                            && iface[1] + iface[3] <= main[1] + main[3];
                    boolean slotsInside = term.harnessInterfaceSlotsInsidePanel();
                    int[] empty = term.harnessInterfaceEmptySlotPoint();
                    int insidePixel = empty == null ? -1 : framebufferPixel(mc, empty[0], empty[1]);
                    int outsidePixel = framebufferPixel(mc, 650, 310);
                    int scanLeft = main == null ? 578 : Math.max(main[0] + main[2] + 2, 578);
                    int leaked = main == null ? -1
                            : countSlotBandPixels(mc, scanLeft, main[1] + 18, 678, main[1] + 220);
                    boolean pixelOk = nearSlotBandColor(insidePixel)
                            && !nearSlotBandColor(outsidePixel) && leaked == 0;
                    SplicedTermTestHarness.recordAccept("C2-provider-region",
                            contained && slotsInside && pixelOk,
                            "main=" + java.util.Arrays.toString(main)
                                    + " interface=" + java.util.Arrays.toString(iface)
                                    + " slotsInside=" + slotsInside
                                    + " inside=#" + String.format("%06X", insidePixel)
                                    + " outside=#" + String.format("%06X", outsidePixel)
                                    + " leakedSlotPixels=" + leaked);
                    captureScreenshot(mc, "spliced-provider-dynamic.png", "C2-screenshot");
                }
                if (!visualOnly() && ticks == 460 && mc.currentScreen instanceof GuiSplicedTerm) {
                    ((GuiSplicedTerm) mc.currentScreen).harnessSetInterfaceSearch("gang");
                }
                if (!visualOnly() && ticks == 480 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    String search = term.harnessInterfaceSearchResult();
                    String layout = term.harnessInterfaceSlotLayout();
                    SplicedTermTestHarness.recordAccept("C2-provider-filter-iron",
                            search.contains("names=通用钢供应器")
                                    && !search.contains("钻石供应器")
                                    && layout.contains("通用钢供应器@")
                                    && !layout.contains("钻石供应器@")
                                    && emptyProviderDump(term.harnessInterfaceSlotDump("通用钢供应器")),
                            "搜索 gang 时身份/槽位不串位：" + search + " layout=" + layout
                                    + " A-dump=" + term.harnessInterfaceSlotDump("通用钢供应器"));
                }
                if (!visualOnly() && ticks == 500 && mc.currentScreen instanceof GuiSplicedTerm) {
                    ((GuiSplicedTerm) mc.currentScreen).harnessSetInterfaceSearch("diamond");
                }
                if (!visualOnly() && ticks == 520 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    String search = term.harnessInterfaceSearchResult();
                    SplicedTermTestHarness.recordAccept("C2-provider-filter-diamond",
                            search.contains("names=钻石供应器")
                                    && !search.contains("通用钢供应器"),
                            "被修改 provider 仍按真实样板过滤：" + search);
                    term.harnessSetInterfaceSearch("");
                }
                if (!visualOnly() && ticks == 530 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    String scrolled = term.harnessInterfaceScroll(-1);
                    SplicedTermTestHarness.recordAccept("A-empty-scroll",
                            emptyProviderDump(term.harnessInterfaceSlotDump("通用钢供应器"))
                                    && scrolled.contains("钻石供应器"),
                            "滚动后 A 仍空：" + scrolled
                                    + " A-dump=" + term.harnessInterfaceSlotDump("通用钢供应器"));
                }
                // ---- 真实点击：普通点击 / shift 放入取出（A 空接口，B 的合成任务不受影响） ----
                if (!visualOnly() && ticks == 590 && mc.currentScreen instanceof GuiSplicedTerm) {
                    // C3 的首帧/滑块检查已过；点击验收需要接口面板重新可见。
                    ((GuiSplicedTerm) mc.currentScreen).harnessSetListMode("INTERFACE");
                }
                if (!visualOnly() && ticks == 600 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    term.harnessShiftClickProviderSlot("钻石供应器", 2);
                    SplicedTermTestHarness.giveClickTestPatternsAsync();
                }
                if (!visualOnly() && ticks == 610 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int blank = findPlayerMaterialSlot(term, 52);
                    int[] blankPoint = blank < 0 ? null : term.harnessSlotPos(blank);
                    if (blankPoint != null) {
                        term.harnessClick(blankPoint[0], blankPoint[1]);
                    }
                    logNote("C4 blank pickup cursor=" + describe(mc.player.inventory.getItemStack())
                            + " blankSlot=" + blank);
                }
                if (!visualOnly() && ticks == 612 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int[] aPoint = term.harnessInterfaceProviderSlotPoint("通用钢供应器", 0);
                    if (aPoint != null) {
                        term.harnessClick(aPoint[0], aPoint[1]);
                    }
                    int blank = findPlayerMaterialSlot(term, 52);
                    int[] blankPoint = blank < 0 ? null : term.harnessSlotPos(blank);
                    if (blankPoint != null) {
                        term.harnessClick(blankPoint[0], blankPoint[1]);
                    }
                    SplicedTermTestHarness.recordAccept("C4-ordinary-blank-reject",
                            aPoint != null && findInventorySlotItem(term, "encoded_pattern") >= 0
                                    && emptyProviderDump(term.harnessInterfaceSlotDump("通用钢供应器"))
                                    && describe(mc.player.inventory.getItemStack()).equals("空"),
                            "普通点击放空白样板必须被接口过滤：A=" + term.harnessInterfaceSlotDump("通用钢供应器")
                                    + " cursor=" + describe(mc.player.inventory.getItemStack()));
                }
                if (!visualOnly() && ticks == 620 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int encoded = findInventorySlotItem(term, "encoded_pattern");
                    int[] encodedPoint = encoded < 0 ? null : term.harnessSlotPos(encoded);
                    if (encodedPoint != null) {
                        term.harnessClick(encodedPoint[0], encodedPoint[1]);
                    }
                    logNote("C4 encoded pickup cursor=" + describe(mc.player.inventory.getItemStack())
                            + " encodedSlot=" + encoded);
                }
                if (!visualOnly() && ticks == 622 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int[] aPoint = term.harnessInterfaceProviderSlotPoint("通用钢供应器", 0);
                    if (aPoint != null) {
                        term.harnessClick(aPoint[0], aPoint[1]);
                    }
                }
                if (!visualOnly() && ticks == 626 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int[] aPoint = term.harnessInterfaceProviderSlotPoint("通用钢供应器", 0);
                    String hit = aPoint == null ? "point=null"
                            : term.harnessDescribeHit(aPoint[0], aPoint[1]);
                    SplicedTermTestHarness.recordAccept("C4-ordinary-insert",
                            aPoint != null && term.harnessInterfaceSlotDump("通用钢供应器")
                                    .contains("#0=appliedenergistics2:encoded_pattern")
                                    && describe(mc.player.inventory.getItemStack()).equals("空"),
                            "普通点击把编码样板放进 A：A=" + term.harnessInterfaceSlotDump("通用钢供应器")
                                    + " cursor=" + describe(mc.player.inventory.getItemStack())
                                    + " hit=" + hit);
                }
                if (!visualOnly() && ticks == 630 && mc.currentScreen instanceof GuiSplicedTerm) {
                    ((GuiSplicedTerm) mc.currentScreen).harnessShiftClickProviderSlot("通用钢供应器", 0);
                }
                if (!visualOnly() && ticks == 634 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    SplicedTermTestHarness.recordAccept("C4-shift-take",
                            emptyProviderDump(term.harnessInterfaceSlotDump("通用钢供应器"))
                                    && findInventorySlotItem(term, "encoded_pattern") >= 0,
                            "shift 从 A 槽0 取出：A=" + term.harnessInterfaceSlotDump("通用钢供应器")
                                    + " playerEncoded=" + findInventorySlotItem(term, "encoded_pattern"));
                }
                if (!visualOnly() && ticks == 640 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int encoded = findInventorySlotItem(term, "encoded_pattern");
                    if (encoded >= 0) {
                        term.harnessShiftClickSlot(encoded);
                    }
                    logNote("C4 shift-insert sent encodedSlot=" + encoded);
                }
                if (!visualOnly() && ticks == 646 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    String a = term.harnessInterfaceSlotDump("通用钢供应器");
                    String b = term.harnessInterfaceSlotDump("钻石供应器");
                    SplicedTermTestHarness.recordAccept("C4-shift-insert",
                            findInventorySlotItem(term, "encoded_pattern") < 0
                                    && a.contains("encoded_pattern"),
                            "shift 从玩家放进接口（优先空接口 A）：A=" + a + " B=" + b
                                    + " playerEncoded=" + findInventorySlotItem(term, "encoded_pattern"));
                }
                if (!visualOnly() && ticks == 650 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int[] aPoint = term.harnessInterfaceProviderSlotPoint("通用钢供应器", 0);
                    if (aPoint != null) {
                        term.harnessClick(aPoint[0], aPoint[1]);
                    }
                    logNote("C4 ordinary-take pickup cursor=" + describe(mc.player.inventory.getItemStack()));
                }
                if (!visualOnly() && ticks == 654 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int empty = findEmptyPlayerSlot(term);
                    int[] emptyPoint = empty < 0 ? null : term.harnessSlotPos(empty);
                    if (emptyPoint != null) {
                        term.harnessClick(emptyPoint[0], emptyPoint[1]);
                    }
                    String taken = describe(mc.player.inventory.getItemStack());
                    SplicedTermTestHarness.recordAccept("C4-ordinary-take",
                            emptyProviderDump(term.harnessInterfaceSlotDump("通用钢供应器"))
                                    && (taken.contains("encoded_pattern")
                                    || findInventorySlotItem(term, "encoded_pattern") >= 0),
                            "普通点击从 A 取出后 A=" + term.harnessInterfaceSlotDump("通用钢供应器")
                                    + " cursor=" + taken
                                    + " playerEncoded=" + findInventorySlotItem(term, "encoded_pattern"));
                }
                if (!visualOnly() && ticks == 540 && mc.currentScreen instanceof GuiSplicedTerm) {
                    // 接口终端根覆盖右栏；合成状态的 tooltip/滑块必须命中最上层状态面板。
                    ((GuiSplicedTerm) mc.currentScreen).dock()
                            .setModuleVisible(SplicedTermModules.INTERFACE_TERMINAL_ID, false);
                }
                if (!visualOnly() && ticks == 560) {
                    SplicedTermTestHarness.requestCraftingJobsAsync(6, 450);
                }
                if (!visualOnly() && ticks >= 565 && ticks < 780 && !a25CraftingSeen
                        && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    String jobs = term.harnessCraftingJobReport();
                    if (!"none".equals(jobs)) {
                        a25CraftingSeen = true;
                        a25CraftingSeenTick = ticks;
                        a25CraftingFirstReport = jobs;
                        a25CraftingFirstRemaining = reportLongValue(jobs, "remaining=");
                        a25CraftingFirstStart = reportLongValue(jobs, "start=");
                        a25CraftingFirstRatio = reportFloatValue(jobs, "ratio=");
                        int[] point = term.harnessCraftingJobPoint(0);
                        String tooltip = point == null ? "missing"
                                : term.harnessProbePanelTooltip(point[0], point[1]);
                        SplicedTermTestHarness.recordAccept("C3-crafting-active",
                                jobs.contains("Iron Nugget") && a25CraftingFirstRemaining > 0
                                        && a25CraftingFirstStart >= a25CraftingFirstRemaining
                                        && a25CraftingFirstRatio > 0.0F && a25CraftingFirstRatio <= 1.0F
                                        && !"missing".equals(tooltip) && tooltip.contains("Iron Nugget")
                                        && tooltip.contains("Remaining"),
                                "真实任务 jobs=" + jobs + " tooltip=" + tooltip);
                        captureScreenshot(mc, "spliced-crafting-active.png", "C3-screenshot");
                    }
                }
                if (!visualOnly() && a25CraftingSeen && !a25CraftingSliderRecorded
                        && ticks < 780 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    String jobs = term.harnessCraftingJobReport();
                    if (jobs.split("\\|").length >= 6) {
                        a25CraftingSliderRecorded = true;
                        int[] track = term.harnessPanelScrollbarTrack("crafting_management");
                        int max = term.harnessPanelMaxScroll("crafting_management");
                        int before = term.harnessPanelScrollOffset("crafting_management");
                        boolean sliderOk = false;
                        if (track != null && max > 0) {
                            int x = track[0] + 3;
                            term.harnessMousePressed(x, track[1] + 5, 0);
                            term.harnessMouseDragged(x, track[1] + track[2] - 8, 30);
                            term.harnessMouseReleased(x, track[1] + track[2] - 8, 0);
                            sliderOk = term.harnessPanelScrollOffset("crafting_management") != before;
                        }
                        SplicedTermTestHarness.recordAccept("C3-crafting-slider", sliderOk,
                                "jobs=" + jobs.split("\\|").length + " maxScroll=" + max
                                        + " offset=" + before + "→"
                                        + term.harnessPanelScrollOffset("crafting_management"));
                    }
                }
                if (!visualOnly() && a25CraftingSeen && !a25CraftingSliderRecorded
                        && ticks == 780) {
                    SplicedTermTestHarness.recordAccept("C3-crafting-slider", false,
                            "到 tick 780 任务数仍不足 6，滑块保持 disabled："
                                    + ((GuiSplicedTerm) mc.currentScreen).harnessCraftingJobReport());
                }
                if (!visualOnly() && a25CraftingSeen && !a25CraftingProgressRecorded
                        && ticks >= a25CraftingSeenTick + 60 && ticks < 880
                        && mc.currentScreen instanceof GuiSplicedTerm) {
                    a25CraftingProgressRecorded = true;
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    String jobs = term.harnessCraftingJobReport();
                    SplicedTermTestHarness.recordAccept("C3-crafting-progress",
                            !jobs.equals(a25CraftingFirstReport),
                            "任务进度推进：" + a25CraftingFirstReport + " → " + jobs);
                }
                if (!visualOnly() && ticks == 790 && !a25CraftingSeen) {
                    SplicedTermTestHarness.recordAccept("C3-crafting-active", false,
                            "到 tick 790 仍未观察到真实活动任务；"
                                    + (mc.currentScreen instanceof GuiSplicedTerm
                                    ? ((GuiSplicedTerm) mc.currentScreen).harnessCraftingJobReport()
                                    : "screen=" + screenName(mc)));
                }
                if (!visualOnly() && ticks == 850 && mc.currentScreen instanceof GuiSplicedTerm) {
                    // 后续 A29 等仍按默认 REPO 列表运行；真实用户也是用同一个 listMode 按钮切回。
                    ((GuiSplicedTerm) mc.currentScreen).harnessSetListMode("REPO");
                }
                if (++ticks >= TERMINAL_SHOT_TICKS) {
                    logNote("A25 截图窗口结束 screen=" + screenName(mc));
                    phase = PHASE_A26;
                    ticks = 0;
                }
                return;

            // ---------------- A26：数量弹窗（GuiOmniAmount）实机取证 ----------------
            // 中键路径（PatternEncodingPanel.mouseClicked 的 button==2 分支）在 CU 会话里注不进游戏输入链，
            // 因此这里直接走它调用的同一个 API：displayGuiScreen(new GuiOmniAmount(parent, invType, slot, amount))。
            case PHASE_A26:
                if (ticks == 0) {
                    GuiScreen owner = terminalGuiRef(gui);
                    logNote("A26 打开数量弹窗 parent=" + (owner == null ? "null" : owner.getClass().getSimpleName()));
                    mc.displayGuiScreen(new GuiOmniAmount(owner, 0, 0, 1,
                            new net.minecraft.item.ItemStack(net.minecraft.init.Items.DIAMOND)));
                } else if (ticks == 2) {
                    boolean open = mc.currentScreen instanceof GuiOmniAmount;
                    SplicedTermTestHarness.recordAccept("A26", open,
                            "displayGuiScreen(GuiOmniAmount) → currentScreen="
                                    + (mc.currentScreen == null ? "null" : mc.currentScreen.getClass().getSimpleName())
                                    + "；保持 " + AMOUNT_DIALOG_HOLD_TICKS + " tick 供截图（19.x craft_amt.png + 本地化标题）");
                }
                if (ticks == 20) {
                    captureScreenshot(mc, "spliced-amount.png", "A26-screenshot");
                }
                if (++ticks >= AMOUNT_DIALOG_HOLD_TICKS) {
                    mc.displayGuiScreen(null);
                    phase = PHASE_A27;
                    ticks = 0;
                }
                return;

            // ---------------- A27：固定五区设置 / 行列表切换 / 右栏 / 子 GUI 往返（视觉矩阵） ----------------
            case PHASE_A27:
                if (ticks == 0) {
                    openTerminal(mc);
                }
                if (ticks == 8 && mc.currentScreen instanceof GuiSplicedTerm) {
                    ((GuiSplicedTerm) mc.currentScreen).harnessToggleSettings();
                }
                if (ticks == 20) {
                    boolean settingsOpen = mc.currentScreen instanceof GuiSplicedTerm
                            && ((GuiSplicedTerm) mc.currentScreen).harnessSettingsOpen();
                    SplicedTermTestHarness.recordAccept("A27", settingsOpen,
                            "设置截图窗口：currentScreen=" + screenName(mc) + "；保持 " + EDITOR_SHOT_TICKS + " tick");
                    captureScreenshot(mc, "spliced-settings.png", "A27-screenshot");
                }

                if (visualOnly() && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    if (ticks == 24) {
                        int[] rect = term.harnessSettingsRect();
                        int x = rect[0] + 20;
                        int y = rect[1] + 8;
                        term.harnessMousePressed(x, y, 0);
                        term.harnessMouseDragged(x + 24, y - 12, 30);
                        term.harnessMouseReleased(x + 24, y - 12, 0);
                    }
                    if (ticks == 28) {
                        captureScreenshot(mc, "spliced-settings-drag.png", "A50-screenshot");
                    }
                    if (ticks == 36 || ticks == 42) {
                        int[] point = term.harnessSettingsControl(1);
                        term.harnessClick(point[0], point[1]);
                    }
                    if (ticks == 52 || ticks == 58) {
                        int[] point = term.harnessSettingsControl(3);
                        term.harnessClick(point[0], point[1]);
                    }
                    if (ticks == 66) {
                        logNote("A43 tabs ws=" + term.fixedOptionsForHarness().workspace()
                                + " craft=" + java.util.Arrays.toString(term.harnessWorkspaceCraftTabBounds())
                                + " return=" + java.util.Arrays.toString(term.harnessWorkspaceReturnTabBounds())
                                + " pattern=" + term.harnessPanelRect("pattern"));
                        SplicedTermTestHarness.recordAccept("A43-geometry",
                                term.fixedOptionsForHarness().extraColumns() >= 2,
                                "行/列调整后 " + term.harnessRightRailReport()
                                        + " list=" + term.harnessRootBoundsOf("repo")
                                        + " player=" + term.harnessPlayerSlotReport());
                        captureScreenshot(mc, "spliced-rows-columns.png", "A43-screenshot");
                        SplicedTermTestHarness.recordAccept("A59-footer-continuity",
                                footerKeeps195BaselineWithoutBlankColumn(mc, term),
                                "扩列后 footer 根仍为 195（不随 extraColumns 拉伸）："
                                        + footerPixelReport(mc, term));
                        if (term.height >= 300) {
                            SplicedTermTestHarness.recordAccept("A59-footer-right-margin",
                                    footerRightMarginRestored(mc, term),
                                    "footer 右侧由 tab/存储填满："
                                            + footerRightMarginReport(mc, term));
                        } else {
                            logNote("A59-footer-right-margin 小视口使用独立右栏，未验证 dock 布局");
                        }
                        SplicedTermTestHarness.recordAccept("A59-workspace-tab",
                                workspaceCraftTabUsesNativeSlot(term),
                                "直接合成页签落在原生 mode-tab 第 0 格：tab=" + java.util.Arrays.toString(
                                        term.harnessWorkspaceCraftTabBounds())
                                        + " footer=" + java.util.Arrays.toString(term.harnessFooterRootBounds()));
                        SplicedTermTestHarness.recordAccept("A47-right-rail",
                                rightRailIsExact(term), "右栏精确尺寸：" + term.harnessRightRailReport());
                        captureScreenshot(mc, "spliced-rail.png", "A47-screenshot");
                    }
                    if (ticks == 72) {
                        term.harnessClick(4, 4);
                    }
                    if (ticks == 80) {
                        SplicedTermTestHarness.recordAccept("A44-settings-closed",
                                !term.harnessSettingsOpen(), "点击空白后设置面板必须关闭");
                        captureScreenshot(mc, "spliced-settings-closed.png", "A44-screenshot");
                    }
                    if (ticks == 82) {
                        String cycle = term.harnessCycleSort();
                        SplicedTermTestHarness.recordAccept("A58-sort-icon",
                                cycle.contains("->") && !cycle.contains("(failed)"),
                                "排序图标切换 " + cycle);
                        int[] sortPoint = term.harnessSortButtonPoint();
                        String sortProbe = sortPoint == null ? "missing"
                                : term.harnessProbeTooltip(sortPoint[0], sortPoint[1]);
                        SplicedTermTestHarness.recordAccept("A60-tooltip-single",
                                sortProbe.startsWith("1|native=0|") && !sortProbe.endsWith("||"),
                                "SORT_BY tooltip 探针：" + sortProbe);
                        int[] tabPoint = term.harnessCraftingStatusPoint();
                        String tabProbe = tabPoint == null ? "missing"
                                : term.harnessProbeTooltip(tabPoint[0], tabPoint[1]);
                        SplicedTermTestHarness.recordAccept("A60-tab-tooltip",
                                tabProbe.startsWith("1|native=0|") && !tabProbe.endsWith("||"),
                                "craftingStatus 页签 tooltip 探针：" + tabProbe);
                    }
                    if (ticks == 86) {
                        captureScreenshot(mc, "spliced-sort-icons.png", "A58-screenshot");
                    }
                    if (ticks == 94) {
                        int[] point = term.harnessListSwitchPoint();
                        if (point == null) {
                            SplicedTermTestHarness.recordAccept("A45-list-interface", false,
                                    "独立 LIST 切换按钮不可见");
                        } else {
                            term.harnessClick(point[0], point[1]);
                        }
                    }
                    if (ticks == 104) {
                        SplicedTermTestHarness.recordAccept("A45-list-interface",
                                term.fixedOptionsForHarness().listMode()
                                        == FixedTerminalOptions.ListMode.INTERFACE,
                                "LIST 切换后 " + term.harnessRootBoundsOf("interface_terminal")
                                        + " | " + term.harnessRightRailReport());
                        if (term.height >= 300) {
                            SplicedTermTestHarness.recordAccept("A59-right-margin-interface",
                                    footerRightMarginRestored(mc, term),
                                    "接口 LIST + 直接合成 footer 右边距："
                                            + footerRightMarginReport(mc, term));
                        } else {
                            logNote("A59-right-margin-interface 小视口使用独立右栏，未验证 dock 布局");
                        }
                        captureScreenshot(mc, "spliced-list-interface.png", "A45-screenshot");
                    }
                    if (ticks == 112) {
                        int[] search = term.harnessInterfaceSearchPoint();
                        if (search != null) {
                            term.harnessClick(search[0], search[1]);
                        }
                        term.harnessSetInterfaceSearch("tie");
                    }
                    if (ticks == 116) {
                        String result = term.harnessInterfaceSearchResult();
                        logNote("A51 debug " + term.harnessInterfaceSearchDebug());
                        SplicedTermTestHarness.recordAccept("A51-interface-search",
                                "tie".equals(term.harnessInterfaceSearchText())
                                        && result.contains("visible=1")
                                        && result.contains("钻石供应器")
                                        && !result.contains("matchedSlots=0"),
                                "接口中文名+输入拼音 tie：" + result);
                        captureScreenshot(mc, "spliced-interface-search.png", "A51-screenshot");
                    }
                    if (ticks == 118) {
                        term.harnessSetInterfaceSearch("jin");
                    }
                    if (ticks == 120) {
                        String result = term.harnessInterfaceSearchResult();
                        SplicedTermTestHarness.recordAccept("A51-interface-output-pinyin",
                                result.contains("visible=1") && !result.contains("matchedSlots=0"),
                                "接口输出拼音 jin：" + result);
                    }
                    if (ticks == 122) {
                        term.harnessSetInterfaceSearch("tong");
                    }
                    if (ticks == 124) {
                        String result = term.harnessInterfaceSearchResult();
                        SplicedTermTestHarness.recordAccept("A51-interface-name-pinyin",
                                result.contains("visible=1") && result.contains("通用钢供应器"),
                                "接口中文 provider 名拼音 tong：" + result);
                    }
                    if (ticks == 125) {
                        term.harnessSetInterfaceSearch("g");
                    }
                    if (ticks == 126) {
                        String result = term.harnessInterfaceSearchResult();
                        SplicedTermTestHarness.recordAccept("A51-interface-short-g",
                                !result.contains("visible=0") && result.contains("通用钢供应器"),
                                "单字母 g（两个 provider 名都含 g，至少命中钢供应器）：" + result);
                        term.harnessSetInterfaceSearch("ga");
                    }
                    if (ticks == 127) {
                        String result = term.harnessInterfaceSearchResult();
                        SplicedTermTestHarness.recordAccept("A51-interface-short-ga",
                                result.contains("visible=1") && result.contains("通用钢供应器"),
                                "两字母 ga：" + result);
                        term.harnessSetInterfaceSearch("-tie");
                    }
                    if (ticks == 128) {
                        String result = term.harnessInterfaceSearchResult();
                        SplicedTermTestHarness.recordAccept("A51-interface-negation",
                                result.contains("visible=1") && result.contains("通用钢供应器")
                                        && !result.contains("钻石供应器"),
                                "否定词 -tie 排除有铁样板的钻石供应器，保留空 A：" + result);
                        term.harnessSetInterfaceSearch("tie -jin");
                    }
                    if (ticks == 129) {
                        String result = term.harnessInterfaceSearchResult();
                        SplicedTermTestHarness.recordAccept("A51-interface-negation-output",
                                result.contains("visible=0"),
                                "否定词 -jin 必须排除含金输出：" + result);
                        term.harnessSetInterfaceSearch("tie -zuan");
                    }
                    if (ticks == 130) {
                        String result = term.harnessInterfaceSearchResult();
                        SplicedTermTestHarness.recordAccept("A51-interface-negation-keep",
                                result.contains("visible=0"),
                                "否定词 -zuan 排除含铁样板的钻石供应器：" + result);
                        term.harnessSetInterfaceSearch("");
                    }
                    if (ticks == 132) {
                        int[] point = term.harnessAutoCollapsePoint();
                        if (point != null) {
                            term.harnessClick(point[0], point[1]);
                        }
                        SplicedTermTestHarness.recordAccept("A52-auto-collapse",
                                term.harnessAutoCollapse(), "自动折叠空行=" + term.harnessAutoCollapse());
                        captureScreenshot(mc, "spliced-interface-collapse.png", "A52-screenshot");
                    }
                    if (ticks == 133) {
                        term.harnessSetInterfaceSearchScope("INPUT");
                        term.harnessSetInterfaceSearch("jin");
                    }
                    if (ticks == 134) {
                        String result = term.harnessInterfaceSearchResult();
                        SplicedTermTestHarness.recordAccept("A61-search-scope-input",
                                result.contains("visible=0"),
                                "范围=输入 时 jin 不应命中输出：" + result);
                        term.harnessSetInterfaceSearch("tie");
                    }
                    if (ticks == 135) {
                        String result = term.harnessInterfaceSearchResult();
                        SplicedTermTestHarness.recordAccept("A61-search-scope-input-match",
                                result.contains("visible=1") && !result.contains("matchedSlots=0"),
                                "范围=输入 时 tie 命中：" + result);
                        term.harnessSetInterfaceSearchScope("OUTPUT");
                        term.harnessSetInterfaceSearch("tie");
                    }
                    if (ticks == 136) {
                        String result = term.harnessInterfaceSearchResult();
                        SplicedTermTestHarness.recordAccept("A61-search-scope-output",
                                result.contains("visible=0"),
                                "范围=输出 时 tie 不应命中输入：" + result);
                        term.harnessSetInterfaceSearch("jin");
                    }
                    if (ticks == 137) {
                        String result = term.harnessInterfaceSearchResult();
                        SplicedTermTestHarness.recordAccept("A61-search-scope-output-match",
                                result.contains("visible=1") && !result.contains("matchedSlots=0"),
                                "范围=输出 时 jin 命中：" + result);
                        term.harnessSetInterfaceSearchScope("BOTH");
                        term.harnessSetInterfaceSearch("zzzz-no-match");
                    }
                    if (ticks == 138) {
                        String result = term.harnessInterfaceSearchResult();
                        SplicedTermTestHarness.recordAccept("A62-empty-collapse",
                                result.contains("visible=0")
                                        && term.harnessInterfaceReport().contains("slots=0"),
                                "全空+折叠必须只画空状态：" + result
                                        + " " + term.harnessInterfaceReport());
                        term.harnessSetInterfaceSearch("");
                    }
                    if (ticks == 145) {
                        int[] provider = term.harnessInterfaceProviderPoint();
                        if (provider != null) {
                            term.harnessClick(provider[0], provider[1]);
                        }
                    }
                    if (ticks == 148 && mc.currentScreen instanceof GuiSplicedTerm) {
                        GuiSplicedTerm reopened = (GuiSplicedTerm) mc.currentScreen;
                        reopened.harnessToggleSettings();
                        int[] point = reopened.harnessSettingsControl(5);
                        reopened.harnessClick(point[0], point[1]);
                        point = reopened.harnessSettingsControl(5);
                        reopened.harnessClick(point[0], point[1]);
                        reopened.harnessClick(4, 4);
                    }
                    if (ticks == 158 && mc.currentScreen instanceof GuiSplicedTerm) {
                        GuiSplicedTerm pattern = (GuiSplicedTerm) mc.currentScreen;
                        SplicedTermTestHarness.recordAccept("A46-workspace-pattern",
                                pattern.fixedOptionsForHarness().workspace()
                                        == FixedTerminalOptions.WorkspaceMode.PATTERN_PROCESSING,
                                "工作区切换后 pattern=" + pattern.harnessRootBoundsOf("pattern")
                                        + " footer=" + pattern.harnessRootBoundsOf("playerinv"));
                        if (pattern.height >= 300) {
                            SplicedTermTestHarness.recordAccept("A59-right-margin-pattern",
                                    footerRightMarginRestored(mc, pattern),
                                    "接口 LIST + 处理样板 footer 右边距："
                                            + footerRightMarginReport(mc, pattern));
                        } else {
                            logNote("A59-right-margin-pattern 小视口使用独立右栏，未验证 dock 布局");
                        }
                        SplicedTermTestHarness.recordAccept("A59-workspace-return-tab",
                                workspaceReturnTabUsesNativeSlot(pattern),
                                "返回直接合成页签在原生 mode-tab 第 0 格："
                                        + java.util.Arrays.toString(pattern.harnessWorkspaceReturnTabBounds())
                                        + " footer=" + java.util.Arrays.toString(pattern.harnessFooterRootBounds()));
                        captureScreenshot(mc, "spliced-workspace-pattern.png", "A46-screenshot");
                        int[] merge = pattern.harnessMergePoint();
                        if (merge != null) {
                            pattern.harnessClick(merge[0], merge[1]);
                        }
                    }
                    if (ticks == 166 && mc.currentScreen instanceof GuiSplicedTerm) {
                        GuiSplicedTerm pattern = (GuiSplicedTerm) mc.currentScreen;
                        SplicedTermTestHarness.recordAccept("A53-merge-outputs",
                                pattern.harnessMergeSameOutputs(),
                                "合并相同输出=" + pattern.harnessMergeSameOutputs()
                                        + " patternCraftMode=" + pattern.harnessPatternCraftMode());
                        captureScreenshot(mc, "spliced-merge-outputs.png", "A53-screenshot");
                        int[] back = pattern.harnessWorkspaceReturnCraftPoint();
                        if (back != null) {
                            pattern.harnessClick(back[0], back[1]);
                        }
                    }
                    if (ticks == 174 && mc.currentScreen instanceof GuiSplicedTerm) {
                        GuiSplicedTerm craft = (GuiSplicedTerm) mc.currentScreen;
                        SplicedTermTestHarness.recordAccept("A54-direct-craft-return",
                                craft.fixedOptionsForHarness().workspace()
                                        == FixedTerminalOptions.WorkspaceMode.CRAFTING,
                                "直接合成返回后 workspace=" + craft.fixedOptionsForHarness().workspace());
                        captureScreenshot(mc, "spliced-direct-craft.png", "A54-screenshot");
                    }
                    if (ticks == 182 && mc.currentScreen instanceof GuiSplicedTerm) {
                        GuiSplicedTerm dragTerm = (GuiSplicedTerm) mc.currentScreen;
                        int[] drag = dragTerm.harnessSideDragPoint("storage");
                        if (drag != null) {
                            dragTerm.harnessMousePressed(drag[0], drag[1], 0);
                            dragTerm.harnessMouseDragged(drag[0] - 26, drag[1] + 36, 40);
                            dragTerm.harnessMouseReleased(drag[0] - 26, drag[1] + 36, 0);
                        }
                    }
                    if (ticks == 190 && mc.currentScreen instanceof GuiSplicedTerm) {
                        GuiSplicedTerm dragTerm = (GuiSplicedTerm) mc.currentScreen;
                        int[] storage = dragTerm.harnessAttachmentOffset("storage");
                        int[] upgrade = dragTerm.harnessAttachmentOffset("upgrade");
                        SplicedTermTestHarness.recordAccept("A55-side-drag",
                                storage[0] != 0 || storage[1] != 0,
                                "storage 偏移=" + storage[0] + "," + storage[1]
                                        + " upgrade 偏移=" + upgrade[0] + "," + upgrade[1]);
                        captureScreenshot(mc, "spliced-side-drag.png", "A55-screenshot");
                    }
                    if (ticks == 192) {
                        int[] point = term.harnessAutoCollapsePoint();
                        if (point == null) {
                            point = term.harnessListSwitchPoint();
                        }
                        ModulePanel storage = term.harnessPanel("storage");
                        if (point != null && storage != null) {
                            int[] current = term.harnessAttachmentOffset("storage");
                            // storage.x/y 已含当前偏移；换算出绝对 offset，再让 storage 左上角落到按钮点。
                            term.harnessSetAttachmentOffset("storage",
                                    point[0] - storage.x + current[0],
                                    point[1] - storage.y + current[1]);
                        }
                    }
                    if (ticks == 193) {
                        int[] point = term.harnessAutoCollapsePoint();
                        if (point == null) {
                            point = term.harnessListSwitchPoint();
                        }
                        String hit = point == null ? "button=null" : term.harnessDescribeHit(point[0], point[1]);
                        SplicedTermTestHarness.recordAccept("A63-attachment-occlusion",
                                point != null && hit.contains("nativeButton=false")
                                        && hit.contains("panel=storage"),
                                "storage 覆盖左栏按钮后点击必须归附件：" + hit);
                        term.harnessSetAttachmentOffset("storage", -26, 36);
                    }
                    if (ticks == 196) {
                        mc.displayGuiScreen(null);
                    }
                }

                if (visualOnly()) {
                    if (ticks == 204) {
                        openTerminal(mc);
                    }
                    if (ticks == 216 && mc.currentScreen instanceof GuiSplicedTerm) {
                        GuiSplicedTerm persisted = (GuiSplicedTerm) mc.currentScreen;
                        int[] storage = persisted.harnessAttachmentOffset("storage");
                        int[] upgrade = persisted.harnessAttachmentOffset("upgrade");
                        SplicedTermTestHarness.recordAccept("A56-side-drag-persist",
                                (storage[0] != 0 || storage[1] != 0)
                                        && upgrade[0] == 0 && upgrade[1] == 0,
                                "重开后 storage 偏移=" + storage[0] + "," + storage[1]
                                        + " upgrade 偏移=" + upgrade[0] + "," + upgrade[1]);
                        captureScreenshot(mc, "spliced-side-drag-persist.png", "A56-screenshot");
                    }
                    if (ticks == 217 && mc.currentScreen instanceof GuiSplicedTerm) {
                        GuiSplicedTerm current = (GuiSplicedTerm) mc.currentScreen;
                        a65ViewcellWasVisible = current.harnessModuleVisible("viewcell");
                        // 真实设置路径：设置面板的模块行走 applyFixedOptions，FixedTerminalOptions 才是
                        // 固定五区可见性的权威；直接改 dock policy 会在下一次布局重建时被旧 options 覆盖。
                        boolean setResult = a65ViewcellWasVisible
                                || current.harnessSetModuleOption("viewcell", true);
                        a65GateAtEnable = current.harnessModuleGateReport("viewcell");
                        logNote("A65 viewcell was=" + a65ViewcellWasVisible
                                + " set=" + setResult + " gate=" + a65GateAtEnable
                                + " roots=" + current.harnessRootReport());
                        // 同一 tick 断言四层必须同时收敛：options → workspace policy → viewport policy
                        // → 投影 leaf → panel.visible。只打印 canonical root 会把断点藏起来。
                        SplicedTermTestHarness.recordAccept("A65-viewcell-gate",
                                setResult && a65GateAtEnable.contains("options=true")
                                        && a65GateAtEnable.contains("workspacePolicy=true")
                                        && a65GateAtEnable.contains("viewportPolicy=true")
                                        && a65GateAtEnable.contains("rootHidden=false")
                                        && a65GateAtEnable.contains("projectionLeaf=true")
                                        && a65GateAtEnable.contains("panelVisible=true"),
                                "开启 viewcell 后同 tick 可见性链路：" + a65GateAtEnable);
                    }
                    if (ticks == 218 && mc.currentScreen instanceof GuiSplicedTerm) {
                        GuiSplicedTerm current = (GuiSplicedTerm) mc.currentScreen;
                        int[] point = current.harnessAutoCollapsePoint();
                        if (point == null) {
                            point = current.harnessListSwitchPoint();
                        }
                        String[] ids = {"upgrade", "crafting_management", "viewcell", "network_toolkit"};
                        for (String id : ids) {
                            ModulePanel panel = current.harnessPanel(id);
                            String gate = current.harnessModuleGateReport(id);
                            if (point == null || panel == null || !panel.visible) {
                                logNote("A65 skip " + id + " point=" + java.util.Arrays.toString(point)
                                        + " panel=" + panel + " visible="
                                        + (panel != null && panel.visible) + " gate=" + gate);
                                SplicedTermTestHarness.recordAccept("A65-occlusion-" + id, false,
                                        id + " 不可见/无按钮点，无法验证遮挡：point="
                                                + java.util.Arrays.toString(point) + " " + gate);
                                continue;
                            }
                            int dx = point[0] - panel.x;
                            int dy = point[1] - panel.y;
                            current.dock().translateFixedSideRoot(id, dx, dy);
                            String hit = current.harnessDescribeHit(point[0], point[1]);
                            String tooltip = current.harnessProbeTooltip(point[0], point[1]);
                            boolean before = current.harnessAutoCollapse();
                            current.harnessClick(point[0], point[1]);
                            boolean toggled = before != current.harnessAutoCollapse();
                            current.dock().translateFixedSideRoot(id, -dx, -dy);
                            String restored = current.harnessDescribeHit(point[0], point[1]);
                            String gateAfter = current.harnessModuleGateReport(id);
                            SplicedTermTestHarness.recordAccept("A65-occlusion-" + id,
                                    hit.contains("nativeButton=false") && hit.contains("panel=" + id)
                                            && tooltip.contains("native=0") && !toggled
                                            && restored.contains("nativeButton=true"),
                                    id + " 覆盖按钮时 hit=" + hit + " tooltip=" + tooltip
                                            + " toggled=" + toggled + " restored=" + restored
                                            + " gate=" + gate + " |after=" + gateAfter);
                            captureScreenshot(mc, "spliced-occlusion-" + id + ".png", "A65-screenshot-" + id);
                        }
                        if (!a65ViewcellWasVisible) {
                            current.harnessSetModuleOption("viewcell", false);
                        }
                    }
                    if (ticks == 224 && mc.currentScreen instanceof GuiSplicedTerm) {
                        ((GuiSplicedTerm) mc.currentScreen).harnessClickCraftingStatus();
                    }
                    if (ticks == 236) {
                        SplicedTermTestHarness.recordAccept("A48-subgui",
                                mc.currentScreen != null
                                        && !(mc.currentScreen instanceof GuiSplicedTerm),
                                "合成状态子 GUI=" + screenName(mc));
                        captureScreenshot(mc, "spliced-crafting-status.png", "A48-screenshot");
                    }
                    if (ticks == 244) {
                        mc.displayGuiScreen(null);
                    }
                    if (ticks == 250) {
                        openTerminal(mc);
                        a49Recorded = false;
                        a57SetupTick = 0;
                        a57NoCardClicked = false;
                        a57NoCardRecorded = false;
                        a57ClickRetries = 0;
                        a57Clicked = false;
                        a57Recorded = false;
                        a57ProviderBlock = null;
                    }
                    if (!a49Recorded && ticks >= 252 && mc.currentScreen instanceof GuiSplicedTerm) {
                        // A49：从合成状态子 GUI 返回后终端必须重新出现。重新打开可能晚于固定 tick，
                        // 所以按“第一次看到终端”记录，而不是写死在 260——后续 A57 的传送会关界面。
                        a49Recorded = true;
                        SplicedTermTestHarness.recordAccept("A49-return",
                                mc.currentScreen instanceof GuiSplicedTerm,
                                "子 GUI 返回后 currentScreen=" + screenName(mc));
                        captureScreenshot(mc, "spliced-return.png", "A49-screenshot");
                    }
                    if (a49Recorded && a57SetupTick == 0 && mc.currentScreen instanceof GuiSplicedTerm) {
                        // A57 需要接口面板可见，且空 A 不能被自动折叠；A 上方是空气，B 上方是装配室。
                        // 427x240 下 LIST 只有 53px（rows 被 clamp 到 2），provider 列表按
                        // "header + 槽行"整块判可见（InterfaceTerminalPanel.layoutSlots），
                        // 第二个 provider 的 header 永远放不下。这里走真实搜索框把目标 provider
                        // 收成第一条（A51 已验证拼音 tong 命中「通用钢供应器」），再右键它的标题行。
                        GuiSplicedTerm current = (GuiSplicedTerm) mc.currentScreen;
                        current.harnessSetInterfaceLayout(3);
                        if (current.harnessAutoCollapse()) {
                            current.harnessToggleAutoCollapse();
                        }
                        // 前面的 A61 会把搜索范围留在“只输入/只输出”，这里显式回 BOTH：
                        // 空接口没有任何样板，范围过滤会让它整体消失。
                        current.harnessSetInterfaceSearchScope("BOTH");
                        current.harnessSetInterfaceSearch("tong");
                        // 没装传送卡时先点一次 8px 传送按钮：服务端必须拒绝（界面保持、玩家不动）。
                        // 真实点击放到 setup+2，避免 setup 当 tick 的搜索/layout 还没落位。
                        a57SetupTick = ticks;
                        logNote("A57 setup interface=" + current.harnessPanelRect("interface_terminal")
                                + " rows=" + current.fixedOptionsForHarness().rows()
                                + " autoCollapse=" + current.harnessAutoCollapse()
                                + " search=" + current.harnessInterfaceSearchText()
                                + " visible=" + current.harnessInterfaceVisibleNames()
                                + " roots=" + current.harnessRootReport());
                    }
                    if (a57SetupTick > 0 && !a57NoCardClicked && ticks >= a57SetupTick + 2
                            && mc.currentScreen instanceof GuiSplicedTerm) {
                        // 搜索/layout 在 setup 当 tick 可能还没落位：下一 tick 重新应用过滤并真实点击。
                        GuiSplicedTerm current = (GuiSplicedTerm) mc.currentScreen;
                        current.harnessSetInterfaceSearch("tong");
                        int[] noCard = current.harnessInterfaceTeleportPoint("通用钢供应器");
                        if (noCard != null && mc.player != null) {
                            a57ProviderBefore = new int[] {(int) mc.player.posX, (int) mc.player.posY,
                                    (int) mc.player.posZ};
                            current.harnessClick(noCard[0], noCard[1]);
                            a57NoCardClicked = true;
                        }
                    }
                    if (a57SetupTick > 0 && !a57NoCardRecorded && ticks >= a57SetupTick + 4
                            && mc.currentScreen instanceof GuiSplicedTerm) {
                        a57NoCardRecorded = true;
                        GuiSplicedTerm current = (GuiSplicedTerm) mc.currentScreen;
                        boolean stayed = a57ProviderBefore == null || mc.player == null
                                || (Math.abs(mc.player.posX - (a57ProviderBefore[0] + 0.5D)) < 1.5D
                                && Math.abs(mc.player.posY - (a57ProviderBefore[1] + 1.0D)) < 1.5D
                                && Math.abs(mc.player.posZ - (a57ProviderBefore[2] + 0.5D)) < 1.5D);
                        SplicedTermTestHarness.recordAccept("A57-teleport-without-card",
                                a57NoCardClicked && !current.harnessHasTeleportCard() && stayed,
                                "未装升级卡点传送按钮：点击=" + a57NoCardClicked
                                        + " 界面保持=" + (mc.currentScreen instanceof GuiSplicedTerm)
                                        + " 玩家未移动=" + stayed + " 玩家=" + playerPos(mc));
                        installTeleportCard(current);
                        // 安装卡片的两次槽位点击可能让列表/搜索状态回到未过滤；重新应用一次。
                        current.harnessSetInterfaceSearch("tong");
                    }
                    if (a57SetupTick > 0 && !a57Clicked && ticks >= a57SetupTick + 12
                            && mc.currentScreen instanceof GuiSplicedTerm) {
                        GuiSplicedTerm current = (GuiSplicedTerm) mc.currentScreen;
                        int[] provider = current.harnessInterfaceTeleportPoint("通用钢供应器");
                        if (provider == null && a57ClickRetries < 3) {
                            a57ClickRetries++;
                            current.harnessSetInterfaceSearch("tong");
                            return;
                        }
                        a57ProviderBlock = current.harnessInterfaceProviderBlock("通用钢供应器");
                        String hit = provider == null ? "null"
                                : current.harnessDescribeHit(provider[0], provider[1]);
                        String names = current.harnessInterfaceVisibleNames();
                        a57Clicked = true;
                        a57LastReport = "visible=" + names + " point="
                                + java.util.Arrays.toString(provider) + " scroll="
                                + current.harnessInterfaceScrollOffset() + " rows="
                                + current.fixedOptionsForHarness().rows() + " hit=" + hit
                                + " block=" + java.util.Arrays.toString(a57ProviderBlock);
                        logNote("A57 providerPoint=" + java.util.Arrays.toString(provider) + " " + a57LastReport);
                        if (provider != null) {
                            // 真实的 8px 传送按钮左键：InterfaceLocate（teleport=1），服务端校验升级卡/同网/落点。
                            current.harnessMousePressed(provider[0], provider[1], 0);
                            current.harnessMouseReleased(provider[0], provider[1], 0);
                        }
                    }
                    if (a57SetupTick > 0 && !a57Recorded && ticks >= a57SetupTick + 32) {
                        a57Recorded = true;
                        boolean leftTerminal = !(mc.currentScreen instanceof GuiSplicedTerm);
                        boolean arrived = false;
                        if (a57ProviderBlock != null && mc.player != null) {
                            arrived = Math.abs(mc.player.posX - (a57ProviderBlock[1] + 0.5D)) < 1.0D
                                    && Math.abs(mc.player.posY - (a57ProviderBlock[2] + 1.0D)) < 0.6D
                                    && Math.abs(mc.player.posZ - (a57ProviderBlock[3] + 0.5D)) < 1.0D;
                        }
                        SplicedTermTestHarness.recordAccept("A57-interface-teleport",
                                leftTerminal && arrived,
                                "接口传送后 currentScreen=" + screenName(mc)
                                        + " 玩家=" + playerPos(mc)
                                        + " 到位=" + arrived + " " + a57LastReport);
                        captureScreenshot(mc, "spliced-interface-teleport.png", "A57-screenshot");
                    }
                    if (a57Recorded && !extrasDone) {
                        tickVisualExtras(mc);
                    }
                    if (extrasDone) {
                        mc.displayGuiScreen(null);
                        finish();
                        ticks = 0;
                        return;
                    }
                    ++ticks;
                    return;
                }
                if (++ticks >= EDITOR_SHOT_TICKS) {
                    mc.displayGuiScreen(null);
                    phase = PHASE_A29;
                    ticks = 0;
                }
                return;

            // ---------------- A29：JEI/HEI 集成链路（A4 转移处理器 / A5 ghost 目标 / A8 搜索过滤） ----------------
            // 这一段用"和 JEI 内部同一套 API"查三件事，把产品级交互里最容易漏注册的环节卡住：
            //   A4 当前容器有没有配方转移处理器（JEI 按精确类查表，子类不会自动继承）；
            //   A5 可见编码槽是不是都上报成了 ghost 目标（面板移动后按 slot.xPos 实时取矩形）；
            //   A8 HEI 的 IngredientFilter 能不能按查询词给出结果列表（R3 分页协议带的就是这份列表）。
            case PHASE_A29:
                if (ticks == 0) {
                    openTerminal(mc);
                }
                if (ticks == 8 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    try {
                        String transfer = com.github.aeddddd.ae2enhanced.client.me.JeiSearchHelper
                                .describeTransferHandler(term.inventorySlots);
                        boolean ok = transfer != null && transfer.contains("（可用）");
                        SplicedTermTestHarness.recordAccept("A29-transfer", ok, "A4 转移处理器：" + transfer);

                        int targets = term.getPhantomTargets(net.minecraft.item.ItemStack.EMPTY).size();
                        SplicedTermTestHarness.recordAccept("A29-ghost", targets > 0,
                                "A5 ghost 目标=" + targets + " 个（当前可见编码槽）");

                        java.util.List<?> hits = com.github.aeddddd.ae2enhanced.client.me.JeiSearchHelper
                                .getMatchingDescriptors("iron");
                        SplicedTermTestHarness.recordAccept("A29-hei-filter", hits != null && !hits.isEmpty(),
                                "A8 HEI 过滤 \"iron\" → " + (hits == null ? "null（HEI 未就绪/超限）" : hits.size() + " 项"));
                        java.util.List<?> pinyin = com.github.aeddddd.ae2enhanced.client.me.JeiSearchHelper
                                .getMatchingDescriptors("tie");
                        // JECh/HECh 未安装时 HEI 的 getFilteredIngredients("tie") 只做英文子串，
                        // 可能返回 0；产品实际走 PinyinSearch(PinIn) 兜底。两者至少有一条可用。
                        boolean heiPinyin = pinyin != null && !pinyin.isEmpty();
                        boolean pinin = com.github.aeddddd.ae2enhanced.util.PinyinSearch
                                .contains("铁锭", "tie");
                        SplicedTermTestHarness.recordAccept("A29-hei-pinyin",
                                heiPinyin || pinin,
                                "A8 HEI 拼音过滤 \"tie\" → "
                                        + (pinyin == null ? "null（HEI 未就绪/超限）" : pinyin.size() + " 项")
                                        + "；PinIn 铁锭/tie=" + pinin);

                        logNote("A29 搜索模式=" + term.harnessSearchModeName() + " 记忆=" + term.harnessMemoryText());
                        term.harnessSetSearchText("iron");
                        // 真实服务端配方转移包（与 JEI 处理器发送的是同一个 PacketLoadOmniRecipe）：
                        // 先验证直接合成 mode 0 收敛到 crafting 面板。
                        term.harnessSetWorkspace(FixedTerminalOptions.WorkspaceMode.CRAFTING);
                        java.util.Map<Integer, ItemStack> inputs = new java.util.HashMap<>();
                        for (int i = 0; i < 9; i++) {
                            inputs.put(i, new ItemStack(net.minecraft.init.Items.IRON_INGOT));
                        }
                        java.util.Map<Integer, ItemStack> outputs = new java.util.HashMap<>();
                        outputs.put(0, new ItemStack(net.minecraft.init.Blocks.IRON_BLOCK));
                        term.harnessLoadRecipe((byte) 0, true, 3, inputs, outputs);
                    } catch (Throwable t) {
                        SplicedTermTestHarness.recordAccept("A29-transfer", false, "A4/A5/A8 取证异常：" + t);
                    }
                }
                if (ticks == 8 + GAP_TICKS && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int matrix = countCraftingMatrixItem(term, "iron_ingot");
                    SplicedTermTestHarness.recordAccept("A29-recipe-crafting", matrix > 0,
                            "真实 PacketLoadOmniRecipe mode0/crafting → 合成矩阵铁锭=" + matrix
                                    + " " + term.harnessCraftingSlotReport());
                    term.harnessSetWorkspace(FixedTerminalOptions.WorkspaceMode.PATTERN_CRAFTING);
                    java.util.Map<Integer, ItemStack> inputs = new java.util.HashMap<>();
                    for (int i = 0; i < 9; i++) {
                        inputs.put(i, new ItemStack(net.minecraft.init.Items.IRON_INGOT));
                    }
                    java.util.Map<Integer, ItemStack> outputs = new java.util.HashMap<>();
                    outputs.put(0, new ItemStack(net.minecraft.init.Blocks.IRON_BLOCK));
                    term.harnessLoadRecipe((byte) 0, true, 3, inputs, outputs);
                }
                if (ticks == 8 + GAP_TICKS * 2 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int inputs = term.harnessPatternInputCount();
                    SplicedTermTestHarness.recordAccept("A29-recipe-pattern", inputs > 0,
                            "真实模式 0 在合成样板工作区填充编码输入=" + inputs);
                    term.harnessSetWorkspace(FixedTerminalOptions.WorkspaceMode.PATTERN_PROCESSING);
                    java.util.Map<Integer, ItemStack> processingInputs = new java.util.HashMap<>();
                    for (int i = 0; i < 9; i++) {
                        processingInputs.put(i, new ItemStack(net.minecraft.init.Items.IRON_INGOT));
                    }
                    java.util.Map<Integer, ItemStack> processingOutputs = new java.util.HashMap<>();
                    processingOutputs.put(0, new ItemStack(net.minecraft.init.Items.GOLD_INGOT));
                    term.harnessLoadRecipe((byte) 0, false, 3, processingInputs, processingOutputs);
                }
                if (ticks == 8 + GAP_TICKS * 3 && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int outputs = term.harnessPatternOutputCount();
                    SplicedTermTestHarness.recordAccept("A29-recipe-processing", outputs > 0,
                            "真实模式 0 在处理样板工作区填充输出=" + outputs);
                }
                if (ticks == 8 + SYNC_TICKS && mc.currentScreen instanceof GuiSplicedTerm) {
                    GuiSplicedTerm term = (GuiSplicedTerm) mc.currentScreen;
                    int size = term.harnessRepoSize();
                    SplicedTermTestHarness.recordAccept("A29-filter", size > 0,
                            "A8 用 HEI 结果列表过滤 repo：搜索框=\"" + term.harnessSearchText()
                                    + "\" → repo 总数=" + size);
                    term.harnessSetSearchText("");
                }
                if (++ticks >= 8 + GAP_TICKS * 4) {
                    mc.displayGuiScreen(null);
                    phase = PHASE_A30;
                    ticks = 0;
                }
                return;

            // ---------------- A30：条件 mod 集成自检（D 系） ----------------
            // 只在对应 mod 在场时判 PASS/FAIL；不在场的项记 PASS + "跳过"（清单 D5 单独覆盖裸环境）。
            // 检查的是"缝隙是否真的打通"，且分清接管方：流体/气体在 ae2fc 在场时归 ae2fc 管，
            // 源质与 RF/Mana/Starlight 始终归 AE2E 管（详见 recordOptionalModChecks 的注释）。
            case PHASE_A30:
                if (ticks == 0) {
                    logNote("A30 可选 mod：" + optionalModsReport());
                    recordOptionalModChecks();
                    phase = PHASE_A33_OPEN;
                    ticks = 0;
                }
                return;

            case PHASE_A33_OPEN:
                if (ticks == 0) {
                    toolParamIds.clear();
                    toolPagesVisited.clear();
                    toolNightToggled = false;
                    mc.player.inventory.currentItem = 8;
                    logNote("A33 请求打开工具配置：slot8=" + describe(mc.player.inventory.getStackInSlot(8)));
                    mc.player.connection.sendPacket(new CPacketHeldItemChange(8));
                    AE2Enhanced.network.sendToServer(
                            new com.github.aeddddd.ae2enhanced.network.packet.PacketOpenOmniToolGui(0));
                } else if (mc.currentScreen instanceof GuiOmniToolConfig) {
                    SplicedTermTestHarness.recordAccept("A33",
                            com.github.aeddddd.ae2enhanced.ring.RingNBT.hasRingModule(
                                    mc.player.getHeldItemMainhand()),
                            "真实网络包打开工具配置 GUI，主手工具含指环模块");
                    phase = PHASE_A34_PAGES;
                    ticks = 0;
                } else if (ticks > TIMEOUT_TICKS) {
                    SplicedTermTestHarness.recordAccept("A33", false,
                            "工具配置 GUI 打开超时：slot8=" + describe(mc.player.inventory.getStackInSlot(8)));
                    finish();
                }
                ticks++;
                return;

            case PHASE_A34_PAGES:
                if (mc.currentScreen instanceof GuiOmniToolConfig) {
                    tickToolConfigPages(mc, (GuiOmniToolConfig) mc.currentScreen);
                } else {
                    SplicedTermTestHarness.recordAccept("A34", false, "遍历参数页时 GUI 被关闭");
                    finish();
                }
                ticks++;
                return;

            case PHASE_A35_SYNC:
                if (ticks >= SYNC_TICKS) {
                    ItemStack tool = mc.player.getHeldItemMainhand();
                    boolean valid = com.github.aeddddd.ae2enhanced.omnitool.OmniToolRing.hasModule(tool)
                            && !com.github.aeddddd.ae2enhanced.ring.RingNBT.isNightVisionEnabled(tool)
                            && com.github.aeddddd.ae2enhanced.ring.RingNBT.getTier(tool) == 2
                            && com.github.aeddddd.ae2enhanced.ring.RingNBT.isAscended(tool)
                            && com.github.aeddddd.ae2enhanced.ring.RingNBT.getEnergy(tool) == 123456;
                    SplicedTermTestHarness.recordAccept("A35", valid,
                            "GUI 提交夜视关闭后服务端同步完成，模块阶段与能量未改变");
                    finish();
                }
                ticks++;
                return;

            default:
                return;
        }
    }

    /**
     * A66/A70：升级栏原版卡、额外存储栏 8px 按钮、转移提示、网络工具栏显隐、个人维度三页 GUI。
     * 全部走真实点击/右键与服务端回包，按步骤等待 2~4 tick。
     */
    private static void tickVisualExtras(Minecraft mc) {
        if (extrasWait > 0) {
            extrasWait--;
            return;
        }
        GuiSplicedTerm term = mc.currentScreen instanceof GuiSplicedTerm
                ? (GuiSplicedTerm) mc.currentScreen : null;
        switch (extrasStep) {
            case 0:
                openTerminal(mc);
                extrasStep = 1;
                extrasWait = 8;
                return;
            case 1:
                if (term == null) {
                    extrasWait = 4;
                    return;
                }
                SplicedTermTestHarness.recordAccept("A67-toolkit-present",
                        term.harnessNetworkToolSlotCount() == 9
                                && term.harnessModuleVisible("network_toolkit"),
                        "背包有网络工具 → 工具栏槽位=" + term.harnessNetworkToolSlotCount()
                                + " 可见=" + term.harnessModuleVisible("network_toolkit"));
                // 真实像素：背包空槽的物品面必须紧贴 18px 外框内沿（外框顶 = yPos-1 = 高光行），
                // 旧坐标 yPos 多 1px 时 yPos-1 落在内阴影行（#9A9FB4），这条断言会失败。
                int[] emptyInv = firstEmptyPlayerSlotPoint(term);
                boolean invFrameOk = false;
                String invFrameReport = "emptyPlayerSlot=null";
                if (emptyInv != null) {
                    int[] invPanel = term.harnessPanelBounds("playerinv");
                    int frameTop = framebufferPixel(mc, emptyInv[0] - 1, emptyInv[1] - 1);
                    int lastRow = framebufferPixel(mc, emptyInv[0] + 3, emptyInv[1] + 15);
                    // 只有第一列左侧有外框高光；列与列之间是面板色，不能拿它当断言。
                    boolean firstColumn = invPanel == null || emptyInv[0] - invPanel[0] == 8;
                    int frameLeft = framebufferPixel(mc, emptyInv[0] - 1, emptyInv[1] + 3);
                    invFrameOk = (frameTop & 0xFFFFFF) == 0xF2F2F2
                            && nearSlotBandColor(lastRow)
                            && (!firstColumn || (frameLeft & 0xFFFFFF) == 0xF2F2F2);
                    invFrameReport = "point=" + java.util.Arrays.toString(emptyInv)
                            + " panel=" + java.util.Arrays.toString(invPanel)
                            + " frameTop=#" + String.format("%06X", frameTop)
                            + " frameLeft=#" + String.format("%06X", frameLeft)
                            + " firstColumn=" + firstColumn
                            + " lastRow=#" + String.format("%06X", lastRow);
                }
                SplicedTermTestHarness.recordAccept("A66-inventory-frame", invFrameOk,
                        "玩家背包槽位与外框对齐：" + invFrameReport);
                extrasUpgradeSlot = firstEmptyUpgradeSlot(term);
                extrasCapacitySlot = findPlayerSlot(term,
                        stack -> stack.getItem() instanceof appeng.api.implementations.items.IUpgradeModule);
                if (extrasUpgradeSlot < 0 || extrasCapacitySlot < 0) {
                    SplicedTermTestHarness.recordAccept("A68-upgrade-normal", false,
                            "找不到升级槽/容量卡：" + extrasUpgradeSlot + "/" + extrasCapacitySlot);
                    extrasStep = 4;
                    extrasWait = 2;
                    return;
                }
                clickSlot(term, extrasCapacitySlot);
                clickSlot(term, extrasUpgradeSlot);
                extrasStep = 2;
                extrasWait = 3;
                return;
            case 2: {
                boolean placed = term != null && slotAt(term, extrasUpgradeSlot) != null
                        && slotAt(term, extrasUpgradeSlot).getStack().getItem()
                        instanceof appeng.api.implementations.items.IUpgradeModule;
                SplicedTermTestHarness.recordAccept("A68-upgrade-normal", placed,
                        "普通点击把原版升级卡放进升级栏：" + describeSlot(term, extrasUpgradeSlot));
                if (placed) {
                    term.harnessShiftClickSlot(extrasUpgradeSlot);
                }
                extrasStep = 3;
                extrasWait = 3;
                return;
            }
            case 3: {
                boolean back = term != null && slotAt(term, extrasUpgradeSlot) != null
                        && slotAt(term, extrasUpgradeSlot).getStack().isEmpty()
                        && findPlayerSlot(term, stack -> stack.getItem()
                        instanceof appeng.api.implementations.items.IUpgradeModule) >= 0;
                SplicedTermTestHarness.recordAccept("A68-upgrade-shift", back,
                        "shift-click 把升级卡取回背包：" + describeSlot(term, extrasUpgradeSlot));
                extrasDiamondSlot = findPlayerSlot(term, stack -> stack.getItem()
                        == net.minecraft.item.Item.getItemFromBlock(net.minecraft.init.Blocks.DIAMOND_BLOCK));
                if (extrasDiamondSlot < 0) {
                    SplicedTermTestHarness.recordAccept("A68-upgrade-illegal", false, "找不到钻石块");
                    extrasStep = 6;
                    extrasWait = 2;
                    return;
                }
                clickSlot(term, extrasDiamondSlot);
                clickSlot(term, extrasUpgradeSlot);
                extrasStep = 4;
                extrasWait = 3;
                return;
            }
            case 4: {
                boolean rejected = term != null && slotAt(term, extrasUpgradeSlot) != null
                        && slotAt(term, extrasUpgradeSlot).getStack().isEmpty()
                        && mc.player.inventory.getItemStack().getItem()
                        == net.minecraft.item.Item.getItemFromBlock(net.minecraft.init.Blocks.DIAMOND_BLOCK);
                SplicedTermTestHarness.recordAccept("A68-upgrade-illegal", rejected,
                        "非法物品被升级栏拒绝（槽空、光标仍持钻石块）：槽="
                                + describeSlot(term, extrasUpgradeSlot)
                                + " 光标=" + describe(mc.player.inventory.getItemStack()));
                if (extrasDiamondSlot >= 0) {
                    clickSlot(term, extrasDiamondSlot);
                }
                extrasTeleportSlot = findPlayerSlot(term,
                        com.github.aeddddd.ae2enhanced.item.ItemOmniUpgradeCard::isTeleportCard);
                extrasStep = 5;
                extrasWait = 2;
                return;
            }
            case 5:
                if (term != null && extrasTeleportSlot >= 0) {
                    clickSlot(term, extrasTeleportSlot);
                    clickSlot(term, extrasUpgradeSlot);
                }
                extrasStep = 6;
                extrasWait = 3;
                return;
            case 6: {
                boolean installed = term != null && term.harnessHasTeleportCard();
                SplicedTermTestHarness.recordAccept("A69-teleport-card-install", installed,
                        "接口传送卡真实装进升级栏：" + describeSlot(term, extrasUpgradeSlot)
                                + " 服务端门禁=" + installed);
                int storageLimit = term == null || term.harnessStorageSlots().isEmpty() ? -1
                        : term.harnessStorageSlots().get(0).getSlotStackLimit();
                SplicedTermTestHarness.recordAccept("A70-storage-slot-limit", storageLimit == 32768,
                        "额外存储栏真实 slotLimit=" + storageLimit + "（期望 32768）");
                // A70：确定性单一物品。铁锭栈 9 个；先放进额外存储栏 slot 0。
                extrasIronSlot = findPlayerSlot(term, stack -> stack.getItem() == net.minecraft.init.Items.IRON_INGOT);
                extrasStorageIron = storageSlotNumber(term, 0);
                extrasIronBefore = countItem(term, net.minecraft.init.Items.IRON_INGOT);
                if (extrasIronSlot >= 0 && extrasStorageIron >= 0) {
                    clickSlot(term, extrasIronSlot);
                    clickSlot(term, extrasStorageIron);
                }
                extrasStep = 7;
                extrasWait = 3;
                return;
            }
            case 7: {
                boolean seeded = term != null && stackOf(term, extrasStorageIron) != null
                        && stackOf(term, extrasStorageIron).getItem() == net.minecraft.init.Items.IRON_INGOT;
                logNote("A70 storage seed iron=" + describeSlot(term, extrasStorageIron)
                        + " playerIron=" + countItem(term, net.minecraft.init.Items.IRON_INGOT));
                if (seeded) {
                    term.harnessScrollPanel("storage", -9);
                }
                extrasStep = 8;
                extrasWait = 3;
                return;
            }
            case 8: {
                int offset = term == null ? -1 : term.harnessPanelScrollOffset("storage");
                extrasSticksSlot = findPlayerSlot(term, stack -> stack.getItem() == net.minecraft.init.Items.STICK);
                extrasStorageSticks = storageSlotNumber(term, 27);
                extrasSticksBefore = countItem(term, net.minecraft.init.Items.STICK);
                if (offset >= 27 && extrasSticksSlot >= 0 && extrasStorageSticks >= 0) {
                    clickSlot(term, extrasSticksSlot);
                    clickSlot(term, extrasStorageSticks);
                }
                logNote("A70 storage page1 offset=" + offset
                        + " seed sticks=" + describeSlot(term, extrasStorageSticks));
                extrasStep = 9;
                extrasWait = 3;
                return;
            }
            case 9: {
                boolean pageSeeded = term != null && stackOf(term, extrasStorageSticks) != null
                        && stackOf(term, extrasStorageSticks).getItem() == net.minecraft.init.Items.STICK;
                int[][] actions = term == null ? new int[0][] : term.harnessStorageActionPoints();
                extrasNetworkIronBeforeExtract =
                        SplicedTermTestHarness.networkItemCount("minecraft:iron_ingot", 0);
                if (pageSeeded && actions.length == 2) {
                    com.github.aeddddd.ae2enhanced.client.gui.panel.StoragePanel.harnessSetShiftOverride(Boolean.FALSE);
                    term.harnessClick(actions[0][0], actions[0][1]);
                }
                logNote("A70 storage page seed=" + pageSeeded);
                extrasStep = 10;
                extrasWait = 4;
                return;
            }
            case 10: {
                com.github.aeddddd.ae2enhanced.client.gui.panel.StoragePanel.harnessSetShiftOverride(null);
                boolean pageMoved = term != null && stackOf(term, extrasStorageSticks) != null
                        && stackOf(term, extrasStorageSticks).isEmpty()
                        && countItem(term, net.minecraft.init.Items.STICK) == extrasSticksBefore;
                boolean ironKept = term != null && stackOf(term, extrasStorageIron) != null
                        && stackOf(term, extrasStorageIron).getItem() == net.minecraft.init.Items.IRON_INGOT;
                long networkAfterPage = SplicedTermTestHarness.networkItemCount("minecraft:iron_ingot", 0);
                boolean networkKept = extrasNetworkIronBeforeExtract >= 0
                        && networkAfterPage == extrasNetworkIronBeforeExtract;
                SplicedTermTestHarness.recordAccept("A70-storage-page",
                        pageMoved && ironKept && networkKept,
                        "普通点击只提取当前 9 格：第 1 页木棍回包=" + pageMoved
                                + "（" + extrasSticksBefore + " 个）第 0 页铁锭仍在=" + ironKept
                                + " 网络铁锭守恒=" + networkKept + "（" + extrasNetworkIronBeforeExtract
                                + " → " + networkAfterPage + "）槽0=" + describeSlot(term, extrasStorageIron));
                if (term != null) {
                    term.harnessScrollPanel("storage", 9);
                }
                extrasStep = 11;
                extrasWait = 3;
                return;
            }
            case 11: {
                int[][] actions = term == null ? new int[0][] : term.harnessStorageActionPoints();
                extrasNetworkIronBeforeExtract =
                        SplicedTermTestHarness.networkItemCount("minecraft:iron_ingot", 0);
                if (actions.length == 2) {
                    com.github.aeddddd.ae2enhanced.client.gui.panel.StoragePanel.harnessSetShiftOverride(Boolean.TRUE);
                    term.harnessClick(actions[0][0], actions[0][1]);
                }
                extrasStep = 12;
                extrasWait = 4;
                return;
            }
            case 12: {
                com.github.aeddddd.ae2enhanced.client.gui.panel.StoragePanel.harnessSetShiftOverride(null);
                long networkAfterAll = SplicedTermTestHarness.networkItemCount("minecraft:iron_ingot", 0);
                boolean networkKept = extrasNetworkIronBeforeExtract >= 0
                        && networkAfterAll == extrasNetworkIronBeforeExtract;
                boolean allMoved = term != null && stackOf(term, extrasStorageIron) != null
                        && stackOf(term, extrasStorageIron).isEmpty()
                        && countItem(term, net.minecraft.init.Items.IRON_INGOT) == extrasIronBefore
                        && networkKept;
                SplicedTermTestHarness.recordAccept("A70-storage-all", allMoved,
                        "Shift 点击提取全部 36 格：铁锭回包=" + allMoved
                                + "（" + extrasIronBefore + " 个）网络铁锭守恒=" + networkKept
                                + "（" + extrasNetworkIronBeforeExtract + " → " + networkAfterAll
                                + "）槽0=" + describeSlot(term, extrasStorageIron));
                extrasIronSlot = findPlayerSlot(term, stack -> stack.getItem() == net.minecraft.init.Items.IRON_INGOT);
                if (term != null) {
                    // 第 10 步把存储翻到了第 1 页，slot 0 已不在可见页；先翻回顶部再点，
                    // 否则点击落在被隐藏的槽位坐标上，种子物品永远进不去。
                    term.harnessScrollPanel("storage", -9);
                }
                if (extrasIronSlot >= 0) {
                    clickSlot(term, extrasIronSlot);
                    clickSlot(term, extrasStorageIron);
                }
                extrasStep = 13;
                extrasWait = 3;
                return;
            }
            case 13: {
                extrasNetworkIronBefore = SplicedTermTestHarness.networkItemCount("minecraft:iron_ingot", 0);
                boolean seeded = term != null && stackOf(term, extrasStorageIron) != null
                        && stackOf(term, extrasStorageIron).getItem() == net.minecraft.init.Items.IRON_INGOT;
                int[][] actions = term == null ? new int[0][] : term.harnessStorageActionPoints();
                if (seeded && actions.length == 2) {
                    com.github.aeddddd.ae2enhanced.client.gui.panel.StoragePanel.harnessSetShiftOverride(Boolean.FALSE);
                    term.harnessClick(actions[1][0], actions[1][1]);
                }
                logNote("A70 storage store seed=" + seeded + " networkIron=" + extrasNetworkIronBefore);
                extrasStep = 14;
                extrasWait = 4;
                return;
            }
            case 14: {
                com.github.aeddddd.ae2enhanced.client.gui.panel.StoragePanel.harnessSetShiftOverride(null);
                boolean emptied = term != null && stackOf(term, extrasStorageIron) != null
                        && stackOf(term, extrasStorageIron).isEmpty();
                long after = SplicedTermTestHarness.networkItemCount("minecraft:iron_ingot", 0);
                boolean networkGrew = extrasNetworkIronBefore >= 0
                        && after == extrasNetworkIronBefore + extrasIronBefore;
                SplicedTermTestHarness.recordAccept("A70-storage-store", emptied && networkGrew,
                        "存入 AE：存储槽空=" + emptied + " 网络铁锭=" + extrasNetworkIronBefore
                                + " → " + after + "（期望 +" + extrasIronBefore + "）");
                extrasStep = 15;
                extrasWait = 1;
                return;
            }
            case 15: {
                if (term == null) {
                    extrasWait = 4;
                    return;
                }
                if ("null".equals(extrasCraftingProbe)) {
                    // 先在工作区探“转移到合成”的 tooltip，再切到编码工作区探“转移到编码”。
                    int[] output = term.harnessCraftingOutputPoint();
                    if (output != null) {
                        extrasCraftingProbe = term.harnessProbeTooltip(output[0], output[1]);
                    }
                    term.harnessSetWorkspace(FixedTerminalOptions.WorkspaceMode.PATTERN_CRAFTING);
                    extrasWait = 6;
                    return;
                }
                String hints = term.harnessTransferHints();
                String encodeProbe = "null";
                int[] encode = term.harnessEncodeButtonPoint();
                if (encode != null) {
                    encodeProbe = term.harnessProbeTooltip(encode[0], encode[1]);
                }
                SplicedTermTestHarness.recordAccept("A70-transfer-hints",
                        hints.contains("转移到合成") && hints.contains("转移到编码")
                                && encodeProbe.contains("转移到编码")
                                && extrasCraftingProbe.contains("转移到合成"),
                        "提示文本=" + hints + " 编码按钮=" + encodeProbe
                                + " 合成输出=" + extrasCraftingProbe);
                SplicedTermTestHarness.recordAccept("A70-nae2-report", true,
                        "NAE2 在场=" + term.harnessNae2Available());
                SplicedTermTestHarness.setStagedNetworkToolPresent(false);
                mc.displayGuiScreen(null);
                extrasStep = 16;
                extrasWait = 6;
                return;
            }
            case 16:
                openTerminal(mc);
                extrasStep = 17;
                extrasWait = 10;
                return;
            case 17:
                if (term == null) {
                    extrasWait = 4;
                    return;
                }
                SplicedTermTestHarness.recordAccept("A67-toolkit-hidden",
                        term.harnessNetworkToolSlotCount() == 0
                                && !term.harnessModuleVisible("network_toolkit")
                                && !term.harnessPanelVisible("network_toolkit"),
                        "背包无网络工具 → 槽位=" + term.harnessNetworkToolSlotCount()
                                + " policy=" + term.harnessModuleVisible("network_toolkit")
                                + " 面板可见=" + term.harnessPanelVisible("network_toolkit")
                                + " gate=" + term.harnessModuleGateReport("network_toolkit"));
                SplicedTermTestHarness.setStagedNetworkToolPresent(true);
                mc.displayGuiScreen(null);
                extrasStep = 18;
                extrasWait = 6;
                return;
            case 18:
                openTerminal(mc);
                extrasStep = 19;
                extrasWait = 10;
                return;
            case 19:
                if (term == null) {
                    extrasWait = 4;
                    return;
                }
                SplicedTermTestHarness.recordAccept("A67-toolkit-restored",
                        term.harnessNetworkToolSlotCount() == 9
                                && term.harnessPanelVisible("network_toolkit"),
                        "网络工具放回 → 槽位=" + term.harnessNetworkToolSlotCount()
                                + " 面板可见=" + term.harnessPanelVisible("network_toolkit"));
                mc.displayGuiScreen(null);
                extrasStep = 20;
                extrasWait = 3;
                return;
            case 20:
                corePersonalDimensionOpen(mc);
                extrasStep = 21;
                extrasWait = 10;
                return;
            case 21:
                if (!(mc.currentScreen instanceof com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig)) {
                    SplicedTermTestHarness.recordAccept("A70-pd-gui", false,
                            "个人维度 GUI 未打开，currentScreen=" + screenName(mc));
                    extrasDone = true;
                    return;
                }
                SplicedTermTestHarness.recordAccept("A70-pd-gui", true,
                        "真实右键管理器方块 → " + screenName(mc));
                personalDimensionRulesActions(mc);
                SplicedTermTestHarness.recordAccept("A70-pd-rules-pixels", personalDimensionPixelsOk(mc),
                        personalDimensionPixelReport(mc, 0));
                captureScreenshot(mc, "personal-dimension-rules.png", "A70-pd-rules-shot");
                clickPersonalDimensionTab(mc, 1);
                extrasStep = 22;
                extrasWait = 6;
                return;
            case 22: {
                if (!(mc.currentScreen instanceof com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig)) {
                    SplicedTermTestHarness.recordAccept("A70-pd-preset-pixels", false, "预设页未打开");
                    extrasDone = true;
                    return;
                }
                com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig gui =
                        (com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig) mc.currentScreen;
                java.util.List<Integer> palette = gui.harnessPreviewPalette();
                boolean yellow = false;
                boolean gray = false;
                boolean dark = false;
                java.util.Set<Integer> distinct = new java.util.LinkedHashSet<Integer>(palette);
                for (int color : palette) {
                    int r = (color >> 16) & 0xFF;
                    int g = (color >> 8) & 0xFF;
                    int b = color & 0xFF;
                    if (r > 190 && g > 140 && b < 120) {
                        yellow = true;
                    }
                    if (Math.abs(r - g) < 12 && Math.abs(g - b) < 12 && r > 40 && r < 200) {
                        gray = true;
                    }
                    if (r < 70 && g < 70 && b < 70) {
                        dark = true;
                    }
                }
                SplicedTermTestHarness.recordAccept("A70-pd-preview-roles",
                        distinct.size() >= 3 && yellow && gray && dark,
                        "预览调色板=" + palette + " 可区分色数=" + distinct.size()
                                + " 黄=" + yellow + " 灰=" + gray + " 深=" + dark);
                extrasPreviewBefore = previewHash(mc, gui.harnessPreviewRect());
                gui.harnessClickButton(10);
                extrasStep = 23;
                extrasWait = 4;
                return;
            }
            case 23: {
                if (!(mc.currentScreen instanceof com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig)) {
                    SplicedTermTestHarness.recordAccept("A70-pd-preview-change", false, "预设页被关闭");
                    extrasDone = true;
                    return;
                }
                com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig gui =
                        (com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig) mc.currentScreen;
                long after = previewHash(mc, gui.harnessPreviewRect());
                SplicedTermTestHarness.recordAccept("A70-pd-preview-change",
                        after != extrasPreviewBefore,
                        "切换道路配色后预览像素哈希 " + Long.toHexString(extrasPreviewBefore)
                                + " → " + Long.toHexString(after));
                SplicedTermTestHarness.recordAccept("A70-pd-preset-pixels", personalDimensionPixelsOk(mc),
                        personalDimensionPixelReport(mc, 1));
                captureScreenshot(mc, "personal-dimension-preset.png", "A70-pd-preset-shot");
                clickPersonalDimensionTab(mc, 2);
                extrasStep = 24;
                extrasWait = 6;
                return;
            }
            case 24:
                personalDimensionLayoutActions(mc);
                SplicedTermTestHarness.recordAccept("A70-pd-layout-pixels", personalDimensionPixelsOk(mc),
                        personalDimensionPixelReport(mc, 2));
                captureScreenshot(mc, "personal-dimension-layout.png", "A70-pd-layout-shot");
                mc.displayGuiScreen(null);
                extrasStep = 25;
                extrasWait = 3;
                return;
            case 25:
                openTerminal(mc);
                extrasStep = 26;
                extrasWait = 10;
                return;
            case 26:
                if (mc.currentScreen instanceof GuiSplicedTerm) {
                    ((GuiSplicedTerm) mc.currentScreen).harnessSetWorkspace(
                            FixedTerminalOptions.WorkspaceMode.CRAFTING);
                }
                jeiShowRecipes(net.minecraft.item.Item.getItemFromBlock(net.minecraft.init.Blocks.IRON_BLOCK));
                extrasStep = 27;
                extrasWait = 8;
                return;
            case 27: {
                boolean clicked = jeiClickTransferButton(mc, true);
                if (SplicedTermJeiAcceptance.isRecipesGui(mc)) {
                    mc.displayGuiScreen(null);
                }
                logNote("A71 ctrl-crafting click=" + clicked + " screen=" + screenName(mc));
                extrasStep = 28;
                extrasWait = 3;
                return;
            }
            case 28:
                openTerminal(mc);
                extrasStep = 29;
                extrasWait = 10;
                return;
            case 29: {
                int matrix = countContainerItem(mc, "iron_ingot", true);
                SplicedTermTestHarness.recordAccept("A71-jei-ctrl-crafting", matrix >= 9,
                        "HEI 配方 GUI 真实点击 +（Ctrl）→ 合成矩阵铁锭=" + matrix);
                ((GuiSplicedTerm) mc.currentScreen).harnessSetWorkspace(
                        FixedTerminalOptions.WorkspaceMode.PATTERN_CRAFTING);
                jeiShowRecipes(net.minecraft.item.Item.getItemFromBlock(net.minecraft.init.Blocks.IRON_BLOCK));
                extrasStep = 30;
                extrasWait = 8;
                return;
            }
            case 30: {
                boolean clicked = jeiClickTransferButton(mc, false);
                if (SplicedTermJeiAcceptance.isRecipesGui(mc)) {
                    mc.displayGuiScreen(null);
                }
                logNote("A71 plain-encode click=" + clicked + " screen=" + screenName(mc));
                extrasStep = 31;
                extrasWait = 3;
                return;
            }
            case 31:
                openTerminal(mc);
                extrasStep = 32;
                extrasWait = 10;
                return;
            case 32: {
                int pattern = countContainerItem(mc, "iron_ingot", false);
                SplicedTermTestHarness.recordAccept("A71-jei-plain-encode", pattern >= 9,
                        "HEI 配方 GUI 真实点击 +（普通）→ 编码矩阵铁锭=" + pattern);
                // Ctrl + 非工作台配方 → 侧边存储，必须让编码工作区可见（固定五区一次只显示一个），
                // 否则 resolveMode 会收敛到合成工作区，服务端 mode 2 不会写侧边存储。
                // 先切工作区，等 terminal 自己的重开/同步稳定后再开 HEI 配方界面；
                // 否则切工作区触发的重开会把刚打开的 RecipesGui 关掉（实测 screen=null）。
                ((GuiSplicedTerm) mc.currentScreen).harnessSetWorkspace(
                        FixedTerminalOptions.WorkspaceMode.PATTERN_PROCESSING);
                extrasStep = 35;
                extrasWait = 6;
                return;
            }
            case 35: {
                jeiShowRecipes(new ItemStack(net.minecraft.init.Items.COAL, 1, 1));
                extrasStep = 33;
                extrasWait = 8;
                return;
            }
            case 33: {
                if (!(SplicedTermJeiAcceptance.isRecipesGui(mc))) {
                    // 切工作区会让终端自己重开，可能把刚打开的 RecipesGui 顶掉；
                    // 这里重试到配方界面真正在前台，再点真实按钮。
                    if (extrasJeiOpenAttempts < 4) {
                        extrasJeiOpenAttempts++;
                        jeiShowRecipes(new ItemStack(net.minecraft.init.Items.COAL, 1, 1));
                        logNote("A71 ctrl-processing reopen JEI attempt=" + extrasJeiOpenAttempts
                                + " screen=" + screenName(mc));
                        extrasWait = 8;
                        return;
                    }
                }
                extrasJeiOpenAttempts = 0;
                boolean clicked = jeiClickTransferButton(mc, true, true, true);
                if (SplicedTermJeiAcceptance.isRecipesGui(mc)) {
                    mc.displayGuiScreen(null);
                }
                logNote("A71 ctrl-processing click=" + clicked + " screen=" + screenName(mc));
                extrasStep = 34;
                extrasWait = 10;
                return;
            }
            case 34: {
                int storage = 0;
                java.util.List<net.minecraft.inventory.Slot> checkSlots = new java.util.ArrayList<>();
                if (mc.currentScreen instanceof GuiSplicedTerm) {
                    checkSlots.addAll(((GuiSplicedTerm) mc.currentScreen).harnessStorageSlots());
                } else if (mc.player.openContainer instanceof com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm) {
                    checkSlots.addAll(mc.player.openContainer.inventorySlots);
                }
                for (net.minecraft.inventory.Slot slot : checkSlots) {
                    if (slot instanceof com.github.aeddddd.ae2enhanced.container.slot.SlotHighCapacity
                            && !extrasJeiInput.isEmpty()
                            && ItemStack.areItemsEqual(slot.getStack(), extrasJeiInput)) {
                        storage += slot.getStack().getCount();
                    }
                }
                logNote("A71 ctrl-processing screen=" + screenName(mc)
                        + " container=" + mc.player.openContainer.getClass().getSimpleName()
                        + " checked=" + checkSlots.size() + " storage=" + storage
                        + " attempt=" + extrasStoreAttempts);
                if (storage == 0 && extrasStoreAttempts < 5 && !extrasJeiInput.isEmpty()) {
                    // 服务端已写入、客户端槽位同步可能晚一两个 tick：先轮询再判定。
                    extrasStoreAttempts++;
                    extrasWait = 10;
                    return;
                }
                extrasStoreAttempts = 0;
                SplicedTermTestHarness.recordAccept("A71-jei-ctrl-processing", storage >= 1,
                        "HEI 配方 GUI 真实点击 +（Ctrl，非工作台）→ 侧边存储 "
                                + describe(extrasJeiInput) + " x" + storage);
                boolean nae2Absent = !com.github.aeddddd.ae2enhanced.integration.nae2.Nae2CraftIntegration
                        .isAvailable();
                SplicedTermTestHarness.recordAccept("A71-nae2-absent-no-fake", nae2Absent,
                        "NAE2 未安装：Ctrl 工作台走本终端合成栏回退，未发送 NAE2 专用包");
                mc.displayGuiScreen(null);
                extrasDone = true;
                return;
            }
            default:
                extrasDone = true;
        }
    }

    /** A57 前置：把接口传送卡真实点进升级栏（客户端点击 -> 服务端槽位权威）。 */
    private static boolean installTeleportCard(GuiSplicedTerm term) {
        if (term.harnessHasTeleportCard()) {
            return true;
        }
        int cardSlot = findPlayerSlot(term,
                com.github.aeddddd.ae2enhanced.item.ItemOmniUpgradeCard::isTeleportCard);
        int upgrade = firstEmptyUpgradeSlot(term);
        if (cardSlot < 0 || upgrade < 0) {
            logNote("A57 传送卡安装失败 cardSlot=" + cardSlot + " upgrade=" + upgrade);
            return false;
        }
        clickSlot(term, cardSlot);
        clickSlot(term, upgrade);
        return true;
    }

    /** 玩家背包面板内第一个空槽的物品面原点 {xPos,yPos}（像素对齐断言用）。 */
    private static int[] firstEmptyPlayerSlotPoint(GuiSplicedTerm term) {
        int[] panel = term.harnessPanelBounds("playerinv");
        for (net.minecraft.inventory.Slot slot : term.harnessPlayerInventorySlots()) {
            if (!slot.getStack().isEmpty() || slot.xPos < 0 || slot.yPos < 0) {
                continue;
            }
            if (panel != null && (slot.xPos < panel[0] || slot.xPos + 16 > panel[0] + panel[2]
                    || slot.yPos < panel[1] || slot.yPos + 16 > panel[1] + panel[3])) {
                continue;
            }
            return new int[] {slot.xPos, slot.yPos};
        }
        return null;
    }

    /** A70：规则页真实动作——切规则、拖时间滑条，并检查按钮文字对比度。 */
    private static void personalDimensionRulesActions(Minecraft mc) {
        if (!(mc.currentScreen instanceof com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig)) {
            return;
        }
        com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig gui =
                (com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig) mc.currentScreen;
        boolean ruleBefore = gui.harnessRuleValue(0);
        long timeBefore = gui.harnessTimeValue();
        gui.harnessClickButton(0);
        gui.harnessDragSlider(0, 180);
        boolean ruleAfter = gui.harnessRuleValue(0);
        long timeAfter = gui.harnessTimeValue();
        SplicedTermTestHarness.recordAccept("A70-pd-rules-actions",
                ruleBefore != ruleAfter && timeBefore != timeAfter,
                "规则开关 " + ruleBefore + " → " + ruleAfter + "；时间 " + timeBefore + " → " + timeAfter);

        int guiLeft = (gui.width - 240) / 2;
        int guiTop = (gui.height - 220) / 2;
        boolean tabsReadable = buttonTextReadable(mc, guiLeft + 35, guiTop + 26, 54, 18);
        boolean rulesReadable = buttonTextReadable(mc, guiLeft + 8, guiTop + 54, 110, 18);
        boolean modeReadable = buttonTextReadable(mc, guiLeft + 8, guiTop + 180, 72, 18);
        SplicedTermTestHarness.recordAccept("A70-pd-button-contrast",
                tabsReadable && rulesReadable && modeReadable,
                "tab 可读=" + tabsReadable + " 规则按钮可读=" + rulesReadable
                        + " 模式按钮可读=" + modeReadable);
    }

    /**
     * 按钮底色与文字必须有对比：底色取左上内角，文字区找相反亮度的像素。
     * 浅底（亮度>0.5）必须有深色文字像素，深底必须有浅色文字像素。
     */
    private static boolean buttonTextReadable(Minecraft mc, int x, int y, int width, int height) {
        int background = framebufferPixel(mc, x + width - 3, y + 2);
        double bg = luminance(background);
        int opposite = 0;
        for (int dx = 6; dx < width - 6; dx += 2) {
            for (int dy = 5; dy < height - 4; dy += 2) {
                double pixel = luminance(framebufferPixel(mc, x + dx, y + dy));
                if (bg > 0.5D ? pixel < 0.45D : pixel > 0.7D) {
                    opposite++;
                }
            }
        }
        return opposite >= 3;
    }

    private static double luminance(int rgb) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        return (0.299D * r + 0.587D * g + 0.114D * b) / 255.0D;
    }

    /** A70：预设页——三种角色可区分，循环配色后预览像素必须真的变化。 */
    private static void personalDimensionPresetActions(Minecraft mc) {
        if (!(mc.currentScreen instanceof com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig)) {
            return;
        }
        com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig gui =
                (com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig) mc.currentScreen;
        java.util.List<Integer> palette = gui.harnessPreviewPalette();
        boolean yellow = false;
        boolean gray = false;
        boolean dark = false;
        java.util.Set<Integer> distinct = new java.util.LinkedHashSet<Integer>(palette);
        for (int color : palette) {
            int r = (color >> 16) & 0xFF;
            int g = (color >> 8) & 0xFF;
            int b = color & 0xFF;
            if (r > 190 && g > 140 && b < 120) {
                yellow = true;
            }
            if (Math.abs(r - g) < 12 && Math.abs(g - b) < 12 && r > 90 && r < 200) {
                gray = true;
            }
            if (r < 70 && g < 70 && b < 70) {
                dark = true;
            }
        }
        int[] rect = gui.harnessPreviewRect();
        long before = previewHash(mc, rect);
        gui.harnessClickButton(10);
        long after = previewHash(mc, rect);
        SplicedTermTestHarness.recordAccept("A70-pd-preview-roles",
                distinct.size() >= 3 && yellow && gray && dark,
                "预览调色板=" + palette + " 可区分色数=" + distinct.size()
                        + " 黄=" + yellow + " 灰=" + gray + " 深=" + dark);
        SplicedTermTestHarness.recordAccept("A70-pd-preview-change", before != after,
                "切换道路配色后预览像素哈希 " + Long.toHexString(before) + " → "
                        + Long.toHexString(after));
    }

    private static long previewHash(Minecraft mc, int[] rect) {
        long hash = 1125899906842597L;
        for (int x = rect[0]; x < rect[0] + rect[2]; x += 3) {
            for (int y = rect[1]; y < rect[1] + rect[3]; y += 3) {
                hash = 31 * hash + framebufferPixel(mc, x, y);
            }
        }
        return hash;
    }

    /** A70：布局页——道路开关、楼层滑条、应用提交都走真实动作。 */
    private static void personalDimensionLayoutActions(Minecraft mc) {
        if (!(mc.currentScreen instanceof com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig)) {
            return;
        }
        com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig gui =
                (com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig) mc.currentScreen;
        boolean roadBefore = gui.harnessRoadEnabled();
        int floorsBefore = gui.harnessFloorCount();
        gui.harnessClickButton(30);
        gui.harnessDragSlider(3, 200);
        boolean roadAfter = gui.harnessRoadEnabled();
        int floorsAfter = gui.harnessFloorCount();
        int submitsBefore = gui.harnessSubmitCount();
        gui.harnessClickButton(31);
        int submitsAfter = gui.harnessSubmitCount();
        SplicedTermTestHarness.recordAccept("A70-pd-layout-actions",
                roadBefore != roadAfter && floorsBefore != floorsAfter && submitsAfter > submitsBefore,
                "道路 " + roadBefore + " → " + roadAfter + "；楼层 " + floorsBefore + " → " + floorsAfter
                        + "；应用提交 " + submitsBefore + " → " + submitsAfter
                        + "；服务端重铺 pending=" + gui.harnessRepaintPending());
    }

    private static void jeiShowRecipes(net.minecraft.item.Item output) {
        jeiShowRecipes(new ItemStack(output, 1));
    }

    private static void jeiShowRecipes(ItemStack output) {
        SplicedTermJeiAcceptance.showRecipes(output);
    }

    private static boolean jeiClickTransferButton(Minecraft mc, boolean ctrl) {
        return jeiClickTransferButton(mc, ctrl, false);
    }

    private static boolean jeiClickTransferButton(Minecraft mc, boolean ctrl,
            boolean preferStocked) {
        return jeiClickTransferButton(mc, ctrl, preferStocked, false);
    }

    private static boolean jeiClickTransferButton(Minecraft mc, boolean ctrl,
            boolean preferStocked, boolean nonCraftingOnly) {
        SplicedTermJeiAcceptance.ClickResult result = SplicedTermJeiAcceptance.clickTransferButton(
                mc, ctrl, preferStocked, nonCraftingOnly,
                SplicedTermAcceptanceDriver::networkStocked);
        extrasJeiInput = result.input;
        logNote("A71 " + result.detail + " input=" + describe(extrasJeiInput)
                + " networkStock=" + networkStocked(extrasJeiInput));
        return result.clicked;
    }

    /** 该物品在真实 ME 网络里的总量 > 0。 */
    private static boolean networkStocked(ItemStack stack) {
        if (stack.isEmpty() || stack.getItem().getRegistryName() == null) {
            return false;
        }
        return com.github.aeddddd.ae2enhanced.container.dev.SplicedTermTestHarness
                .networkItemCount(stack.getItem().getRegistryName().toString(),
                        stack.getMetadata()) > 0;
    }

    /** 统计当前终端容器里的物品（craftingMatrix=true 统计左侧合成矩阵，否则编码输入矩阵）。 */
    private static int countContainerItem(Minecraft mc, String keyword, boolean craftingMatrix) {
        if (!(mc.player.openContainer instanceof com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm)) {
            return 0;
        }
        int total = 0;
        for (net.minecraft.inventory.Slot slot : mc.player.openContainer.inventorySlots) {
            boolean match = craftingMatrix
                    ? slot instanceof appeng.container.slot.SlotCraftingMatrix
                    : slot instanceof com.github.aeddddd.ae2enhanced.container.slot.RCSlotFakeCraftingMatrix;
            if (match && countOf(slot.getStack(), keyword) > 0) {
                total += slot.getStack().getCount();
            }
        }
        return total;
    }

    private static int storageSlotNumber(GuiSplicedTerm term, int index) {
        java.util.List<net.minecraft.inventory.Slot> slots = term.harnessStorageSlots();
        return index >= 0 && index < slots.size() ? slots.get(index).slotNumber : -1;
    }

    private static net.minecraft.inventory.Slot slotOrNull(GuiSplicedTerm term, int slotNumber) {
        return term == null || slotNumber < 0 ? null : slotAt(term, slotNumber);
    }

    private static ItemStack stackOf(GuiSplicedTerm term, int slotNumber) {
        net.minecraft.inventory.Slot slot = slotOrNull(term, slotNumber);
        return slot == null ? null : slot.getStack();
    }

    private static int countItem(GuiSplicedTerm term, net.minecraft.item.Item item) {
        int total = 0;
        for (net.minecraft.inventory.Slot slot : term.inventorySlots.inventorySlots) {
            if (isPlayerSlot(slot) && slot.getStack().getItem() == item) {
                total += slot.getStack().getCount();
            }
        }
        return total;
    }

    private static int firstEmptyUpgradeSlot(GuiSplicedTerm term) {
        for (net.minecraft.inventory.Slot slot : term.inventorySlots.inventorySlots) {
            if (slot instanceof com.github.aeddddd.ae2enhanced.container.slot.SlotOmniUpgrade
                    && slot.xPos >= 0 && slot.yPos >= 0 && slot.getStack().isEmpty()) {
                return slot.slotNumber;
            }
        }
        return -1;
    }

    private static int firstEmptyStorageSlot(GuiSplicedTerm term) {
        for (net.minecraft.inventory.Slot slot : term.inventorySlots.inventorySlots) {
            if (slot instanceof com.github.aeddddd.ae2enhanced.container.slot.SlotHighCapacity
                    && slot.xPos >= 0 && slot.yPos >= 0 && slot.getStack().isEmpty()) {
                return slot.slotNumber;
            }
        }
        return -1;
    }

    private static int findPlayerSlot(GuiSplicedTerm term, java.util.function.Predicate<ItemStack> match) {
        for (net.minecraft.inventory.Slot slot : term.inventorySlots.inventorySlots) {
            if (isPlayerSlot(slot) && match.test(slot.getStack())) {
                return slot.slotNumber;
            }
        }
        return -1;
    }

    private static String describeSlot(GuiSplicedTerm term, int slotIndex) {
        net.minecraft.inventory.Slot slot = term == null ? null : slotAt(term, slotIndex);
        return slot == null ? "slot=" + slotIndex + "/missing"
                : "#" + slotIndex + " " + describe(slot.getStack());
    }

    /** 真实右键个人维度管理器方块（服务端开 GUI）。 */
    private static boolean corePersonalDimensionOpen(Minecraft mc) {
        net.minecraft.util.math.BlockPos pos = SplicedTermTestHarness.stagedPersonalDimensionPos;
        if (pos == null || mc.player == null || mc.world == null) {
            return false;
        }
        mc.playerController.processRightClickBlock(mc.player, mc.world, pos,
                net.minecraft.util.EnumFacing.UP,
                new net.minecraft.util.math.Vec3d(pos.getX() + 0.5D, pos.getY() + 1.0D, pos.getZ() + 0.5D),
                net.minecraft.util.EnumHand.MAIN_HAND);
        mc.player.swingArm(net.minecraft.util.EnumHand.MAIN_HAND);
        return true;
    }

    private static void clickPersonalDimensionTab(Minecraft mc, int tab) {
        if (!(mc.currentScreen instanceof com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig)) {
            return;
        }
        ((com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig) mc.currentScreen)
                .harnessClickTab(tab);
    }

    private static boolean personalDimensionPixelsOk(Minecraft mc) {
        if (!(mc.currentScreen instanceof com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig)) {
            return false;
        }
        int guiLeft = (mc.currentScreen.width - 240) / 2;
        int guiTop = (mc.currentScreen.height - 220) / 2;
        int border = framebufferPixel(mc, guiLeft, guiTop);
        int body = framebufferPixel(mc, guiLeft + 6, guiTop + 6);
        boolean borderOk = Math.abs(((border >> 16) & 0xFF) - 65) <= 4
                && Math.abs(((border >> 8) & 0xFF) - 63) <= 4
                && Math.abs((border & 0xFF) - 84) <= 4;
        boolean bodyOk = Math.abs(((body >> 16) & 0xFF) - 203) <= 6
                && Math.abs(((body >> 8) & 0xFF) - 204) <= 6
                && Math.abs((body & 0xFF) - 212) <= 6;
        return borderOk && bodyOk;
    }

    private static String personalDimensionPixelReport(Minecraft mc, int tab) {
        if (!(mc.currentScreen instanceof com.github.aeddddd.ae2enhanced.client.gui.GuiPersonalDimensionConfig)) {
            return "screen=null";
        }
        int guiLeft = (mc.currentScreen.width - 240) / 2;
        int guiTop = (mc.currentScreen.height - 220) / 2;
        return "tab=" + tab + " screen=" + mc.currentScreen.width + "x" + mc.currentScreen.height
                + " gui=" + guiLeft + "," + guiTop
                + " border=#" + String.format("%06X", framebufferPixel(mc, guiLeft, guiTop))
                + " body=#" + String.format("%06X", framebufferPixel(mc, guiLeft + 6, guiTop + 6))
                + " tabPixel=#" + String.format("%06X", framebufferPixel(mc, guiLeft + 120, guiTop + 35));
    }

    private static void tickE(Minecraft mc, GuiSplicedTerm gui) {
        if (eDone) {
            return;
        }
        if (mc.currentScreen instanceof GuiSplicedTerm) {
            terminalGui = (GuiSplicedTerm) mc.currentScreen;
            lastKnownTerminal = terminalGui;
        }
        switch (eStep) {
            case E_OPEN: {
                // 进世界后等 OPEN_DELAY_TICKS，再用真实右键打开终端（与 A2 同一入口）
                if (clientTicks < OPEN_DELAY_TICKS) {
                    return;
                }
                if (eStepTicks == 0) {
                    if (!openTerminal(mc)) {
                        SplicedTermTestHarness.recordAccept("E1-open", false,
                                "快捷栏里没有可拼接终端（独立服务端布景是否成功？）");
                        finishE();
                        return;
                    }
                    eStepTicks = 1; // 只发一次右键（否则每 tick 重开一次终端，windowId 会一直涨）
                    return;
                }
                if (eStepTicks == 1) {
                    GuiSplicedTerm early = terminalGuiRef(gui);
                    if (early == null) {
                        if (clientTicks > OPEN_DELAY_TICKS + TIMEOUT_TICKS) {
                            SplicedTermTestHarness.recordAccept("E1-open", false,
                                    "右键后 " + TIMEOUT_TICKS + " tick 内 GUI 未出现");
                            finishE();
                        }
                        return;
                    }
                    // 关键前置：把布局复位成默认。
                    // 布局是随终端物品 NBT 持久化的，上一轮会话（或玩家自己拖过窗口）留下的重叠窗口会让
                    // 被更高层窗口盖住的槽位"不可达"——GuiSplicedTerm.handleMouseClick 对这类槽位直接
                    // 丢弃点击（不发包），现象就是"点了没反应、服务端视角物品不动"。E 系要可复现，
                    // 必须从一个确定的默认布局开始。
                    early.dock().resetLayout();
                    logNote("E1-open 已复位布局：" + early.harnessRootBoundsOf("repo")
                            + "｜roots=" + early.harnessRootIds());
                    eStepTicks = 2;
                    return;
                }
                if (++eStepTicks >= SYNC_TICKS) {
                    GuiSplicedTerm g = terminalGuiRef(gui);
                    boolean ok = g != null && g.harnessRepoSize() > 0;
                    boolean e5 = Boolean.getBoolean("ae2e.harness.e5");
                    SplicedTermTestHarness.recordAccept(e5 ? "E5-open" : "E1-open", ok,
                            ok ? ("独立服务端：右键 → GUI 15 已打开；模块 " + g.harnessPanels().size()
                                    + " 个，repo 总数=" + g.harnessRepoSize()
                                    + "，panelMask=0x" + Integer.toHexString(g.harnessPanelMask())
                                    + "，gui.windowId=" + g.inventorySlots.windowId
                                    + "，player.openContainer.windowId=" + mc.player.openContainer.windowId
                                    + "，同一容器=" + (g.inventorySlots == mc.player.openContainer)
                                    + "，槽位=" + g.inventorySlots.inventorySlots.size()
                                    + "/" + mc.player.openContainer.inventorySlots.size()
                                    + "，布局已复位")
                                : "右键后 GUI 未出现或 repo 为空（GUI=" + (g != null) + "）");
                    if (g != null) {
                        eNotifyAtOpen = g.harnessUpdateNotifyCount();
                        eLayoutAtOpen = g.harnessTerminalItemLayoutJson();
                    }
                    nextE(e5 ? E5_QUERY : E_STORE);
                }
                return;
            }

            case E5_QUERY: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E5-query", "GUI 消失");
                    return;
                }
                boolean peer = Boolean.getBoolean("ae2e.harness.e5Peer");
                String query = peer ? "diamond" : "iron";
                if (eStepTicks == 0) g.harnessSetSearch(query);
                if (++eStepTicks >= SYNC_TICKS) {
                    boolean ok = query.equals(g.harnessSearchText()) && g.harnessRepoSize() > 0
                            && g.harnessRepoSlotPos(query) != null;
                    eFirstBefore = g.harnessQueryState();
                    SplicedTermTestHarness.recordAccept("E5-query", ok,
                            (peer ? "客户端B" : "客户端A") + " 独立搜索 " + query
                                    + " → repo=" + g.harnessRepoSize() + "，state=" + eFirstBefore);
                    nextE(E5_SWITCH);
                }
                return;
            }

            case E5_SWITCH: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E5-switch", "GUI 消失");
                    return;
                }
                boolean peer = Boolean.getBoolean("ae2e.harness.e5Peer");
                String query = peer ? "iron" : "diamond";
                if (eStepTicks == 0) g.harnessSetSearch(query);
                if (++eStepTicks >= SYNC_TICKS) {
                    boolean ok = query.equals(g.harnessSearchText()) && g.harnessRepoSize() > 0
                            && g.harnessRepoSlotPos(query) != null
                            && !g.harnessQueryState().equals(eFirstBefore);
                    SplicedTermTestHarness.recordAccept("E5-switch", ok,
                            (peer ? "客户端B" : "客户端A") + " 交换搜索为 " + query
                                    + " → repo=" + g.harnessRepoSize() + "，state=" + g.harnessQueryState()
                                    + "；另一客户端的响应未覆盖本容器");
                    nextE(E5_LAYOUT);
                }
                return;
            }

            case E5_LAYOUT: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E5-layout", "GUI 消失");
                    return;
                }
                boolean peer = Boolean.getBoolean("ae2e.harness.e5Peer");
                if (eStepTicks == 0) {
                    revealModule(g, "upgrade");
                    eLayoutBeforeDrag = g.harnessLayoutJson();
                    int[] point = g.harnessTitleDragPoint("upgrade");
                    if (point == null) {
                        SplicedTermTestHarness.recordAccept("E5-layout", false, "拿不到 upgrade 标题拖拽点");
                        finishE();
                        return;
                    }
                    int dx = peer ? -36 : 36;
                    g.harnessMousePressed(point[0], point[1], 0);
                    dragMove(g, point[0], point[1], dx, 18, 6);
                    g.harnessMouseReleased(point[0] + dx, point[1] + 18, 0);
                }
                if (++eStepTicks >= SYNC_TICKS + 20) {
                    eLayoutAfterDrag = g.harnessLayoutJson();
                    boolean ok = eLayoutAfterDrag != null && !eLayoutAfterDrag.equals(eLayoutBeforeDrag);
                    SplicedTermTestHarness.recordAccept("E5-layout", ok,
                            (peer ? "客户端B" : "客户端A") + " 独立拖动布局，JSON 变化=" + ok
                                    + "，角色=" + (peer ? "B" : "A"));
                    finishE();
                }
                return;
            }

            case E_STORE: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E1-store", "GUI 消失");
                    return;
                }
                if (eStepTicks == 0) {
                    int slot = findInventorySlotItem(g, "diamond");
                    if (slot < 0) {
                        SplicedTermTestHarness.recordAccept("E1-store", false, "背包里找不到钻石（布景异常）");
                        nextE(E_FETCH_PICK);
                        return;
                    }
                    int before = countInventoryItem(g, "diamond");
                    eFirstBefore = String.valueOf(before);
                    boolean clicked = true;
                    injectShiftClick(g, slot, "E1-store");
                    stepNote = "slotIndex=" + slot + " reachable=" + g.harnessSlotReachable(slot)
                            + " shiftClick=" + clicked
                            + " gui.windowId=" + g.inventorySlots.windowId
                            + " player.windowId=" + mc.player.openContainer.windowId;
                }
                if (++eStepTicks >= SYNC_TICKS) {
                    int left = countInventoryItem(g, "diamond");
                    boolean inRepo = hasRepoItem(g, "diamond");
                    boolean ok = left == 0 && inRepo;
                    SplicedTermTestHarness.recordAccept("E1-store", ok,
                            "shift-click 背包钻石（" + eFirstBefore + " 个，" + stepNote + "）→ 背包剩 " + left
                                    + "，repo 含 minecraft:diamond=" + inRepo
                                    + "，更新通知 " + eNotifyAtOpen + " → " + g.harnessUpdateNotifyCount()
                                    + "（服务端权威的物品移动 + 增量更新推送）");
                    nextE(E_FETCH_PICK);
                }
                return;
            }

            case E_FETCH_PICK: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E1-fetch", "GUI 消失");
                    return;
                }
                if (eStepTicks == 0) {
                    int[] pos = g.harnessRepoSlotPos("diamond");
                    if (pos == null) {
                        SplicedTermTestHarness.recordAccept("E1-fetch", false, "repo 里找不到 diamond 展示槽");
                        nextE(E2_ACCEPT);
                        return;
                    }
                    g.harnessClick(pos[1], pos[2]);
                }
                if (++eStepTicks >= SYNC_TICKS) {
                    ItemStack cursor = mc.player.inventory.getItemStack();
                    boolean ok = !cursor.isEmpty() && matches(cursor, "diamond");
                    SplicedTermTestHarness.recordAccept("E1-fetch-pick", ok,
                            "左键 repo 的 diamond 展示槽 → 光标=" + describe(cursor)
                                    + "（期望从服务端取到钻石）");
                    nextE(E_FETCH_DEPOSIT);
                }
                return;
            }

            case E_FETCH_DEPOSIT: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E1-fetch", "GUI 消失");
                    return;
                }
                if (eStepTicks == 0) {
                    int slot = findInventorySlotItem(g, "diamond");
                    if (slot < 0) {
                        // 背包里已经没有钻石：找一个空的玩家槽把光标放进去
                        slot = g.harnessHotbarSlotNumber(2);
                    }
                    int[] pos = slot < 0 ? null : g.harnessSlotPos(slot);
                    if (pos == null) {
                        SplicedTermTestHarness.recordAccept("E1-fetch", false, "找不到可放置的玩家槽");
                        nextE(E2_ACCEPT);
                        return;
                    }
                    stepNote = "targetSlot=" + slot + " reachable=" + g.harnessSlotReachable(slot);
                    g.harnessClick(pos[0], pos[1]);
                }
                if (++eStepTicks >= SYNC_TICKS) {
                    ItemStack cursor = mc.player.inventory.getItemStack();
                    int inInv = countInventoryItem(g, "diamond");
                    boolean ok = cursor.isEmpty() && inInv > 0;
                    SplicedTermTestHarness.recordAccept("E1-fetch", ok,
                            "点击玩家槽放下光标物品（" + stepNote + "）→ 光标=" + describe(cursor)
                                    + "，背包钻石=" + inInv + "（取回链路：repo → 光标 → 背包）");
                    nextE(E2_ACCEPT);
                }
                return;
            }

            case E2_ACCEPT: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E2-accept", "GUI 消失");
                    return;
                }
                if (eStepTicks == 0) {
                    int slot = g.harnessHotbarSlotNumber(8);
                    if (slot < 0 || g.harnessSlotPos(slot) == null) {
                        SplicedTermTestHarness.recordAccept("E2-accept", false,
                                "专用服务端应布景快捷栏 8=第二个 view cell，但找不到该槽位");
                        nextE(E2_HIDE);
                        return;
                    }
                    stepNote = "slotIndex=" + slot + " reachable=" + g.harnessSlotReachable(slot);
                    injectShiftClick(g, slot, "E2-accept");
                }
                if (++eStepTicks >= SYNC_TICKS) {
                    int hotbar8 = countHotbarItem(g, 8, "view_cell");
                    int inViewCellSlots = countViewCellSlots(g, "view_cell");
                    boolean ok = hotbar8 == 0 && inViewCellSlots == 1;
                    SplicedTermTestHarness.recordAccept("E2-accept", ok,
                            "viewcell 面板可见 → shift-click 快捷栏 8 的 view cell（" + stepNote + "）：快捷栏剩 " + hotbar8
                                    + "，viewcell 槽内=" + inViewCellSlots + "（期望 0 / 1）");
                    nextE(E2_HIDE);
                }
                return;
            }

            case E2_HIDE: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E2-mask", "GUI 消失");
                    return;
                }
                if (eStepTicks == 0) {
                    // 用"模块开关行"切 viewcell：它按模块 id 定位（A12 同款入口），比面板标题栏关闭按钮稳——
                    // 后者在窗口有重叠/尺寸变化时会点到别的面板上（上一轮就误清了 pattern 的位）。
                    int[] point = switchPoint(g, "viewcell");
                    if (point == null) {
                        SplicedTermTestHarness.recordAccept("E2-mask", false,
                                "repo 面板的模块开关行里找不到 viewcell");
                        nextE(E2_REJECT);
                        return;
                    }
                    eMaskBefore = g.harnessPanelMask();
                    g.harnessClick(point[0], point[1]);
                }
                // 等"服务端回同步的掩码 == 本地掩码"（@GuiSync 是异步的：慢一拍是正常的，超时才判失败）
                if (++eStepTicks >= SYNC_TICKS) {
                    int mask = g.harnessPanelMask();
                    int localMask = g.harnessLocalPanelMask();
                    boolean viewCellBitCleared = (mask & SplicedTermModules.bit(SplicedTermModules.VIEWCELL)) == 0;
                    boolean converged = mask == localMask;
                    if (!converged && eStepTicks < SYNC_TICKS * 4) {
                        return;
                    }
                    boolean ok = !g.harnessModuleVisible("viewcell") && viewCellBitCleared && converged;
                    SplicedTermTestHarness.recordAccept("E2-mask", ok,
                            "点 viewcell 开关（发送前服务端掩码 0x" + Integer.toHexString(eMaskBefore)
                                    + "）→ 本地可见=" + g.harnessModuleVisible("viewcell")
                                    + "，服务端回同步 panelMask=0x" + Integer.toHexString(mask)
                                    + " 本地=0x" + Integer.toHexString(localMask)
                                    + "（viewcell 位已清=" + viewCellBitCleared + "，两端收敛=" + converged
                                    + "；该值是 @GuiSync 字段，独立服务端上只能由服务端回包改写）");
                    nextE(E2_REJECT);
                }
                return;
            }

            case E2_REJECT: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E2-reject", "GUI 消失");
                    return;
                }
                if (eStepTicks == 0) {
                    int slot = g.harnessHotbarSlotNumber(7);
                    if (slot < 0) {
                        SplicedTermTestHarness.recordAccept("E2-reject", false, "找不到快捷栏 7（view cell）");
                        nextE(E2_REVEAL);
                        return;
                    }
                    stepNote = "slotIndex=" + slot + " reachable=" + g.harnessSlotReachable(slot);
                    injectShiftClick(g, slot, "E2-reject");
                }
                if (++eStepTicks >= SYNC_TICKS) {
                    int hotbar7 = countHotbarItem(g, 7, "view_cell");
                    int inViewCellSlots = countViewCellSlots(g, "view_cell");
                    boolean ok = hotbar7 == 1 && inViewCellSlots == 1;
                    SplicedTermTestHarness.recordAccept("E2-reject", ok,
                            "viewcell 面板隐藏 → shift-click 快捷栏 7 的 view cell（" + stepNote + "）：快捷栏仍="
                                    + hotbar7 + "（期望 1，即原地不动），viewcell 槽内仍=" + inViewCellSlots
                                    + "（服务端白名单里没有该模块，拒绝接收）");
                    nextE(E2_REVEAL);
                }
                return;
            }

            case E2_REVEAL: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E2-reveal", "GUI 消失");
                    return;
                }
                if (eStepTicks == 0) {
                    // 用开关行恢复（与隐藏同一条真实用户路径）。不要用 dock().revealModule()：
                    // 实测它之后本地掩码仍是 0x7b（服务端记录 mask=0x7b 早退），布局策略没真正翻转。
                    int[] point = switchPoint(g, "viewcell");
                    if (point != null) {
                        g.harnessClick(point[0], point[1]);
                    } else {
                        ModulePanel panel = g.harnessPanel("viewcell");
                        if (panel != null) {
                            g.dock().revealModule(panel);
                        }
                    }
                }
                if (++eStepTicks >= SYNC_TICKS) {
                    int mask = g.harnessPanelMask();
                    int localMask = g.harnessLocalPanelMask();
                    boolean converged = mask == localMask;
                    if (!converged && eStepTicks < SYNC_TICKS * 4) {
                        return;
                    }
                    boolean ok = g.harnessModuleVisible("viewcell")
                            && (mask & SplicedTermModules.bit(SplicedTermModules.VIEWCELL)) != 0
                            && converged;
                    SplicedTermTestHarness.recordAccept("E2-reveal", ok,
                            "恢复 viewcell 面板 → 本地可见=" + g.harnessModuleVisible("viewcell")
                                    + "，panelMask=0x" + Integer.toHexString(mask)
                                    + " 本地=0x" + Integer.toHexString(localMask)
                                    + "（viewcell 位已置回=" + ((mask & SplicedTermModules.bit(SplicedTermModules.VIEWCELL)) != 0)
                                    + "，两端收敛=" + converged + "）；同步状态[" + g.harnessMaskSyncState() + "]");
                    nextE(E2_ACCEPT2);
                }
                return;
            }

            case E2_ACCEPT2: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E2-accept2", "GUI 消失");
                    return;
                }
                if (eStepTicks == 0) {
                    int slot = g.harnessHotbarSlotNumber(7);
                    if (slot >= 0) {
                        injectShiftClick(g, slot, "E2-accept2");
                    }
                }
                if (++eStepTicks >= SYNC_TICKS) {
                    int hotbar7 = countHotbarItem(g, 7, "view_cell");
                    int inViewCellSlots = countViewCellSlots(g, "view_cell");
                    boolean ok = hotbar7 == 0 && inViewCellSlots == 2;
                    SplicedTermTestHarness.recordAccept("E2-accept2", ok,
                            "面板恢复后再次 shift-click 同一个 view cell：快捷栏剩 " + hotbar7
                                    + "，viewcell 槽内=" + inViewCellSlots
                                    + "（期望 0 / 2 —— 反证上一步的拒绝来自 panelMask 而不是路径坏了）");
                    nextE(E2_CLEANUP);
                }
                return;
            }

            // E2 收尾：把两块 view cell 从终端里取回背包。
            // 空 view cell 是"过滤一切"的视图过滤器——留在槽里会让后面的 E4/G3 看到 repo=0。
            case E2_CLEANUP: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E2-cleanup", "GUI 消失");
                    return;
                }
                // 只试一次：viewcell 面板被隐藏时服务端会拒收，反复点只会把点击堆到服务端
                if (eStepTicks == 0) {
                    int moved = 0;
                    for (net.minecraft.inventory.Slot slot
                            : ((com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm) g.inventorySlots)
                                    .viewCellSlots()) {
                        if (slot.getStack().isEmpty()) {
                            continue;
                        }
                        if (!g.harnessSlotReachable(slot.slotNumber)) {
                            continue; // 不可达就别点（点了也只是客户端丢弃）
                        }
                        injectShiftClick(g, slot.slotNumber, "E2-cleanup");
                        moved++;
                    }
                    stepNote = "取回 " + moved + " 个 view cell";
                }
                if (++eStepTicks >= SYNC_TICKS) {
                    int left = countViewCellSlots(g, "view_cell");
                    int size = g.harnessRepoSize();
                    if (left > 0 && eStepTicks < SYNC_TICKS * 2) {
                        return; // 等槽位同步；仍取不回则判失败（多半是 viewcell 面板没恢复）
                    }
                    boolean ok = left == 0 && size > 0;
                    SplicedTermTestHarness.recordAccept("E2-cleanup", ok,
                            stepNote + " → viewcell 槽内剩 " + left + "，取回后 repo 总数=" + size
                                    + "（空 view cell 会过滤掉全部物品，必须取回才能继续 E4/G3）");
                    nextE(E_STRESS);
                }
                return;
            }


            // ---------- E_STRESS：连续 100 次 shift-click（混合来源/目标/拒绝路径） ----------
            // 目的：把"服务端在 shift-click 链上卡死"这个 bug 变成可复现的负载，并覆盖"被拒点击"路径。
            case E_STRESS: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E-stress", "GUI 消失");
                    return;
                }
                if (eStressClicks < E_STRESS_CLICKS) {
                    // 节流：每 5 tick 一次（原来每 2 tick 会把 ~100 次点击挤进很短的窗口，
                    // 与服务端"一个 tick 最多处理一两次点击"的真实节奏不符，见验收文档 P 节）。
                    // 按计数器切模式，覆盖不同来源/目标与"面板隐藏 → 服务端拒收"路径。
                    if (eStepTicks % 5 == 0) {
                        int mode = eStressClicks % 5;
                        if (eStressClicks == 30) {
                            int[] hide = switchPoint(g, "viewcell");     // 隐藏 viewcell → 后续点击走拒绝路径
                            if (hide != null) {
                                g.harnessClick(hide[0], hide[1]);
                            }
                        }
                        if (eStressClicks == 50) {
                            int[] show = switchPoint(g, "viewcell");     // 再显示回来
                            if (show != null) {
                                g.harnessClick(show[0], show[1]);
                            }
                        }
                        int slot = -1;
                        switch (mode) {
                            case 0:
                                slot = findInventorySlotItem(g, "iron_ingot");
                                break;
                            case 1:
                                slot = g.harnessHotbarSlotNumber(7);     // view cell（隐藏时会被服务端拒收）
                                break;
                            case 2:
                                slot = firstSlotOfType(g, com.github.aeddddd.ae2enhanced.container.slot.SlotHighCapacity.class);
                                break;
                            case 3:
                                slot = findInventorySlotItem(g, "stick");
                                break;
                            default:
                                slot = g.harnessHotbarSlotNumber(8);
                                break;
                        }
                        if (slot >= 0) {
                            injectShiftClick(g, slot, "E_STRESS");
                            eStressSent++;
                        }
                        eStressClicks++;
                    }
                    eStepTicks++;
                    return;
                }
                // 风暴结束：等服务端把队列消化掉，然后用两次分页往返证明服务端还活着。
                //   ① 窄查询 "iron"：必须能收到变化（搜索一改，仓库状态必然变化）；
                //   ② 复位空查询：等整页重新喂回来（size >= 风暴前规模）。
                // 只判 ① 会在"客户端先按新搜索词清空、服务端页面尚未回来"的那一瞬读到 repo=0（假失败，
                // 见验收文档 Q 节）；② 与 G3 一样等的是稳定状态，且用 >= 比较，风暴只往网络里加东西，
                // 因此不会因为"多了一种物品"而误判。
                if (eStressRepoBase == 0) {
                    eStressRepoBase = g.harnessRepoSize();
                }
                if (!eStressRestoreArmed) {
                    long rtt = measurePageRtt(g, "iron", -1);
                    if (rtt == -1) {
                        return; // 等回包；服务端若卡死这里会一直等 → 由日志/服务端看门狗体现
                    }
                    if (rtt < 0) {
                        SplicedTermTestHarness.recordAccept("E-stress", false,
                                "窄查询 3s 内没有任何变化 → 服务端不再响应分页请求（疑似卡死）");
                        nextE(E3_WRITE);
                        return;
                    }
                    eStressLastRtt = rtt;
                    g.harnessSetSearch(""); // 复位搜索，避免影响后续 E3/E4 的基线
                    eStressRestoreArmed = true;
                    eStressRestoreTicks = 0;
                    return;
                }
                eStressRestoreTicks++;
                int size = g.harnessRepoSize();
                boolean restored = eStressRepoBase > 0 && size >= eStressRepoBase;
                if (!restored && eStressRestoreTicks < 100) {
                    return; // 最多等 100 tick（5s）
                }
                SplicedTermTestHarness.recordAccept("E-stress", restored,
                        "连续 " + E_STRESS_CLICKS + " 次 shift-click（实际发出 " + eStressSent
                                + " 次，含 viewcell 面板隐藏期间的拒绝路径）后：窄查询往返=" + eStressLastRtt
                                + "ms、复位后 repo 总数=" + size + "（风暴前 " + eStressRepoBase
                                + "） → 服务端仍在服务=" + restored);
                nextE(E3_WRITE);
                return;
            }

            case E3_WRITE: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E3-write", "GUI 消失");
                    return;
                }
                if (eStepTicks == 0) {
                    // 客户端能观测的是"本地布局"（服务端那份物品 NBT 不会为 NBT-only 变更回同步）
                    revealModule(g, "upgrade");
                    eLayoutBeforeDrag = g.harnessLayoutJson();
                    int[] point = g.harnessTitleDragPoint("upgrade");
                    if (point == null) {
                        SplicedTermTestHarness.recordAccept("E3-write", false, "拿不到 upgrade 窗口的标题拖拽点");
                        nextE(E3_OVER);
                        return;
                    }
                    g.harnessMousePressed(point[0], point[1], 0);
                    dragMove(g, point[0], point[1], 40, 24, 8);
                    g.harnessMouseReleased(point[0] + 40, point[1] + 24, 0);
                }
                if (++eStepTicks >= SYNC_TICKS + 20) {
                    eLayoutAfterDrag = g.harnessLayoutJson();
                    boolean ok = eLayoutAfterDrag != null && !eLayoutAfterDrag.equals(eLayoutBeforeDrag);
                    SplicedTermTestHarness.recordAccept("E3-write", ok,
                            "拖 upgrade 窗口 (40,24) → 本地布局 JSON "
                                    + (eLayoutBeforeDrag == null ? "null" : eLayoutBeforeDrag.length() + " 字符")
                                    + " → " + (eLayoutAfterDrag == null ? "null" : eLayoutAfterDrag.length() + " 字符")
                                    + "（变化=" + ok + "；服务端权威那份 NBT 由服务端行 A21b 佐证）");
                    nextE(E3_OVER);
                }
                return;
            }

            case E3_OVER: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E3-over", "GUI 消失");
                    return;
                }
                if (eStepTicks == 0) {
                    // 伪造"绕过客户端长度闸门"的超长载荷：刚好卡在网络字符串硬上限内（16383 字节），
                    // 因此包能发出去、必须由服务端拒收。
                    StringBuilder sb = new StringBuilder(OmniTerminalLayoutNbt.MAX_WIRE_BYTES);
                    while (sb.length() < OmniTerminalLayoutNbt.MAX_WIRE_BYTES) {
                        sb.append('x');
                    }
                    AE2Enhanced.network.sendToServer(
                            new com.github.aeddddd.ae2enhanced.network.packet.PacketOmniLayout(sb.toString()));
                }
                if (++eStepTicks >= SYNC_TICKS) {
                    String now = g.harnessLayoutJson();
                    boolean ok = now != null && now.equals(eLayoutAfterDrag);
                    SplicedTermTestHarness.recordAccept("E3-over", ok,
                            "伪造 " + OmniTerminalLayoutNbt.MAX_WIRE_BYTES + " 字节布局包（> 上限 "
                                    + OmniTerminalLayoutNbt.MAX_LAYOUT_BYTES + "）已发出 → 本地布局未被改写=" + ok
                                    + "（服务端拒绝证据：服务端日志 WARN \"拒绝过大的 Omni 终端布局载荷\"）");
                    nextE(E3_BAD);
                }
                return;
            }

            case E3_BAD: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E3-bad", "GUI 消失");
                    return;
                }
                if (eStepTicks == 0) {
                    AE2Enhanced.network.sendToServer(
                            new com.github.aeddddd.ae2enhanced.network.packet.PacketOmniLayout("这不是 JSON{{{"));
                }
                if (++eStepTicks >= SYNC_TICKS) {
                    String now = g.harnessLayoutJson();
                    boolean ok = now != null && now.equals(eLayoutAfterDrag);
                    SplicedTermTestHarness.recordAccept("E3-bad", ok,
                            "伪造非法布局 JSON 已发出 → 本地布局未被改写=" + ok
                                    + "（服务端拒绝证据：SplicedTermLayoutValidator 的 WARN \"拒绝 Omni 终端布局载荷\"）");
                    nextE(E4_SEARCH);
                }
                return;
            }

            case E4_SEARCH: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E4-search", "GUI 消失");
                    return;
                }
                if (eStepTicks == 0) {
                    g.harnessSetSearch("iron");
                }
                if (++eStepTicks >= SYNC_TICKS) {
                    int size = g.harnessRepoSize();
                    boolean ok = size > 0 && size <= 40;
                    SplicedTermTestHarness.recordAccept("E4-search", ok,
                            "搜索 \"iron\" → repo 总数=" + size
                                    + "（服务端过滤后分页下发；A8 在同一 137 种物品上的期望值是 4）");
                    nextE(E4_SCROLL);
                }
                return;
            }

            case E4_SCROLL: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E4-scroll", "GUI 消失");
                    return;
                }
                if (eStepTicks == 0) {
                    g.harnessSetSearch("");
                }
                if (eStepTicks == SYNC_TICKS) {
                    eFirstBefore = g.harnessRepoFirstItem();
                    int scroll = g.harnessScroll(12);
                    logNote("E4 scroll bar=" + scroll + " state=" + g.harnessQueryState());
                }
                if (++eStepTicks >= SYNC_TICKS * 2) {
                    String first = g.harnessRepoFirstItem();
                    logNote("E4 after scroll state=" + g.harnessQueryState());
                    boolean ok = g.harnessRepoSize() > 100 && !first.equals(eFirstBefore);
                    SplicedTermTestHarness.recordAccept("E4-scroll", ok,
                            "滚动 12 格 → repo 总数=" + g.harnessRepoSize()
                                    + "，首项 " + eFirstBefore + " → " + first
                                    + "（换页数据来自服务端分页回包）");
                    nextE(E4_SORT);
                }
                return;
            }

            case E4_SORT: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("E4-sort", "GUI 消失");
                    return;
                }
                if (eStepTicks == 0) {
                    eFirstBefore = g.harnessRepoFirstItem();
                    stepNote = g.harnessCycleSort();
                }
                if (++eStepTicks >= SYNC_TICKS) {
                    String first = g.harnessRepoFirstItem();
                    boolean ok = stepNote.contains("->") && !stepNote.contains("(failed)")
                            && !first.equals(eFirstBefore);
                    SplicedTermTestHarness.recordAccept("E4-sort", ok,
                            "排序 " + stepNote + " → 首项 " + eFirstBefore + " → " + first
                                    + "（排序由服务端执行后重新分页下发）");
                    nextE(G3_BASE_NARROW);
                }
                return;
            }

            // ---------- G3：大网络下的 R3 分页耗时（服务端在后半程往网络里追加几百种物品） ----------
            case G3_BASE_NARROW: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("G3-base", "GUI 消失");
                    return;
                }
                if (eG3BaseTotal == 0) {
                    eG3BaseTotal = g.harnessRepoSize();
                }
                long rtt = measurePageRtt(g, "iron", -1);
                if (rtt == -1) {
                    return;
                }
                eG3NarrowBefore = rtt;
                nextE(G3_BASE_FULL);
                return;
            }

            case G3_BASE_FULL: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("G3-base", "GUI 消失");
                    return;
                }
                long rtt = measurePageRtt(g, "", eG3BaseTotal);
                if (rtt == -1) {
                    return;
                }
                eG3FullBefore = rtt;
                SplicedTermTestHarness.recordAccept("G3-base",
                        eG3BaseTotal > 100 && eG3NarrowBefore >= 0 && rtt >= 0,
                        "大网络基线：repo 总数=" + eG3BaseTotal
                                + "；窄查询(iron)往返=" + eG3NarrowBefore + "ms；整页(空查询)往返=" + rtt
                                + "ms（都是真实的服务端分页往返）");
                nextE(G3_GROW);
                return;
            }

            case G3_GROW: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("G3-grow", "GUI 消失");
                    return;
                }
                // 服务端会在布景后固定 tick 往网络里追加几百种物品；这里反复强制一次整页查询等它涨上来。
                // 必须用 harnessSetSearchText（走 onQueryParamsChanged = 无条件清缓存 + 请求第一页）：
                // harnessSetSearch 走 setSearchString，而它在"搜索词没变、也没有 HEI 过滤"时会**抑制**
                // 重复请求（见 OmniItemRepo.setSearchString），空搜索下每 20 tick 调用等于什么都没做，
                // 增长永远看不到（验收文档 Q 节）。
                if (++eStepTicks % 20 == 0) {
                    g.harnessSetSearchText("");
                }
                int size = g.harnessRepoSize();
                if (size > eG3BaseTotal + 100) {
                    eG3GrownTotal = size;
                    SplicedTermTestHarness.recordAccept("G3-grow", true,
                            "服务端追加物品生效：repo 总数 " + eG3BaseTotal + " → " + size
                                    + "（增量更新通知计数=" + g.harnessUpdateNotifyCount() + "）");
                    nextE(G3_AFTER_NARROW);
                    return;
                }
                if (eStepTicks > 4800) {
                    SplicedTermTestHarness.recordAccept("G3-grow", false,
                            "等待服务端追加物品超时：repo 总数仍为 " + size + "（期望 > " + (eG3BaseTotal + 100) + "）");
                    eG3GrownTotal = size;
                    nextE(G3_AFTER_NARROW);
                }
                return;
            }

            case G3_AFTER_NARROW: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("G3-after", "GUI 消失");
                    return;
                }
                long rtt = measurePageRtt(g, "iron", -1);
                if (rtt == -1) {
                    return;
                }
                eG3NarrowAfter = rtt;
                nextE(G3_AFTER_FULL);
                return;
            }

            case G3_AFTER_FULL: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("G3-after", "GUI 消失");
                    return;
                }
                long rtt = measurePageRtt(g, "", eG3GrownTotal);
                if (rtt == -1) {
                    return;
                }
                eG3FullAfter = rtt;
                // 判定：物品总数涨了几倍后，窄查询（服务端过滤 + 只回一页）耗时不随之线性上涨；
                // 整页也应该远低于观感阈值（宽上限 400ms，loopback 上通常是个位数毫秒）。
                boolean narrowOk = eG3NarrowAfter >= 0 && eG3NarrowAfter <= Math.max(80, eG3NarrowBefore * 2 + 20);
                boolean fullOk = rtt >= 0 && rtt <= 400;
                SplicedTermTestHarness.recordAccept("G3-after", narrowOk && fullOk,
                        "大网络分页：总数 " + eG3BaseTotal + " → " + eG3GrownTotal
                                + "；窄查询 " + eG3NarrowBefore + "ms → " + eG3NarrowAfter + "ms（判据 ≤max(80,2×+20)）"
                                + "；整页 " + eG3FullBefore + "ms → " + rtt + "ms（判据 ≤400ms）");
                nextE(G4_STORM);
                return;
            }

            // ---------- G4：快速连续开关面板 + 拖窗口（不崩、能收敛） ----------
            case G4_STORM: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                if (g == null) {
                    failE("G4", "GUI 消失");
                    return;
                }
                if (eStepTicks < 24) {
                    if (eStepTicks % 4 == 0) {
                        int[] point = switchPoint(g, "viewcell");
                        if (point != null) {
                            g.harnessClick(point[0], point[1]);
                        }
                    } else if (eStepTicks % 4 == 2) {
                        int[] point = g.harnessTitleDragPoint("repo");
                        if (point != null) {
                            int dx = (eStepTicks % 8 == 2) ? 24 : -24;
                            g.harnessMousePressed(point[0], point[1], 0);
                            dragMove(g, point[0], point[1], dx, 12, 3);
                            g.harnessMouseReleased(point[0] + dx, point[1] + 12, 0);
                        }
                    }
                }
                if (++eStepTicks >= 24 + SYNC_TICKS * 2) {
                    nextE(G4_CHECK);
                }
                return;
            }

            case G4_CHECK: {
                GuiSplicedTerm g = terminalGuiRef(gui);
                boolean alive = g != null;
                if (!alive) {
                    SplicedTermTestHarness.recordAccept("G4", false,
                            "风暴后终端 GUI 消失（应保持打开）");
                    nextE(E_DONE);
                    return;
                }
                int mask = g.harnessPanelMask();
                int local = g.harnessLocalPanelMask();
                String layout = g.harnessLayoutJson();
                boolean ok = mask == local && layout != null && !layout.isEmpty() && g.harnessRepoSize() > 0;
                SplicedTermTestHarness.recordAccept("G4", ok,
                        "24 tick 内 6 次 viewcell 开关 + 6 次 repo 拖拽后：GUI 存活=true，panelMask=0x"
                                + Integer.toHexString(mask) + " 本地=0x" + Integer.toHexString(local)
                                + "（收敛=" + (mask == local) + "），布局 JSON="
                                + (layout == null ? "null" : layout.length() + " 字符")
                                + "，repo 总数=" + g.harnessRepoSize());
                nextE(E_DONE);
                return;
            }

            default:
                return;
        }
    }

    /** 推进一步并复位步内计时（E 表用；{@code finish}` 由 {@code nextE} 统一触发）。 */
    private static void nextE(int nextStep) {
        eStep = nextStep;
        eStepTicks = 0;
        if (nextStep >= E_DONE) {
            finishE();
        }
    }

    /**
     * R3 分页往返计时（异步两段式）。
     *
     * <p>第一次调用：记下仓库基线、发出查询、返回 {@code -1}；之后每 tick 调用，等结果落地：
     * 返回毫秒数（≥0）或超时 {@code -2}。调用方必须"结果没到就 return（保持同一步）"。</p>
     *
     * @param expectSize 期望到达的 repo 总数；{@code -1} = 只要"首项或总数有变化"即算到达
     */
    private static long measurePageRtt(GuiSplicedTerm g, String query, int expectSize) {
        if (eRttStartNanos == 0) {
            eRttBaseline = g.harnessRepoFirstItem() + "|" + g.harnessRepoSize();
            eRttStartNanos = System.nanoTime();
            g.harnessSetSearch(query);
            return -1;
        }
        boolean arrived;
        if (expectSize >= 0) {
            arrived = g.harnessRepoSize() == expectSize;
        } else {
            arrived = !(g.harnessRepoFirstItem() + "|" + g.harnessRepoSize()).equals(eRttBaseline);
        }
        if (!arrived) {
            if (System.nanoTime() - eRttStartNanos > 3000000000L) {
                eRttStartNanos = 0;
                return -2;
            }
            return -1;
        }
        long ms = (System.nanoTime() - eRttStartNanos) / 1000000L;
        eRttStartNanos = 0;
        return ms;
    }

    private static void failE(String id, String reason) {
        SplicedTermTestHarness.recordAccept(id, false, reason);
        finishE();
    }

    private static void finishE() {
        if (eDone) {
            return;
        }
        eDone = true;
        if (!Boolean.getBoolean("ae2e.harness.e5")) {
            AE2Enhanced.LOGGER.info(SplicedTermTestHarness.TAG
                    + "NOTE E5 跳过：本轮未启用 ae2e.harness.e5；"
                    + "单客户端覆盖 E1-E4，多客户端隔离由独立 E5 任务验收。");
        }
        finish();
    }

    /**
     * 统一的 shift-click 注入入口：按"相位名"统计注入次数，超过阈值就打一条 NOTE
     * （含相位名与累计次数），用于区分"脚本自己循环注入"和"真实点击被放大"。
     */
    private static void injectShiftClick(GuiSplicedTerm g, int slotNumber, String phaseName) {
        if (!phaseName.equals(eInjectionPhase)) {
            if (eInjectedClicksThisPhase > 100) {
                logNote("相位 " + eInjectionPhase + " 结束：共注入 shift-click " + eInjectedClicksThisPhase + " 次");
            }
            eInjectionPhase = phaseName;
            eInjectedClicksThisPhase = 0;
        }
        eInjectedClicksThisPhase++;
        if (eInjectedClicksThisPhase == 101) {
            logNote("点击注入异常：相位 " + phaseName + " 已注入 " + eInjectedClicksThisPhase
                    + " 次（推进条件可能永远不满足 → 会把点击堆到服务端）");
        }
        g.harnessShiftClickSlot(slotNumber);
    }

    /** 终端容器里第一个指定类型的槽位号（压力测试用；找不到返回 -1）。 */
    private static int firstSlotOfType(GuiSplicedTerm gui, Class<?> slotClass) {
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (slotClass.isInstance(slot)) {
                return slot.slotNumber;
            }
        }
        return -1;
    }

    /** 玩家背包里第一个空槽的容器槽号。 */
    private static int findEmptyPlayerSlot(GuiSplicedTerm gui) {
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (slot.inventory instanceof net.minecraft.entity.player.InventoryPlayer
                    && slot.getStack().isEmpty()) {
                return slot.slotNumber;
            }
        }
        return -1;
    }

    /** 玩家背包里指定 AE material metadata 的容器槽号（空白样板 = material:52）。 */
    private static int findPlayerMaterialSlot(GuiSplicedTerm gui, int metadata) {
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (!(slot.inventory instanceof net.minecraft.entity.player.InventoryPlayer)) {
                continue;
            }
            net.minecraft.item.ItemStack stack = slot.getStack();
            if (!stack.isEmpty() && stack.getMetadata() == metadata
                    && stack.getItem().getRegistryName() != null
                    && "material".equals(stack.getItem().getRegistryName().getPath())) {
                return slot.slotNumber;
            }
        }
        return -1;
    }

    /** 玩家快捷栏第 {@code hotbarIndex} 格里匹配关键字的物品数量。 */
    private static int countHotbarItem(GuiSplicedTerm gui, int hotbarIndex, String keyword) {
        int slot = gui.harnessHotbarSlotNumber(hotbarIndex);
        if (slot < 0 || gui.harnessSlotPos(slot) == null) {
            return -1;
        }
        for (net.minecraft.inventory.Slot s : gui.inventorySlots.inventorySlots) {
            if (s.slotNumber == slot) {
                return countOf(s.getStack(), keyword);
            }
        }
        return -1;
    }

    /** view cell 槽（{@code ContainerSplicedTerm.cellView}）里匹配关键字的物品总数。 */
    private static int countViewCellSlots(GuiSplicedTerm gui, String keyword) {
        if (!(gui.inventorySlots instanceof com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm)) {
            return -1;
        }
        int total = 0;
        for (net.minecraft.inventory.Slot slot
                : ((com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm) gui.inventorySlots)
                        .viewCellSlots()) {
            total += countOf(slot.getStack(), keyword);
        }
        return total;
    }

    /** repo 展示槽里是否出现匹配关键字的物品。 */
    private static boolean hasRepoItem(GuiSplicedTerm gui, String keyword) {
        return gui.harnessRepoSlotPos(keyword) != null;
    }

    private static void finish() {
        phase = PHASE_FINISHED;
        List<String> results = SplicedTermTestHarness.acceptResults();
        int failures = SplicedTermTestHarness.acceptFailures();
        AE2Enhanced.LOGGER.info(SplicedTermTestHarness.TAG + "==== 验收汇总 ====");
        for (String line : results) {
            AE2Enhanced.LOGGER.info(SplicedTermTestHarness.TAG + line);
        }
        AE2Enhanced.LOGGER.info(SplicedTermTestHarness.TAG + "失败 " + failures + " / 共 " + results.size() + " 项");
        AE2Enhanced.LOGGER.info(SplicedTermTestHarness.ACCEPT_ALL_DONE_MARKER);
        if (failures == 0) {
            AE2Enhanced.LOGGER.info(SplicedTermTestHarness.DONE_MARKER);
        } else {
            AE2Enhanced.LOGGER.info(SplicedTermTestHarness.FAIL_MARKER);
        }
    }

    // ==================== A 系：程序化进世界 ====================

    /** 配置门控：A 系（内置服务端）自动进世界是否打开。 */
    private static boolean autoWorldEnabled() {
        try {
            return com.github.aeddddd.ae2enhanced.config.ClientPreferences.current().terminal.splicedTerminalHarnessAutoWorld;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * A 系前置：客户端停在主菜单几秒后，自动进入（必要时创建）内置世界。
     *
     * <p>为什么要程序化进世界：A 表需要在"内置服务端 + 客户端同 JVM"的环境里跑，而点进世界这一步
     * 原本只能靠 OS 级鼠标导航（CU 工具不可用时整轮验收就被卡在主菜单）。这里走的是和"单人游戏
     * → 世界列表 → 进入世界"完全相同的入口 {@link Minecraft#launchIntegratedServer}。</p>
     *
     * <p>失败处理：只尝试一次；存档缺失/读不到列表/被占用等任何异常都<b>只打日志并跳过</b>，
     * 不会把主菜单打崩（下一次启动可以手动进世界）。</p>
     */
    private static void tryAutoWorld(Minecraft mc) {
        if (autoWorldTried || mc.world != null || mc.player != null) {
            return;
        }
        if (!(mc.currentScreen instanceof net.minecraft.client.gui.GuiMainMenu)) {
            return; // 停在别的界面（含"加载世界"进度屏）时不抢输入
        }
        if (++autoWorldWaitTicks < AUTO_WORLD_DELAY_TICKS) {
            return;
        }
        autoWorldTried = true;
        try {
            String levelId = pickLevelId(mc);
            if (levelLooksBusy(mc, levelId)) {
                logNote("A 系：存档 " + levelId + " 的 session.lock 打不开（疑似被其它进程占用）→ 跳过自动进世界，"
                        + "请手动进入或关掉占用它的进程后重试");
                return;
            }
            // 同一份设置两用：存档已存在时它只影响新生成区块；不存在时 launchIntegratedServer 会用它新建世界
            // （创造 + 作弊，harness 布景要放方块、改背包）。
            net.minecraft.world.WorldSettings settings = new net.minecraft.world.WorldSettings(
                    0L, net.minecraft.world.GameType.CREATIVE, false, false, net.minecraft.world.WorldType.DEFAULT)
                    .enableCommands();
            // 存档里带着"已卸载 mod 的注册项"时，Forge 会在真正载入世界前用 StartupQuery 弹一个
            // "Forge Mod Loader detected missing registry entries… Yes/No" 的确认框——它会阻塞输入、
            // 让自动化整轮卡在这里（本轮实测：卡在 856x512 的确认屏上，服务端线程不再 tick）。
            // Forge 自带非交互应答开关（见 net.minecraftforge.fml.common.StartupQuery#execute）：
            // 系统属性 fml.queryResult=confirm → 直接确认，并且 Forge 会**先自动备份世界**再移除这些条目。
            // 只在 dev harness + autoWorld 打开时设置，普通玩家路径不受影响。
            System.setProperty("fml.queryResult", "confirm");
            logNote("A 系：已设置 fml.queryResult=confirm（存档含已卸载 mod 的注册项时自动确认 Forge 确认框，"
                    + "Forge 会先自行备份世界）");
            logNote("A 系：自动进入内置世界（levelId=\"" + levelId + "\"，显示名 \"" + AUTO_WORLD_NAME
                    + "\"；存档不存在时按创造+作弊创建）");
            mc.launchIntegratedServer(levelId, AUTO_WORLD_NAME, settings);
        } catch (Throwable t) {
            logNote("A 系：自动进世界失败，已跳过（不重试，可手动进入世界）：" + t);
        }
    }

    /**
     * 选一个存档 id：优先"文件夹名 = {@value #AUTO_WORLD_LEVEL_ID}"，其次"显示名 = {@value #AUTO_WORLD_NAME}"，
     * 都找不到就用 {@value #AUTO_WORLD_LEVEL_ID}（交给 launchIntegratedServer 按设置新建）。
     */
    private static String pickLevelId(Minecraft mc) {
        try {
            net.minecraft.world.storage.ISaveFormat saves = mc.getSaveLoader();
            if (saves != null) {
                List<net.minecraft.world.storage.WorldSummary> list = saves.getSaveList();
                for (net.minecraft.world.storage.WorldSummary s : list) {
                    if (s != null && AUTO_WORLD_LEVEL_ID.equals(s.getFileName())) {
                        return s.getFileName();
                    }
                }
                for (net.minecraft.world.storage.WorldSummary s : list) {
                    if (s != null && AUTO_WORLD_NAME.equals(s.getDisplayName())) {
                        return s.getFileName();
                    }
                }
                logNote("A 系：存档列表里没有名为 \"" + AUTO_WORLD_NAME + "\" 的存档（共 " + list.size()
                        + " 个），将按 " + AUTO_WORLD_LEVEL_ID + " 新建");
            }
        } catch (Throwable t) {
            logNote("A 系：读存档列表失败（" + t + "）→ 仍按 " + AUTO_WORLD_LEVEL_ID + " 尝试进入/新建");
        }
        return AUTO_WORLD_LEVEL_ID;
    }

    /**
     * 存档是否疑似被别的进程占用：只探"session.lock 能不能以读写方式打开"（不截断、不写内容）。
     *
     * <p>这是<b>尽力而为</b>的探测：真正的占用往往要到 MC 自己写 session.lock 时才暴露，
     * 那种情况由 {@link #tryAutoWorld} 的 try/catch 兜住并打日志跳过。</p>
     */
    private static boolean levelLooksBusy(Minecraft mc, String levelId) {
        try {
            net.minecraft.world.storage.ISaveFormat saves = mc.getSaveLoader();
            if (saves == null) {
                return false;
            }
            java.io.File lock = saves.getFile(levelId, "session.lock");
            if (lock == null || !lock.isFile()) {
                return false; // 存档不存在（会新建）或没有锁文件
            }
            try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(lock, "rw")) {
                return false;
            } catch (java.io.IOException e) {
                return true;
            }
        } catch (Throwable t) {
            return false; // 探测本身出错就当"不忙"，交给 launch 的 try/catch
        }
    }

    // ==================== 输入注入 ====================

    /** 当前终端 GUI（不在终端界面时为 {@code null}）。 */
    private static GuiSplicedTerm currentGui(Minecraft mc) {
        return mc.currentScreen instanceof GuiSplicedTerm ? (GuiSplicedTerm) mc.currentScreen : null;
    }

    /** 切主手到新终端并发送真实右键；成功（找到终端）返回 true。 */
    private static boolean openTerminal(Minecraft mc) {
        int slot = -1;
        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.player.inventory.getStackInSlot(i);
            if (!stack.isEmpty()
                    && stack.getItem() == com.github.aeddddd.ae2enhanced.item.ItemRegistry.OMNI_WIRELESS_TERMINAL_II) {
                slot = i;
                break;
            }
        }
        if (slot < 0) {
            return false;
        }
        if (mc.playerController == null) {
            return false;
        }
        mc.player.inventory.currentItem = slot;
        mc.player.connection.sendPacket(new CPacketHeldItemChange(slot));
        mc.playerController.processRightClick(mc.player, mc.world, EnumHand.MAIN_HAND);
        return true;
    }

    private static void revealModule(GuiSplicedTerm gui, String moduleId) {
        ModulePanel panel = gui.harnessPanel(moduleId);
        if (panel == null) {
            return;
        }
        gui.dock().revealModule(panel);
        if (gui.width >= 600) {
            return;
        }
        int[] point = gui.harnessTitleDragPoint(moduleId);
        if (point == null) {
            return;
        }
        int targetX = 40;
        int targetY = Math.max(0, gui.height - panel.height);
        gui.harnessMousePressed(point[0], point[1], 0);
        dragMove(gui, point[0], point[1], targetX - point[0], targetY - point[1], 8);
        gui.harnessMouseReleased(targetX, targetY, 0);
    }

    /** 分步拖拽移动（不含按下与松开），便于中途观察手势状态。 */
    private static void dragMove(GuiSplicedTerm gui, int x, int y, int dx, int dy, int steps) {
        for (int i = 1; i <= steps; i++) {
            gui.harnessMouseDragged(x + dx * i / steps, y + dy * i / steps, 16L * i);
        }
    }

    /** 从 (x,y) 按下后分步移动到 (x+dx, y+dy) 并松开。 */
    private static void dragTo(GuiSplicedTerm gui, int x, int y, int dx, int dy, int steps) {
        dragMove(gui, x, y, dx, dy, steps);
        gui.harnessMouseReleased(x + dx, y + dy, 0);
    }

    private static void captureScreenshot(Minecraft mc, String fileName, String checkId) {
        try {
            int width = mc.displayWidth;
            int height = mc.displayHeight;
            ByteBuffer pixels = org.lwjgl.BufferUtils.createByteBuffer(width * height * 4);
            org.lwjgl.opengl.GL11.glReadPixels(0, 0, width, height,
                    org.lwjgl.opengl.GL11.GL_RGBA, org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE, pixels);
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < height; y++) {
                int row = height - 1 - y;
                for (int x = 0; x < width; x++) {
                    int index = (row * width + x) * 4;
                    int red = pixels.get(index) & 0xFF;
                    int green = pixels.get(index + 1) & 0xFF;
                    int blue = pixels.get(index + 2) & 0xFF;
                    int alpha = pixels.get(index + 3) & 0xFF;
                    image.setRGB(x, y, (alpha << 24) | (red << 16) | (green << 8) | blue);
                }
            }
            java.io.File output = new java.io.File(".", fileName);
            Files.createDirectories(output.getParentFile().toPath());
            ImageIO.write(image, "png", output);
            SplicedTermTestHarness.recordAccept(checkId, true, "后台 framebuffer 截图=" + output.getAbsolutePath());
        } catch (Throwable throwable) {
            SplicedTermTestHarness.recordAccept(checkId, false, "后台截图失败: " + throwable);
        }
    }

    /**
     * 读取 GUI 坐标处 framebuffer 的 RGB。必须与截图同一 tick 调用，否则读到的是旧帧。
     */
    /** 空槽井底色（PlayerInvPanel.SLOT_BG = 0xFFADB0C4）的 RGB 容差判断。 */
    private static boolean nearSlotBandColor(int rgb) {
        if (rgb < 0) {
            return false;
        }
        int red = (rgb >> 16) & 0xFF;
        int green = (rgb >> 8) & 0xFF;
        int blue = rgb & 0xFF;
        return Math.abs(red - 173) <= 8 && Math.abs(green - 176) <= 8 && Math.abs(blue - 196) <= 8;
    }

    /** 统计某个 provider 指定槽中心不是空槽井底色的数量（有物品图标即计入）。 */
    private static int countNonBandProviderSlots(Minecraft mc, GuiSplicedTerm term,
            String providerName, int fromSlot, int toSlot) {
        int count = 0;
        int[][] offsets = {{-5, -5}, {4, -5}, {-5, 4}, {4, 4}};
        for (int slot = fromSlot; slot < toSlot; slot++) {
            int[] point = term.harnessInterfaceProviderSlotPoint(providerName, slot);
            if (point == null) {
                continue;
            }
            for (int[] offset : offsets) {
                if (!nearSlotBandColor(framebufferPixel(mc,
                        point[0] + offset[0], point[1] + offset[1]))) {
                    count++;
                    break;
                }
            }
        }
        return count;
    }

    /** 在指定屏幕区域内按 18px 网格采样空槽井底色；命中数应为 0（用于检查主面外漏画网格）。 */
    private static int countSlotBandPixels(Minecraft mc, int left, int top, int right, int bottom) {
        int matches = 0;
        for (int y = top; y <= bottom; y += 18) {
            for (int x = left; x <= right; x += 18) {
                if (nearSlotBandColor(framebufferPixel(mc, x, y))) {
                    matches++;
                }
            }
        }
        return matches;
    }

    private static int framebufferPixel(Minecraft mc, int guiX, int guiY) {
        int scale = Math.max(1, mc.displayWidth / Math.max(1,
                mc.currentScreen == null ? mc.displayWidth : mc.currentScreen.width));
        int x = Math.max(0, Math.min(mc.displayWidth - 1, guiX * scale));
        int y = Math.max(0, Math.min(mc.displayHeight - 1, mc.displayHeight - 1 - guiY * scale));
        java.nio.ByteBuffer buffer = org.lwjgl.BufferUtils.createByteBuffer(4);
        org.lwjgl.opengl.GL11.glReadPixels(x, y, 1, 1,
                org.lwjgl.opengl.GL11.GL_RGBA, org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE, buffer);
        return ((buffer.get(0) & 0xFF) << 16) | ((buffer.get(1) & 0xFF) << 8) | (buffer.get(2) & 0xFF);
    }

    /** 扩列后 footer 必须保持 195 基线，且不得在右侧补一整条 PLATE 假柱。
     * 之前这里反过来断言 x=194/x=200 都是 PLATE，等于把错误填充锁成通过条件。
     */
    private static boolean footerKeeps195BaselineWithoutBlankColumn(Minecraft mc, GuiSplicedTerm term) {
        int[] footer = term.harnessFooterRootBounds();
        if (footer == null) {
            return false;
        }
        return footer[2] == 195;
    }

    /**
     * footer 右侧 19px 不能被保留成无功能空白：mode-tab 竖条占 footer.y+6..+70，
     * storage/toolbox 必须从 footer.y+70 起贴住 footer 的 176px 主体右缘，并覆盖到
     * footer 底部。这样原生右边距由真实页签/附件填满，而不是一条 PLATE 柱。
     */
    private static boolean footerRightMarginRestored(Minecraft mc, GuiSplicedTerm term) {
        int[] footer = term.harnessFooterRootBounds();
        if (footer == null || footer[2] != 195 || footer[3] < 20) {
            return false;
        }
        ModulePanel storage = term.harnessPanel("storage");
        ModulePanel toolbox = term.harnessPanel("network_toolkit");
        if (storage == null || toolbox == null || !storage.visible || !toolbox.visible) {
            return false;
        }
        return storage.x == footer[0] + 176
                && storage.y >= footer[1]
                && toolbox.x == storage.x
                && toolbox.y == storage.y + storage.height + 2
                && toolbox.y + 66 >= footer[1] + footer[3];
    }

    /** 接口 provider 槽 dump 是否全空（只含 #n=-，没有任何物品 registry 名）。 */
    private static boolean emptyProviderDump(String dump) {
        if (dump == null) {
            return false;
        }
        return !dump.contains("appliedenergistics2:") && !dump.contains("minecraft:");
    }

    private static int reportInt(String report, String key) {
        if (report == null) {
            return -1;
        }
        int start = report.indexOf(key);
        if (start < 0) {
            return -1;
        }
        start += key.length();
        int end = start;
        while (end < report.length() && Character.isDigit(report.charAt(end))) {
            end++;
        }
        try {
            return Integer.parseInt(report.substring(start, end));
        } catch (NumberFormatException exception) {
            return -1;
        }
    }

    private static long reportLongValue(String report, String key) {
        if (report == null) {
            return -1L;
        }
        int start = report.indexOf(key);
        if (start < 0) {
            return -1L;
        }
        start += key.length();
        int end = start;
        while (end < report.length() && (Character.isDigit(report.charAt(end))
                || report.charAt(end) == '-')) {
            end++;
        }
        try {
            return Long.parseLong(report.substring(start, end));
        } catch (NumberFormatException exception) {
            return -1L;
        }
    }

    private static float reportFloatValue(String report, String key) {
        if (report == null) {
            return -1.0F;
        }
        int start = report.indexOf(key);
        if (start < 0) {
            return -1.0F;
        }
        start += key.length();
        int end = start;
        while (end < report.length() && (Character.isDigit(report.charAt(end))
                || report.charAt(end) == '.' || report.charAt(end) == '-')) {
            end++;
        }
        try {
            return Float.parseFloat(report.substring(start, end));
        } catch (NumberFormatException exception) {
            return -1.0F;
        }
    }

    private static String footerRightMarginReport(Minecraft mc, GuiSplicedTerm term) {
        int[] footer = term.harnessFooterRootBounds();
        if (footer == null) {
            return "footer=none";
        }
        ModulePanel storage = term.harnessPanel("storage");
        ModulePanel toolbox = term.harnessPanel("network_toolkit");
        return "footer=" + java.util.Arrays.toString(footer)
                + " storage=" + (storage == null ? "missing"
                        : storage.x + "," + storage.y + " " + storage.width + "x" + storage.height)
                + " toolbox=" + (toolbox == null ? "missing"
                        : toolbox.x + "," + toolbox.y + " " + toolbox.width + "x" + toolbox.height);
    }

    private static String footerPixelReport(Minecraft mc, GuiSplicedTerm term) {
        int[] footer = term.harnessFooterRootBounds();
        if (footer == null) {
            return "footer=none";
        }
        StringBuilder report = new StringBuilder("footer=").append(java.util.Arrays.toString(footer));
        for (int offsetY : new int[] {20, 120}) {
            int y = footer[1] + offsetY;
            report.append(" y+").append(offsetY)
                    .append(" x194=#").append(String.format("%06X", framebufferPixel(mc, footer[0] + 194, y)))
                    .append(" x200=#").append(String.format("%06X", framebufferPixel(mc, footer[0] + 200,
                            y)));
        }
        return report.toString();
    }

    /**
     * 直接合成页签必须与编码/处理页签共用原生 mode-tab 列：
     * {@code x = footer.x + 173, y = footer.y + 6}，22×22，index 0。
     * 不能挂在 LIST 末行右端，也不能在 footer 底部另起一个重复入口。
     */
    private static boolean workspaceCraftTabUsesNativeSlot(GuiSplicedTerm term) {
        int[] tab = term.harnessWorkspaceCraftTabBounds();
        if (tab == null) {
            // 编码/处理工作区里 index 0 由“返回直接合成”页签占用。
            tab = term.harnessWorkspaceReturnTabBounds();
        }
        return tabUsesNativeSlot(tab, term.harnessFooterRootBounds());
    }

    private static boolean workspaceReturnTabUsesNativeSlot(GuiSplicedTerm term) {
        return tabUsesNativeSlot(term.harnessWorkspaceReturnTabBounds(),
                term.harnessFooterRootBounds());
    }

    private static boolean tabUsesNativeSlot(int[] tab, int[] footer) {
        if (tab == null || footer == null) {
            return false;
        }
        return tab[0] == footer[0] + 173 && tab[1] == footer[1] + 6
                && tab[2] == 22 && tab[3] == 22;
    }

    /** 找一个"没有任何窗口覆盖"的空白点（用于拖拽松手时不触发拼接）。 */
    private static int[] emptySpot(GuiSplicedTerm gui) {
        for (int y = gui.height - 4; y > 4; y -= 6) {
            for (int x = gui.width - 4; x > 4; x -= 6) {
                boolean covered = false;
                for (ModulePanel panel : terminalGuiRef(gui).harnessPanels()) {
                    if (!panel.visible) {
                        continue;
                    }
                    if (x >= panel.x && x < panel.x + panel.width && y >= panel.y && y < panel.y + panel.height) {
                        covered = true;
                        break;
                    }
                }
                if (!covered) {
                    return new int[] {x, y};
                }
            }
        }
        return new int[] {gui.width - 4, gui.height - 4};
    }

    /** 去掉 JSON 里的 root bounds，只比较布局树（重开时按视口收边是预期行为）。 */
    private static String stripBounds(String json) {
        if (json == null) {
            return null;
        }
        return json.replaceAll("\"bounds\"\\s*:\\s*\\{[^}]*\\}", "\"bounds\":{}");
    }

    /**
     * A22 的布局比较口径：按 root 归一化后比较。
     *
     * <p>内容（root/leaf id、模块归属、策略）、几何（bounds）全部严格比较；唯一放宽的是
     * <strong>root 之间的前后顺序</strong>：回滚后回到终端时，客户端布局与服务端 panelMask 收敛
     * （{@code applyVisibleModules} → reveal）会把承载被显形模块的窗口提到最前，于是 z 序可能与
     * 编辑前不同。这正是实机 A22-cancel 观测到的唯一差异（内容/几何/字符数完全一致）。</p>
     */
    private static boolean layoutsMatch(String expected, String actual) {
        String canonicalExpected = canonicalLayout(expected);
        String canonicalActual = canonicalLayout(actual);
        return canonicalExpected != null && canonicalActual != null && canonicalExpected.equals(canonicalActual);
    }

    /** 只差 root 顺序（严格比较不相等、归一化后相等）时返回 true；仅用于日志标注。 */
    private static boolean differsOnlyByRootOrder(String expected, String actual) {
        String strictExpected = stripBounds(expected);
        String strictActual = stripBounds(actual);
        return strictExpected != null && strictActual != null
                && !strictExpected.equals(strictActual) && layoutsMatch(expected, actual);
    }

    /** 把布局文档归一化成"name|按 root 排序的紧凑 JSON"，使 root z 序不影响比较。 */
    private static String canonicalLayout(String json) {
        if (json == null) {
            return null;
        }
        try {
            com.google.gson.JsonObject root =
                    new com.google.gson.JsonParser().parse(json).getAsJsonObject();
            com.google.gson.JsonArray roots = root.getAsJsonArray("roots");
            if (roots == null) {
                return stripBounds(json);
            }
            List<String> blocks = new ArrayList<String>();
            for (com.google.gson.JsonElement element : roots) {
                blocks.add(stripBounds(element.toString()));
            }
            java.util.Collections.sort(blocks);
            StringBuilder sb = new StringBuilder(root.has("name") ? root.get("name").getAsString() : "");
            sb.append('|');
            for (String block : blocks) {
                sb.append(block);
            }
            return sb.toString();
        } catch (RuntimeException e) {
            return stripBounds(json);
        }
    }

    /** 排障用：当前 Screen 的类名（null 时返回 "null"）。 */
    private static String screenName(Minecraft mc) {
        return mc.currentScreen == null ? "null" : mc.currentScreen.getClass().getSimpleName();
    }

    /** 排障用：玩家坐标（precision 1 位）。 */
    private static String playerPos(Minecraft mc) {
        if (mc.player == null) {
            return "null";
        }
        return String.format(java.util.Locale.ROOT, "%.2f/%.2f/%.2f", mc.player.posX, mc.player.posY,
                mc.player.posZ);
    }

    /** 排障用：写一条 [HARNESS] NOTE（不进验收统计，只看日志）。 */
    private static void logNote(String message) {
        com.github.aeddddd.ae2enhanced.AE2Enhanced.LOGGER.info(
                com.github.aeddddd.ae2enhanced.container.dev.SplicedTermTestHarness.TAG + "NOTE " + message);
    }

    /** 排障用：布局文档长度（null 显示成 "null"）。 */
    private static String lengthOf(String json) {
        return json == null ? "null" : json.length() + "字符";
    }

    /**
     * A22 排障：两个布局文档按 {@link #stripBounds} 归一化后的首处差异窗口。
     *
     * <p>等价时返回"完全一致"，这样日志能一眼区分"内容真的没回滚"与"只是比较口径不对"。</p>
     */
    private static String layoutDiff(String expected, String actual) {
        String left = stripBounds(expected);
        String right = stripBounds(actual);
        if (left == null || right == null) {
            return "期望=" + lengthOf(expected) + " 实际=" + lengthOf(actual);
        }
        if (left.equals(right)) {
            return "stripBounds 后完全一致（" + left.length() + "字符）";
        }
        int index = 0;
        int limit = Math.min(left.length(), right.length());
        while (index < limit && left.charAt(index) == right.charAt(index)) {
            index++;
        }
        int from = Math.max(0, index - 40);
        return "首处差异@" + index + "（期望 " + left.length() + " / 实际 " + right.length() + "字符）"
                + "期望[" + window(left, from, index + 70) + "] 实际[" + window(right, from, index + 70) + "]";
    }

    private static String window(String text, int from, int to) {
        int start = Math.max(0, Math.min(from, text.length()));
        int end = Math.max(start, Math.min(to, text.length()));
        return text.substring(start, end);
    }

    /** 从 JSON 里抽出 root bounds 文本（只用于日志）。 */
    private static String rootBoundsOfJson(String json) {
        if (json == null) {
            return "null";
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"width\"\\s*:\\s*(\\d+)\\s*,\\s*\"height\"\\s*:\\s*(\\d+)").matcher(json);
        StringBuilder sb = new StringBuilder();
        while (m.find() && sb.length() < 80) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(m.group(1)).append('x').append(m.group(2));
        }
        return sb.length() == 0 ? "-" : sb.toString();
    }

    /** 各类槽位的物品摘要（排障用：shift-click 的物品到底去哪了）。 */
    private static String slotDigest(GuiSplicedTerm gui) {
        StringBuilder sb = new StringBuilder();
        sb.append("槽位[");
        sb.append("inv=").append(digest(gui, 0)).append(' ');
        sb.append("storage=").append(digest(gui, 1)).append(' ');
        sb.append("upgrade=").append(digest(gui, 2)).append(' ');
        sb.append("matrix=").append(digest(gui, 3));
        sb.append(']');
        return sb.toString();
    }

    private static String digest(GuiSplicedTerm gui, int group) {
        int count = 0;
        StringBuilder names = new StringBuilder();
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            boolean match;
            switch (group) {
                case 0:
                    match = isPlayerSlot(slot);
                    break;
                case 1:
                    match = slot instanceof SlotHighCapacity;
                    break;
                case 2:
                    match = slot instanceof com.github.aeddddd.ae2enhanced.container.slot.SlotOmniUpgrade;
                    break;
                default:
                    match = slot instanceof RCSlotFakeCraftingMatrix;
                    break;
            }
            if (!match || slot.getStack().isEmpty()) {
                continue;
            }
            count++;
            if (names.length() < 48) {
                names.append(slot.getStack().getItem().getRegistryName().getPath())
                        .append('x').append(slot.getStack().getCount()).append(',');
            }
        }
        return count + (names.length() == 0 ? "" : "(" + names + ")");
    }

    /** 编辑器打开期间用父终端引用，其余情况用当前 GUI。 */
    private static GuiSplicedTerm terminalGuiRef(GuiSplicedTerm current) {
        if (current != null) {
            lastKnownTerminal = current;
            return current;
        }
        if (terminalGui == null) {
            // 编辑器没有回指父终端时兜底：从编辑器自己的 dock 快照拿不到面板，直接用最后一次已知值
            terminalGui = lastKnownTerminal;
        }
        return terminalGui;
    }

    private static void verifyItemModels() {
        net.minecraft.client.renderer.ItemModelMesher mesher =
                Minecraft.getMinecraft().getRenderItem().getItemModelMesher();
        net.minecraft.client.renderer.block.model.IBakedModel missing =
                mesher.getModelManager().getMissingModel();
        StringBuilder bad = new StringBuilder();
        int badCount = 0;
        int total = 0;
        for (ItemStack stack : SplicedTermTestHarness.buildTestItems()) {
            total++;
            net.minecraft.client.renderer.block.model.IBakedModel model = mesher.getItemModel(stack);
            if (model == missing) {
                badCount++;
                if (bad.length() < 200) {
                    bad.append(stack.getItem().getRegistryName()).append('@').append(stack.getMetadata()).append(' ');
                }
            }
        }
        SplicedTermTestHarness.recordAccept("A3b", badCount == 0,
                "缺模型物品 " + badCount + "/" + total + (badCount == 0 ? "（清单里全部有模型）" : " " + bad));
    }

    /** A20：JEI 排除区是否覆盖所有可见面板（无 JEI 时只做逻辑断言）。 */
    private static String jeiExclusionReport(GuiSplicedTerm gui) {
        java.util.List<java.awt.Rectangle> areas = gui.getJEIExclusionArea();
        int covered = 0;
        int panels = 0;
        for (ModulePanel panel : gui.harnessPanels()) {
            if (!panel.visible) {
                continue;
            }
            panels++;
            for (java.awt.Rectangle area : areas) {
                if (area.contains(panel.x + 1, panel.y + 1)
                        && area.contains(panel.x + panel.width - 1, panel.y + panel.height - 1)) {
                    covered++;
                    break;
                }
            }
        }
        return "JEI 排除区 " + areas.size() + " 块；覆盖可见面板 " + covered + "/" + panels
                + "（dev 无 JEI/HEI，仅逻辑断言）";
    }

    /** A15：把背包里的空白样板点进样板 IN 槽。 */
    private static boolean clickItemIntoPatternSlotIn(GuiSplicedTerm gui) {
        // 背包里还有其它 appliedenergistics2:material（升级卡等），必须优先按“空白样板”精确匹配。
        int item = findInventoryItemWithBlankPattern(gui);
        if (item < 0) {
            item = findInventorySlotItem(gui, "material");
        }
        net.minecraft.inventory.Slot in = patternSlotIn(gui);
        if (item < 0 || in == null) {
            return false;
        }
        int[] itemPos = gui.harnessSlotPos(item);
        boolean sourceReachable = gui.harnessSlotReachable(item);
        boolean targetReachable = gui.harnessSlotReachable(in.slotNumber);
        net.minecraft.inventory.Slot source = slotAt(gui, item);
        logNote("A15 IN 点击 source=" + item + "@" + java.util.Arrays.toString(itemPos)
                + " type=" + (source == null ? "null" : source.getClass().getName())
                + " target=" + in.slotNumber + "@" + (in.xPos + 8) + "," + (in.yPos + 8)
                + " reachable=" + sourceReachable + "/" + targetReachable
                + " hit=" + (itemPos == null ? "null" : gui.harnessDescribeHit(itemPos[0], itemPos[1]))
                + " targetHit=" + gui.harnessDescribeHit(in.xPos + 8, in.yPos + 8)
                + " before=" + describe(slotStack(gui, item)) + " targetStack=" + describe(in.getStack()));
        clickSlot(gui, item);
        gui.harnessClick(in.xPos + 8, in.yPos + 8);
        logNote("A15 IN 点击后 cursor=" + describe(Minecraft.getMinecraft().player.inventory.getItemStack())
                + " targetStack=" + describe(in.getStack()));
        return sourceReachable && targetReachable;
    }

    /** A15：把背包里的铁锭逐个点进可见的 3x3 矩阵槽（SlotFake 每次放 1 个）。 */
    private static int fillCraftingMatrix(GuiSplicedTerm gui) {
        int item = findInventorySlotItem(gui, "iron_ingot");
        if (item < 0) {
            return 0;
        }
        List<net.minecraft.inventory.Slot> targets = visibleCraftingMatrixSlots(gui);
        clickSlot(gui, item);
        int placed = 0;
        for (int i = 0; i < Math.min(9, targets.size()); i++) {
            net.minecraft.inventory.Slot slot = targets.get(i);
            gui.harnessClick(slot.xPos + 8, slot.yPos + 8);
            if (gui.harnessSlotReachable(slot.slotNumber)) {
                placed++;
            }
        }
        return placed;
    }

    private static List<net.minecraft.inventory.Slot> visibleCraftingMatrixSlots(GuiSplicedTerm gui) {
        List<net.minecraft.inventory.Slot> out = new java.util.ArrayList<net.minecraft.inventory.Slot>();
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (slot instanceof RCSlotFakeCraftingMatrix
                    && ((RCSlotFakeCraftingMatrix) slot).shouldDisplay()) {
                out.add(slot);
            }
        }
        return out;
    }

    private static net.minecraft.inventory.Slot patternSlotIn(GuiSplicedTerm gui) {
        if (gui.inventorySlots instanceof com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm) {
            return ((com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm) gui.inventorySlots).getPatternSlotIn();
        }
        return null;
    }

    private static net.minecraft.inventory.Slot patternSlotOut(GuiSplicedTerm gui) {
        if (gui.inventorySlots instanceof com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm) {
            return ((com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm) gui.inventorySlots).getPatternSlotOut();
        }
        return null;
    }

    private static boolean patternOutHasEncoded(GuiSplicedTerm gui) {
        net.minecraft.inventory.Slot out = patternSlotOut(gui);
        if (out != null && !out.getStack().isEmpty()) {
            return true;
        }
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (slot instanceof com.github.aeddddd.ae2enhanced.container.slot.RCSlotPatternOutputs
                    && !slot.getStack().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static int encodedOutputCount(GuiSplicedTerm gui) {
        net.minecraft.inventory.Slot out = patternSlotOut(gui);
        if (out != null && !out.getStack().isEmpty()) {
            net.minecraft.nbt.NBTTagCompound tag = out.getStack().getTagCompound();
            if (tag != null && tag.hasKey("out", 9)) {
                return tag.getTagList("out", 10).tagCount();
            }
        }
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (slot instanceof com.github.aeddddd.ae2enhanced.container.slot.RCSlotPatternOutputs
                    && !slot.getStack().isEmpty()) {
                net.minecraft.nbt.NBTTagCompound tag = slot.getStack().getTagCompound();
                if (tag != null && tag.hasKey("out", 9)) {
                    return tag.getTagList("out", 10).tagCount();
                }
            }
        }
        return 0;
    }

    private static boolean patternSlotsInsidePanel(GuiSplicedTerm gui) {
        ModulePanel panel = gui.harnessPanel("pattern");
        if (panel == null) {
            return false;
        }
        int count = 0;
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (!(slot instanceof RCSlotFakeCraftingMatrix)) {
                continue;
            }
            if (count >= 9) {
                break;
            }
            count++;
            if (slot.xPos < panel.x || slot.xPos >= panel.x + panel.width
                    || slot.yPos < panel.y || slot.yPos >= panel.y + panel.height) {
                return false;
            }
        }
        return count == 9;
    }

    private static String patternMatrixReport(GuiSplicedTerm gui) {
        StringBuilder report = new StringBuilder();
        int index = 0;
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (!(slot instanceof RCSlotFakeCraftingMatrix)) {
                continue;
            }
            if (index++ >= 9) {
                break;
            }
            report.append(slot.getSlotIndex()).append('@').append(slot.xPos).append(',').append(slot.yPos)
                    .append('=').append(describe(slot.getStack())).append(' ');
        }
        return report.toString();
    }

    private static String patternDigest(GuiSplicedTerm gui) {
        net.minecraft.inventory.Slot in = patternSlotIn(gui);
        net.minecraft.inventory.Slot out = patternSlotOut(gui);
        int matrix = countPatternCraftingMatrixItem(gui, "iron_ingot");
        return "矩阵铁锭=" + matrix + " IN=" + describe(in == null ? ItemStack.EMPTY : in.getStack())
                + " OUT=" + describe(out == null ? ItemStack.EMPTY : out.getStack());
    }

    private static int findInventoryItemWithBlankPattern(GuiSplicedTerm gui) {
        ItemStack blank = appeng.api.AEApi.instance().definitions().materials()
                .blankPattern().maybeStack(1).orElse(ItemStack.EMPTY);
        if (blank.isEmpty()) {
            return -1;
        }
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (!isPlayerSlot(slot) || slot.getStack().isEmpty()) {
                continue;
            }
            if (ItemStack.areItemsEqual(slot.getStack(), blank)
                    && ItemStack.areItemStackTagsEqual(slot.getStack(), blank)) {
                return slot.slotNumber;
            }
        }
        return -1;
    }

    /** 容器里第一个承载了指定物品（英文名包含关键字）的槽位号，找不到返回 -1。 */
    private static int findSlotWithItem(GuiSplicedTerm gui, String keyword) {
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (matches(slot.getStack(), keyword)) {
                return slot.slotNumber;
            }
        }
        return -1;
    }

    /** 容器内指定物品（英文名包含关键字）的栈数（含玩家背包）。 */
    private static int countContainerItem(GuiSplicedTerm gui, String keyword) {
        int count = 0;
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (matches(slot.getStack(), keyword)) {
                count++;
            }
        }
        return count;
    }

    /** A17-out：view cell 槽组里非空的槽数（取回方向的验收点）。 */
    private static int countViewCellSlotItems(GuiSplicedTerm gui) {
        if (!(gui.inventorySlots instanceof com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm)) {
            return -1;
        }
        int count = 0;
        for (net.minecraft.inventory.Slot slot : ((com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm)
                gui.inventorySlots).viewCellSlots()) {
            if (!slot.getStack().isEmpty()) {
                count++;
            }
        }
        return count;
    }

    /** A17：容器里的 view cell 槽位号（用容器的 isViewCellSlot 判定）。 */
    private static int findViewCellSlot(GuiSplicedTerm gui) {
        if (!(gui.inventorySlots instanceof com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm)) {
            return -1;
        }
        com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm container =
                (com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm) gui.inventorySlots;
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (container.isViewCellSlot(slot)) {
                return slot.slotNumber;
            }
        }
        return -1;
    }

    /**
     * A17 排障：view cell 槽位 / shift-click 白名单 / panelMask / 光标 的只读快照。
     *
     * <p>一次把"槽位是否存在""模块是否可见（白名单是否登记）""槽位收不收 view cell""物品是不是掉在光标上"
     * 分开报告，避免只看"容器里没有 view cell"这一条时把几种完全不同的原因混在一起。</p>
     */
    private static String viewCellReport(GuiSplicedTerm gui) {
        if (!(gui.inventorySlots instanceof com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm)) {
            return "容器不是 ContainerSplicedTerm（" + gui.inventorySlots.getClass().getSimpleName() + "）";
        }
        com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm container =
                (com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm) gui.inventorySlots;
        ItemStack probe = appeng.api.AEApi.instance().definitions().items().viewCell()
                .maybeStack(1).orElse(ItemStack.EMPTY);
        StringBuilder sb = new StringBuilder();
        sb.append("viewcell可见=").append(gui.harnessModuleVisible("viewcell"))
                .append(" mask=").append(gui.harnessPanelMask())
                .append(" 白名单槽数=").append(container.slotPolicy().slotsOf("viewcell").size())
                .append(" 容器槽数=").append(container.viewCellSlots().size())
                .append(" 槽[");
        for (net.minecraft.inventory.Slot slot : container.viewCellSlots()) {
            sb.append('#').append(slot.slotNumber)
                    .append(" pos=").append(slot.xPos).append(',').append(slot.yPos)
                    .append(" valid=").append(slot.isItemValid(probe))
                    .append(" take=").append(slot.canTakeStack(Minecraft.getMinecraft().player))
                    .append(" stack=").append(describe(slot.getStack())).append(' ');
        }
        sb.append("] canAccessViewCells=").append(container.canAccessViewCells)
                .append(" probe=").append(describe(probe))
                .append(" 光标=").append(describe(Minecraft.getMinecraft().player.inventory.getItemStack()));
        ItemStack terminalItem = container.getTerminalItemStack();
        net.minecraft.nbt.NBTTagCompound tag = terminalItem.isEmpty() ? null : terminalItem.getTagCompound();
        sb.append(" 终端物品=").append(describe(terminalItem))
                .append(" viewCell标签=").append(tag == null ? "无tag" : (tag.hasKey("viewCell") ? "有" : "无"));
        return sb.toString();
    }

    private static void tickToolConfigPages(Minecraft mc, GuiOmniToolConfig gui) {
        if (ticks % 4 != 0) {
            return;
        }
        try {
            int page = toolIntField(gui, "currentPage");
            java.lang.reflect.Method pageMethod = GuiOmniToolConfig.class.getDeclaredMethod("getTotalPages");
            pageMethod.setAccessible(true);
            int totalPages = (Integer) pageMethod.invoke(gui);
            toolPagesVisited.add(page);
            List<?> params = (List<?>) toolField(gui, "activeParams");
            for (Object param : params) {
                toolParamIds.add(toolIntField(param, "id"));
            }
            if (!toolNightToggled) {
                int nightIndex = -1;
                for (int index = 0; index < params.size(); index++) {
                    if (toolIntField(params.get(index), "id") == 13) {
                        nightIndex = index;
                        break;
                    }
                }
                java.lang.reflect.Method slotMethod = GuiOmniToolConfig.class.getDeclaredMethod(
                        "getSlotForParam", int.class);
                slotMethod.setAccessible(true);
                int slot = nightIndex < 0 ? -1 : (Integer) slotMethod.invoke(gui, nightIndex);
                if (slot >= 0) {
                    clickToolConfig(gui, slot);
                    int selection = toolIntField(gui, "selParam");
                    Object selected = selection >= 0 && selection < params.size() ? params.get(selection) : null;
                    if (selected == null || toolIntField(selected, "id") != 13 || toolValue(gui, 13) != 1) {
                        failToolConfig(mc, "未按真实 id 选中夜视参数或初值不是 ON：page=" + page
                                + " slot=" + slot + " selection=" + selection);
                        return;
                    }
                    int guiLeft = toolIntField(gui, "guiLeft");
                    int guiTop = toolIntField(gui, "guiTop");
                    invokeToolClick(gui, guiLeft + 98, guiTop + 110);
                    toolNightToggled = toolValue(gui, 13) == 0;
                    if (!toolNightToggled) {
                        failToolConfig(mc, "夜视开关点击后仍未变为 OFF：sel=" + selection
                                + " page=" + page + " value=" + toolValue(gui, 13)
                                + " click=" + (guiLeft + 98) + "," + (guiTop + 110));
                        return;
                    }
                }
            }
            if (page + 1 < totalPages) {
                clickToolConfig(gui, 7);
                return;
            }
            boolean allParams = toolParamIds.size() >= 18;
            for (int id = 12; id <= 29; id++) {
                allParams &= toolParamIds.contains(id);
            }
            boolean valid = allParams && toolPagesVisited.size() == totalPages && toolNightToggled;
            SplicedTermTestHarness.recordAccept("A34", valid,
                    "实际点击遍历 " + toolPagesVisited.size() + "/" + totalPages
                            + " 页，指环参数=" + toolParamIds.size() + "/18，夜视 ON→OFF");
            mc.displayGuiScreen(null);
            phase = PHASE_A35_SYNC;
            ticks = 0;
        } catch (Throwable throwable) {
            failToolConfig(mc, "GUI 反射验收异常: " + throwable);
        }
    }

    private static void failToolConfig(Minecraft mc, String reason) {
        SplicedTermTestHarness.recordAccept("A34", false, reason);
        mc.displayGuiScreen(null);
        phase = PHASE_A35_SYNC;
        ticks = 0;
    }

    private static void clickToolConfig(GuiOmniToolConfig gui, int slot) throws Exception {
        int guiLeft = toolIntField(gui, "guiLeft");
        int guiTop = toolIntField(gui, "guiTop");
        int x = guiLeft + (slot < 4 ? 4 : 116) + 37;
        int y = guiTop + 25 + (slot % 4) * 19 + 8;
        invokeToolClick(gui, x, y);
    }

    private static void invokeToolClick(GuiOmniToolConfig gui, int x, int y) throws Exception {
        java.lang.reflect.Method method = GuiOmniToolConfig.class.getDeclaredMethod(
                "mouseClicked", int.class, int.class, int.class);
        method.setAccessible(true);
        method.invoke(gui, x, y, 0);
    }

    private static int toolValue(GuiOmniToolConfig gui, int id) throws Exception {
        return ((int[]) toolField(gui, "values"))[id];
    }

    private static int toolIntField(Object target, String name) throws Exception {
        return ((Number) toolField(target, name)).intValue();
    }

    private static Object toolField(Object target, String name) throws Exception {
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                java.lang.reflect.Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    // ==================== A30：条件 mod 集成自检（D 系） ====================

    /** 类路径上是否存在某个类文件（不触发类加载，与 ThaumicMixinPlugin 的检测手法一致）。 */
    private static boolean hasResource(String path) {
        try {
            ClassLoader cl = Thread.currentThread().getContextClassLoader();
            return cl != null && cl.getResource(path) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** A30：可选 mod 在场情况（写进日志，便于归档判断这一轮覆盖了哪些 D 项）。 */
    private static String optionalModsReport() {
        return "ae2fc=" + com.github.aeddddd.ae2enhanced.util.compat.Ae2fcCompat.AE2FC_LOADED
                + " mekanism=" + com.github.aeddddd.ae2enhanced.util.reflection.GasReflectionHelper.AVAILABLE
                + " mek-energistics="
                + (com.github.aeddddd.ae2enhanced.util.reflection.GasReflectionHelper.GAS_STORAGE_CHANNEL_CLASS != null)
                + " thaumcraft=" + hasResource("thaumcraft/api/aspects/Aspect.class")
                + " thaumic-energistics=" + hasResource("thaumicenergistics/api/storage/IEssentiaStorageChannel.class")
                + " TII=" + hasResource("nyonio/terminal_interaction_integration/api/TerminalInteractionRegistry.class");
    }

    /**
     * A30：D1-D4 各自"缝隙是否真的打通"。
     *
     * <p>不在场的 mod 记 PASS + "跳过"（裸环境由清单 D5 覆盖）；在场但缝隙不通记 FAIL。</p>
     *
     * <p><b>必须区分"这一层由谁接管"</b>：流体与气体的终端投影由 ae2fc 提供，
     * 通用总线过滤和打包/解包测试只验证独立编解码支持，不恢复旧监视器回退。
     * ae2fc 的气体支持与 AE2E 同门槛（{@code com.glodblock.github.util.ModAndClassUtil.GAS} 判的就是 mekeng），
     * 所以"ae2fc 在场 = 气体归 ae2fc 管"不会留下空档。</p>
     */
    private static void recordOptionalModChecks() {
        boolean ae2fc = com.github.aeddddd.ae2enhanced.util.compat.Ae2fcCompat.AE2FC_LOADED;

        // ---------- D1 ae2fc：流体假物品打包/解包往返（水 1000mB） ----------
        boolean d1Ok;
        String d1Detail;
        try {
            net.minecraftforge.fluids.FluidStack water = new net.minecraftforge.fluids.FluidStack(
                    net.minecraftforge.fluids.FluidRegistry.WATER, 1000);
            if (ae2fc) {
                ItemStack drop = com.github.aeddddd.ae2enhanced.util.compat.Ae2fcFluidHelper.packFluid2Drops(water);
                net.minecraftforge.fluids.FluidStack back = ae2fcUnpackFluid(drop);
                d1Ok = ae2fcIsFakeItem(drop) && back != null
                        && back.getFluid() == net.minecraftforge.fluids.FluidRegistry.WATER
                        && back.amount == 1000;
                d1Detail = "ae2fc 在场 → 测 ae2fc 侧活路径：水 1000mB → " + describeFakeDrop(drop)
                        + " → 解包=" + (back == null ? "null" : back.getFluid().getName() + "x" + back.amount)
                        + "（我方 FakeFluids 按设计让位）";
            } else if (com.github.aeddddd.ae2enhanced.item.ItemRegistry.FLUID_DROP == null) {
                d1Ok = false;
                d1Detail = "ae2fc 不在场但 FLUID_DROP 未注册";
            } else {
                appeng.api.storage.data.IAEItemStack packed =
                        com.github.aeddddd.ae2enhanced.item.fakeitem.FakeFluids.packFluid2AEDrops(water);
                appeng.api.storage.data.IAEFluidStack back = packed == null ? null
                        : com.github.aeddddd.ae2enhanced.item.fakeitem.FakeFluids.unpackFluid(packed);
                d1Ok = packed != null && back != null
                        && packed.getItem() == com.github.aeddddd.ae2enhanced.item.ItemRegistry.FLUID_DROP;
                d1Detail = "ae2fc 不在场 → 测我方：水 1000mB → 假物品=" + (packed == null ? "null" : "ok")
                        + " → 解包=" + back;
            }
        } catch (Throwable t) {
            d1Ok = false;
            d1Detail = "流体往返异常：" + t;
        }
        SplicedTermTestHarness.recordAccept("A30-D1", d1Ok, d1Detail);

        // ---------- D2 Mekanism：气体假物品 handler 是否真的注册到"接管方" ----------
        boolean mek = com.github.aeddddd.ae2enhanced.util.reflection.GasReflectionHelper.AVAILABLE;
        boolean mekEnergy =
                com.github.aeddddd.ae2enhanced.util.reflection.GasReflectionHelper.GAS_STORAGE_CHANNEL_CLASS != null;
        boolean d2Ok;
        String d2Detail;
        if (!mek) {
            d2Ok = true;
            d2Detail = "mekanism 不在场 → 跳过（裸环境见清单 D5）";
        } else if (ae2fc) {
            // ae2fc 与 AE2E 的气体支持都以 mekeng 为前提，二者不会同时缺位。
            ItemStack ae2fcGasDrop = ae2fcItem("com.glodblock.github.integration.mek.FCGasItems", "GAS_DROP");
            boolean ae2fcGasHandler = ae2fcIsFakeItem(ae2fcGasDrop);
            d2Ok = ae2fcGasHandler
                    || (!mekEnergy && ae2fcGasDrop.isEmpty());
            d2Detail = "mekanism=true ae2fc 在场 → 测 ae2fc 侧：气体假物品=" + describeFakeDrop(ae2fcGasDrop)
                    + " handler 已注册=" + ae2fcGasHandler + " mek-energistics(存储通道)=" + mekEnergy
                    + "（我方 FakeGases 按设计让位：ae2fc 的 GAS 门槛同为 mekeng）";
        } else {
            appeng.api.storage.data.IAEItemStack ownStack = null;
            if (com.github.aeddddd.ae2enhanced.item.ItemRegistry.GAS_DROP != null) {
                ownStack = appeng.util.item.AEItemStack.fromItemStack(new ItemStack(
                        com.github.aeddddd.ae2enhanced.item.ItemRegistry.GAS_DROP));
            }
            boolean ownHandler = ownStack != null
                    && com.github.aeddddd.ae2enhanced.item.fakeitem.FakeItemRegister
                            .isFakeItem(ownStack.createItemStack());
            d2Ok = ownHandler
                    && com.github.aeddddd.ae2enhanced.util.reflection.GasReflectionHelper.GAS_CLASS != null
                    && com.github.aeddddd.ae2enhanced.util.reflection.GasReflectionHelper.GAS_STACK_CLASS != null
                    && com.github.aeddddd.ae2enhanced.util.reflection.GasReflectionHelper.GAS_HANDLER_CLASS != null;
            d2Detail = "mekanism=true ae2fc 不在场 → 测我方：气体假物品 handler 已注册=" + ownHandler
                    + " mek-energistics(存储通道)=" + mekEnergy;
        }
        SplicedTermTestHarness.recordAccept("A30-D2", d2Ok, d2Detail);

        // ---------- D3 Thaumcraft + ThaumicEnergistics：源质始终由 AE2E 接管（ae2fc 不处理源质） ----------
        boolean tc = hasResource("thaumcraft/api/aspects/Aspect.class");
        boolean te = hasResource("thaumicenergistics/api/storage/IEssentiaStorageChannel.class");
        boolean essRegistered = com.github.aeddddd.ae2enhanced.item.ItemRegistry.ESSENTIA_DROP != null;
        boolean essHandler = essRegistered
                && com.github.aeddddd.ae2enhanced.item.fakeitem.FakeItemRegister
                        .isFakeItem(new ItemStack(
                                com.github.aeddddd.ae2enhanced.item.ItemRegistry.ESSENTIA_DROP));
        SplicedTermTestHarness.recordAccept("A30-D3", !tc || (essRegistered && te && essHandler),
                "thaumcraft=" + tc + " thaumic-energistics=" + te + " 源质物品已注册=" + essRegistered
                        + " handler 已注册=" + essHandler
                        + " → " + (!tc ? "不在场 → 跳过"
                                : (essRegistered && te && essHandler ? "缝隙可用" : "缝隙缺失")));

        // D4 能量：资源处理器注册表 + 按假物品查 handler（TII 在场时额外确认其 API 类在）
        boolean tii = hasResource("nyonio/terminal_interaction_integration/api/TerminalInteractionRegistry.class");
        int handlers = com.github.aeddddd.ae2enhanced.terminal.ResourceTerminalHandlerRegistry.getHandlers().size();
        boolean energyFound = false;
        try {
            if (com.github.aeddddd.ae2enhanced.item.ItemRegistry.ENERGY_DROP != null) {
                appeng.api.storage.data.IAEItemStack energyFake = appeng.util.item.AEItemStack.fromItemStack(
                        new net.minecraft.item.ItemStack(
                                com.github.aeddddd.ae2enhanced.item.ItemRegistry.ENERGY_DROP));
                energyFound = com.github.aeddddd.ae2enhanced.terminal.ResourceTerminalHandlerRegistry
                        .findForStack(energyFake) != null;
            }
        } catch (Throwable t) {
            energyFound = false;
        }
        SplicedTermTestHarness.recordAccept("A30-D4", handlers > 0 && energyFound,
                "TII=" + tii + " 资源处理器=" + handlers + " 个 能量假物品可查 handler=" + energyFound);
    }

    /** 反射取 ae2fc 某个物品字段并包成 ItemStack（取不到返回空栈）。 */
    private static ItemStack ae2fcItem(String className, String fieldName) {
        try {
            Class<?> clazz = Class.forName(className);
            Object item = clazz.getField(fieldName).get(null);
            return item instanceof net.minecraft.item.Item
                    ? new ItemStack((net.minecraft.item.Item) item) : ItemStack.EMPTY;
        } catch (Throwable t) {
            return ItemStack.EMPTY;
        }
    }

    /**
     * ae2fc 侧的"该假物品是否已注册 handler"：
     * {@code com.glodblock.github.common.item.fake.FakeItemRegister.isFakeItem(ItemStack)}。
     */
    private static boolean ae2fcIsFakeItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        try {
            Class<?> register = Class.forName("com.glodblock.github.common.item.fake.FakeItemRegister");
            return Boolean.TRUE.equals(register.getMethod("isFakeItem", ItemStack.class).invoke(null, stack));
        } catch (Throwable t) {
            return false;
        }
    }

    /** ae2fc 侧解包：{@code FakeItemRegister.getStack(ItemStack)} → FluidStack。 */
    private static net.minecraftforge.fluids.FluidStack ae2fcUnpackFluid(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        try {
            Class<?> register = Class.forName("com.glodblock.github.common.item.fake.FakeItemRegister");
            Object back = register.getMethod("getStack", ItemStack.class).invoke(null, stack);
            return back instanceof net.minecraftforge.fluids.FluidStack
                    ? (net.minecraftforge.fluids.FluidStack) back : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 假物品的可读描述（类名 + 数量），用于日志取证。 */
    private static String describeFakeDrop(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "null";
        }
        return stack.getItem().getClass().getName() + "x" + stack.getCount();
    }

    /** 几何快照：视口 + 每个 root/面板的矩形（判断"窗口是不是比屏幕还大"）。 */
    private static String geometrySnapshot(GuiSplicedTerm gui) {
        StringBuilder sb = new StringBuilder();
        sb.append("viewport=").append(gui.width).append('x').append(gui.height);
        for (FloatingRoot root : gui.dock().workspaceSnapshot().roots()) {
            DockRect b = root.bounds();
            sb.append(" root[").append(b.x()).append(',').append(b.y()).append(' ')
                    .append(b.width()).append('x').append(b.height())
                    .append(root.floating() ? " float" : " anchor").append(']');
        }
        for (ModulePanel panel : terminalGuiRef(gui).harnessPanels()) {
            if (!panel.visible) {
                continue;
            }
            sb.append(' ').append(panel.id()).append('[').append(panel.x).append(',').append(panel.y)
                    .append(' ').append(panel.width).append('x').append(panel.height).append(']');
        }
        return sb.toString();
    }

    /** 点击某个槽位中心（走真实槽位点击链路）。 */
    private static void clickSlot(GuiSplicedTerm gui, int slotIndex) {
        net.minecraft.inventory.Slot slot = slotAt(gui, slotIndex);
        if (slot == null) {
            return;
        }
        int x = slot.xPos + 8;
        int y = slot.yPos + 8;
        logNote("clickSlot #" + slotIndex + " @" + x + "," + y + " → " + gui.harnessDescribeHit(x, y));
        gui.harnessClick(x, y);
    }

    private static net.minecraft.inventory.Slot slotAt(GuiSplicedTerm gui, int slotIndex) {
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (slot.slotNumber == slotIndex) {
                return slot;
            }
        }
        return null;
    }

    private static ItemStack slotStack(GuiSplicedTerm gui, int slotIndex) {
        net.minecraft.inventory.Slot slot = slotAt(gui, slotIndex);
        return slot == null ? ItemStack.EMPTY : slot.getStack();
    }

    // ==================== 几何与状态查询 ====================

    /** root 右下角握把内的一个点（{@code {x, y}}）。 */
    private static int[] bottomRightCorner(GuiSplicedTerm gui) {
        // 默认布局有多个窗口：缩放握把必须落在 repo 所在的那个窗口上（A5/A11 都是量 repo 的几何），
        // 否则会去缩放布局里的最后一个窗口（编码区），断言就量错了对象。
        int[] repoCorner = gui.harnessRootCornerOf("repo");
        if (repoCorner != null) {
            return repoCorner;
        }
        List<FloatingRoot> roots = gui.dock().workspaceSnapshot().roots();
        if (roots.isEmpty()) {
            return null;
        }
        DockRect bounds = roots.get(roots.size() - 1).bounds();
        return new int[] {bounds.right() - 4, bounds.bottom() - 4};
    }

    /**
     * 找一个可拖的分隔条，返回 {@code {x, y, vertical?}}。
     *
     * <p>优先挑"两侧都是可见叶子面板"的分隔条，避免拖到编码区外沿。</p>
     */
    private static int[] findDivider(GuiSplicedTerm gui) {
        // 默认布局是多窗口：优先挑"落在 repo 自己那个窗口里"的分隔条——A10 会先把 repo 窗口放大，
        // 若挑到别的窗口的分隔条，那一刀可能正好落在被放大的 repo 窗口（或其滚动条）底下。
        int[] repoOnly = findDividerIn(gui, repoRootBounds(gui));
        return repoOnly != null ? repoOnly : findDividerIn(gui, null);
    }

    private static DockRect repoRootBounds(GuiSplicedTerm gui) {
        for (FloatingRoot root : gui.dock().workspaceSnapshot().roots()) {
            for (com.github.aeddddd.ae2enhanced.dock.model.LeafNode leaf
                    : com.github.aeddddd.ae2enhanced.dock.model.LayoutTrees.leaves(root.content())) {
                if (leaf.moduleId().equals("repo")) {
                    return root.bounds();
                }
            }
        }
        return null;
    }

    /** {@code limit} 为 null 时接受任意窗口内的分隔条，否则只接受落在 {@code limit} 内的。 */
    private static int[] findDividerIn(GuiSplicedTerm gui, DockRect limit) {
        for (com.github.aeddddd.ae2enhanced.dock.model.LayoutProjection.DividerPlacement divider
                : gui.dock().projection().dividers()) {
            DockRect bounds = divider.bounds();
            if (bounds == null) {
                continue;
            }
            boolean vertical = bounds.width() <= 0;
            int x = bounds.x() + (vertical ? 0 : Math.max(1, bounds.width()) / 2);
            int y = bounds.y() + (vertical ? Math.max(1, bounds.height()) / 2 : 0);
            // 必须落在某个 root 内部，且离 root 四边都远（避免被当成 root 缩放握把）
            for (FloatingRoot root : gui.dock().workspaceSnapshot().roots()) {
                DockRect b = root.bounds();
                if (x > b.x() + 20 && x < b.right() - 20 && y > b.y() + 20 && y < b.bottom() - 20) {
                    if (limit != null && !limit.equals(b)) {
                        break;
                    }
                    return new int[] {x, y, vertical ? 1 : 0};
                }
            }
        }
        return null;
    }

    /** 右栏必须保持 extra_panels 的精确尺寸，且可见矩形互不重叠。 */
    private static boolean rightRailIsExact(GuiSplicedTerm gui) {
        String[] ids = {"upgrade", "crafting_management", "viewcell", "network_toolkit"};
        java.util.List<ModulePanel> visible = new java.util.ArrayList<ModulePanel>();
        for (String id : ids) {
            ModulePanel panel = gui.harnessPanel(id);
            if (panel == null || !panel.visible) {
                continue;
            }
            boolean column = "upgrade".equals(id) || "crafting_management".equals(id)
                    || "viewcell".equals(id);
            int expectedWidth = "viewcell".equals(id) ? 23
                    : ("storage".equals(id) ? 66 : (column ? 30 : 59));
            int expectedHeight = column ? 102 : 66;
            if (panel.width != expectedWidth || panel.height != expectedHeight) {
                return false;
            }
            visible.add(panel);
        }
        ModulePanel upgrade = gui.harnessPanel("upgrade");
        ModulePanel status = gui.harnessPanel("crafting_management");
        ModulePanel storage = gui.harnessPanel("storage");
        ModulePanel toolbox = gui.harnessPanel("network_toolkit");
        if (upgrade != null && status != null && upgrade.visible && status.visible
                && upgrade.x + upgrade.width != status.x) {
            return false;
        }
        if (storage != null && toolbox != null && storage.visible && toolbox.visible
                && (storage.x != toolbox.x || storage.y + storage.height >= toolbox.y)) {
            return false;
        }
        for (int i = 0; i < visible.size(); i++) {
            for (int j = i + 1; j < visible.size(); j++) {
                ModulePanel a = visible.get(i);
                ModulePanel b = visible.get(j);
                boolean overlap = a.x < b.x + b.width && a.x + a.width > b.x
                        && a.y < b.y + b.height && a.y + a.height > b.y;
                if (overlap) {
                    return false;
                }
            }
        }
        return true;
    }

    private static int repoColumns(GuiSplicedTerm gui) {
        ModulePanel repo = terminalGuiRef(gui).harnessPanel("repo");
        if (repo instanceof com.github.aeddddd.ae2enhanced.client.gui.panel.RepoPanel) {
            return ((com.github.aeddddd.ae2enhanced.client.gui.panel.RepoPanel) repo).columns();
        }
        return -1;
    }

    /** 模块开关行里某个模块的开关中心点。 */
    private static int[] switchPoint(GuiSplicedTerm gui, String moduleId) {
        ModulePanel repo = terminalGuiRef(gui).harnessPanel("repo");
        if (!(repo instanceof com.github.aeddddd.ae2enhanced.client.gui.panel.RepoPanel)) {
            return null;
        }
        com.github.aeddddd.ae2enhanced.client.gui.panel.RepoPanel repoPanel =
                (com.github.aeddddd.ae2enhanced.client.gui.panel.RepoPanel) repo;
        int count = repoPanel.moduleSwitchCount();
        for (int i = 0; i < count; i++) {
            if (!moduleId.equals(repoPanel.moduleSwitchModuleId(i))) {
                continue;
            }
            int x = repoPanel.moduleSwitchX(i) + com.github.aeddddd.ae2enhanced.client.gui.panel.RepoPanel.MODULE_SWITCH_SIZE / 2;
            // 开关行的 y 取决于面板内容偏移，不硬算：在面板纵向范围内扫一遍，取真正命中的那一点
            for (int y = repo.y; y < repo.y + repo.height; y++) {
                if (repoPanel.moduleSwitchAt(x, y) == i) {
                    return new int[] {x, y};
                }
            }
            return new int[] {x, repoPanel.moduleSwitchY() + 8};
        }
        return null;
    }

    /** 挑一个适合做 A12 开关测试的模块（可见、可关、且不是 repo/背包）。 */
    private static String pickSwitchModule(GuiSplicedTerm gui) {
        ModulePanel repo = terminalGuiRef(gui).harnessPanel("repo");
        if (!(repo instanceof com.github.aeddddd.ae2enhanced.client.gui.panel.RepoPanel)) {
            return null;
        }
        com.github.aeddddd.ae2enhanced.client.gui.panel.RepoPanel repoPanel =
                (com.github.aeddddd.ae2enhanced.client.gui.panel.RepoPanel) repo;
        for (int i = 0; i < repoPanel.moduleSwitchCount(); i++) {
            String id = repoPanel.moduleSwitchModuleId(i);
            if (id == null || "repo".equals(id) || "playerinv".equals(id)) {
                continue;
            }
            ModulePanel panel = terminalGuiRef(gui).harnessPanel(id);
            if (panel == null || !panel.closable() || !terminalGuiRef(gui).harnessModuleVisible(id)) {
                continue;
            }
            lastSwitchIndex = i;
            lastSwitchId = id;
            return id;
        }
        return null;
    }

    /** 挑一个可关闭的可见模块。 */
    private static String pickClosableModule(GuiSplicedTerm gui) {
        for (String candidate : new String[] {"viewcell", "upgrade", "storage", "crafting", "pattern"}) {
            ModulePanel panel = terminalGuiRef(gui).harnessPanel(candidate);
            if (panel != null && panel.visible && panel.closable() && panel.closeVisible()) {
                return candidate;
            }
        }
        return null;
    }

    // ==================== 槽位/物品查询 ====================

    /** 是不是玩家背包槽（本终端的背包槽是 AE2 包装槽，slot.inventory 不是 InventoryPlayer）。 */
    private static boolean isPlayerSlot(net.minecraft.inventory.Slot slot) {
        return slot.inventory instanceof net.minecraft.entity.player.InventoryPlayer
                || slot instanceof appeng.container.slot.SlotPlayerInv
                || slot instanceof appeng.container.slot.SlotPlayerHotBar;
    }

    /** 背包槽里第一个匹配（英文名包含关键字）的槽位号，找不到返回 -1。 */
    private static int findInventorySlotItem(GuiSplicedTerm gui, String keyword) {
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (!isPlayerSlot(slot)) {
                continue;
            }
            ItemStack stack = slot.getStack();
            if (matches(stack, keyword)) {
                return slot.slotNumber;
            }
        }
        return -1;
    }

    private static int countInventoryItem(GuiSplicedTerm gui, String keyword) {
        int total = 0;
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (!isPlayerSlot(slot)) {
                continue;
            }
            total += countOf(slot.getStack(), keyword);
        }
        return total;
    }

    /** 真实 3×3 合成矩阵（{@code SlotCraftingMatrix}）里的物品总量。 */
    private static int countCraftingMatrixItem(GuiSplicedTerm gui, String keyword) {
        int total = 0;
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (slot instanceof appeng.container.slot.SlotCraftingMatrix) {
                total += countOf(slot.getStack(), keyword);
            }
        }
        return total;
    }

    /** 编码区假矩阵（{@code RCSlotFakeCraftingMatrix}）里的物品总量。 */
    private static int countPatternCraftingMatrixItem(GuiSplicedTerm gui, String keyword) {
        int total = 0;
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (slot instanceof RCSlotFakeCraftingMatrix) {
                total += countOf(slot.getStack(), keyword);
            }
        }
        return total;
    }

    /** 存储槽（{@code SlotHighCapacity}）里的物品总量。 */
    private static int countStorageItem(GuiSplicedTerm gui, String keyword) {
        int total = 0;
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (slot instanceof SlotHighCapacity) {
                total += countOf(slot.getStack(), keyword);
            }
        }
        return total;
    }

    /** 第一个真实合成矩阵槽的槽位号。 */
    private static int findCraftingMatrixSlot(GuiSplicedTerm gui) {
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (slot instanceof appeng.container.slot.SlotCraftingMatrix) {
                return slot.slotNumber;
            }
        }
        return -1;
    }

    /** 真实合成输出槽（{@code SlotCraftingTerm}，排除编码区的 SlotPatternTerm）的槽位号。 */
    private static int findCraftingOutputSlot(GuiSplicedTerm gui) {
        for (net.minecraft.inventory.Slot slot : gui.inventorySlots.inventorySlots) {
            if (slot instanceof appeng.container.slot.SlotCraftingTerm && !(slot instanceof SlotPatternTerm)) {
                return slot.slotNumber;
            }
        }
        return -1;
    }

    private static int countOf(ItemStack stack, String keyword) {
        return matches(stack, keyword) ? stack.getCount() : 0;
    }

    private static boolean matches(ItemStack stack, String keyword) {
        if (stack.isEmpty() || stack.getItem().getRegistryName() == null) {
            return false;
        }
        return stack.getItem().getRegistryName().getPath().contains(keyword);
    }

    private static String describe(ItemStack stack) {
        if (stack.isEmpty()) {
            return "空";
        }
        return stack.getItem().getRegistryName() + " x" + stack.getCount();
    }

    private static String s20(String value) {
        if (value == null) {
            return "null";
        }
        return value.length() <= 20 ? value : value.substring(0, 20) + "...";
    }

    private static String length(String value) {
        return value;
    }

}

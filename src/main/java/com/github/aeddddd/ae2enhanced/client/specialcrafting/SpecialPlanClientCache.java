package com.github.aeddddd.ae2enhanced.client.specialcrafting;

import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanExactInfo;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanInfo;
import com.github.aeddddd.ae2enhanced.specialcrafting.packet.PacketSpecialPlanExact;
import com.github.aeddddd.ae2enhanced.network.packet.PacketCraftPlanTotals;
import com.github.aeddddd.ae2enhanced.specialcrafting.packet.SpecialPlanExactAssembler;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;

import javax.annotation.Nullable;
import java.lang.ref.WeakReference;
import java.util.Objects;

/**
 * 客户端特殊计划显示信息缓存.
 *
 * <p>48 号包继续提供结构/调用次数的 long 投影；78 号附加包按当前合成确认窗口的
 * windowId 缓存精确数量。旧窗口或旧计划的分片不会覆盖当前窗口。</p>
 */
public final class SpecialPlanClientCache {

    private static SpecialPlanInfo info = SpecialPlanInfo.EMPTY;
    private static final SpecialPlanExactAssembler ASSEMBLER = new SpecialPlanExactAssembler();
    @Nullable
    private static SpecialPlanExactInfo exact;
    private static PacketCraftPlanTotals totals;
    private static long planId;
    private static long retiredThrough;
    private static int planWindow = -1;

    private static int activeWindowId = -1;
    @Nullable
    private static IAEItemStack activeOutput;
    @Nullable
    private static IAEItemStack pendingOutput;
    @Nullable
    private static SpecialPlanInfo pendingInfo;
    private static WeakReference<Object> activeScreen = new WeakReference<>(null);

    private SpecialPlanClientCache() {
    }

    private static void resetExact() {
        exact = null;
        totals = null;
        retiredThrough = Math.max(retiredThrough, planId);
        planId = 0;
        planWindow = -1;
        ASSEMBLER.reset();
    }

    // 只暂存一个提前到达的计划，分片与汇总共享编号，独立解码。
    private static boolean selectPlan(int window, long id) {
        if (window <= 0 || (activeWindowId > 0 && window != activeWindowId)
                || id <= retiredThrough || id < planId) return false;
        if (id == planId) return planWindow == window;
        resetExact();
        planId = id;
        planWindow = window;
        return true;
    }

    /**
     * 确认窗口初始化/重建时绑定窗口。
     *
     * <p>windowId 会在 1..100 之间复用，不能单独当会话令牌；同时比较 GUI 实例，
     * 新窗口清空旧缓存，同一窗口的尺寸重建保留已收到的计划。</p>
     */
    public static void beginWindow(Object screen, int windowId, @Nullable IAEItemStack output) {
        Object current = activeScreen.get();
        if (screen != current || windowId != activeWindowId) {
            // 48 号计划包可先于 OpenContainer 到达；保留最新的结构信息，
            // 只丢弃窗口绑定的精确分片，避免丢包或把旧 Huge 列表带入新窗口。
            // initGui 时 windowId 可能还是 0，等真实容器编号就绪再匹配。
            if (activeWindowId > 0 || (windowId > 0 && windowId != planWindow)) resetExact();
            activeScreen = new WeakReference<>(screen);
            activeWindowId = windowId;
            activeOutput = null;
            info = SpecialPlanInfo.EMPTY;
        }
        bindOutput(output);
    }

    /** 兼容未能读取服务端 result 的确认窗口测试/旧入口。 */
    public static void beginWindow(Object screen, int windowId) {
        beginWindow(screen, windowId, null);
    }

    private static void bindOutput(@Nullable IAEItemStack output) {
        IAEItemStack next = canonical(output);
        if (Objects.equals(next, activeOutput)) return;
        if (activeOutput != null) resetExact();
        activeOutput = next;
        info = pendingInfo != null && Objects.equals(pendingOutput, next) ? pendingInfo : SpecialPlanInfo.EMPTY;
        pendingOutput = null;
        pendingInfo = null;
    }

    /** 48 号包可早于 OpenContainer 到达；按根输出暂存，只能覆盖同一确认订单。 */
    public static void update(@Nullable IAEItemStack output, SpecialPlanInfo newInfo) {
        IAEItemStack key = canonical(output);
        SpecialPlanInfo value = newInfo == null ? SpecialPlanInfo.EMPTY : newInfo;
        if (activeWindowId >= 0 && Minecraft.getMinecraft().currentScreen == activeScreen.get()
                && Objects.equals(activeOutput, key)) {
            info = value;
        } else {
            pendingOutput = key;
            pendingInfo = value;
        }
    }

    @Nullable
    private static IAEItemStack canonical(@Nullable IAEItemStack stack) {
        if (stack == null) return null;
        IAEItemStack copy = stack.copy();
        copy.reset();
        return copy;
    }

    /** 接收一个精确计划分片；仅在当前窗口组装完成时替换缓存。 */
    public static void acceptExact(PacketSpecialPlanExact packet) {
        if (packet == null || (packet.getPlanId() != planId && packet.getChunkIndex() != 0)
                || !selectPlan(packet.getWindowId(), packet.getPlanId())) {
            return;
        }
        SpecialPlanExactInfo assembled = ASSEMBLER.accept(packet.getWindowId(), packet.getPlanId(),
                packet.getChunkIndex(), packet.getChunkCount(), packet.getPayload());
        if (assembled != null) {
            exact = assembled.requiresTransfer() ? assembled : null;
        }
    }

    public static void acceptTotals(PacketCraftPlanTotals packet) {
        if (selectPlan(packet.windowId(), packet.planId())) {
            totals = packet;
        }
    }

    @Nullable
    public static PacketCraftPlanTotals totals() {
        return activeWindowId == planWindow ? totals : null;
    }

    public static void clear() {
        closeWindow();
        retiredThrough = 0;
    }

    public static void closeWindow() {
        info = SpecialPlanInfo.EMPTY;
        resetExact();
        activeWindowId = -1;
        activeScreen.clear();
        activeOutput = null;
        pendingOutput = null;
        pendingInfo = null;
    }

    /** 当前缓存计划的未解出单元数(无缓存/无未解为 0). */
    @Nullable
    public static SpecialPlanInfo infoFor(ItemStack stack) {
        if (stack.isEmpty()) {
            return null;
        }
        IAEItemStack ae = AEItemStack.fromItemStack(stack);
        if (ae == null) {
            return null;
        }
        return info.entryFor(ae) != null || info.callCountOf(ae) > 0 ? info : null;
    }

    @Nullable
    public static SpecialPlanExactInfo exactInfo() {
        return activeWindowId == planWindow ? exact : null;
    }

    @Nullable
    public static HugeCount exactAmount(IAEItemStack key, SpecialPlanExactInfo.Kind kind) {
        return exactInfo() == null ? null : exact.amountFor(key, kind);
    }
}

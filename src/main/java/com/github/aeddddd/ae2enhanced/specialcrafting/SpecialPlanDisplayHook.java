package com.github.aeddddd.ae2enhanced.specialcrafting;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.data.IAEItemStack;
import appeng.crafting.CraftingJob;
import appeng.crafting.CraftingTreeNode;
import appeng.crafting.CraftingTreeProcess;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.specialcrafting.packet.PacketSpecialPlanInfo;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 普通计划的调用次数显示钩子.
 * <p>由 MixinCraftingJob 在原生 {@code CraftingJob.run()} 返回时调用:
 * 遍历合成树统计各主产出键的样板调用次数,向发起玩家发送显示包.
 * 特殊计划的完整信息由 {@link ImCraftingJob} 自行发送(含结构标注).</p>
 */
public final class SpecialPlanDisplayHook {

    private static final AtomicLong PLAN_IDS = new AtomicLong();

    private SpecialPlanDisplayHook() {
    }

    /** 精确计划附加包的唯一计划号；由确认窗口发送时取用。 */
    public static long nextPlanId() {
        return PLAN_IDS.incrementAndGet();
    }

    /**
     * 计算完成后发送显示信息（仅玩家发起的请求）.
     * <p>48 号包保持既有行为与 wire format；超 long 计划的 78 号精确附加包
     * 由 {@code MixinContainerCraftConfirm} 在绑定 result 后按窗口发送。</p>
     */
    public static void sendPlanInfo(CraftingJob job) {
        try {
            IActionSource src = Ae2CraftingReflect.getActionSrc(job);
            if (src == null || !src.player().isPresent()) {
                return;
            }
            EntityPlayer player = src.player().get();
            if (!(player instanceof EntityPlayerMP)) {
                return;
            }
            SpecialPlanInfo info = SpecialPlanInfo.compute(job);
            AE2Enhanced.network.sendTo(new PacketSpecialPlanInfo(job.getOutput(), info), (EntityPlayerMP) player);
        } catch (Throwable t) {
            AE2Enhanced.LOGGER.debug("[特殊配方] 计划显示钩子异常: {}", t.toString());
        }
    }

    /**
     * 原生 job 计算完成后发送调用次数表（仅玩家发起的请求）.
     *
     * @deprecated 由 {@link #sendPlanInfo} 取代(统一全计划覆盖 + 缓存清空).
     */
    @Deprecated
    public static void sendCallCounts(CraftingJob job) {
        sendPlanInfo(job);
    }

    /**
     * 从 job 的合成树统计各主产出键的样板调用次数（普通计划显示用,测试可直接断言）.
     */
    public static Map<IAEItemStack, Long> computeCallCountsForTest(CraftingJob job) {
        Map<IAEItemStack, Long> callCounts = new LinkedHashMap<>();
        collectCallCounts(job.getTree(), callCounts);
        return callCounts;
    }

    private static void collectCallCounts(CraftingTreeNode node, Map<IAEItemStack, Long> callCounts) {
        if (node == null) {
            return;
        }
        for (CraftingTreeProcess pro : Ae2CraftingReflect.sortedNodeProcesses(node)) {
            long crafts = Ae2CraftingReflect.getProcessCrafts(pro);
            if (crafts > 0) {
                ICraftingPatternDetails details = Ae2CraftingReflect.getProcessDetails(pro);
                IAEItemStack primary = details.getPrimaryOutput();
                if (primary != null) {
                    IAEItemStack key = RecursiveCraftingHelper.canon(primary);
                    callCounts.merge(key, crafts, Long::sum);
                }
            }
            for (CraftingTreeNode child : Ae2CraftingReflect.sortedProcessNodes(pro)) {
                collectCallCounts(child, callCounts);
            }
        }
    }
}

package com.github.aeddddd.ae2enhanced.craftingapi;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;

/**
 * 已解决计划的中性 Huge 视图；specialcrafting 提供实现，crafting 执行链只读取本接口。
 *
 * <p>数量为 {@link BigInteger} 以避免在两个叶子包之间引入 storage 依赖；执行侧立即转换为
 * 自己的 {@code HugeCount}。{@link Step#inputSlots()} 已按样板槽位完成替代变体选择，
 * 执行侧不得重新推断。</p>
 */
public interface HugeCpuPlan {

    IAEItemStack rootOutput();

    /** 整单预提需求；必须与计划初始提取一致。 */
    Map<IAEItemStack, BigInteger> initialExtractions();

    /** 发射义务；这些输入不由有限库存预提，执行时按实际推送逐次核销。 */
    Map<IAEItemStack, BigInteger> emissionObligations();

    /** 调度见证顺序的执行批次；空列表表示不可执行。 */
    List<Step> steps();

    /**
     * 计划是否可提交：状态为 OPTIMAL/FEASIBLE、有完整见证且缺料为空。
     * 恢复视图或近似缺料计划必须返回 false。
     */
    boolean materializable();

    /** 计划缺料；可提交计划必须为空。 */
    Map<IAEItemStack, BigInteger> missing();

    interface Step {

        ICraftingPatternDetails pattern();

        BigInteger count();

        /** 单次执行合并后的净输入。 */
        Map<IAEItemStack, Long> perCraftInputs();

        /** 与 {@code pattern.getInputs()} 等长的槽位选择；null 表示无法还原。 */
        List<IAEItemStack> inputSlots();

        /** 单次执行合并后的配方返还物；Huge 作业据此登记回收义务。 */
        default Map<IAEItemStack, Long> perCraftReturns() {
            return java.util.Collections.emptyMap();
        }
    }
}

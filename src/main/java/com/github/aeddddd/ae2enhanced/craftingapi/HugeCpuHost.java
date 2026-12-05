package com.github.aeddddd.ae2enhanced.craftingapi;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.data.IAEItemStack;
import net.minecraft.inventory.InventoryCrafting;

import javax.annotation.Nonnull;
import java.math.BigInteger;

/**
 * Huge CPU 执行所需的宿主能力；由 CPU 桥接层实现，执行服务不直接触碰网格或介质。
 */
public interface HugeCpuHost {

    IActionSource actionSource();

    /** 当前 tick 可用的操作预算；至少为 1。 */
    int operationBudget();

    IEnergyGrid energy();

    /**
     * 选择一个非忙介质推送样板；返回 false 表示本次无法推送（介质忙、无介质或拒绝），
     * 调用方必须回滚已扣输入。
     */
    boolean push(ICraftingPatternDetails details, InventoryCrafting table);

    default boolean canPush(ICraftingPatternDetails details) {
        return true;
    }

    default boolean hasHugeJob() {
        return false;
    }

    default IAEItemStack injectHuge(IAEItemStack input, appeng.api.config.Actionable type) {
        return input;
    }

    /** 返回 true 仅表示集群不再持有未交付或未另行持久化的库存；隔离数据必须返回 false。 */
    default boolean drainHugeRecovery(appeng.api.storage.IMEMonitor<IAEItemStack> network, IActionSource source,
            java.util.function.Predicate<net.minecraft.item.ItemStack> drop) {
        return true;
    }

    void markCpuDirty();

    /**
     * 交付一块根产物（单块不超过 Integer.MAX_VALUE，避免下游 int 截断）；返回链接与网络都不接受的余量。
     * 实现方不得在部分交付时完成 CPU 收尾。
     */
    @Nonnull
    BigInteger deliverFinal(IAEItemStack delivered);

    /** 退回非根余量；实现方必须把无法注入网络的部分持久保留。 */
    void retainHuge(IAEItemStack template, BigInteger amount);

    /** 根产物全部交付且余量已处理后的 CPU 收尾。 */
    void completeHuge();

    /** 作业无法继续时显式失败；实现方必须保留已回收库存的退款去向。 */
    void rejectHuge(String reason);
}

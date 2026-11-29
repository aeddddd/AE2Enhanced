package com.github.aeddddd.ae2enhanced.craftingapi;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.data.IAEItemStack;
import net.minecraft.inventory.InventoryCrafting;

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

    void markCpuDirty();

    /** 作业完成后交付根产物；实现方负责链接/网络注入与 CPU 完成收尾。 */
    void deliverFinal(IAEItemStack delivered);

    /** 作业无法继续时显式失败；实现方必须保留已回收库存的退款去向。 */
    void rejectHuge(String reason);
}

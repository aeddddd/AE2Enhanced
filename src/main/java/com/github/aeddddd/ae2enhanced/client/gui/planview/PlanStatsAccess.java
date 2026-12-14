package com.github.aeddddd.ae2enhanced.client.gui.planview;

import appeng.api.storage.data.IAEItemStack;

import javax.annotation.Nullable;

/** 计划统计面板从 ContainerCraftConfirm 读取的服务端同步值。 */
public interface PlanStatsAccess {
    int ae2e$patternCountValue();

    String ae2e$targetNameValue();

    default int ae2e$unresolvedUnitsValue() {
        return 0;
    }

    @Nullable
    default IAEItemStack ae2e$targetStackValue() {
        return null;
    }
}

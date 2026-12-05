package com.github.aeddddd.ae2enhanced.client.gui.planview;

/** 计划统计面板从 ContainerCraftConfirm 读取的服务端同步值。 */
public interface PlanStatsAccess {
    int ae2e$patternCountValue();

    String ae2e$targetNameValue();

    default boolean ae2e$hugeSubmissionValue() {
        return false;
    }

    default int ae2e$unresolvedUnitsValue() {
        return 0;
    }
}

package com.github.aeddddd.ae2enhanced.client;

import com.github.aeddddd.ae2enhanced.dimension.FloorDefinition;
import com.github.aeddddd.ae2enhanced.dimension.PersonalDimFloorLayout;
import com.github.aeddddd.ae2enhanced.dimension.PersonalDimensionRules;
import com.github.aeddddd.ae2enhanced.dimension.PrivateDimensionInfo;
import com.github.aeddddd.ae2enhanced.dimension.PrivateDimensionTeamInfo;

/**
 * 客户端缓存的个人维度规则。
 *
 * 个人维度配置 GUI 在客户端打开时无法读取服务端 WorldSavedData，因此通过
 * {@link com.github.aeddddd.ae2enhanced.network.packet.PacketPersonalDimensionRulesSync}
 * 同步后缓存在此处。
 */
public final class ClientPersonalDimensionRules {

    private static PersonalDimensionRules cachedRules;
    private static PrivateDimensionInfo cachedInfo =
            PrivateDimensionInfo.empty();
    private static FloorDefinition cachedFloor =
            new FloorDefinition();
    private static int repaintPending = -1;
    private static PrivateDimensionTeamInfo cachedTeamInfo =
            PrivateDimensionTeamInfo.empty();
    private static PersonalDimFloorLayout cachedLayout =
            new PersonalDimFloorLayout();

    private ClientPersonalDimensionRules() {}

    /**
     * 获取当前缓存的规则；若尚未同步则返回默认值。
     */
    public static PersonalDimensionRules get() {
        if (cachedRules == null) {
            cachedRules = new PersonalDimensionRules();
        }
        return cachedRules;
    }

    public static void update(PersonalDimensionRules rules) {
        cachedRules = rules != null ? rules.copy() : new PersonalDimensionRules();
    }

    public static void reset() {
        update(null);
        cachedInfo = PrivateDimensionInfo.empty();
        cachedFloor = new FloorDefinition();
        repaintPending = -1;
        cachedTeamInfo = PrivateDimensionTeamInfo.empty();
        cachedLayout = new PersonalDimFloorLayout();
    }

    public static PrivateDimensionInfo info() {
        return cachedInfo;
    }

    public static void updateInfo(PrivateDimensionInfo info) {
        cachedInfo = info != null ? info : PrivateDimensionInfo.empty();
    }

    public static FloorDefinition floor() {
        return cachedFloor.copy();
    }

    public static int repaintPending() {
        return repaintPending;
    }

    public static PrivateDimensionTeamInfo teamInfo() {
        return cachedTeamInfo;
    }

    public static void updateTeamInfo(PrivateDimensionTeamInfo info) {
        cachedTeamInfo = info != null ? info : PrivateDimensionTeamInfo.empty();
    }

    public static PersonalDimFloorLayout layout() {
        return cachedLayout.copy();
    }

    public static void updateLayout(PersonalDimFloorLayout layout) {
        cachedLayout = layout == null ? new PersonalDimFloorLayout()
                : layout.copy();
    }

    public static void updateFloor(FloorDefinition floor, int pending) {
        cachedFloor = floor != null ? floor.copy() : new FloorDefinition();
        repaintPending = pending;
    }
}

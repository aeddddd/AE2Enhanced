package com.github.aeddddd.ae2enhanced.dimension;

/** 管理器附加快照；不改变既有 PrivateDimensionInfo 的线上格式。 */
public final class PrivateDimensionTeamInfo {
    public final String displayName;
    public final int memberCount;
    public final boolean teamAvailable;
    public final boolean layoutApplies;

    public PrivateDimensionTeamInfo(String displayName, int memberCount, boolean teamAvailable,
            boolean layoutApplies) {
        this.displayName = displayName;
        this.memberCount = memberCount;
        this.teamAvailable = teamAvailable;
        this.layoutApplies = layoutApplies;
    }

    public static PrivateDimensionTeamInfo empty() {
        return new PrivateDimensionTeamInfo("", 0, false, true);
    }
}

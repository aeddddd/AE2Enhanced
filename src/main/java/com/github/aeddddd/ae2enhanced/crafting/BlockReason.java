package com.github.aeddddd.ae2enhanced.crafting;

import javax.annotation.Nullable;

/** 执行层实际观测到的阻塞原因，不由 GUI 根据数量猜测。 */
public final class BlockReason {
    public final Code code;
    public final long sinceTick;
    public final long statusRevision;
    public final int blockedTaskCount;
    @Nullable
    public final String mediumId;
    public final long remainingTicks;
    public BlockReason(Code code, long sinceTick, long statusRevision, int blockedTaskCount,
            @Nullable String mediumId, long remainingTicks) {
        this.code = code;
        this.sinceTick = sinceTick;
        this.statusRevision = statusRevision;
        this.blockedTaskCount = blockedTaskCount;
        this.mediumId = mediumId;
        this.remainingTicks = remainingTicks;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof BlockReason)) return false;
        BlockReason that = (BlockReason) other;
        return code == that.code && sinceTick == that.sinceTick && statusRevision == that.statusRevision
                && blockedTaskCount == that.blockedTaskCount && remainingTicks == that.remainingTicks
                && java.util.Objects.equals(mediumId, that.mediumId);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(code, sinceTick, statusRevision, blockedTaskCount, mediumId, remainingTicks);
    }

    public enum Code {
        WAITING_STOCK,
        WAITING_RETURN,
        TARGET_REJECT,
        TARGET_BUSY,
        PUSH_COOLDOWN,
        NO_MEDIUM,
        ENERGY_SHORT,
        QUOTA_WAIT,
        CPU_PAUSED,
        PLAN_UNRESOLVED,
        CAPACITY_LIMIT,
        UNKNOWN
    }
}

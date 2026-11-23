package com.github.aeddddd.ae2enhanced.crafting;

import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

import javax.annotation.Nullable;
import java.util.Objects;

/** 原生计划、CPU 和终端共享的不可变资源状态。 */
public final class CraftingResourceStatus {
    public final ResourceKey key;
    public final HugeCount available;
    public final boolean infinite;
    public final HugeCount cpuStored;
    public final HugeCount active;
    public final HugeCount planned;
    public final HugeCount pendingDispatch;
    public final HugeCount missing;
    @Nullable
    public final BlockReason blockReason;
    public final long statusRevision;

    public CraftingResourceStatus(ResourceKey key, HugeCount available, boolean infinite, HugeCount cpuStored,
            HugeCount active, HugeCount planned, HugeCount pendingDispatch, HugeCount missing,
            @Nullable BlockReason blockReason, long statusRevision) {
        this.key = Objects.requireNonNull(key, "key");
        this.available = nonNull(available);
        this.infinite = infinite;
        this.cpuStored = nonNull(cpuStored);
        this.active = nonNull(active);
        this.planned = nonNull(planned);
        this.pendingDispatch = nonNull(pendingDispatch);
        this.missing = nonNull(missing);
        this.blockReason = blockReason;
        this.statusRevision = statusRevision;
    }

    private static HugeCount nonNull(HugeCount value) {
        return value == null ? HugeCount.ZERO : value;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof CraftingResourceStatus)) return false;
        CraftingResourceStatus that = (CraftingResourceStatus) other;
        return statusRevision == that.statusRevision && infinite == that.infinite && key.equals(that.key)
                && available.equals(that.available) && cpuStored.equals(that.cpuStored)
                && active.equals(that.active) && planned.equals(that.planned)
                && pendingDispatch.equals(that.pendingDispatch) && missing.equals(that.missing)
                && Objects.equals(blockReason, that.blockReason);
    }

    @Override
    public int hashCode() {
        return Objects.hash(key, available, infinite, cpuStored, active, planned, pendingDispatch, missing,
                blockReason, statusRevision);
    }
}

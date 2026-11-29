package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.networking.crafting.ICraftingMedium;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;

import javax.annotation.Nullable;
import java.util.*;

/** 每个 CPU 一份的计划义务和实际阻塞事件，不是另一份执行计数。 */
public final class CraftingResourceTracker {
    private final Map<ResourceKey, Map<ICraftingPatternDetails, BlockReason>> blocked = new TreeMap<>();
    private Map<ResourceKey, HugeCount> planned = Collections.emptyMap();
    private long revision;

    public void capturePlan(Iterable<IAEItemStack> resources) {
        Map<ResourceKey, HugeCount> totals = new TreeMap<>();
        for (IAEItemStack stack : resources) {
            ResourceKey key = ResourceKey.from(stack);
            if (key == null || stack.getStackSize() <= 0L) continue;
            HugeCount amount = HugeCount.of(stack.getStackSize());
            totals.merge(key, amount, HugeCount::add);
        }
        planned = Collections.unmodifiableMap(new LinkedHashMap<>(totals));
        blocked.clear();
        revision++;
    }

    public HugeCount planned(ResourceKey key) {
        return planned.getOrDefault(key, HugeCount.ZERO);
    }

    public long revision() {
        return revision;
    }

    public void record(BlockReason.Code code, ICraftingPatternDetails details, long tick,
            @Nullable ICraftingMedium medium, long remainingTicks) {
        if (details == null) return;
        boolean changed = false;
        IAEItemStack[] outputs = details.getCondensedOutputs();
        if (outputs == null) return;
        for (IAEItemStack output : outputs) {
            ResourceKey key = ResourceKey.from(output);
            if (key == null) continue;
            Map<ICraftingPatternDetails, BlockReason> tasks = blocked.computeIfAbsent(key,
                    ignored -> new IdentityHashMap<>());
            BlockReason previous = tasks.get(details);
            long since = previous != null && previous.code == code ? previous.sinceTick : tick;
            String mediumId = medium == null ? null : medium.getClass().getName();
            if (previous != null && previous.code == code && previous.remainingTicks == remainingTicks
                    && java.util.Objects.equals(previous.mediumId, mediumId)) continue;
            tasks.put(details, new BlockReason(code, since, revision, 1, mediumId, remainingTicks));
            changed = true;
        }
        if (changed) revision++;
    }

    /** 不绑定具体样板的状态原因（如计划未解出），与样板级原因一起参与排序。 */
    public void recordKey(BlockReason.Code code, ResourceKey key, long tick,
            @Nullable ICraftingMedium medium, long remainingTicks) {
        if (key == null) return;
        Map<ICraftingPatternDetails, BlockReason> tasks = blocked.computeIfAbsent(key,
                ignored -> new IdentityHashMap<>());
        BlockReason previous = tasks.get(null);
        long since = previous != null && previous.code == code ? previous.sinceTick : tick;
        String mediumId = medium == null ? null : medium.getClass().getName();
        if (previous != null && previous.code == code && previous.remainingTicks == remainingTicks
                && java.util.Objects.equals(previous.mediumId, mediumId)) return;
        tasks.put(null, new BlockReason(code, since, revision, 1, mediumId, remainingTicks));
        revision++;
    }

    @Nullable
    public BlockReason reason(ResourceKey key, long tick) {
        List<BlockReason> reasons = new ArrayList<>(blocked.getOrDefault(key, Collections.emptyMap()).values());
        if (reasons.isEmpty()) return null;
        reasons.sort((a, b) -> {
            int byCode = Integer.compare(a.code.ordinal(), b.code.ordinal());
            if (byCode != 0) return byCode;
            int byTick = Long.compare(a.sinceTick, b.sinceTick);
            if (byTick != 0) return byTick;
            return a.mediumId == null ? -1 : b.mediumId == null ? 1 : a.mediumId.compareTo(b.mediumId);
        });
        BlockReason first = reasons.get(0);
        long remaining = first.code == BlockReason.Code.PUSH_COOLDOWN
                ? Math.max(0L, first.remainingTicks - (tick - first.sinceTick)) : first.remainingTicks;
        return new BlockReason(first.code, first.sinceTick, revision, reasons.size(), first.mediumId, remaining);
    }

    public void clear(ICraftingPatternDetails details, BlockReason.Code... codes) {
        boolean changed = false;
        for (Map<ICraftingPatternDetails, BlockReason> tasks : blocked.values()) {
            BlockReason previous = tasks.get(details);
            if (previous == null) continue;
            if (codes.length == 0) {
                changed |= tasks.remove(details) != null;
            } else {
                for (BlockReason.Code code : codes) {
                    if (previous.code == code) {
                        changed |= tasks.remove(details) != null;
                        break;
                    }
                }
            }
        }
        if (changed) revision++;
    }

    public void clear() {
        planned = Collections.emptyMap();
        blocked.clear();
        revision++;
    }
}

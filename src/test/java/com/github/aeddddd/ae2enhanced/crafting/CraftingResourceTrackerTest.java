package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CraftingResourceTrackerTest {
    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void capturedPlanUsesHugeCountAndPreservesReasonUntilResolution() {
        IAEItemStack output = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        output.setStackSize(Long.MAX_VALUE);
        ICraftingPatternDetails details = mock(ICraftingPatternDetails.class);
        when(details.getCondensedOutputs()).thenReturn(new IAEItemStack[]{output});
        CraftingResourceTracker tracker = new CraftingResourceTracker();
        tracker.capturePlan(Arrays.asList(output, output));
        ResourceKey key = ResourceKey.from(output);
        assertThat(tracker.planned(key)).isEqualTo(HugeCount.of(Long.MAX_VALUE).multiply(2));

        long initialRevision = tracker.revision();
        tracker.record(BlockReason.Code.PUSH_COOLDOWN, details, 100L, null, 5L);
        tracker.record(BlockReason.Code.PUSH_COOLDOWN, details, 100L, null, 5L);
        assertThat(tracker.revision()).isEqualTo(initialRevision + 1);
        assertThat(tracker.reason(key, 102L).remainingTicks).isEqualTo(3L);
        assertThat(tracker.reason(key, 102L).blockedTaskCount).isEqualTo(1);
        tracker.clear(details);
        assertThat(tracker.reason(key, 103L)).isNull();
    }

    @Test
    void completedPlanDoesNotKeepStaleReasons() {
        IAEItemStack output = AEItemStack.fromItemStack(new ItemStack(Items.GOLD_INGOT));
        ICraftingPatternDetails details = mock(ICraftingPatternDetails.class);
        when(details.getCondensedOutputs()).thenReturn(new IAEItemStack[]{output});
        CraftingResourceTracker tracker = new CraftingResourceTracker();
        tracker.capturePlan(Arrays.asList(output));
        tracker.record(BlockReason.Code.TARGET_REJECT, details, 8L, null, 0L);
        tracker.clear();
        assertThat(tracker.planned(ResourceKey.from(output))).isEqualTo(HugeCount.ZERO);
        assertThat(tracker.reason(ResourceKey.from(output), 9L)).isNull();
    }
}

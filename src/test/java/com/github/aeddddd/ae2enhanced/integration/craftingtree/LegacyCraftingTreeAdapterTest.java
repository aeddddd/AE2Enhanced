package com.github.aeddddd.ae2enhanced.integration.craftingtree;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.specialcrafting.ResolvedPlan;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LegacyCraftingTreeAdapterTest {
    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    private static ICraftingPatternDetails pattern(ItemStack output, ItemStack input) {
        ICraftingPatternDetails details = mock(ICraftingPatternDetails.class);
        when(details.getCondensedOutputs()).thenReturn(new IAEItemStack[]{AEItemStack.fromItemStack(output)});
        when(details.getCondensedInputs()).thenReturn(new IAEItemStack[]{AEItemStack.fromItemStack(input)});
        return details;
    }

    private static ResolvedPlan.ExecutionRecord execution(ICraftingPatternDetails pattern, long count)
            throws Exception {
        Constructor<ResolvedPlan.ExecutionRecord> constructor = ResolvedPlan.ExecutionRecord.class
                .getDeclaredConstructor(ICraftingPatternDetails.class, java.util.Map.class, long.class);
        constructor.setAccessible(true);
        return constructor.newInstance(pattern, Collections.emptyMap(), count);
    }

    private static ResolvedPlan plan(IAEItemStack root,
            java.util.List<ResolvedPlan.ExecutionRecord> executions, IAEItemStack stone, IAEItemStack iron)
            throws Exception {
        Constructor<ResolvedPlan> constructor = ResolvedPlan.class.getDeclaredConstructor(IAEItemStack.class,
                java.util.List.class, java.util.Map.class, long.class, java.util.Map.class, java.util.Map.class,
                int.class, boolean.class);
        constructor.setAccessible(true);
        return constructor.newInstance(root, executions, Collections.singletonMap(stone, 2L), 9L,
                Collections.singletonMap(iron, 4L), Collections.singletonMap(stone, 1L), 1, true);
    }

    @Test
    void compatibilityTreeUsesPlanCallsAndLinksInputsToRealProducer() throws Exception {
        ICraftingPatternDetails ironRecipe = pattern(new ItemStack(Items.IRON_INGOT),
                new ItemStack(Blocks.COBBLESTONE, 2));
        ICraftingPatternDetails cobbleRecipe = pattern(new ItemStack(Blocks.COBBLESTONE),
                new ItemStack(Blocks.STONE, 3));
        ResolvedPlan.ExecutionRecord iron = execution(ironRecipe, 4L);
        ResolvedPlan.ExecutionRecord cobble = execution(cobbleRecipe, 5L);
        IAEItemStack root = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        root.setStackSize(4L);
        IAEItemStack stone = AEItemStack.fromItemStack(new ItemStack(Blocks.STONE));
        IAEItemStack ironStack = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        ResolvedPlan plan = plan(root, Arrays.asList(iron, cobble), stone, ironStack);

        LegacyCraftingTreeAdapter.Snapshot snapshot = LegacyCraftingTreeAdapter.adapt(plan);
        assertThat(snapshot.root.producerIndex).isEqualTo(0);
        assertThat(snapshot.entries).hasSize(2);
        assertThat(snapshot.entries.get(0).calls).isEqualTo(HugeCount.of(4L));
        assertThat(snapshot.entries.get(1).calls).isEqualTo(HugeCount.of(5L));
        assertThat(snapshot.entries.get(0).requirements.get(0).amount).isEqualTo(HugeCount.of(8L));
        assertThat(snapshot.entries.get(0).requirements.get(0).producerIndex).isEqualTo(1);
        assertThat(snapshot.entries.get(1).requirements.get(0).amount).isEqualTo(HugeCount.of(15L));
        assertThat(snapshot.entries.get(1).requirements.get(0).producerIndex).isEqualTo(-1);
        assertThat(snapshot.stock).containsEntry(ResourceKey.from(stone), HugeCount.of(2L));
        assertThat(snapshot.missing).containsEntry(ResourceKey.from(stone), HugeCount.of(1L));
        assertThat(snapshot.emissions).containsEntry(ResourceKey.from(ironStack), HugeCount.of(4L));
        assertThat(snapshot.cyclic).isTrue();
        assertThat(snapshot.unresolvedUnits).isEqualTo(1);
    }

    @Test
    void hugeCountProjectionHasExplicitOverflowInsteadOfInfinity() {
        LegacyCraftingTreeAdapter.LegacyAmount amount = LegacyCraftingTreeAdapter.legacyAmount(
                HugeCount.of(Long.MAX_VALUE).add(1L));
        assertThat(amount.overflow).isTrue();
        assertThat(amount.value).isEqualTo(Long.MAX_VALUE);
        assertThat(LegacyCraftingTreeAdapter.legacyAmount(HugeCount.of(9L)).overflow).isFalse();
    }
}

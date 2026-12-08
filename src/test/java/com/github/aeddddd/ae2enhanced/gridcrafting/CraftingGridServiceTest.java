package com.github.aeddddd.ae2enhanced.gridcrafting;

import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingJob;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.networking.crafting.ICraftingGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.crafting.ICraftingMedium;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.craftingapi.CraftingGridAccess;
import com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob;
import com.github.aeddddd.ae2enhanced.tile.TileComputationCore;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import com.google.common.collect.ImmutableList;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.withSettings;
import static org.mockito.Mockito.when;

class CraftingGridServiceTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void craftableKeysRetriesThenSucceedsOnSixteenthAttempt() {
        AtomicInteger keySetCalls = new AtomicInteger();
        Object2ObjectOpenHashMap<IAEItemStack, ImmutableList<ICraftingPatternDetails>> map =
                new Object2ObjectOpenHashMap<IAEItemStack, ImmutableList<ICraftingPatternDetails>>() {
                    @Override
                    public ObjectSet<IAEItemStack> keySet() {
                        if (keySetCalls.incrementAndGet() < 16) {
                            throw new ConcurrentModificationException("retry");
                        }
                        return super.keySet();
                    }
                };

        assertThat(CraftingGridService.craftableKeys(map)).isEmpty();
        assertThat(keySetCalls).hasValue(16);
    }

    @Test
    void craftableKeysRethrowsPersistentConcurrentModification() {
        Object2ObjectOpenHashMap<IAEItemStack, ImmutableList<ICraftingPatternDetails>> map =
                new Object2ObjectOpenHashMap<IAEItemStack, ImmutableList<ICraftingPatternDetails>>() {
                    @Override
                    public ObjectSet<IAEItemStack> keySet() {
                        throw new ConcurrentModificationException("persistent");
                    }
                };

        assertThatThrownBy(() -> CraftingGridService.craftableKeys(map))
                .isInstanceOf(ConcurrentModificationException.class);
    }

    @Test
    void emptyCraftableItemsReturnEmptySnapshotWithoutPublishingCache() {
        CraftingGridExecutionContext context = new CraftingGridExecutionContext();

        Map<IAEItemStack, List<ICraftingPatternDetails>> snapshot = CraftingGridService.craftableSnapshot(
                context, new Object2ObjectOpenHashMap<IAEItemStack, ImmutableList<ICraftingPatternDetails>>());

        assertThat(snapshot).isEmpty();
        assertThat(context.craftableSnapshot()).isNull();
    }

    @Test
    void firstRecalcPublishesCanonicalSnapshotsAndInvalidatesDerivedCaches() {
        CraftingGridExecutionContext context = new CraftingGridExecutionContext();
        IAEItemStack output = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT, 3));
        ICraftingPatternDetails pattern = mock(ICraftingPatternDetails.class);
        ICraftingMedium medium = mock(ICraftingMedium.class);

        Object2ObjectOpenHashMap<IAEItemStack, ImmutableList<ICraftingPatternDetails>> items =
                new Object2ObjectOpenHashMap<IAEItemStack, ImmutableList<ICraftingPatternDetails>>();
        items.put(output, ImmutableList.of(pattern));
        Set<IAEItemStack> emitableItems = new HashSet<IAEItemStack>();
        emitableItems.add(output);

        context.patternIndex("stale-index");
        context.mediumsMemo().put(pattern, Collections.singletonList(medium));

        CraftingGridService.recalculated(context, items, emitableItems);

        assertThat(context.revision()).isEqualTo(1L);
        assertThat(context.patternIndex()).isNull();
        assertThat(context.mediumsMemo()).isEmpty();
        assertThat(context.craftableSnapshot()).hasSize(1);
        IAEItemStack canonKey = context.craftableSnapshot().keySet().iterator().next();
        assertThat(canonKey.getStackSize()).isZero();
        assertThat(context.craftableSnapshot().get(canonKey)).containsExactly(pattern);
        assertThat(context.emitterSnapshot()).hasSize(1);
        assertThat(context.emitterSnapshot().iterator().next().getStackSize()).isZero();
    }

    @Test
    void patternIndexBootstrapsOnceAndRebuildsAfterRecalc() {
        ICraftingGrid grid = mock(ICraftingGrid.class,
                withSettings().extraInterfaces(CraftingGridAccess.class));
        when(((CraftingGridAccess) grid).ae2enhanced$craftableSnapshot())
                .thenReturn(Collections.emptyMap());
        CraftingGridExecutionContext context = new CraftingGridExecutionContext();

        Object first = CraftingGridService.patternIndex(context, grid);
        assertThat(first).isNotNull();
        assertThat(CraftingGridService.patternIndex(context, grid)).isSameAs(first);

        CraftingGridService.recalculated(
                context,
                new Object2ObjectOpenHashMap<IAEItemStack, ImmutableList<ICraftingPatternDetails>>(),
                Collections.emptySet());

        Object rebuilt = CraftingGridService.patternIndex(context, grid);
        assertThat(rebuilt).isNotNull().isNotSameAs(first);
    }


}

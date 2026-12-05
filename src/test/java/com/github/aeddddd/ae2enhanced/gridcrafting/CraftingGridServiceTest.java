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
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCraftingJob;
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

    @Test
    void hugeRoutesOnceAutomaticallyAndRejectsNativeTarget() {
        CraftingGridExecutionContext context = new CraftingGridExecutionContext();
        TileComputationCore core = mock(TileComputationCore.class);
        ICraftingLink link = mock(ICraftingLink.class);
        when(core.isFormed()).thenReturn(true);
        when(core.trySpawnAndSubmitJob(any(), any(), any(), any())).thenReturn(link);
        context.computationCores().add(core);
        ICraftingJob job = hugeJob();
        IGrid grid = mock(IGrid.class);
        ICraftingRequester requester = mock(ICraftingRequester.class);
        IActionSource source = mock(IActionSource.class);

        CraftingGridService.RouteResult automatic = CraftingGridService.routeSpecial(context, grid, job,
                requester, null, source);
        assertThat(automatic.handled).isTrue();
        assertThat(automatic.link).isSameAs(link);

        CraftingGridService.RouteResult fallback = CraftingGridService.submitFallback(context, grid, null,
                job, requester, null, source);
        assertThat(fallback.handled).isTrue();
        assertThat(fallback.link).isNull();
        verify(core, org.mockito.Mockito.times(1)).trySpawnAndSubmitJob(any(), any(), any(), any());

        CraftingCPUCluster nativeCpu = mock(CraftingCPUCluster.class);
        CraftingGridService.RouteResult rejected = CraftingGridService.routeSpecial(context, grid, job,
                requester, nativeCpu, source);
        assertThat(rejected.handled).isTrue();
        assertThat(rejected.link).isNull();
        verify(nativeCpu, never()).submitJob(any(), any(), any(), any());
    }

    @Test
    void hugeAcceptsExplicitCoreTargetWithoutFallbackRetry() {
        CraftingGridExecutionContext context = new CraftingGridExecutionContext();
        ICraftingJob job = hugeJob();
        IGrid grid = mock(IGrid.class);
        ICraftingRequester requester = mock(ICraftingRequester.class);
        IActionSource source = mock(IActionSource.class);
        ICraftingLink link = mock(ICraftingLink.class);
        CraftingCPUCluster cluster = mock(CraftingCPUCluster.class);
        TileComputationCore core = mock(TileComputationCore.class);
        when(core.getCpuPool()).thenReturn(Collections.singletonList(cluster));
        context.computationCores().add(core);
        when(cluster.isActive()).thenReturn(true);
        when(cluster.isBusy()).thenReturn(false);
        when(cluster.submitJob(grid, job, source, requester)).thenReturn(link);

        CraftingGridService.RouteResult direct = CraftingGridService.routeSpecial(context, grid, job,
                requester, cluster, source);
        assertThat(direct.handled).isTrue();
        assertThat(direct.link).isSameAs(link);

        CraftingGridService.RouteResult fallback = CraftingGridService.submitFallback(context, grid, null,
                job, requester, cluster, source);
        assertThat(fallback.handled).isTrue();
        assertThat(fallback.link).isNull();
        verify(cluster, org.mockito.Mockito.times(1)).submitJob(grid, job, source, requester);
    }

    private static ICraftingJob hugeJob() {
        ImCraftingJob job = mock(ImCraftingJob.class, withSettings().extraInterfaces(HugeCraftingJob.class));
        when(job.isSimulation()).thenReturn(true);
        when(((HugeCraftingJob) job).isHugeSubmission()).thenReturn(true);
        return job;
    }
}

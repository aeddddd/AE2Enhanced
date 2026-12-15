package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.networking.IGrid;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HugeStockViewsTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void snapshotMergesRegisteredViewsAndDeduplicatesIdentity() {
        IGrid grid = mock(IGrid.class);
        ResourceKey iron = ResourceKey.of(new ItemStack(Items.IRON_INGOT));
        ResourceKey gold = ResourceKey.of(new ItemStack(Items.GOLD_INGOT));
        HugeStockView first = mock(HugeStockView.class);
        when(first.snapshot()).thenReturn(HugeStock.of(Collections.singletonMap(iron, HugeCount.of(10L))));
        HugeStockView second = mock(HugeStockView.class);
        when(second.snapshot()).thenReturn(HugeStock.builder().add(gold, HugeCount.of(20L))
                .add(iron, HugeCount.of(20L)).build());

        HugeStockViews.register(grid, first);
        HugeStockViews.register(grid, first);
        HugeStockViews.register(grid, second);

        HugeStock snapshot = HugeStockViews.snapshot(grid);
        assertThat(snapshot.get(iron)).isEqualTo(HugeCount.of(30L));
        assertThat(snapshot.get(gold)).isEqualTo(HugeCount.of(20L));
        assertThat(snapshot.size()).isEqualTo(2);

        HugeStockViews.unregister(grid, first);
        assertThat(HugeStockViews.snapshot(grid).get(iron)).isEqualTo(HugeCount.of(20L));
        assertThat(HugeStockViews.snapshot(grid).contains(gold)).isTrue();
    }

    @Test
    void onlyRestoresOverflowLostByIndividualSources() throws Exception {
        IGrid grid = mock(IGrid.class);
        ResourceKey iron = ResourceKey.of(new ItemStack(Items.IRON_INGOT));
        ResourceKey gold = ResourceKey.of(new ItemStack(Items.GOLD_INGOT));
        HugeCount cap = HugeCount.of(Long.MAX_VALUE);
        HugeStockView first = mock(HugeStockView.class);
        HugeStockView second = mock(HugeStockView.class);
        when(first.snapshot()).thenReturn(HugeStock.builder().add(iron, cap.add(7)).add(gold, cap).build());
        when(second.snapshot()).thenReturn(HugeStock.builder().add(iron, cap.add(11)).add(gold, cap).build());
        HugeStockViews.register(grid, first);
        HugeStockViews.register(grid, first);
        HugeStockViews.register(grid, second);
        try {
            HugeStockViews.Snapshot snapshot = HugeStockViews.capture(grid, null);
            HugeCount projected = cap.add(cap);
            // 两份截顶的中枢与独立来源。汇总载体已含两个投影，不能再加一次。
            assertThat(snapshot.networkAmount(iron, projected.add(9))).isEqualTo(projected.add(27));
            assertThat(snapshot.networkAmount(gold, projected.add(9))).isEqualTo(projected.add(9));
            assertThat(snapshot.networkAmount(iron, cap)).isEqualTo(projected.add(18));
            assertThat(snapshot.networkAmount(gold, HugeCount.ZERO)).isEqualTo(projected);
        } finally {
            HugeStockViews.unregister(grid, first);
            HugeStockViews.unregister(grid, second);
        }
    }

    @Test
    void stoppedPlannerNeverPublishesAnIncompleteSnapshot() throws Exception {
        IGrid grid = mock(IGrid.class);
        HugeStockView view = mock(HugeStockView.class);
        HugeStockView.Checkpoint checkpoint = () -> {};
        when(view.snapshot(checkpoint)).thenThrow(new InterruptedException("cancelled"));
        HugeStockViews.register(grid, view);
        try {
            assertThrows(InterruptedException.class, () -> HugeStockViews.snapshot(grid, checkpoint));
        } finally {
            HugeStockViews.unregister(grid, view);
        }
    }

    @Test
    void nullGridAndUnregisteredViewAreEmpty() {
        assertThat(HugeStockViews.snapshot(null)).isEqualTo(HugeStock.EMPTY);
        assertThat(HugeStockViews.snapshot(mock(IGrid.class))).isEqualTo(HugeStock.EMPTY);
    }
}

package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.networking.IGrid;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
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
        when(second.snapshot()).thenReturn(HugeStock.of(Collections.singletonMap(gold, HugeCount.of(20L))));

        HugeStockViews.register(grid, first);
        HugeStockViews.register(grid, first);
        HugeStockViews.register(grid, second);

        HugeStock snapshot = HugeStockViews.snapshot(grid);
        assertThat(snapshot.get(iron)).isEqualTo(HugeCount.of(10L));
        assertThat(snapshot.get(gold)).isEqualTo(HugeCount.of(20L));
        assertThat(snapshot.size()).isEqualTo(2);

        HugeStockViews.unregister(grid, first);
        assertThat(HugeStockViews.snapshot(grid).contains(iron)).isFalse();
        assertThat(HugeStockViews.snapshot(grid).contains(gold)).isTrue();
    }

    @Test
    void nullGridAndUnregisteredViewAreEmpty() {
        assertThat(HugeStockViews.snapshot(null)).isEqualTo(HugeStock.EMPTY);
        assertThat(HugeStockViews.snapshot(mock(IGrid.class))).isEqualTo(HugeStock.EMPTY);
    }
}

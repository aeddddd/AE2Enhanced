package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HugeStockViewTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void snapshotKeepsExactCounts() {
        IAEItemStack template = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        ResourceKey key = ResourceKey.from(template);
        HugeCount exact = HugeCount.of(Long.MAX_VALUE).add(7L);

        AeHugeStockSource source = new AeHugeStockSource(mock(IMEMonitor.class),
                Collections.singletonMap(key, exact));

        assertThat(source.snapshot().get(key)).isEqualTo(exact);
    }

    @Test
    void stockByKeyUsesExactWithoutReadingInventory() {
        IAEItemStack template = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        ResourceKey key = ResourceKey.from(template);
        HugeCount exact = HugeCount.of(42L);
        IMEMonitor<IAEItemStack> inventory = mock(IMEMonitor.class);

        AeHugeStockSource source = new AeHugeStockSource(inventory,
                Collections.singletonMap(key, exact));

        assertThat(source.stock(key)).isEqualTo(exact);
        verify(inventory, never()).getStorageList();
    }

    @Test
    void extractByKeyPrefersExactSourceWithoutLongChunks() {
        IAEItemStack template = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        ResourceKey key = ResourceKey.from(template);
        HugeCount amount = HugeCount.of(Long.MAX_VALUE).add(3L);
        HugeStockSource exact = mock(HugeStockSource.class);
        when(exact.extractStock(any(IAEItemStack.class), any(HugeCount.class), any(Actionable.class), any()))
                .thenReturn(amount);
        IMEMonitor<IAEItemStack> inventory = mock(IMEMonitor.class);

        AeHugeStockSource source = new AeHugeStockSource(inventory, HugeStock.EMPTY,
                Collections.singletonList(exact));

        assertThat(source.extract(key, amount, Actionable.MODULATE, null)).isEqualTo(amount);
        verify(inventory, never()).extractItems(any(IAEItemStack.class), any(Actionable.class), any());
    }
}

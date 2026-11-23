package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.config.Actionable;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ItemStorageAdapterHugeStockTest {
    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void hugeStockUsesExactCountAndExistingWal() {
        HyperdimensionalStorageFile file = mock(HyperdimensionalStorageFile.class);
        when(file.mutateAtomically(eq(StorageSection.ITEM), any())).thenAnswer(invocation ->
                ((Supplier<?>) invocation.getArgument(1)).get());
        ItemStorageAdapter adapter = new ItemStorageAdapter(file);
        appeng.api.storage.data.IAEItemStack template = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        HugeCount amount = HugeCount.of(new BigInteger("9223372036854775808123"));

        assertThat(adapter.injectStock(template, amount, null)).isEqualTo(HugeCount.ZERO);
        assertThat(adapter.stock(template)).isEqualTo(amount);
        assertThat(adapter.getTotalCount()).isEqualTo(amount);
        HugeCount simulated = adapter.extractStock(template, HugeCount.of(7L), Actionable.SIMULATE, null);
        assertThat(simulated).isEqualTo(HugeCount.of(7L));
        assertThat(adapter.stock(template)).isEqualTo(amount);
        HugeCount actual = adapter.extractStock(template, HugeCount.of(7L), Actionable.MODULATE, null);
        assertThat(actual).isEqualTo(HugeCount.of(7L));
        assertThat(adapter.stock(template)).isEqualTo(amount.subtract(7L));
        assertThat(adapter.injectStock(template, HugeCount.of(7L), null)).isEqualTo(HugeCount.ZERO);
        assertThat(adapter.stock(template)).isEqualTo(amount);
        verify(file, atLeastOnce()).recordChangeLocked(eq(StorageSection.ITEM), any(), any(HugeCount.class));
    }
}

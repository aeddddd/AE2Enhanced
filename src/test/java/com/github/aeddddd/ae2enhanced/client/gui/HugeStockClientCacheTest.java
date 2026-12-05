package com.github.aeddddd.ae2enhanced.client.gui;

import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class HugeStockClientCacheTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @AfterEach
    void clear() {
        HugeStockClientCache.clear();
    }

    @Test
    void newGenerationReplacesOldEntries() {
        ItemStack iron = new ItemStack(Items.IRON_INGOT);
        ItemStack gold = new ItemStack(Items.GOLD_INGOT);
        Map<ResourceKey, HugeCount> first = new LinkedHashMap<>();
        first.put(ResourceKey.of(iron), HugeCount.of(10L));
        HugeStockClientCache.accept(1, 1, false, first);
        assertThat(HugeStockClientCache.lookup(iron)).isEqualTo(HugeCount.of(10L));

        Map<ResourceKey, HugeCount> second = new LinkedHashMap<>();
        second.put(ResourceKey.of(gold), HugeCount.of(20L));
        HugeStockClientCache.accept(1, 2, true, second);

        assertThat(HugeStockClientCache.lookup(iron)).isNull();
        assertThat(HugeStockClientCache.lookup(gold)).isEqualTo(HugeCount.of(20L));
        assertThat(HugeStockClientCache.isTruncated()).isTrue();
    }

    @Test
    void staleGenerationIsIgnored() {
        ItemStack iron = new ItemStack(Items.IRON_INGOT);
        Map<ResourceKey, HugeCount> entries = Collections.singletonMap(
                ResourceKey.of(iron), HugeCount.of(10L));
        HugeStockClientCache.accept(1, 5, false, entries);
        HugeStockClientCache.accept(1, 4, false, Collections.emptyMap());

        assertThat(HugeStockClientCache.lookup(iron)).isEqualTo(HugeCount.of(10L));
    }

    @Test
    void windowChangeClearsPreviousWindow() {
        ItemStack iron = new ItemStack(Items.IRON_INGOT);
        HugeStockClientCache.accept(1, 1, false,
                Collections.singletonMap(ResourceKey.of(iron), HugeCount.of(10L)));
        HugeStockClientCache.accept(2, 1, false,
                Collections.singletonMap(ResourceKey.of(new ItemStack(Items.GOLD_INGOT)), HugeCount.of(3L)));

        assertThat(HugeStockClientCache.lookup(iron)).isNull();
    }
}

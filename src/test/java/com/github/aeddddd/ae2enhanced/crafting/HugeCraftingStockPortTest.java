package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStockSource;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

class HugeCraftingStockPortTest {
    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    private static IAEItemStack ironTemplate() {
        return AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
    }

    @Test
    void multipleSourcesPrefetchBeyondLongWithoutPerLongLoop() {
        ResourceKey iron = ResourceKey.of(new ItemStack(Items.IRON_INGOT));
        HugeCount requested = HugeCount.of(Long.MAX_VALUE).add(100L);
        FakeSource first = new FakeSource(iron, HugeCount.of(Long.MAX_VALUE));
        FakeSource second = new FakeSource(iron, HugeCount.of(100L));
        HugeCraftingStockPort.Transaction transaction = HugeCraftingStockPort.prefetch(
                Collections.singletonMap(iron, requested), Arrays.asList(first, second), null);

        assertThat(transaction.committed()).isTrue();
        assertThat(transaction.inventory().snapshot()).containsEntry(iron, requested);
        assertThat(first.modulateCalls).isEqualTo(1);
        assertThat(second.modulateCalls).isEqualTo(1);
        assertThat(first.stock(ironTemplate())).isEqualTo(HugeCount.ZERO);
        assertThat(second.stock(ironTemplate())).isEqualTo(HugeCount.ZERO);
    }

    @Test
    void realShortfallRollsBackAndRejectedRemainderIsDurable() {
        ResourceKey iron = ResourceKey.of(new ItemStack(Items.IRON_INGOT));
        FakeSource first = new FakeSource(iron, HugeCount.of(5L));
        FakeSource second = new FakeSource(iron, HugeCount.of(7L));
        second.modulateResult = HugeCount.of(2L);
        second.rejectReturns = true;
        Map<ResourceKey, HugeCount> required = new TreeMap<>();
        required.put(iron, HugeCount.of(12L));
        HugeCraftingStockPort.Transaction transaction = HugeCraftingStockPort.prefetch(required,
                Arrays.asList(first, second), null);

        assertThat(transaction.committed()).isFalse();
        assertThat(first.stock(ironTemplate())).isEqualTo(HugeCount.of(5L));
        assertThat(transaction.rollbackRejected()).containsEntry(iron, HugeCount.of(2L));
        assertThat(transaction.inventory().snapshot()).containsEntry(iron, HugeCount.of(2L));
        HugeCpuInventory restored = new HugeCpuInventory();
        restored.readNbt(transaction.inventory().writeNbt());
        assertThat(restored.snapshot()).containsEntry(iron, HugeCount.of(2L));
    }

    @Test
    void missingStockNeverStartsActualExtraction() {
        ResourceKey iron = ResourceKey.of(new ItemStack(Items.IRON_INGOT));
        FakeSource source = new FakeSource(iron, HugeCount.of(1L));
        HugeCraftingStockPort.Transaction transaction = HugeCraftingStockPort.prefetch(
                Collections.singletonMap(iron, HugeCount.of(2L)), Collections.singletonList(source), null);
        assertThat(transaction.committed()).isFalse();
        assertThat(transaction.missing()).containsEntry(iron, HugeCount.of(1L));
        assertThat(source.modulateCalls).isZero();
    }

    @Test
    void hugeCpuNbtPreservesExactCountUnknownRootAndUnknownItem() {
        ResourceKey iron = ResourceKey.of(new ItemStack(Items.IRON_INGOT));
        HugeCount amount = HugeCount.of(new BigInteger("123456789012345678901234567890"));
        HugeCpuInventory inventory = new HugeCpuInventory();
        inventory.injectStock(ironTemplate(), amount, null);
        net.minecraft.nbt.NBTTagCompound root = inventory.writeNbt();
        root.setString("FutureRoot", "keep");
        net.minecraft.nbt.NBTTagCompound unknown = new net.minecraft.nbt.NBTTagCompound();
        unknown.setString("id", "missing_mod:unknown_item");
        unknown.setByte("Count", (byte) 1);
        unknown.setByteArray("HugeAmount", HugeCount.of(3L).toByteArray());
        root.getTagList("HugeInventory", 10).appendTag(unknown);

        HugeCpuInventory restored = new HugeCpuInventory();
        restored.readNbt(root);
        assertThat(restored.snapshot()).containsEntry(iron, amount);
        assertThat(restored.preservedEntriesForTest()).hasSize(1);
        assertThat(restored.writeNbt().getString("FutureRoot")).isEqualTo("keep");
        assertThat(restored.writeNbt().getTagList("HugeInventory", 10).getCompoundTagAt(1)
                .getString("id")).isEqualTo("missing_mod:unknown_item");
    }

    private static final class FakeSource implements HugeStockSource {
        private final ResourceKey key;
        private HugeCount amount;
        private HugeCount modulateResult;
        private boolean rejectReturns;
        private int modulateCalls;

        private FakeSource(ResourceKey key, HugeCount amount) {
            this.key = key;
            this.amount = amount;
        }

        @Override
        public HugeCount stock(IAEItemStack template) {
            return key.equals(ResourceKey.from(template)) ? amount : HugeCount.ZERO;
        }

        @Override
        public HugeCount extractStock(IAEItemStack template, HugeCount request, Actionable mode,
                IActionSource source) {
            HugeCount actual = amount.min(request);
            if (mode != Actionable.MODULATE) return actual;
            modulateCalls++;
            if (modulateResult != null) actual = modulateResult;
            amount = amount.subtract(actual);
            return actual;
        }

        @Override
        public HugeCount injectStock(IAEItemStack template, HugeCount value, IActionSource source) {
            if (rejectReturns) return value;
            amount = amount.add(value);
            return HugeCount.ZERO;
        }
    }
}

package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuPlan;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuPlanBuilder;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStockSource;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.Collections;
import java.util.LinkedHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class HugeCpuPlanContractTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void nonMaterializablePlanIsRejectedBeforePrefetch() {
        IAEItemStack root = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        IAEItemStack missingItem = AEItemStack.fromItemStack(new ItemStack(Items.GOLD_INGOT));
        ICraftingPatternDetails pattern = mock(ICraftingPatternDetails.class);
        HugeCpuPlan.Step step = HugeCpuPlanBuilder.step(pattern, BigInteger.ONE,
                new LinkedHashMap<>(), Collections.emptyList());
        LinkedHashMap<IAEItemStack, BigInteger> missing = new LinkedHashMap<>();
        missing.put(missingItem, BigInteger.ONE);
        HugeCpuPlan plan = HugeCpuPlanBuilder.of(root, Collections.emptyMap(),
                Collections.singletonList(step), false, missing);

        HugeCpuExecutionService.SubmitResult result = HugeCpuExecutionService.submit(plan,
                Collections.singletonList(mock(HugeStockSource.class)), null);

        assertThat(result.started()).isFalse();
        assertThat(result.failure()).contains("不可提交");
        assertThat(result.missing()).containsEntry(ResourceKey.from(missingItem), HugeCount.of(1L));
    }

    @Test
    void materializablePlanPassesGate() {
        IAEItemStack root = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        ICraftingPatternDetails pattern = mock(ICraftingPatternDetails.class);
        HugeCpuPlan.Step step = HugeCpuPlanBuilder.step(pattern, BigInteger.ONE,
                new LinkedHashMap<>(), Collections.emptyList());
        HugeCpuPlan plan = HugeCpuPlanBuilder.of(root, Collections.emptyMap(),
                Collections.singletonList(step), true, Collections.emptyMap());

        assertThat(plan.materializable()).isTrue();
        assertThat(plan.missing()).isEmpty();
    }
}

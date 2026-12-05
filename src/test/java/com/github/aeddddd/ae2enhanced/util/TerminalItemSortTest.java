package com.github.aeddddd.ae2enhanced.util;

import appeng.api.config.SortDir;
import appeng.api.config.SortOrder;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;
import static org.mockito.Mockito.when;

class TerminalItemSortTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void modSortFallsBackToRegistryNamespaceWhenAe2ComparatorCannotCast() {
        IAEItemStack stone = stack(Items.REDSTONE);
        IAEItemStack apple = stack(Items.APPLE);
        List<IAEItemStack> list = new ArrayList<IAEItemStack>(Arrays.asList(stone, apple));

        TerminalItemSort.sort(list, SortOrder.MOD, SortDir.ASCENDING);

        assertThat(list).containsExactly(apple, stone);
    }

    @Test
    void amountSortPrefersExactHugeCarrierOverCappedLongProjection() {
        IAEItemStack capped = hugeStack(HugeCount.of(Long.MAX_VALUE));
        IAEItemStack larger = hugeStack(HugeCount.of(Long.MAX_VALUE).add(HugeCount.of(1L)));
        List<IAEItemStack> list = new ArrayList<IAEItemStack>(Arrays.asList(capped, larger));

        TerminalItemSort.sort(list, SortOrder.AMOUNT, SortDir.DESCENDING);

        assertThat(list).containsExactly(larger, capped);
    }

    @Test
    void triviallySmallInputsAreNoOps() {
        assertDoesNotThrow(() -> TerminalItemSort.sort(null, SortOrder.NAME, SortDir.ASCENDING));
        List<IAEItemStack> single = new ArrayList<IAEItemStack>(
                Collections.singletonList(stack(Items.APPLE)));

        assertDoesNotThrow(() -> TerminalItemSort.sort(single, SortOrder.NAME, SortDir.ASCENDING));
        assertThat(single).hasSize(1);
    }

    private static IAEItemStack stack(net.minecraft.item.Item item) {
        IAEItemStack stack = mock(IAEItemStack.class);
        when(stack.getItem()).thenReturn(item);
        return stack;
    }

    private static IAEItemStack hugeStack(HugeCount count) {
        IAEItemStack stack = mock(IAEItemStack.class,
                withSettings().extraInterfaces(HugeStackView.class));
        when(stack.getStackSize()).thenReturn(Long.MAX_VALUE);
        when(((HugeStackView) stack).ae2e$hugeCount()).thenReturn(count);
        return stack;
    }
}

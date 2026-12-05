package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.AEApi;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/** {@link HugeProjection} 投影策略：聚合封顶 vs 单次饱和、载体优先、long 回落。 */
class HugeProjectionTest {

    private static ResourceKey iron;

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
        iron = ResourceKey.of(new ItemStack(Items.IRON_INGOT));
    }

    @Test
    void modeChoosesCappedOrSaturatedProjection() {
        HugeCount huge = HugeCount.of(Long.MAX_VALUE).add(1);

        assertThat(HugeProjection.toLong(huge, HugeProjection.Mode.AGGREGATE_VIEW))
                .isEqualTo(HugeCount.AE2_VIEW_CAP);
        assertThat(HugeProjection.toLong(huge, HugeProjection.Mode.SINGLE_OPERATION))
                .isEqualTo(Long.MAX_VALUE);
        assertThat(HugeProjection.toLong(HugeCount.of(HugeCount.AE2_VIEW_CAP + 1),
                HugeProjection.Mode.AGGREGATE_VIEW)).isEqualTo(HugeCount.AE2_VIEW_CAP);
        assertThat(HugeProjection.toLong(HugeCount.of(HugeCount.AE2_VIEW_CAP),
                HugeProjection.Mode.AGGREGATE_VIEW)).isEqualTo(HugeCount.AE2_VIEW_CAP);
        assertThat(HugeProjection.toLong(HugeCount.of(7), HugeProjection.Mode.AGGREGATE_VIEW))
                .isEqualTo(7L);
        assertThat(HugeProjection.toLong(HugeCount.of(7), HugeProjection.Mode.SINGLE_OPERATION))
                .isEqualTo(7L);
    }

    @Test
    void toLongRejectsNullArguments() {
        assertThatThrownBy(() -> HugeProjection.toLong(null, HugeProjection.Mode.SINGLE_OPERATION))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> HugeProjection.toLong(HugeCount.of(1), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void applyWritesOnlyLongProjection() {
        IAEItemStack stack = mock(IAEItemStack.class, withSettings().extraInterfaces(HugeStackView.class));
        HugeCount huge = HugeCount.of(Long.MAX_VALUE).add(42);

        IAEItemStack returned = HugeProjection.apply(stack, huge, HugeProjection.Mode.SINGLE_OPERATION);

        assertThat(returned).isSameAs(stack);
        verify(stack).setStackSize(Long.MAX_VALUE);
        verify((HugeStackView) stack, never()).ae2e$setHugeCount(any());
    }

    @Test
    void applyToPlainAeStackOnlySetsLong() {
        IAEItemStack stack = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT, 3));
        HugeCount huge = HugeCount.of(Long.MAX_VALUE).add(1);

        HugeProjection.apply(stack, huge, HugeProjection.Mode.AGGREGATE_VIEW);

        assertThat(stack.getStackSize()).isEqualTo(HugeCount.AE2_VIEW_CAP);
    }

    @Test
    void fromStackPrefersNonZeroCarrier() {
        HugeCount huge = HugeCount.of(Long.MAX_VALUE).add(5);
        IAEItemStack stack = mock(IAEItemStack.class, withSettings().extraInterfaces(HugeStackView.class));
        when(stack.getStackSize()).thenReturn(64L);
        when(((HugeStackView) stack).ae2e$hugeCount()).thenReturn(huge);

        assertThat(HugeProjection.fromStack(stack)).isEqualTo(huge);
    }

    @Test
    void fromStackUsesCarrierWhenStackSizeIsZero() {
        HugeCount huge = HugeCount.of(Long.MAX_VALUE).add(5);
        IAEItemStack stack = mock(IAEItemStack.class, withSettings().extraInterfaces(HugeStackView.class));
        when(stack.getStackSize()).thenReturn(0L);
        when(((HugeStackView) stack).ae2e$hugeCount()).thenReturn(huge);

        assertThat(HugeProjection.fromStack(stack)).isEqualTo(huge);
    }

    @Test
    void fromStackFallsBackToLong() {
        IAEItemStack zeroCarrier = mock(IAEItemStack.class, withSettings().extraInterfaces(HugeStackView.class));
        when(zeroCarrier.getStackSize()).thenReturn(64L);
        when(((HugeStackView) zeroCarrier).ae2e$hugeCount()).thenReturn(HugeCount.ZERO);
        assertThat(HugeProjection.fromStack(zeroCarrier)).isEqualTo(HugeCount.of(64));

        IAEItemStack absentCarrier = mock(IAEItemStack.class);
        when(absentCarrier.getStackSize()).thenReturn(9L);
        assertThat(HugeProjection.fromStack(absentCarrier)).isEqualTo(HugeCount.of(9));

        assertThat(HugeProjection.fromStack(null)).isEqualTo(HugeCount.ZERO);
    }

    @Test
    void toStackProjectsExactCountIntoAeStack() {
        IItemStorageChannel channel = AEApi.instance().storage()
                .getStorageChannel(IItemStorageChannel.class);
        HugeCount huge = HugeCount.of(Long.MAX_VALUE).add(1);

        IAEItemStack saturated = HugeProjection.toStack(iron, huge, channel,
                HugeProjection.Mode.SINGLE_OPERATION);
        assertThat(saturated).isNotNull();
        assertThat(saturated.getStackSize()).isEqualTo(Long.MAX_VALUE);
        assertThat(saturated.getDefinition().getItem()).isEqualTo(Items.IRON_INGOT);
        assertThat(ResourceKey.from(saturated)).isEqualTo(iron);

        IAEItemStack capped = HugeProjection.toStack(iron, huge, channel,
                HugeProjection.Mode.AGGREGATE_VIEW);
        assertThat(capped.getStackSize()).isEqualTo(HugeCount.AE2_VIEW_CAP);

        IAEItemStack small = HugeProjection.toStack(iron, HugeCount.of(3), channel,
                HugeProjection.Mode.SINGLE_OPERATION);
        assertThat(small.getStackSize()).isEqualTo(3L);
    }

    @Test
    void toStackReturnsNullWhenChannelCannotCreate() {
        IItemStorageChannel channel = mock(IItemStorageChannel.class);
        when(channel.createStack(any())).thenReturn(null);

        assertThat(HugeProjection.toStack(iron, HugeCount.of(1), channel,
                HugeProjection.Mode.SINGLE_OPERATION)).isNull();
        assertThatThrownBy(() -> HugeProjection.toStack(null, HugeCount.of(1), channel,
                HugeProjection.Mode.SINGLE_OPERATION)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> HugeProjection.toStack(iron, HugeCount.of(1), null,
                HugeProjection.Mode.SINGLE_OPERATION)).isInstanceOf(IllegalArgumentException.class);
    }
}

package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class AeHugeStockSourceTest {
    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void exactSnapshotReplacesTruncatedReadInsteadOfAddingIt() {
        IMEMonitor<IAEItemStack> inventory = mock(IMEMonitor.class);
        IAEItemStack template = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        IItemList<IAEItemStack> list = AEApi.instance().storage()
                .getStorageChannel(IItemStorageChannel.class).createList();
        IAEItemStack capped = template.copy();
        capped.setStackSize(HugeCount.AE2_VIEW_CAP);
        list.add(capped);
        when(inventory.getStorageList()).thenReturn(list);
        ResourceKey key = ResourceKey.from(template);
        HugeCount exact = HugeCount.of(Long.MAX_VALUE).add(5L);
        AeHugeStockSource source = new AeHugeStockSource(inventory,
                Collections.singletonMap(key, exact));
        assertThat(source.stock(template)).isEqualTo(exact);
    }

    @Test
    void exactStockWinsOverAggregateCarrier() {
        IMEMonitor<IAEItemStack> inventory = mock(IMEMonitor.class);
        IAEItemStack template = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        IItemList<IAEItemStack> list = mock(IItemList.class);
        IAEItemStack aggregate = mock(IAEItemStack.class,
                org.mockito.Mockito.withSettings().extraInterfaces(HugeStackView.class));
        when(aggregate.getDefinition()).thenReturn(new ItemStack(Items.IRON_INGOT));
        when(aggregate.getStackSize()).thenReturn(HugeCount.AE2_VIEW_CAP);
        when(((HugeStackView) aggregate).ae2e$hugeCount())
                .thenReturn(HugeCount.of(Long.MAX_VALUE).add(5L));
        when(list.findPrecise(template)).thenReturn(aggregate);
        when(inventory.getStorageList()).thenReturn(list);

        AeHugeStockSource source = new AeHugeStockSource(inventory,
                Collections.singletonMap(ResourceKey.from(template), HugeCount.of(Long.MAX_VALUE)));
        assertThat(source.stock(template)).isEqualTo(HugeCount.of(Long.MAX_VALUE));
    }

    @Test
    void aggregateCarrierIsIgnoredWithoutExactStock() {
        IMEMonitor<IAEItemStack> inventory = mock(IMEMonitor.class);
        IAEItemStack template = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        IItemList<IAEItemStack> list = mock(IItemList.class);
        IAEItemStack aggregate = mock(IAEItemStack.class,
                org.mockito.Mockito.withSettings().extraInterfaces(HugeStackView.class));
        when(aggregate.getStackSize()).thenReturn(HugeCount.AE2_VIEW_CAP);
        when(((HugeStackView) aggregate).ae2e$hugeCount())
                .thenReturn(HugeCount.of(Long.MAX_VALUE).add(5L));
        when(list.findPrecise(template)).thenReturn(aggregate);
        when(inventory.getStorageList()).thenReturn(list);

        AeHugeStockSource source = new AeHugeStockSource(inventory, Collections.emptyMap());
        assertThat(source.stock(template)).isEqualTo(HugeCount.of(HugeCount.AE2_VIEW_CAP));
    }

    @Test
    void exactSourcesHandleOverLongExtractionWithoutLongChunks() {
        IMEMonitor<IAEItemStack> inventory = mock(IMEMonitor.class);
        HugeStockSource exact = mock(HugeStockSource.class);
        IAEItemStack template = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        HugeCount amount = HugeCount.of(Long.MAX_VALUE).add(5L);
        when(exact.extractStock(any(), any(), any(), any())).thenReturn(amount);

        AeHugeStockSource source = new AeHugeStockSource(inventory, Collections.emptyMap(),
                Collections.singletonList(exact));
        assertThat(source.extractStock(template, amount, Actionable.MODULATE, null)).isEqualTo(amount);
        verify(inventory, never()).extractItems(any(), any(), any());
    }

    @Test
    void ordinaryAeExtractionUsesLongChunksAndInjectionUsesIntChunks() {
        IMEMonitor<IAEItemStack> inventory = mock(IMEMonitor.class);
        when(inventory.extractItems(any(), eq(Actionable.MODULATE), any())).thenAnswer(invocation ->
                ((IAEItemStack) invocation.getArgument(0)).copy());
        when(inventory.injectItems(any(), eq(Actionable.MODULATE), any())).thenReturn(null);
        IAEItemStack template = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        AeHugeStockSource source = new AeHugeStockSource(inventory, Collections.emptyMap());
        HugeCount amount = HugeCount.of(Long.MAX_VALUE).add(5L);

        assertThat(source.extractStock(template, amount, Actionable.MODULATE, null)).isEqualTo(amount);
        ArgumentCaptor<IAEItemStack> requests = ArgumentCaptor.forClass(IAEItemStack.class);
        verify(inventory, times(2)).extractItems(requests.capture(), eq(Actionable.MODULATE), any());
        assertThat(requests.getAllValues()).extracting(IAEItemStack::getStackSize)
                .containsExactly(Long.MAX_VALUE, 5L);

        HugeCount injectAmount = HugeCount.of(Integer.MAX_VALUE).add(5L);
        assertThat(source.injectStock(template, injectAmount, null)).isEqualTo(HugeCount.ZERO);
        ArgumentCaptor<IAEItemStack> injections = ArgumentCaptor.forClass(IAEItemStack.class);
        verify(inventory, times(2)).injectItems(injections.capture(), eq(Actionable.MODULATE), any());
        assertThat(injections.getAllValues()).extracting(IAEItemStack::getStackSize)
                .containsExactly((long) Integer.MAX_VALUE, 5L);
    }

    @Test
    void overLongInjectionIsBoundedByChunkBudgetAndKeepsRemainder() {
        IMEMonitor<IAEItemStack> inventory = mock(IMEMonitor.class);
        when(inventory.injectItems(any(), eq(Actionable.MODULATE), any())).thenReturn(null);
        IAEItemStack template = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        AeHugeStockSource source = new AeHugeStockSource(inventory, Collections.emptyMap());

        HugeCount amount = HugeCount.of(Long.MAX_VALUE).add(5L);
        HugeCount remainder = source.injectStock(template, amount, null);
        assertThat(remainder).isLessThan(amount);
        assertThat(remainder.isZero()).isFalse();
        verify(inventory, times(4096)).injectItems(any(), eq(Actionable.MODULATE), any());
    }

    @Test
    void partialInjectionKeepsExactRejectedRemainder() {
        IMEMonitor<IAEItemStack> inventory = mock(IMEMonitor.class);
        when(inventory.injectItems(any(), eq(Actionable.MODULATE), any())).thenAnswer(invocation -> {
            IAEItemStack rejected = ((IAEItemStack) invocation.getArgument(0)).copy();
            rejected.setStackSize(2L);
            return rejected;
        });
        IAEItemStack template = AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT));
        AeHugeStockSource source = new AeHugeStockSource(inventory, Collections.emptyMap());
        assertThat(source.injectStock(template, HugeCount.of(10L), null)).isEqualTo(HugeCount.of(2L));
        verify(inventory, times(1)).injectItems(any(), eq(Actionable.MODULATE), any());
    }
}

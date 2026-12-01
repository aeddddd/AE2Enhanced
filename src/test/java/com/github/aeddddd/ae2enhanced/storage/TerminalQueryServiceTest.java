package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.AEApi;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class TerminalQueryServiceTest {
    private static IItemStorageChannel channel;

    @BeforeAll
    static void boot() throws Exception {
        AE2TestBootstrap.boot();
        channel = AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
    }

    private static TerminalQueryService.Query query(String search, byte viewMode,
            HashSet<ItemDescriptor> filter) {
        return new TerminalQueryService.Query(search, (byte) 0, (byte) 0, (byte) 0,
                viewMode, 0, 135, null, filter);
    }

    private static TerminalQueryService.Query modQuery(String search, HashSet<ItemDescriptor> filter) {
        return new TerminalQueryService.Query(search, (byte) 1, (byte) 0, (byte) 0,
                (byte) 0, 0, 135, null, filter);
    }

    private static HashSet<ItemDescriptor> descriptors(Item... items) {
        HashSet<ItemDescriptor> result = new HashSet<>();
        Arrays.stream(items).forEach(item -> result.add(new ItemDescriptor(new ItemStack(item))));
        return result;
    }

    @SuppressWarnings("unchecked")
    private static IMEMonitor<IAEItemStack> monitor(IItemList<IAEItemStack> list) {
        IMEMonitor<IAEItemStack> monitor = mock(IMEMonitor.class);
        when(monitor.getStorageList()).thenReturn(list);
        return monitor;
    }

    private static IAEItemStack stack(Item item, int count, boolean craftable) {
        IAEItemStack stack = channel.createStack(new ItemStack(item));
        stack.setStackSize(count);
        stack.setCraftable(craftable);
        return stack;
    }

    @Test
    void quantitiesComeFromWholeNetworkAggregateWithoutNexusDifferenceLoss() {
        IItemList<IAEItemStack> aggregate = channel.createList();
        aggregate.add(stack(Items.DIAMOND, 10, false));
        aggregate.add(stack(Items.DIAMOND, 5, false));
        TerminalQueryService service = new TerminalQueryService(monitor(aggregate));

        TerminalQueryService.PageResult result = service.query(query("", (byte) 0, null));

        assertThat(result.totalCount).isEqualTo(1);
        assertThat(result.items.get(0).getStackSize()).isEqualTo(15);
        service.close();
    }

    @Test
    void allViewIncludesZeroStockCraftableEntries() {
        IItemList<IAEItemStack> aggregate = channel.createList();
        aggregate.add(stack(net.minecraft.item.Item.getItemFromBlock(net.minecraft.init.Blocks.IRON_BLOCK), 0, true));
        aggregate.add(stack(Items.IRON_INGOT, 3, false));
        TerminalQueryService service = new TerminalQueryService(monitor(aggregate));

        TerminalQueryService.PageResult result = service.query(query("", (byte) 0, null));

        assertThat(result.totalCount).isEqualTo(2);
        assertThat(result.items).anyMatch(stack -> stack.getStackSize() == 0L && stack.isCraftable());
        service.close();
    }

    @Test
    void singleCharacterSearchMatchesDisplayName() {
        IItemList<IAEItemStack> aggregate = channel.createList();
        aggregate.add(stack(Items.GOLD_INGOT, 5, false));
        aggregate.add(stack(Items.DIAMOND, 1, false));
        TerminalQueryService service = new TerminalQueryService(monitor(aggregate));

        TerminalQueryService.PageResult result = service.query(query("g", (byte) 0, null));

        assertThat(result.totalCount).isEqualTo(1);
        assertThat(result.items.get(0).getDefinition().getItem()).isEqualTo(Items.GOLD_INGOT);
        service.close();
    }

    @Test
    void emptyClientFilterFallsBackToServerNameSearch() {
        IItemList<IAEItemStack> aggregate = channel.createList();
        aggregate.add(stack(Items.GOLD_INGOT, 5, false));
        TerminalQueryService service = new TerminalQueryService(monitor(aggregate));

        // HEI 对 "g" 返回空集合时，不能把整页过滤成空；应回退到名称匹配。
        TerminalQueryService.PageResult result = service.query(query("g", (byte) 0, new HashSet<ItemDescriptor>()));

        assertThat(result.totalCount).isEqualTo(1);
        service.close();
    }

    @Test
    void craftableViewAndSearchKeepNetworkCraftableMarkers() {
        IItemList<IAEItemStack> aggregate = channel.createList();
        aggregate.add(stack(Items.DIAMOND, 0, true));
        aggregate.add(stack(Items.DIAMOND, 7, false));
        aggregate.add(stack(Items.APPLE, 0, true));
        TerminalQueryService service = new TerminalQueryService(monitor(aggregate));

        TerminalQueryService.PageResult result = service.query(query("diamond", (byte) 2, null));

        assertThat(result.totalCount).isEqualTo(1);
        assertThat(result.items).allMatch(IAEItemStack::isCraftable);
        assertThat(result.items.get(0).getDefinition().getItem()).isEqualTo(Items.DIAMOND);
        service.close();
    }

    @Test
    void allViewKeepsZeroCountCraftableForTheNativeCraftLabel() {
        IItemList<IAEItemStack> aggregate = channel.createList();
        aggregate.add(stack(Items.APPLE, 0, true));
        TerminalQueryService service = new TerminalQueryService(monitor(aggregate));

        TerminalQueryService.PageResult result = service.query(query("", (byte) 0, null));

        // AE2 的 StackSizeRenderer 只有在 stackSize==0 && craftable 时才画 "Craft"。
        // 这里锁住"可合成但库存为 0"的栈不会被查询层当成空数量丢掉或改成 1。
        assertThat(result.totalCount).isEqualTo(1);
        assertThat(result.items.get(0).getStackSize()).isZero();
        assertThat(result.items.get(0).isCraftable()).isTrue();
        service.close();
    }

    @Test
    void storedViewDropsZeroCountEntriesWhileAllKeepsThem() {
        IItemList<IAEItemStack> aggregate = channel.createList();
        aggregate.add(stack(Items.APPLE, 0, true));
        aggregate.add(stack(Items.DIAMOND, 4, false));
        TerminalQueryService service = new TerminalQueryService(monitor(aggregate));

        // ViewItems 序号：0=ALL、1=STORED。STORED 只列有库存的，ALL 连 0 库存可合成也列。
        assertThat(service.query(query("", (byte) 0, null)).totalCount).isEqualTo(2);
        assertThat(service.query(query("", (byte) 1, null)).totalCount).isEqualTo(1);
        service.close();
    }

    @Test
    void differentFiltersNeverMutateCachedSearchOrSortedLists() {
        IItemList<IAEItemStack> aggregate = channel.createList();
        aggregate.add(stack(Items.DIAMOND, 3, false));
        aggregate.add(stack(Items.APPLE, 4, false));
        TerminalQueryService service = new TerminalQueryService(monitor(aggregate));
        HashSet<ItemDescriptor> diamonds = descriptors(Items.DIAMOND);
        HashSet<ItemDescriptor> apples = descriptors(Items.APPLE);

        assertThat(service.query(modQuery("minecraft", diamonds)).items)
                .extracting(s -> s.getDefinition().getItem()).containsExactly(Items.DIAMOND);
        assertThat(service.query(modQuery("minecraft", apples)).items)
                .extracting(s -> s.getDefinition().getItem()).containsExactly(Items.APPLE);
        assertThat(service.query(modQuery("minecraft", null)).totalCount).isEqualTo(2);
        assertThat(service.query(query("", (byte) 0, diamonds)).totalCount).isEqualTo(1);
        assertThat(service.query(query("", (byte) 0, null)).totalCount).isEqualTo(2);
        service.close();
    }

    @Test
    void multiTermSearchRequiresEveryTermToMatch() {
        IItemList<IAEItemStack> aggregate = channel.createList();
        aggregate.add(stack(Items.GOLD_INGOT, 5, false));
        aggregate.add(stack(Items.DIAMOND, 1, false));
        TerminalQueryService service = new TerminalQueryService(monitor(aggregate));

        assertThat(service.query(query("gold ingot", (byte) 0, null)).items)
                .extracting(s -> s.getDefinition().getItem()).containsExactly(Items.GOLD_INGOT);
        assertThat(service.query(query("gold diamond", (byte) 0, null)).totalCount).isZero();
        service.close();
    }

    @Test
    void searchAndFiltersStayStableAcrossSnapshotRebuilds() {
        IItemList<IAEItemStack> aggregate = channel.createList();
        aggregate.add(stack(Items.GOLD_INGOT, 5, false));
        aggregate.add(stack(Items.DIAMOND, 1, false));
        TerminalQueryService service = new TerminalQueryService(monitor(aggregate));
        HashSet<ItemDescriptor> gold = descriptors(Items.GOLD_INGOT);

        // 快照重建会换掉 networkSnapshot 与描述符缓存；缓存的搜索/过滤结果必须与首次查询一致。
        assertThat(service.query(query("gold", (byte) 0, gold)).totalCount).isEqualTo(1);
        service.onListUpdate();
        assertThat(service.query(query("gold", (byte) 0, gold)).totalCount).isEqualTo(1);
        assertThat(service.query(query("gold", (byte) 0, null)).items)
                .extracting(s -> s.getDefinition().getItem()).containsExactly(Items.GOLD_INGOT);
        assertThat(service.query(query("diamond", (byte) 0, null)).items)
                .extracting(s -> s.getDefinition().getItem()).containsExactly(Items.DIAMOND);
        service.close();
    }

    @Test
    void networksAndExplicitSubscriptionsAreIsolatedAndCloseIsIdentitySafe() {
        IItemList<IAEItemStack> firstItems = channel.createList();
        firstItems.add(stack(Items.DIAMOND, 12, false));
        IItemList<IAEItemStack> secondItems = channel.createList();
        secondItems.add(stack(Items.APPLE, 34, false));
        IMEMonitor<IAEItemStack> firstMonitor = monitor(firstItems);
        IMEMonitor<IAEItemStack> secondMonitor = monitor(secondItems);
        AtomicInteger firstNotifications = new AtomicInteger();
        AtomicInteger secondNotifications = new AtomicInteger();
        TerminalQueryService first = new TerminalQueryService(firstMonitor, firstNotifications::incrementAndGet);
        TerminalQueryService second = new TerminalQueryService(secondMonitor, secondNotifications::incrementAndGet);

        assertThat(first.query(query("", (byte) 0, null)).items.get(0).getStackSize()).isEqualTo(12);
        assertThat(second.query(query("", (byte) 0, null)).items.get(0).getStackSize()).isEqualTo(34);
        first.onListUpdate();
        assertThat(firstNotifications).hasValue(1);
        assertThat(secondNotifications).hasValue(0);

        first.close();
        verify(firstMonitor).removeListener(first);
        verify(secondMonitor, org.mockito.Mockito.never()).removeListener(second);
        second.close();
    }
}

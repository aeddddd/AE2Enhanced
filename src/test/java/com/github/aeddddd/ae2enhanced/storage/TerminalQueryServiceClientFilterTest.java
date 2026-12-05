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
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * HEI/JEI 下发 {@code clientFilter} 时的匹配语义。
 *
 * <p>HEI 的结果来自物品注册表，终端网络里同一物品可能是带 NBT 的变体（或反过来）；
 * 如果只做精确 {@link ItemDescriptor#equals}，整类物品会被静默过滤掉
 * （现场表现：拼音 {@code gang} 搜不到钢锭，其它拼音正常）。</p>
 */
class TerminalQueryServiceClientFilterTest {
    private static IItemStorageChannel channel;

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
        channel = AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
    }

    private static NBTTagCompound tag(String key, String value) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString(key, value);
        return tag;
    }

    private static ItemStack stack(Item item, int meta, String tagValue) {
        ItemStack stack = new ItemStack(item, 1, meta);
        if (tagValue != null) {
            stack.setTagCompound(tag("variant", tagValue));
        }
        return stack;
    }

    private static IAEItemStack aeStack(Item item, int meta, int count, String tagValue) {
        IAEItemStack stack = channel.createStack(stack(item, meta, tagValue));
        stack.setStackSize(count);
        return stack;
    }

    @SuppressWarnings("unchecked")
    private static IMEMonitor<IAEItemStack> monitor(IItemList<IAEItemStack> list) {
        IMEMonitor<IAEItemStack> monitor = mock(IMEMonitor.class);
        when(monitor.getStorageList()).thenReturn(list);
        return monitor;
    }

    private static TerminalQueryService.Query filteredQuery(ItemDescriptor... descriptors) {
        HashSet<ItemDescriptor> filter = new HashSet<>();
        for (ItemDescriptor descriptor : descriptors) {
            filter.add(descriptor);
        }
        return new TerminalQueryService.Query("gang", (byte) 0, (byte) 0, (byte) 0,
                (byte) 0, 0, 135, null, filter);
    }

    @Test
    void heiDescriptorWithoutNbtStillMatchesStoredNbtVariant() {
        IItemList<IAEItemStack> aggregate = channel.createList();
        aggregate.add(aeStack(Items.DIAMOND, 0, 7, "stored"));
        TerminalQueryService service = new TerminalQueryService(monitor(aggregate));

        TerminalQueryService.PageResult result = service.query(
                filteredQuery(new ItemDescriptor(stack(Items.DIAMOND, 0, null))));

        assertThat(result.totalCount).isEqualTo(1);
        assertThat(result.items.get(0).getDefinition().getItem()).isEqualTo(Items.DIAMOND);
        service.close();
    }

    @Test
    void heiDescriptorWithNbtStillMatchesPlainStoredStack() {
        IItemList<IAEItemStack> aggregate = channel.createList();
        aggregate.add(aeStack(Items.DIAMOND, 0, 3, null));
        TerminalQueryService service = new TerminalQueryService(monitor(aggregate));

        TerminalQueryService.PageResult result = service.query(
                filteredQuery(new ItemDescriptor(stack(Items.DIAMOND, 0, "hei"))));

        assertThat(result.totalCount).isEqualTo(1);
        service.close();
    }

    @Test
    void plainHeiDescriptorMatchesEveryNbtVariantOfThatItem() {
        IItemList<IAEItemStack> aggregate = channel.createList();
        aggregate.add(aeStack(Items.APPLE, 0, 2, "a"));
        aggregate.add(aeStack(Items.APPLE, 0, 2, "b"));
        aggregate.add(aeStack(Items.APPLE, 0, 2, null));
        TerminalQueryService service = new TerminalQueryService(monitor(aggregate));

        TerminalQueryService.PageResult result = service.query(
                filteredQuery(new ItemDescriptor(stack(Items.APPLE, 0, null))));

        assertThat(result.totalCount).isEqualTo(3);
        service.close();
    }

    @Test
    void conflictingNbtVariantsStayDistinct() {
        IItemList<IAEItemStack> aggregate = channel.createList();
        aggregate.add(aeStack(Items.APPLE, 0, 2, "a"));
        aggregate.add(aeStack(Items.APPLE, 0, 2, "b"));
        TerminalQueryService service = new TerminalQueryService(monitor(aggregate));

        TerminalQueryService.PageResult result = service.query(
                filteredQuery(new ItemDescriptor(stack(Items.APPLE, 0, "a"))));

        assertThat(result.totalCount).isEqualTo(1);
        assertThat(result.items.get(0).getDefinition().getTagCompound().getString("variant"))
                .isEqualTo("a");
        service.close();
    }

    @Test
    void differentMetadataIsNeverMatchedByTheFallback() {
        IItemList<IAEItemStack> aggregate = channel.createList();
        aggregate.add(aeStack(Items.COAL, 0, 4, null));
        aggregate.add(aeStack(Items.COAL, 1, 4, null));
        TerminalQueryService service = new TerminalQueryService(monitor(aggregate));

        TerminalQueryService.PageResult result = service.query(
                filteredQuery(new ItemDescriptor(stack(Items.COAL, 0, null))));

        assertThat(result.totalCount).isEqualTo(1);
        assertThat(result.items.get(0).getDefinition().getMetadata()).isZero();
        service.close();
    }
}

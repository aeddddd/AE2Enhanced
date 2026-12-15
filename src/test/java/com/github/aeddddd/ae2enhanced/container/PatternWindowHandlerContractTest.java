package com.github.aeddddd.ae2enhanced.container;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.items.misc.ItemEncodedPattern;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.item.ItemUpgradeCard;
import com.github.aeddddd.ae2enhanced.test.support.ReusePatternBuilder;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import com.github.aeddddd.ae2enhanced.tile.TileAssemblyController;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagByte;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 样板窗口 handler 的槽位暴露与客户端/服务端读写契约. */
class PatternWindowHandlerContractTest {

    @BeforeAll
    static void boot() throws ReflectiveOperationException {
        AE2TestBootstrap.boot();
        installItemHandlerCapability();
    }

    /** 无头环境没有 Forge 的 capability 注入，按 Forge 构造器建一个真实 Capability 以验证 getCapability. */
    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static void installItemHandlerCapability() throws ReflectiveOperationException {
        if (CapabilityItemHandler.ITEM_HANDLER_CAPABILITY != null) {
            return;
        }
        Constructor<Capability> constructor = Capability.class
                .getDeclaredConstructor(String.class, Capability.IStorage.class, Callable.class);
        constructor.setAccessible(true);
        Capability<IItemHandler> capability = (Capability<IItemHandler>) constructor.newInstance(
                "net.minecraftforge.items.IItemHandler", null, (Callable<IItemHandler>) () -> null);
        CapabilityItemHandler.ITEM_HANDLER_CAPABILITY = capability;
    }

    private static ItemStack capacityCards(int count) {
        return new ItemStack(new ItemUpgradeCard(), count, ItemUpgradeCard.META_CAPACITY);
    }

    private static ItemStack pattern(String marker) {
        ItemStack stack = new ItemStack(new ItemEncodedPattern());
        stack.setTagInfo("crafting", new NBTTagByte((byte) 1));
        stack.setTagInfo("marker", new NBTTagString(marker));
        return stack;
    }

    private static String markerOf(ItemStack stack) {
        return stack.getTagCompound() == null ? "" : stack.getTagCompound().getString("marker");
    }

    private static ICraftingPatternDetails details() {
        return new ReusePatternBuilder(AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT))).build();
    }

    private static TileAssemblyController serverTile() {
        World world = mock(World.class);
        when(world.getBlockState(any())).thenReturn(Blocks.STONE.getDefaultState());
        TileAssemblyController tile = new TileAssemblyController();
        tile.setWorld(world);
        tile.setPos(new BlockPos(0, 0, 0));
        return tile;
    }

    @Test
    void capacityUpgradesDoNotWidenTheUpgradeHandler() {
        TileAssemblyController tile = new TileAssemblyController();
        tile.getItemHandler().setStackInSlot(ItemUpgradeCard.META_CAPACITY, capacityCards(10));

        assertThat(tile.getPatternSlotCount()).isEqualTo(TileAssemblyController.PATTERN_SLOTS_INFINITE);
        assertThat(tile.getItemHandler().getSlots()).isEqualTo(TileAssemblyController.UPGRADE_SLOTS);

        IItemHandler capability = tile.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null);
        assertThat(capability).isNotNull();
        assertThat(capability.getSlots()).isEqualTo(TileAssemblyController.UPGRADE_SLOTS);
        assertThat(capability).isSameAs(tile.getItemHandler());
    }

    @Test
    void clientWindowCachesWritesWithoutTouchingTheControllerIndex() {
        TileAssemblyController tile = new TileAssemblyController();
        PatternWindowHandler handler = new PatternWindowHandler(tile);

        handler.setStackInSlot(0, pattern("client"));

        assertThat(handler.getSlots()).isEqualTo(PatternWindowHandler.WINDOW_SLOTS);
        assertThat(markerOf(handler.getStackInSlot(0))).isEqualTo("client");
        assertThat(tile.getPatternSlotStack(0).isEmpty()).isTrue();
    }

    private static TileAssemblyController clientTile() {
        World world = mock(World.class);
        try {
            java.lang.reflect.Field remote = World.class.getDeclaredField("isRemote");
            remote.setAccessible(true);
            remote.setBoolean(world, true);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("could not mark mock world as remote", exception);
        }
        TileAssemblyController tile = new TileAssemblyController();
        tile.setWorld(world);
        return tile;
    }

    @Test
    void clientFilterSummaryControlsScrollRangeAndSlotVisibility() {
        TileAssemblyController tile = clientTile();
        PatternWindowHandler handler = new PatternWindowHandler(tile);
        handler.setStackInSlot(0, pattern("visible"));
        handler.setStackInSlot(2, pattern("hidden"));

        // 两个命中：第 0/1 格可见，第 2 格即使有客户端缓存也不可见。
        handler.setClientFilterSummary(2, 0b11L);
        assertThat(handler.hasSlot(0)).isTrue();
        assertThat(handler.hasSlot(1)).isTrue();
        assertThat(handler.hasSlot(2)).isFalse();
        assertThat(handler.getStackInSlot(0).isEmpty()).isFalse();
        assertThat(handler.clientFilterMaxBaseRow()).isZero();

        assertThat(handler.getStackInSlot(2).isEmpty()).isTrue();

        // 63 个命中 = 7 行，可见 6 行 → 最多滚 1 行。
        handler.setClientFilterSummary(63, 0L);
        assertThat(handler.clientFilterMaxBaseRow()).isEqualTo(1);

        // 清空过滤后恢复常规映射与行数回退。
        handler.setClientFilterSummary(-1, 0L);
        assertThat(handler.clientFilterMaxBaseRow()).isEqualTo(-1);
        assertThat(handler.hasSlot(2)).isTrue();
    }

    @Test
    void serverWindowReadsAndClearsTheControllerIndexAtBaseSlot() {
        TileAssemblyController tile = serverTile();
        PatternWindowHandler handler = new PatternWindowHandler(tile);
        assertThat(tile.addPatternRecordForTest(45, pattern("server"), details())).isTrue();

        handler.setBaseSlot(45);

        assertThat(handler.getSlots()).isEqualTo(PatternWindowHandler.WINDOW_SLOTS);
        assertThat(markerOf(handler.getStackInSlot(0))).isEqualTo("server");
        assertThat(handler.getStackInSlot(1).isEmpty()).isTrue();

        handler.setStackInSlot(0, ItemStack.EMPTY);

        assertThat(tile.getPatternSlotStack(45).isEmpty()).isTrue();
        assertThat(handler.getStackInSlot(0).isEmpty()).isTrue();
    }

    @Test
    void insertIsRoutedToTheControllerInsteadOfBeingDropped() {
        final int[] observed = { -1, 0 };
        TileAssemblyController tile = new TileAssemblyController() {
            @Override
            public ItemStack insertPatternSlotStack(int index, ItemStack stack, boolean simulate) {
                observed[0] = index;
                observed[1]++;
                return stack;
            }
        };
        World world = mock(World.class);
        when(world.getBlockState(any())).thenReturn(Blocks.STONE.getDefaultState());
        tile.setWorld(world);
        tile.setPos(new BlockPos(0, 0, 0));
        PatternWindowHandler handler = new PatternWindowHandler(tile);
        ItemStack stack = pattern("routed");

        handler.insertItem(5, stack, false);

        assertThat(observed[0]).isEqualTo(5);
        assertThat(observed[1]).isEqualTo(1);
    }

    @Test
    void removingOneSlotMergesTheLastRecordIntoTheGap() {
        TileAssemblyController tile = serverTile();
        assertThat(tile.addPatternRecordForTest(0, pattern("a"), details())).isTrue();
        assertThat(tile.addPatternRecordForTest(1, pattern("b"), details())).isTrue();

        ItemStack removed = tile.extractPatternSlotStack(0, 1, false);

        assertThat(markerOf(removed)).isEqualTo("a");
        assertThat(markerOf(tile.getPatternSlotStack(0))).isEqualTo("b");
        assertThat(tile.getPatternSlotStack(1).isEmpty()).isTrue();
        assertThat(tile.getPatternCount()).isEqualTo(1);
    }
}

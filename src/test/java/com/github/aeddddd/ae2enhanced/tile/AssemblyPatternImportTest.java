package com.github.aeddddd.ae2enhanced.tile;

import appeng.api.implementations.ICraftingPatternItem;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.me.helpers.AENetworkProxy;
import appeng.parts.CableBusContainer;
import appeng.tile.networking.TileCableBus;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.crafting.AssemblyImportBudget;
import com.github.aeddddd.ae2enhanced.container.ContainerAssemblyFormed;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.IContainerListener;
import com.github.aeddddd.ae2enhanced.test.support.ReusePatternBuilder;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Blocks;
import net.minecraft.block.BlockFurnace;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagByte;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemStackHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 一键导入的每 tick 限额、跨 tick 续传与丢失/重复保护. */
class AssemblyPatternImportTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void quickMoveCrossesFullWindowAndKeepsNewRowVisible() {
        Fixture fixture = new Fixture(new TileAssemblyController() {
            @Override
            public <T> T getCapability(Capability<T> capability, EnumFacing side) {
                // 无头 Forge 没有注入物品 capability，使用容器已有的 getItemHandler 回退。
                return capability == null ? null : super.getCapability(capability, side);
            }
        });
        assertThat(importOnce(fixture.tile, sourceWith(54, pattern()))).isEqualTo(54);
        InventoryBasic player = new InventoryBasic("player", false, 36);
        ContainerAssemblyFormed container = new ContainerAssemblyFormed(player, fixture.tile);
        IContainerListener listener = mock(IContainerListener.class);
        container.addListener(listener);
        player.setInventorySlotContents(9, pattern());
        assertThat(container.transferStackInSlot(null, ContainerAssemblyFormed.PLAYER_START).isEmpty()).isFalse();
        container.detectAndSendChanges();
        assertThat(player.getStackInSlot(9).isEmpty()).isTrue();
        assertThat(fixture.tile.getPatternCount()).isEqualTo(55);
        assertThat(fixture.tile.getPatternSlotStack(54).isEmpty()).isFalse();
        assertThat(container.getBaseRow()).isEqualTo(1);
        verify(listener).sendWindowProperty(container, 0, 1);
        verify(listener).sendWindowProperty(container, 1, 0);
        ContainerAssemblyFormed client = new ContainerAssemblyFormed(player, fixture.tile);
        client.updateProgressBar(0, 1);
        client.updateProgressBar(1, 0);
        assertThat(client.getBaseRow()).isEqualTo(1);
        assertThat(client.getSlot(ContainerAssemblyFormed.PATTERN_START + 45).getStack().isEmpty()).isFalse();
        client.updateProgressBar(0, -1);
        client.updateProgressBar(1, 1);
        assertThat(client.getBaseRow()).isEqualTo(131071);
        player.setInventorySlotContents(9, patternWith(new TestPatternItem(null)));
        assertThat(container.transferStackInSlot(null, ContainerAssemblyFormed.PLAYER_START).isEmpty()).isTrue();
        assertThat(player.getStackInSlot(9).isEmpty()).isFalse();
        assertThat(fixture.tile.getPatternCount()).isEqualTo(55);
    }

    @Test
    void firstClickWritesOnlyOneTickBudgetAndRepeatedClickSameTickDoesNotAmplify() {
        Fixture fixture = new Fixture();
        ItemStackHandler source = sourceWith(200, pattern());

        int first = importOnce(fixture.tile, source);
        int second = importOnce(fixture.tile, source);

        assertThat(first).isEqualTo(AssemblyImportBudget.PER_TICK_LIMIT);
        assertThat(second).isZero();
        assertThat(fixture.tile.getPatternCount()).isEqualTo(64);
        assertThat(source.getStackInSlot(64).isEmpty()).isFalse();
    }

    @Test
    void sessionContinuesAcrossTicksWithoutDuplicatesOrLosses() {
        Fixture fixture = new Fixture();
        ItemStackHandler source = sourceWith(130, pattern());

        assertThat(importOnce(fixture.tile, source)).isEqualTo(64);
        fixture.totalWorldTime = 1;
        fixture.tile.tickImportSession();
        assertThat(fixture.tile.getPatternCount()).isEqualTo(128);
        fixture.totalWorldTime = 2;
        fixture.tile.tickImportSession();

        assertThat(fixture.tile.getPatternCount()).isEqualTo(130);
        assertThat(remaining(source)).isZero();

        fixture.totalWorldTime = 3;
        fixture.tile.tickImportSession();
        assertThat(fixture.tile.getPatternCount()).isEqualTo(130);
    }

    @Test
    void failedWritePutsThePatternBackIntoTheInterfaceSlot() {
        Fixture fixture = new Fixture();
        ItemStack original = patternWith(new TestPatternItem(null));
        ItemStackHandler source = sourceWith(1, original);

        assertThat(importOnce(fixture.tile, source)).isZero();
        assertThat(fixture.tile.getPatternCount()).isZero();
        assertThat(ItemStack.areItemStacksEqual(source.getStackInSlot(0), original)).isTrue();
    }

    @Test
    void chunkUnloadEndsSessionWithoutLosingImportedPatterns() {
        Fixture fixture = new Fixture();
        ItemStackHandler source = sourceWith(80, pattern());

        assertThat(importOnce(fixture.tile, source)).isEqualTo(64);
        fixture.tile.onChunkUnload();
        fixture.totalWorldTime = 1;
        fixture.tile.tickImportSession();

        assertThat(fixture.tile.getPatternCount()).isEqualTo(64);
        assertThat(remaining(source)).isEqualTo(16);
    }

    @Test
    void disassembleEndsSessionAndKeepsTheIndex() {
        Fixture fixture = new Fixture();
        ItemStackHandler source = sourceWith(80, pattern());

        assertThat(importOnce(fixture.tile, source)).isEqualTo(64);
        fixture.tile.disassemble();
        fixture.totalWorldTime = 1;
        fixture.tile.tickImportSession();

        assertThat(fixture.tile.getPatternCount()).isEqualTo(64);
        assertThat(remaining(source)).isEqualTo(16);
    }

    @Test
    void losingTheGridEndsSessionAndKeepsImportedPatterns() {
        Fixture fixture = new Fixture();
        ItemStackHandler source = sourceWith(80, pattern());

        assertThat(importOnce(fixture.tile, source)).isEqualTo(64);
        when(fixture.node.getGrid()).thenReturn(null);
        fixture.totalWorldTime = 1;
        fixture.tile.tickImportSession();
        fixture.totalWorldTime = 2;
        fixture.tile.tickImportSession();

        assertThat(fixture.tile.getPatternCount()).isEqualTo(64);
        assertThat(remaining(source)).isEqualTo(16);
    }

    @Test
    void losingFormedStateEndsSession() {
        Fixture fixture = new Fixture();
        ItemStackHandler source = sourceWith(80, pattern());

        assertThat(importOnce(fixture.tile, source)).isEqualTo(64);
        setField(fixture.tile, "formed", false);
        fixture.totalWorldTime = 1;
        fixture.tile.tickImportSession();

        assertThat(fixture.tile.getPatternCount()).isEqualTo(64);
        assertThat(remaining(source)).isEqualTo(16);
    }

    @Test
    void lateInterfaceRechecksLoadedCablesAndPublishesAfterActivation() {
        Fixture fixture = new Fixture();
        BlockPos old = new BlockPos(1, 2, 3);
        BlockPos me = new BlockPos(7, 0, 7);
        BlockPos cablePos = me.up();
        TileCableBus cable = mock(TileCableBus.class);
        CableBusContainer bus = mock(CableBusContainer.class);
        when(cable.getCableBus()).thenReturn(bus);
        when(fixture.world.getTileEntity(cablePos)).thenReturn(cable);
        when(fixture.node.isActive()).thenReturn(false);
        fixture.tile.validate();
        fixture.tile.update();
        verify(fixture.world, never()).getTileEntity(old);
        verify(fixture.world, never()).getTileEntity(me);
        verify(fixture.grid, never()).postEvent(any());
        fixture.bind(me);
        when(fixture.world.isBlockLoaded(cablePos)).thenReturn(true);
        for (int tick = 0; tick < 20; tick++) fixture.tile.update();
        verify(bus).updateConnections();
        verify(fixture.world, never()).getTileEntity(me.down());
        verify(fixture.grid, never()).postEvent(any());
        when(fixture.node.isActive()).thenReturn(true);
        fixture.tile.update();
        fixture.tile.update();
        verify(fixture.grid).postEvent(any());
    }

    @Test
    void interfacePositionsRotateWithTheController() {
        Fixture fixture = new Fixture();
        when(fixture.world.getBlockState(BlockPos.ORIGIN)).thenReturn(
                Blocks.FURNACE.getDefaultState().withProperty(BlockFurnace.FACING, EnumFacing.EAST));
        BlockPos eastBack = new BlockPos(-14, 0, 0);
        fixture.bind(eastBack);
        fixture.tile.validate();
        fixture.tile.update();
        verify(fixture.grid).postEvent(any());
        verify(fixture.world, never()).getTileEntity(new BlockPos(-7, 0, 7));
    }

    @Test
    void patternRefreshIsPublishedOnceWhenTheSessionEnds() {
        Fixture fixture = new Fixture();
        fixture.bind(new BlockPos(1, 2, 3));
        ItemStackHandler source = sourceWith(130, pattern());

        assertThat(importOnce(fixture.tile, source)).isEqualTo(64);
        fixture.tile.update();
        verify(fixture.grid, never()).postEvent(any());

        fixture.totalWorldTime = 1;
        fixture.tile.update();
        verify(fixture.grid, never()).postEvent(any());

        fixture.totalWorldTime = 2;
        fixture.tile.update();
        verify(fixture.grid, times(1)).postEvent(any());

        fixture.totalWorldTime = 3;
        fixture.tile.update();
        verify(fixture.grid, times(1)).postEvent(any());
        assertThat(fixture.tile.getPatternCount()).isEqualTo(130);
    }

    private static int importOnce(TileAssemblyController tile, IItemHandler source) {
        List<IItemHandler> sources = Collections.singletonList(source);
        return tile.importPatternsFromSources(() -> sources);
    }

    private static ItemStackHandler sourceWith(int slots, ItemStack pattern) {
        ItemStackHandler handler = new ItemStackHandler(slots);
        for (int slot = 0; slot < slots; slot++) {
            handler.setStackInSlot(slot, pattern.copy());
        }
        return handler;
    }

    private static int remaining(IItemHandler handler) {
        int count = 0;
        for (int slot = 0; slot < handler.getSlots(); slot++) {
            if (!handler.getStackInSlot(slot).isEmpty()) {
                count++;
            }
        }
        return count;
    }

    private static ItemStack pattern() {
        return patternWith(new TestPatternItem(patternDetails()));
    }

    private static ItemStack patternWith(TestPatternItem item) {
        ItemStack stack = new ItemStack(item);
        stack.setTagInfo("crafting", new NBTTagByte((byte) 1));
        return stack;
    }

    private static ICraftingPatternDetails patternDetails() {
        return new ReusePatternBuilder(AEItemStack.fromItemStack(new ItemStack(Items.IRON_INGOT)))
                .addPreciseInput(1, AEItemStack.fromItemStack(new ItemStack(Items.REDSTONE)))
                .build();
    }

    private static void setField(Object target, String name, Object value) {
        try {
            Field field = TileAssemblyController.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static final class TestPatternItem extends Item implements ICraftingPatternItem {
        private final ICraftingPatternDetails details;

        TestPatternItem(ICraftingPatternDetails details) {
            this.details = details;
        }

        @Override
        public ICraftingPatternDetails getPatternForItem(ItemStack stack, World world) {
            return details;
        }
    }

    private static final class Fixture {
        final World world = mock(World.class);
        final IGridNode node = mock(IGridNode.class);
        final IGrid grid = mock(IGrid.class);
        final TileAssemblyController tile;
        long totalWorldTime;

        Fixture() {
            this(new TileAssemblyController());
        }

        void bind(BlockPos at) {
            TileAssemblyMeInterface me = mock(TileAssemblyMeInterface.class);
            when(me.getControllerPos()).thenReturn(tile.getPos());
            when(world.isBlockLoaded(at)).thenReturn(true);
            when(world.getTileEntity(at)).thenReturn(me);
        }

        Fixture(TileAssemblyController tile) {
            this.tile = tile;
            when(world.getTotalWorldTime()).thenAnswer(invocation -> totalWorldTime);
            when(world.getBlockState(any())).thenReturn(Blocks.STONE.getDefaultState());
            when(world.spawnEntity(any())).thenReturn(true);
            try {
                Field field = World.class.getDeclaredField("provider");
                field.setAccessible(true);
                Field modifiers = Field.class.getDeclaredField("modifiers");
                modifiers.setAccessible(true);
                modifiers.setInt(field, field.getModifiers() & ~java.lang.reflect.Modifier.FINAL);
                field.set(world, mock(net.minecraft.world.WorldProvider.class));
                when(world.provider.getDimension()).thenReturn(0);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
            tile.setWorld(world);
            tile.setPos(new BlockPos(0, 0, 0));
            tile.proxy = mock(AENetworkProxy.class);
            when(tile.proxy.getNode()).thenReturn(node);
            when(node.getGrid()).thenReturn(grid);
            when(node.isActive()).thenReturn(true);
            tile.assemble();
            setField(tile, "patternStoreLoaded", true);
            setField(tile, "activeMeInterfacePos", new BlockPos(1, 2, 3));
        }
    }
}

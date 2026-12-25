package com.github.aeddddd.ae2enhanced.recycler;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.channels.IFluidStorageChannel;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.me.helpers.AENetworkProxy;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.config.AE2EnhancedConfig;
import com.github.aeddddd.ae2enhanced.storage.ItemDescriptor;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.ItemStackHandler;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class RecyclerConservationTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    private static TargetManager.TargetRef target(int pos) {
        return new TargetManager.TargetRef(0, new BlockPos(pos, 0, 0), EnumFacing.UP);
    }

    private static TargetAdapter itemAdapter(List<Long> requests) {
        return new TargetAdapter() {
            @Override
            public List<ItemStack> scan(boolean simulate) {
                return java.util.Collections.emptyList();
            }

            @Override
            public ItemStack extract(IAEItemStack requested, boolean simulate) {
                long amount = Math.min(6, requested.getStackSize());
                requests.add(requested.getStackSize());
                return new ItemStack(Items.APPLE, (int) amount);
            }
        };
    }

    private static FluidTargetAdapter fluidAdapter(List<Long> requests) {
        return new FluidTargetAdapter() {
            @Override
            public List<FluidStack> scan(boolean simulate) {
                return java.util.Collections.emptyList();
            }

            @Override
            public FluidStack extract(IAEFluidStack requested, boolean simulate) {
                long amount = Math.min(600, requested.getStackSize());
                requests.add(requested.getStackSize());
                return new FluidStack(FluidRegistry.WATER, (int) amount);
            }
        };
    }

    private static IAEItemStack remainder(IAEItemStack input, long amount) {
        IAEItemStack result = input.copy();
        result.setStackSize(amount);
        return result;
    }

    private static IAEFluidStack remainder(IAEFluidStack input, long amount) {
        IAEFluidStack result = input.copy();
        result.setStackSize(amount);
        return result;
    }

    private static void flush(Object handler, String method) throws Exception {
        Method flush = handler.getClass().getDeclaredMethod(method);
        flush.setAccessible(true);
        flush.invoke(handler);
    }

    private static void collect(Object handler) throws Exception {
        Method collect = handler.getClass().getDeclaredMethod("collectFromTargets");
        collect.setAccessible(true);
        collect.invoke(handler);
    }

    @SuppressWarnings("unchecked")
    private static <T> T get(Object target, String field) throws Exception {
        Field declared = target.getClass().getDeclaredField(field);
        declared.setAccessible(true);
        return (T) declared.get(target);
    }

    private static void set(Object target, String field, Object value) throws Exception {
        Field declared = target.getClass().getDeclaredField(field);
        declared.setAccessible(true);
        declared.set(target, value);
    }

    /**
     * 可计数扫描次数、限制单次提取量的物品目标。
     */
    private static final class ItemTarget {
        final List<ItemStack> slots = new ArrayList<>();
        int scanCalls;
        final int extractLimit;

        ItemTarget(int extractLimit) {
            this.extractLimit = extractLimit;
        }

        TargetAdapter adapter() {
            return new TargetAdapter() {
                @Override
                public List<ItemStack> scan(boolean simulate) {
                    scanCalls++;
                    List<ItemStack> result = new ArrayList<>();
                    for (ItemStack slot : slots) {
                        if (!slot.isEmpty()) result.add(slot.copy());
                    }
                    return result;
                }

                @Override
                public ItemStack extract(IAEItemStack requested, boolean simulate) {
                    ItemStack wanted = requested.createItemStack();
                    int remaining = (int) Math.min(requested.getStackSize(), extractLimit);
                    ItemStack collected = ItemStack.EMPTY;
                    for (ItemStack slot : slots) {
                        if (remaining <= 0) break;
                        if (slot.isEmpty() || !ItemStack.areItemsEqual(slot, wanted)
                                || !ItemStack.areItemStackTagsEqual(slot, wanted)) {
                            continue;
                        }
                        int count = Math.min(remaining, slot.getCount());
                        slot.shrink(count);
                        remaining -= count;
                        if (collected.isEmpty()) {
                            collected = slot.copy();
                            collected.setCount(count);
                        } else {
                            collected.grow(count);
                        }
                    }
                    return collected.isEmpty() ? null : collected;
                }
            };
        }
    }

    /**
     * 可计数扫描次数、限制单次抽取量的流体目标。
     */
    private static final class FluidTarget {
        final List<FluidStack> tanks = new ArrayList<>();
        int scanCalls;
        final int extractLimit;

        FluidTarget(int extractLimit) {
            this.extractLimit = extractLimit;
        }

        FluidTargetAdapter adapter() {
            return new FluidTargetAdapter() {
                @Override
                public List<FluidStack> scan(boolean simulate) {
                    scanCalls++;
                    List<FluidStack> result = new ArrayList<>();
                    for (FluidStack tank : tanks) {
                        if (tank != null && tank.amount > 0) result.add(tank.copy());
                    }
                    return result;
                }

                @Override
                public FluidStack extract(IAEFluidStack requested, boolean simulate) {
                    FluidStack wanted = requested.getFluidStack();
                    if (wanted == null) return null;
                    int remaining = (int) Math.min(requested.getStackSize(), extractLimit);
                    FluidStack collected = null;
                    for (FluidStack tank : tanks) {
                        if (remaining <= 0) break;
                        if (tank == null || tank.amount <= 0 || !tank.isFluidEqual(wanted)) continue;
                        int count = Math.min(remaining, tank.amount);
                        tank.amount -= count;
                        remaining -= count;
                        if (collected == null) {
                            collected = tank.copy();
                            collected.amount = count;
                        } else {
                            collected.amount += count;
                        }
                    }
                    return collected;
                }
            };
        }
    }

    @Test
    void itemNetworkPartialFailureAndRecoveryRetainExactRemainder() throws Exception {
        Fixture fixture = new Fixture();
        boolean oldForce = AE2EnhancedConfig.server.recycler.forceHyperdimensionalStorage;
        AE2EnhancedConfig.server.recycler.forceHyperdimensionalStorage = false;
        try {
            RecyclerNetworkHandler handler = new RecyclerNetworkHandler(fixture.tile);
            BulkCollector collector = get(handler, "collector");
            collector.add(new ItemStack(Items.APPLE, 10));
            when(fixture.itemMonitor.injectItems(any(), eq(Actionable.MODULATE), any()))
                    .thenAnswer(invocation -> remainder((IAEItemStack) invocation.getArgument(0), 6))
                    .thenThrow(new IllegalStateException("injected fault"))
                    .thenReturn(null);

            flush(handler, "flushCollector");
            assertThat(fixture.itemNotifications).containsExactly(Arrays.asList(4L));
            assertThat(collector.drain()).extracting(IAEItemStack::getStackSize).containsExactly(6L);
            collector.add(new ItemStack(Items.APPLE, 6));

            flush(handler, "flushCollector");
            assertThat(fixture.itemNotifications).containsExactly(Arrays.asList(4L));
            assertThat(collector.drain()).extracting(IAEItemStack::getStackSize).containsExactly(6L);
            collector.add(new ItemStack(Items.APPLE, 6));

            flush(handler, "flushCollector");
            assertThat(fixture.itemNotifications).containsExactly(
                    Arrays.asList(4L), Arrays.asList(6L));
            assertThat(collector.isEmpty()).isTrue();
        } finally {
            AE2EnhancedConfig.server.recycler.forceHyperdimensionalStorage = oldForce;
        }
    }

    @Test
    void forgeSnapshotExcludesInputOnlySlots() {
        TileEntity owner = mock(TileEntity.class);
        ItemStackHandler inventory = new ItemStackHandler(2) {
            @Override
            public ItemStack extractItem(int slot, int amount, boolean simulate) {
                return slot == 0 ? ItemStack.EMPTY : super.extractItem(slot, amount, simulate);
            }
        };
        inventory.setStackInSlot(0, new ItemStack(Items.APPLE, 5));
        inventory.setStackInSlot(1, new ItemStack(Items.APPLE, 3));
        when(owner.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EnumFacing.UP))
                .thenReturn(inventory);
        ForgeItemHandlerAdapter adapter = new ForgeItemHandlerAdapter(owner, EnumFacing.UP);
        assertThat(adapter.scan(true)).extracting(ItemStack::getCount).containsExactly(3);
        assertThat(inventory.getStackInSlot(1).getCount()).isEqualTo(3);
    }

    @Test
    void forgeSnapshotReusesUnchangedCopiesAndRejectsInvalidTile() {
        TileEntity owner = mock(TileEntity.class);
        ItemStackHandler inventory = new ItemStackHandler(2);
        inventory.setStackInSlot(0, new ItemStack(Items.APPLE, 5));
        inventory.setStackInSlot(1, new ItemStack(Items.STICK, 3));
        when(owner.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EnumFacing.UP))
                .thenReturn(inventory);
        ForgeItemHandlerAdapter adapter = new ForgeItemHandlerAdapter(owner, EnumFacing.UP);
        List<ItemStack> first = adapter.scan(true);
        assertThat(adapter.scanSnapshot(first)).isSameAs(first);
        inventory.getStackInSlot(1).shrink(1);
        List<ItemStack> second = adapter.scanSnapshot(first);
        assertThat(second.get(0)).isSameAs(first.get(0));
        assertThat(first.get(1).getCount()).isEqualTo(3);
        assertThat(second.get(1).getCount()).isEqualTo(2);
        inventory.setStackInSlot(1, ItemStack.EMPTY);
        assertThat(adapter.scanSnapshot(second)).hasSize(1);
        when(owner.isInvalid()).thenReturn(true);
        assertThat(adapter.scan(true)).isEmpty();
        assertThat(adapter.extract(AEItemStack.fromItemStack(new ItemStack(Items.APPLE)), false).isEmpty()).isTrue();
        assertThat(inventory.getStackInSlot(0).getCount()).isEqualTo(5);
    }

    @Test
    void itemCrossTargetExtractionUsesDecreasingRemainingRequest() throws Exception {
        TileMENetworkRecycler node = mock(TileMENetworkRecycler.class);
        RecyclerNetworkHandler handler = new RecyclerNetworkHandler(node);
        RecyclerIndex index = get(handler, "index");
        Map<TargetManager.TargetRef, TargetAdapter> adapters = get(handler, "adapters");
        ItemDescriptor descriptor = new ItemDescriptor(new ItemStack(Items.APPLE));
        TargetManager.TargetRef first = target(1);
        TargetManager.TargetRef second = target(2);
        index.add(descriptor, first);
        index.add(descriptor, second);
        List<Long> requests = new ArrayList<>();
        TargetAdapter adapter = itemAdapter(requests);
        adapters.put(first, adapter);
        adapters.put(second, adapter);

        IAEItemStack request = AEItemStack.fromItemStack(new ItemStack(Items.APPLE, 10));
        assertThat(handler.extractItems(request, Actionable.MODULATE, null)).isNull();
        assertThat(requests).isEmpty();
        when(node.isActive()).thenReturn(true);
        IAEItemStack extracted = handler.extractItems(request, Actionable.MODULATE, null);

        assertThat(extracted.getStackSize()).isEqualTo(10);
        assertThat(requests).containsExactly(10L, 4L);
    }

    @Test
    void itemCollectScansOncePerTickAndMaintainsSnapshotIncrementally() throws Exception {
        RecyclerNetworkHandler handler = new RecyclerNetworkHandler(mock(TileMENetworkRecycler.class));
        Map<TargetManager.TargetRef, TargetAdapter> adapters = get(handler, "adapters");
        Map<TargetManager.TargetRef, RecyclerIndex.TargetAdapterSnapshot> snapshots = get(handler, "snapshots");
        BulkCollector collector = get(handler, "collector");
        set(handler, "tickCounter", 1);

        TargetManager.TargetRef ref = target(21);
        ItemTarget target = new ItemTarget(Integer.MAX_VALUE);
        target.slots.add(new ItemStack(Items.APPLE, 10));
        adapters.put(ref, target.adapter());

        collect(handler);

        assertThat(target.scanCalls).isEqualTo(1);
        assertThat(collector.drain()).extracting(IAEItemStack::getStackSize).containsExactly(10L);
        assertThat(snapshots.get(ref).contents).isEmpty();

        collect(handler);

        assertThat(target.scanCalls).isEqualTo(2);
        assertThat(collector.isEmpty()).isTrue();
    }

    @Test
    void itemCollectSnapshotTracksPartialExtractionWithoutRescan() throws Exception {
        RecyclerNetworkHandler handler = new RecyclerNetworkHandler(mock(TileMENetworkRecycler.class));
        Map<TargetManager.TargetRef, TargetAdapter> adapters = get(handler, "adapters");
        Map<TargetManager.TargetRef, RecyclerIndex.TargetAdapterSnapshot> snapshots = get(handler, "snapshots");
        BulkCollector collector = get(handler, "collector");
        set(handler, "tickCounter", 1);

        TargetManager.TargetRef ref = target(22);
        ItemTarget target = new ItemTarget(4);
        target.slots.add(new ItemStack(Items.APPLE, 10));
        adapters.put(ref, target.adapter());

        collect(handler);

        assertThat(target.scanCalls).isEqualTo(1);
        assertThat(collector.drain()).extracting(IAEItemStack::getStackSize).containsExactly(4L);
        assertThat(snapshots.get(ref).contents).extracting(ItemStack::getCount).containsExactly(6);

        collect(handler);

        assertThat(target.scanCalls).isEqualTo(2);
        assertThat(collector.isEmpty()).isTrue();
        assertThat(snapshots.get(ref).contents).extracting(ItemStack::getCount).containsExactly(6);
    }

    @Test
    void itemCollectDetectsContentChangeWithUnchangedTotal() throws Exception {
        RecyclerNetworkHandler handler = new RecyclerNetworkHandler(mock(TileMENetworkRecycler.class));
        Map<TargetManager.TargetRef, TargetAdapter> adapters = get(handler, "adapters");
        Map<TargetManager.TargetRef, RecyclerIndex.TargetAdapterSnapshot> snapshots = get(handler, "snapshots");
        BulkCollector collector = get(handler, "collector");
        set(handler, "tickCounter", 1);

        TargetManager.TargetRef ref = target(23);
        ItemTarget target = new ItemTarget(Integer.MAX_VALUE);
        target.slots.add(new ItemStack(Items.APPLE, 1));
        target.slots.add(new ItemStack(Items.BREAD, 4));
        adapters.put(ref, target.adapter());
        snapshots.put(ref, new RecyclerIndex.TargetAdapterSnapshot(Arrays.asList(
                new ItemStack(Items.APPLE, 4), new ItemStack(Items.BREAD, 1))));

        collect(handler);

        assertThat(target.scanCalls).isEqualTo(1);
        assertThat(collector.drain()).extracting(IAEItemStack::getStackSize)
                .containsExactlyInAnyOrder(1L, 4L);
        assertThat(snapshots.get(ref).contents).isEmpty();
    }

    @Test
    void fluidCollectScansOncePerTickAndMaintainsSnapshotIncrementally() throws Exception {
        RecyclerFluidNetworkHandler handler = new RecyclerFluidNetworkHandler(mock(TileMENetworkRecycler.class));
        Map<TargetManager.TargetRef, FluidTargetAdapter> adapters = get(handler, "adapters");
        Map<TargetManager.TargetRef, RecyclerFluidIndex.TargetAdapterSnapshot> snapshots = get(handler, "snapshots");
        FluidBulkCollector collector = get(handler, "collector");
        set(handler, "tickCounter", 1);

        TargetManager.TargetRef ref = target(24);
        FluidTarget target = new FluidTarget(300);
        target.tanks.add(new FluidStack(FluidRegistry.WATER, 1000));
        adapters.put(ref, target.adapter());

        collect(handler);

        assertThat(target.scanCalls).isEqualTo(1);
        assertThat(collector.drain()).extracting(IAEFluidStack::getStackSize).containsExactly(300L);
        assertThat(snapshots.get(ref).contents).extracting(stack -> stack.amount).containsExactly(700);

        collect(handler);

        assertThat(target.scanCalls).isEqualTo(2);
        assertThat(collector.isEmpty()).isTrue();
        assertThat(snapshots.get(ref).contents).extracting(stack -> stack.amount).containsExactly(700);
    }

    @Test
    void fluidCollectDetectsContentChangeWithUnchangedTotal() throws Exception {
        RecyclerFluidNetworkHandler handler = new RecyclerFluidNetworkHandler(mock(TileMENetworkRecycler.class));
        Map<TargetManager.TargetRef, FluidTargetAdapter> adapters = get(handler, "adapters");
        Map<TargetManager.TargetRef, RecyclerFluidIndex.TargetAdapterSnapshot> snapshots = get(handler, "snapshots");
        FluidBulkCollector collector = get(handler, "collector");
        set(handler, "tickCounter", 1);

        TargetManager.TargetRef ref = target(25);
        FluidTarget target = new FluidTarget(Integer.MAX_VALUE);
        target.tanks.add(new FluidStack(FluidRegistry.WATER, 200));
        target.tanks.add(new FluidStack(FluidRegistry.LAVA, 800));
        adapters.put(ref, target.adapter());
        snapshots.put(ref, new RecyclerFluidIndex.TargetAdapterSnapshot(Arrays.asList(
                new FluidStack(FluidRegistry.WATER, 600), new FluidStack(FluidRegistry.LAVA, 400))));

        collect(handler);

        assertThat(target.scanCalls).isEqualTo(1);
        assertThat(collector.drain()).extracting(IAEFluidStack::getStackSize)
                .containsExactlyInAnyOrder(200L, 800L);
        assertThat(snapshots.get(ref).contents).isEmpty();
    }

    private static final class Fixture {
        final TileMENetworkRecycler tile = mock(TileMENetworkRecycler.class);
        final World world = mock(World.class);
        final AENetworkProxy proxy = mock(AENetworkProxy.class);
        final IGrid grid = mock(IGrid.class);
        final IStorageGrid storage = mock(IStorageGrid.class);
        final IMEMonitor<IAEItemStack> itemMonitor = mock(IMEMonitor.class);
        final IMEMonitor<IAEFluidStack> fluidMonitor = mock(IMEMonitor.class);
        final List<List<Long>> itemNotifications = new ArrayList<>();
        final List<List<Long>> fluidNotifications = new ArrayList<>();

        Fixture() throws Exception {
            net.minecraft.world.WorldProvider provider = mock(net.minecraft.world.WorldProvider.class);
            when(provider.getDimension()).thenReturn(0);
            Field worldProvider = World.class.getDeclaredField("provider");
            worldProvider.setAccessible(true);
            worldProvider.set(world, provider);
            when(tile.getProxy()).thenReturn(proxy);
            when(tile.getWorld()).thenReturn(world);
            when(proxy.getGrid()).thenReturn(grid);
            when(grid.getCache(IStorageGrid.class)).thenReturn(storage);
            when(storage.getInventory(AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class)))
                    .thenReturn(itemMonitor);
            when(storage.getInventory(AEApi.instance().storage().getStorageChannel(IFluidStorageChannel.class)))
                    .thenReturn(fluidMonitor);
            doAnswer(invocation -> {
                Iterable<IAEItemStack> changes = invocation.getArgument(1);
                List<Long> amounts = new ArrayList<>();
                changes.forEach(change -> amounts.add(change.getStackSize()));
                itemNotifications.add(amounts);
                return null;
            }).when(storage).postAlterationOfStoredItems(
                    eq(AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class)),
                    any(Iterable.class), any(IActionSource.class));
            doAnswer(invocation -> {
                Iterable<IAEFluidStack> changes = invocation.getArgument(1);
                List<Long> amounts = new ArrayList<>();
                changes.forEach(change -> amounts.add(change.getStackSize()));
                fluidNotifications.add(amounts);
                return null;
            }).when(storage).postAlterationOfStoredItems(
                    eq(AEApi.instance().storage().getStorageChannel(IFluidStorageChannel.class)),
                    any(Iterable.class), any(IActionSource.class));
        }
    }
}

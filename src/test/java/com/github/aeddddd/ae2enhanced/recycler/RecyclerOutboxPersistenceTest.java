package com.github.aeddddd.ae2enhanced.recycler;

import appeng.api.AEApi;
import appeng.api.networking.IGrid;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.channels.IFluidStorageChannel;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.me.helpers.AENetworkProxy;
import com.github.aeddddd.ae2enhanced.runtime.RuntimeScopes;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import com.github.aeddddd.ae2enhanced.tile.TileAENetworkBase;
import com.github.aeddddd.ae2enhanced.util.compat.Ae2fcFluidHelper;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RecyclerOutboxPersistenceTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
        if (net.minecraft.tileentity.TileEntity.getKey(TileMENetworkRecycler.class) == null) {
            net.minecraft.tileentity.TileEntity.register(
                    "ae2enhanced:me_network_recycler", TileMENetworkRecycler.class);
        }
    }

    private static RecyclerNetworkHandler itemHandler(TileMENetworkRecycler tile) throws Exception {
        return get(tile, "networkHandler");
    }

    private static RecyclerFluidNetworkHandler fluidHandler(TileMENetworkRecycler tile) throws Exception {
        return get(tile, "fluidNetworkHandler");
    }

    private static BulkCollector items(TileMENetworkRecycler tile) throws Exception {
        return get(itemHandler(tile), "collector");
    }

    private static FluidBulkCollector fluids(TileMENetworkRecycler tile) throws Exception {
        return get(fluidHandler(tile), "collector");
    }

    private static void flush(Object handler) throws Exception {
        Method method = handler.getClass().getDeclaredMethod("flushCollector");
        method.setAccessible(true);
        method.invoke(handler);
    }

    private static IAEItemStack itemRemainder(IAEItemStack input, long amount) {
        IAEItemStack result = input.copy();
        result.setStackSize(amount);
        return result;
    }

    private static IAEFluidStack fluidRemainder(IAEFluidStack input, long amount) {
        IAEFluidStack result = input.copy();
        result.setStackSize(amount);
        return result;
    }

    @SuppressWarnings("unchecked")
    private static <T> T get(Object target, String fieldName) throws Exception {
        Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        return (T) field.get(target);
    }

    @BeforeEach
    void startScope() {
        RuntimeScopes.currentServer().ifPresent(scope -> {
            scope.close();
            RuntimeScopes.releaseServer();
        });
        RuntimeScopes.startServer();
    }

    @AfterEach
    void closeScope() {
        RuntimeScopes.closeServer();
        RuntimeScopes.releaseServer();
    }

    @Test
    void missingFluidDropProviderDoesNotCrashBreak() throws Exception {
        TileMENetworkRecycler tile = new TileMENetworkRecycler();
        new NetworkFixture(tile);
        fluids(tile).add(new FluidStack(FluidRegistry.WATER, 4000));
        // The unit-test JVM has no Forge Loader. Model a completed negative capability lookup.
        Field checked = Ae2fcFluidHelper.class.getDeclaredField("checked");
        Field loaded = Ae2fcFluidHelper.class.getDeclaredField("loaded");
        checked.setAccessible(true);
        loaded.setAccessible(true);
        boolean previousCheck = checked.getBoolean(null);
        boolean previousLoad = loaded.getBoolean(null);
        try {
            checked.setBoolean(null, true);
            loaded.setBoolean(null, false);
            tile.dropContents();
            assertThat(fluids(tile).isEmpty()).isTrue();
        } finally {
            loaded.setBoolean(null, previousLoad);
            checked.setBoolean(null, previousCheck);
        }
    }

    @Test
    void fluidDropMillibucketsSurviveVanillaEntityStackSerialization() throws Exception {
        World world = new NetworkFixture(new TileMENetworkRecycler()).world;
        ItemStack packed = new ItemStack(Items.APPLE, 4000);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("Fluid", "water");
        packed.setTagCompound(tag);
        List<Integer> recovered = new ArrayList<>();
        when(world.spawnEntity(any())).thenAnswer(call -> {
            EntityItem entity = call.getArgument(0);
            ItemStack part = new ItemStack(entity.getItem().writeToNBT(new NBTTagCompound()));
            assertThat(part.getTagCompound()).isEqualTo(tag);
            assertThat(part.getCount()).isBetween(1, part.getMaxStackSize());
            recovered.add(part.getCount());
            return true;
        });
        assertThat(RecyclerFluidNetworkHandler.spawnFluidDrops(world, BlockPos.ORIGIN, packed, 4000)).isTrue();
        assertThat(recovered.stream().mapToInt(Integer::intValue).sum()).isEqualTo(4000);
    }

    @Test
    void breakSplitsLargeOutboxIntoPersistentStacks() throws Exception {
        TileMENetworkRecycler tile = new TileMENetworkRecycler();
        NetworkFixture fixture = new NetworkFixture(tile);
        List<Integer> counts = new ArrayList<>();
        when(fixture.world.spawnEntity(any())).thenAnswer(call -> {
            EntityItem entity = call.getArgument(0);
            counts.add(entity.getItem().getCount());
            return true;
        });
        items(tile).add(new ItemStack(Items.APPLE, 300));
        tile.dropContents();
        tile.dropContents();
        assertThat(counts).containsExactly(64, 64, 64, 64, 44);
    }

    @Test
    void legacyTileWithoutOutboxLoadsAsEmpty() throws Exception {
        TileMENetworkRecycler tile = new TileMENetworkRecycler();
        NBTTagCompound legacy = new NBTTagCompound();
        legacy.setString("id", "ae2enhanced:me_network_recycler");

        tile.readFromNBT(legacy);

        NBTTagCompound saved = tile.writeToNBT(new NBTTagCompound());
        NBTTagCompound outbox = saved.getCompoundTag("RecyclerOutbox");
        assertThat(outbox.getInteger("Version")).isEqualTo(1);
        assertThat(outbox.getTagList("Items", Constants.NBT.TAG_COMPOUND).tagCount()).isZero();
        assertThat(outbox.getTagList("Fluids", Constants.NBT.TAG_COMPOUND).tagCount()).isZero();
    }

    @Test
    void unknownEntriesSurviveReadWriteWithoutBlockingKnownEntries() {
        TileMENetworkRecycler tile = new TileMENetworkRecycler();
        NBTTagCompound outbox = new NBTTagCompound();
        outbox.setInteger("Version", 1);
        NBTTagCompound unknownItem = new NBTTagCompound();
        unknownItem.setString("id", "missing_mod:item");
        unknownItem.setLong("Cnt", 12);
        unknownItem.setString("Future", "keep");
        NBTTagCompound unknownFluid = new NBTTagCompound();
        unknownFluid.setString("FluidName", "missing_mod:fluid");
        unknownFluid.setLong("Cnt", 34);
        unknownFluid.setString("Future", "keep");
        net.minecraft.nbt.NBTTagList itemList = new net.minecraft.nbt.NBTTagList();
        itemList.appendTag(unknownItem);
        outbox.setTag("Items", itemList);
        net.minecraft.nbt.NBTTagList fluidList = new net.minecraft.nbt.NBTTagList();
        fluidList.appendTag(unknownFluid);
        outbox.setTag("Fluids", fluidList);
        NBTTagCompound root = new NBTTagCompound();
        root.setTag("RecyclerOutbox", outbox);

        tile.readFromNBT(root);
        NBTTagCompound rewritten = tile.writeToNBT(new NBTTagCompound())
                .getCompoundTag("RecyclerOutbox");

        assertThat(rewritten.getTagList("Items", Constants.NBT.TAG_COMPOUND).getCompoundTagAt(0))
                .isEqualTo(unknownItem);
        assertThat(rewritten.getTagList("Fluids", Constants.NBT.TAG_COMPOUND).getCompoundTagAt(0))
                .isEqualTo(unknownFluid);
    }

    @Test
    void futureOutboxVersionIsFrozenVerbatim() {
        TileMENetworkRecycler tile = new TileMENetworkRecycler();
        NBTTagCompound outbox = new NBTTagCompound();
        outbox.setInteger("Version", 99);
        outbox.setString("FuturePayload", "must-survive");
        NBTTagCompound root = new NBTTagCompound();
        root.setTag("RecyclerOutbox", outbox);

        tile.readFromNBT(root);

        assertThat(tile.writeToNBT(new NBTTagCompound()).getCompoundTag("RecyclerOutbox"))
                .isEqualTo(outbox);
    }

    private static final class NetworkFixture {
        final World world = mock(World.class);
        final AENetworkProxy proxy = mock(AENetworkProxy.class);
        final IMEMonitor<IAEItemStack> itemMonitor = mock(IMEMonitor.class);
        final IMEMonitor<IAEFluidStack> fluidMonitor = mock(IMEMonitor.class);

        NetworkFixture(TileMENetworkRecycler tile) throws Exception {
            WorldProvider provider = mock(WorldProvider.class);
            when(provider.getDimension()).thenReturn(0);
            Field worldProvider = World.class.getDeclaredField("provider");
            worldProvider.setAccessible(true);
            worldProvider.set(world, provider);
            when(world.getBlockState(any(BlockPos.class)))
                    .thenReturn(net.minecraft.init.Blocks.STONE.getDefaultState());
            tile.setWorld(world);
            tile.setPos(BlockPos.ORIGIN);
            Field proxyField = TileAENetworkBase.class.getDeclaredField("proxy");
            proxyField.setAccessible(true);
            proxyField.set(tile, proxy);
            IGrid grid = mock(IGrid.class);
            IStorageGrid storage = mock(IStorageGrid.class);
            when(proxy.getGrid()).thenReturn(grid);
            when(grid.getCache(IStorageGrid.class)).thenReturn(storage);
            when(storage.getInventory(AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class)))
                    .thenReturn(itemMonitor);
            when(storage.getInventory(AEApi.instance().storage().getStorageChannel(IFluidStorageChannel.class)))
                    .thenReturn(fluidMonitor);
        }
    }
}

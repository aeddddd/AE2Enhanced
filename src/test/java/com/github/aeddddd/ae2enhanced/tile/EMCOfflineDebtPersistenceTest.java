package com.github.aeddddd.ae2enhanced.tile;

import appeng.api.networking.IGrid;
import appeng.api.networking.events.MENetworkCellArrayUpdate;
import appeng.me.GridAccessException;
import appeng.me.helpers.AENetworkProxy;
import com.github.aeddddd.ae2enhanced.config.AE2EnhancedConfig;
import com.github.aeddddd.ae2enhanced.storage.EmcStorage;
import com.github.aeddddd.ae2enhanced.storage.EmcStoragePort;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class EMCOfflineDebtPersistenceTest {

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @AfterEach
    void resetEmcPort() {
        EmcStoragePort.shutdown();
    }

    private static EMCInventoryHandler handler(TileEMCInterface tile) throws Exception {
        Field field = TileEMCInterface.class.getDeclaredField("handler");
        field.setAccessible(true);
        return (EMCInventoryHandler) field.get(tile);
    }

    private static void seed(TileEMCInterface tile, UUID owner, long debt) throws Exception {
        Field uuid = TileEMCInterface.class.getDeclaredField("ownerUUID");
        uuid.setAccessible(true);
        uuid.set(tile, owner);
        NBTTagCompound nbt = new NBTTagCompound();
        nbt.setString("PendingOfflineEmc", Long.toString(debt));
        handler(tile).readPendingOfflineEmc(nbt);
    }

    private static World mockWorld() {
        World world = mock(World.class);
        when(world.getBlockState(net.minecraft.util.math.BlockPos.ORIGIN))
                .thenReturn(net.minecraft.init.Blocks.AIR.getDefaultState());
        return world;
    }

    @Test
    void debtRoundTripAndMissingLegacyKeyAreUnambiguous() throws Exception {
        TileEMCInterface tile = new TileEMCInterface();
        EMCInventoryHandler handler = handler(tile);
        NBTTagCompound nbt = new NBTTagCompound();
        nbt.setString("PendingOfflineEmc", "9223372036854775807");
        handler.readPendingOfflineEmc(nbt);

        NBTTagCompound written = new NBTTagCompound();
        handler.writePendingOfflineEmc(written);
        assertThat(written.getString("PendingOfflineEmc")).isEqualTo("9223372036854775807");

        TileEMCInterface restored = new TileEMCInterface();
        EMCInventoryHandler restoredHandler = handler(restored);
        restoredHandler.readPendingOfflineEmc(written);
        assertThat(restoredHandler.getPendingOfflineEmc()).isEqualTo(Long.MAX_VALUE);

        restoredHandler.readPendingOfflineEmc(new NBTTagCompound());
        assertThat(restoredHandler.hasPendingOfflineEmc()).isFalse();
    }

    @Test
    void overLongDebtIsRejectedWithoutTruncatingOrClearingIt() throws Exception {
        TileEMCInterface tile = new TileEMCInterface();
        seed(tile, UUID.randomUUID(), 700L);
        NBTTagCompound invalid = new NBTTagCompound();
        invalid.setString("PendingOfflineEmc", "9223372036854775808");

        assertThatThrownBy(() -> handler(tile).readPendingOfflineEmc(invalid))
                .isInstanceOf(IllegalArgumentException.class)
                .hasCauseInstanceOf(NumberFormatException.class);
        assertThat(handler(tile).getPendingOfflineEmc()).isEqualTo(700L);
    }

    @Test
    void failedChunkUnloadFlushRetainsDebtAndRejectsRebinding() throws Exception {
        TileEMCInterface tile = new TestTile();
        tile.setWorld(mockWorld());
        UUID original = UUID.randomUUID();
        seed(tile, original, 900L);

        tile.onChunkUnload();
        assertThat(tile.getOwnerUUID()).isEqualTo(original);
        assertThat(handler(tile).getPendingOfflineEmc()).isEqualTo(900L);

        EntityPlayer other = mock(EntityPlayer.class);
        when(other.getUniqueID()).thenReturn(UUID.randomUUID());
        tile.setOwner(other);
        assertThat(tile.getOwnerUUID()).isEqualTo(original);
        assertThat(handler(tile).getPendingOfflineEmc()).isEqualTo(900L);
    }

    @Test
    void successfulOfflineFlushInvalidatesBothDebtAndCachedProvider() throws Exception {
        TestTile tile = new TestTile();
        tile.setWorld(mockWorld());
        tile.setPos(net.minecraft.util.math.BlockPos.ORIGIN);
        UUID owner = UUID.randomUUID();
        seed(tile, owner, 700L);
        EmcStorage storage = mock(EmcStorage.class);
        Object oldSnapshot = new Object();
        Object reloadedSnapshot = new Object();
        when(storage.getKnowledgeProvider(owner)).thenReturn(oldSnapshot, reloadedSnapshot);
        when(storage.subtractEmcOffline(owner, 700L)).thenReturn(true);

        try (EmcStoragePort.Registration ignored = EmcStoragePort.register(storage)) {
            assertThat(tile.getKnowledgeProvider()).isSameAs(oldSnapshot);
            handler(tile).flushPendingOfflineEmc();

            assertThat(handler(tile).getPendingOfflineEmc()).isZero();
            assertThat(tile.getKnowledgeProvider()).isSameAs(reloadedSnapshot);
            verify(storage).subtractEmcOffline(owner, 700L);
        }
    }

    @Test
    void failedOfflineFlushRetainsDebtAndOriginalSnapshot() throws Exception {
        TestTile tile = new TestTile();
        tile.setWorld(mockWorld());
        tile.setPos(net.minecraft.util.math.BlockPos.ORIGIN);
        UUID owner = UUID.randomUUID();
        seed(tile, owner, 700L);
        EmcStorage storage = mock(EmcStorage.class);
        Object snapshot = new Object();
        when(storage.getKnowledgeProvider(owner)).thenReturn(snapshot);
        when(storage.subtractEmcOffline(owner, 700L)).thenReturn(false);

        try (EmcStoragePort.Registration ignored = EmcStoragePort.register(storage)) {
            Object original = tile.getKnowledgeProvider();
            handler(tile).flushPendingOfflineEmc();

            assertThat(handler(tile).getPendingOfflineEmc()).isEqualTo(700L);
            assertThat(tile.getKnowledgeProvider()).isSameAs(original);
        }
    }

    @Test
    void closingCurrentRegistrationDoesNotReviveSupersededAdapter() {
        EmcStorage first = mock(EmcStorage.class);
        EmcStorage second = mock(EmcStorage.class);
        when(first.isAvailable()).thenReturn(true);
        when(second.isAvailable()).thenReturn(true);

        EmcStoragePort.Registration firstRegistration = EmcStoragePort.register(first);
        assertThat(EmcStoragePort.isAvailable()).isTrue();
        EmcStoragePort.Registration secondRegistration = EmcStoragePort.register(second);
        assertThat(firstRegistration.isCurrentForTest()).isFalse();
        secondRegistration.close();
        assertThat(EmcStoragePort.isAvailable()).isFalse();
        firstRegistration.close();
        assertThat(EmcStoragePort.isAvailable()).isFalse();
    }

    @Test
    void reverseRegistrationCloseNeverRevivesAClosedAdapter() {
        EmcStorage first = mock(EmcStorage.class);
        EmcStorage second = mock(EmcStorage.class);
        EmcStoragePort.Registration firstRegistration = EmcStoragePort.register(first);
        EmcStoragePort.Registration secondRegistration = EmcStoragePort.register(second);
        firstRegistration.close();
        secondRegistration.close();
        assertThat(EmcStoragePort.isAvailable()).isFalse();
        assertThat(EmcStoragePort.getKnowledgeProvider(UUID.randomUUID())).isNull();
    }

    @Test
    void balanceChangesRefreshWholeCellViewOnThrottle() {
        TestTile tile = new TestTile();
        World world = mock(World.class);
        when(world.getTotalWorldTime()).thenReturn(100L);
        tile.setWorld(world);
        tile.markEmcBalanceDirty();
        tile.update();
        tile.markEmcBalanceDirty();
        tile.update();
        verify(tile.grid, times(1)).postEvent(org.mockito.ArgumentMatchers.any(MENetworkCellArrayUpdate.class));

        when(world.getTotalWorldTime())
                .thenReturn(100L + AE2EnhancedConfig.server.emcInterface.syncIntervalTicks);
        tile.update();
        verify(tile.grid, times(2)).postEvent(org.mockito.ArgumentMatchers.any(MENetworkCellArrayUpdate.class));
    }

    @Test
    void serverStoppingFlushAttemptsLoadedOfflineDebtWithoutClearingFailure() throws Exception {
        TileEMCInterface tile = new TestTile();
        tile.setWorld(mockWorld());
        UUID owner = UUID.randomUUID();
        seed(tile, owner, 700L);
        tile.validate();
        try {
            TileEMCInterface.flushAllPendingOfflineEmc();
            assertThat(tile.getOwnerUUID()).isEqualTo(owner);
            assertThat(handler(tile).getPendingOfflineEmc()).isEqualTo(700L);
        } finally {
            tile.invalidate();
        }
    }

    private static final class TestTile extends TileEMCInterface {
        private final AENetworkProxy proxy = mock(AENetworkProxy.class);
        private final IGrid grid = mock(IGrid.class);

        private TestTile() {
            try {
                when(proxy.getGrid()).thenReturn(grid);
            } catch (GridAccessException e) {
                throw new AssertionError(e);
            }
        }

        @Override
        public AENetworkProxy getProxy() {
            return proxy;
        }
    }
}

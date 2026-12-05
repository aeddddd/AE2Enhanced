package com.github.aeddddd.ae2enhanced.tile;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TileAENetworkBaseTest {
    @Test
    void syncClientStateOnlyUpdatesWhenPowerOrActivityChanges() {
        TileComputationCore probe = new TileComputationCore();

        assertEquals(0, probe.clientFlags);
        probe.syncClientState(true, false);
        assertEquals(1, probe.clientFlags);
        probe.syncClientState(true, false);
        assertEquals(1, probe.clientFlags);
        probe.syncClientState(true, true);
        assertEquals(3, probe.clientFlags);
        probe.syncClientState(false, false);
        assertEquals(0, probe.clientFlags);
    }

    @Test
    void syncClientStateBroadcastsOnlyActualChanges() {
        World world = mock(World.class);
        IBlockState state = mock(IBlockState.class);
        BlockPos pos = new BlockPos(1, 2, 3);
        when(world.getBlockState(pos)).thenReturn(state);
        TileComputationCore probe = new TileComputationCore();
        probe.setWorld(world);
        probe.setPos(pos);

        probe.syncClientState(true, false);
        probe.syncClientState(true, false);
        probe.syncClientState(true, true);

        verify(world, times(2)).notifyBlockUpdate(pos, state, state, 2);
    }
}

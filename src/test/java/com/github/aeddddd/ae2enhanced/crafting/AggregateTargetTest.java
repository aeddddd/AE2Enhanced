package com.github.aeddddd.ae2enhanced.crafting;

import appeng.helpers.IInterfaceHost;
import appeng.helpers.DualityInterface;
import appeng.api.util.IConfigManager;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import io.github.phantamanta44.threng.tile.TileAggregator;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AggregateTargetTest {
    @Test
    void onlyLoadedOutputFacesFeedingTheThreeSlotAggregatorBlockBatching() {
        AE2TestBootstrap.boot();
        IInterfaceHost host = mock(IInterfaceHost.class);
        DualityInterface duality = mock(DualityInterface.class);
        when(host.getInterfaceDuality()).thenReturn(duality);
        when(duality.getHost()).thenReturn(host);
        when(duality.getConfigManager()).thenReturn(mock(IConfigManager.class));
        TileEntity tile = new TileEntity() {};
        World world = mock(World.class);
        tile.setWorld(world);
        tile.setPos(BlockPos.ORIGIN);
        when(host.getTileEntity()).thenReturn(tile);
        when(host.getTargets()).thenReturn(EnumSet.of(EnumFacing.UP));
        when(world.getTileEntity(BlockPos.ORIGIN.up())).thenReturn(new TileAggregator());
        assertThat(AggregateCraftingService.isBatchTarget(host)).isTrue();
        when(world.isBlockLoaded(BlockPos.ORIGIN.up())).thenReturn(true);
        assertThat(AggregateCraftingService.isBatchTarget(host)).isFalse();
        assertThat(AggregateCraftingService.isBatchTarget(duality)).isFalse();
        when(host.getTargets()).thenReturn(EnumSet.of(EnumFacing.DOWN));
        assertThat(AggregateCraftingService.isBatchTarget(host)).isTrue();
    }
}

package com.github.aeddddd.ae2enhanced.pathing;

import appeng.api.networking.GridFlags;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridConnection;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IMachineSet;
import appeng.api.util.IReadOnlyCollection;
import appeng.me.GridConnection;
import appeng.me.GridNode;
import appeng.me.pathfinding.IPathItem;
import appeng.tile.networking.TileController;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class ChannelAccountingTest {
    @SafeVarargs
    private static <T> IReadOnlyCollection<T> options(T... values) {
        IReadOnlyCollection<T> items = mock(IReadOnlyCollection.class);
        when(items.iterator()).thenAnswer(call -> Arrays.asList(values).iterator());
        return items;
    }

    @Test
    void siblingDevicesShareOneUpstreamBottleneck() {
        assertEquals(1, channelsForSiblings(1, false));
        assertEquals(2, channelsForSiblings(32, false));
    }

    @Test
    void blockedCompressedDeviceDoesNotConsumeTheLastChannel() {
        assertEquals(1, channelsForSiblings(1, true));
    }

    private static int channelsForSiblings(int capacity, boolean blocked) {
        IGrid grid = mock(IGrid.class);
        GridNode controller = mock(GridNode.class);
        IMachineSet controllers = mock(IMachineSet.class);
        when(grid.getMachines(TileController.class)).thenReturn(controllers);
        when(controllers.iterator()).thenAnswer(call -> Collections.<IGridNode>singleton(controller).iterator());
        GridNode trunk = mock(GridNode.class, withSettings().extraInterfaces(IEnhancedPathItem.class));
        when(trunk.getFlags()).thenReturn(EnumSet.of(capacity > 8 ? GridFlags.DENSE_CAPACITY : GridFlags.PREFERRED));
        when(((IEnhancedPathItem) trunk).ae2enhanced$getMaxChannels()).thenReturn(capacity);
        GridConnection root = connection(trunk);
        when(root.getOtherSide(controller)).thenReturn(trunk);
        IReadOnlyCollection<IGridConnection> roots = options(root);
        when(controller.getConnections()).thenReturn(roots);
        GridNode first = device(trunk);
        if (blocked) {
            when(first.getFlags()).thenReturn(EnumSet.of(GridFlags.REQUIRE_CHANNEL, GridFlags.COMPRESSED_CHANNEL));
            when(((IEnhancedPathItem) first).ae2enhanced$getSubtreeAllowsCompressedChannels()).thenReturn(false);
        }
        GridNode second = device(trunk);
        GridConnection left = connection(first);
        GridConnection right = connection(second);
        when(left.getControllerRoute()).thenReturn(trunk);
        when(right.getControllerRoute()).thenReturn(trunk);
        IReadOnlyCollection<IPathItem> branches = options(left, right);
        when(trunk.getPossibleOptions()).thenReturn(branches);
        EnhancedPathingCalculation calc = new EnhancedPathingCalculation(grid);
        calc.compute();
        verify((IEnhancedPathItem) first).ae2enhanced$propagateChannelsUpwards(!blocked);
        verify((IEnhancedPathItem) second).ae2enhanced$propagateChannelsUpwards(blocked || capacity > 1);
        return calc.getChannelsInUse();
    }

    private static GridConnection connection(GridNode child) {
        GridConnection edge = mock(GridConnection.class, withSettings().extraInterfaces(IEnhancedPathItem.class));
        IReadOnlyCollection<IPathItem> children = options(child);
        when(edge.getPossibleOptions()).thenReturn(children);
        when(edge.getFlags()).thenReturn(EnumSet.noneOf(GridFlags.class));
        when(child.getControllerRoute()).thenReturn(edge);
        return edge;
    }

    private static GridNode device(GridNode trunk) {
        GridNode device = mock(GridNode.class, withSettings().extraInterfaces(IEnhancedPathItem.class));
        when(device.getFlags()).thenReturn(EnumSet.of(GridFlags.REQUIRE_CHANNEL));
        IReadOnlyCollection<IPathItem> children = options();
        when(device.getPossibleOptions()).thenReturn(children);
        IEnhancedPathItem item = (IEnhancedPathItem) device;
        when(item.ae2enhanced$getHighestSimilarAncestor()).thenReturn(trunk);
        when(item.ae2enhanced$getMaxChannels()).thenReturn(8);
        return device;
    }

    @Test
    void nativeCounterSaturatesOnlyAtIntBoundary() {
        assertEquals(0, EnhancedPathingCalculation.reportedChannelBlocks(0));
        assertEquals(256, EnhancedPathingCalculation.reportedChannelBlocks(32 * 8));
        assertEquals(Integer.MAX_VALUE, EnhancedPathingCalculation.reportedChannelBlocks(50000L * 50000));
    }
}

package com.github.aeddddd.ae2enhanced.tile.network;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridConnection;
import appeng.api.networking.IGridNode;
import appeng.util.inv.IAEAppEngInventory;
import com.github.aeddddd.ae2enhanced.tile.TileWirelessChannelTransmitter;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.*;

class WirelessChannelLifecycleTest {
    private final WirelessChannelConnectionRegistry registry = new WirelessChannelConnectionRegistry();
    private final IGridNode receiver = mock(IGridNode.class, RETURNS_DEEP_STUBS);
    private final IGridNode transmitter = mock(IGridNode.class, RETURNS_DEEP_STUBS);
    private final IGridConnection edge = mock(IGridConnection.class);
    private final IAEAppEngInventory parent = mock(IAEAppEngInventory.class);

    @Test
    void retriesEvenWithoutAnEdgeAndStopsOnCardRemoval() {
        registry.track(receiver, parent);
        registry.retryReceivers((node, owner) -> {
            assertThat(owner).isSameAs(parent);
            registry.register(node, edge);
        });
        assertThat(registry.get(receiver)).isSameAs(edge);
        registry.destroy(receiver);
        verify(edge).destroy();
        registry.retryReceivers((node, owner) -> fail("removed card retried"));
    }

    @Test
    void unloadingTransmitterKeepsReceiverPendingUntilItAlsoUnloads() {
        when(transmitter.getMachine()).thenReturn(mock(TileWirelessChannelTransmitter.class));
        when(edge.a()).thenReturn(receiver);
        when(edge.b()).thenReturn(transmitter);
        registry.track(receiver, parent);
        registry.register(receiver, edge);
        registry.forget(transmitter);
        assertThat(registry.get(receiver)).isNull();
        verify(edge, never()).destroy();
        registry.retryReceivers((node, owner) -> registry.register(node, edge));
        assertThat(registry.get(receiver)).isSameAs(edge);
        registry.forget(receiver);
        registry.retryReceivers((node, owner) -> fail("unloaded receiver retried"));
        assertThat(registry.connectionCount()).isZero();
    }

    @Test
    void oneSidedEdgeIsRetriedAfterFailedDestruction() {
        when(edge.a()).thenReturn(receiver);
        when(edge.b()).thenReturn(transmitter);
        when(receiver.getConnections().contains(edge)).thenReturn(true);
        doThrow(new IllegalStateException("retry")).doNothing().when(edge).destroy();
        registry.register(receiver, edge);
        assertThat(registry.destroy(receiver)).isFalse();
        assertThat(registry.awaitingCleanup(receiver)).isTrue();
        registry.retryCleanup();
        verify(edge, times(2)).destroy();
        assertThat(registry.awaitingCleanup(receiver)).isFalse();
    }

    @Test
    void closingScopeDropsPendingReceiversWithoutConnections() {
        registry.track(receiver, parent);
        registry.close();
        registry.retryReceivers((node, owner) -> fail("closed scope retried"));
        assertThat(registry.connectionCount()).isZero();
    }

    @Test
    void detachedEdgeAndSeparatedGridsAreInvalid() {
        IGrid grid = mock(IGrid.class);
        when(edge.a()).thenReturn(receiver);
        when(edge.b()).thenReturn(transmitter);
        when(receiver.getGrid()).thenReturn(grid);
        when(transmitter.getGrid()).thenReturn(grid);
        when(receiver.getConnections().contains(edge)).thenReturn(true);
        when(transmitter.getConnections().contains(edge)).thenReturn(true);
        assertThat(WirelessChannelConnectionHelper.isConnectionValid(edge)).isTrue();
        when(transmitter.getGrid()).thenReturn(mock(IGrid.class));
        assertThat(WirelessChannelConnectionHelper.isConnectionValid(edge)).isFalse();
        when(transmitter.getGrid()).thenReturn(grid);
        when(receiver.getConnections().contains(edge)).thenReturn(false);
        assertThat(WirelessChannelConnectionHelper.isConnectionValid(edge)).isFalse();
    }
}

package com.github.aeddddd.ae2enhanced.tile.network;

import appeng.api.networking.IGridConnection;
import appeng.api.networking.IGridNode;
import appeng.util.inv.IAEAppEngInventory;
import com.github.aeddddd.ae2enhanced.tile.TileWirelessChannelTransmitter;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.runtime.RuntimeScopes;

import javax.annotation.Nullable;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;

/** 单个服务器生命周期内的无线接收节点连接索引。 */
public final class WirelessChannelConnectionRegistry implements AutoCloseable {

    private final Map<IGridNode, IGridConnection> connections = new HashMap<>();
    private final Map<IGridNode, IAEAppEngInventory> receivers = new HashMap<>();
    private final Map<IGridNode, IGridConnection> cleanup = new HashMap<>();

    boolean awaitingCleanup(IGridNode node) {
        return cleanup.containsKey(node);
    }

    boolean retire(IGridNode node, IGridConnection edge) {
        if (detached(edge)) return true;
        if (destroySafely(edge, "wireless connection")) return true;
        if (edge.a() != null && edge.b() != null && !detached(edge)) cleanup.put(node, edge);
        return false;
    }

    private static boolean detached(IGridConnection edge) {
        IGridNode a = edge.a();
        IGridNode b = edge.b();
        return a != null && b != null && a.getConnections() != null && b.getConnections() != null
                && !a.getConnections().contains(edge) && !b.getConnections().contains(edge);
    }

    void retryCleanup() {
        for (IGridNode node : new ArrayList<>(cleanup.keySet())) {
            IGridConnection edge = cleanup.get(node);
            if (edge != null && retire(node, edge)) cleanup.remove(node, edge);
        }
    }

    void track(IGridNode node, IAEAppEngInventory parent) {
        receivers.put(node, parent);
    }

    void retryReceivers(BiConsumer<IGridNode, IAEAppEngInventory> retry) {
        for (IGridNode node : new ArrayList<>(receivers.keySet())) {
            IAEAppEngInventory parent = receivers.get(node);
            if (parent != null) retry.accept(node, parent);
        }
    }

    // AE2 destroys the actual edges during proxy invalidation.
    void forget(IGridNode node) {
        cleanup.remove(node);
        receivers.remove(node);
        connections.remove(node);
        if (node.getMachine() instanceof TileWirelessChannelTransmitter) {
            cleanup.values().removeIf(edge -> edge.a() == node || edge.b() == node);
            connections.values().removeIf(edge -> edge.a() == node || edge.b() == node);
        }
    }

    public WirelessChannelConnectionRegistry() {
    }

    @Nullable
    static WirelessChannelConnectionRegistry activeInstance() {
        com.github.aeddddd.ae2enhanced.runtime.ServerScope scope = RuntimeScopes.currentServer().orElse(null);
        if (scope == null || !scope.acceptingWork()) {
            return null;
        }
        return scope.service(WirelessChannelConnectionRegistry.class, WirelessChannelConnectionRegistry::new);
    }

    static boolean destroySafely(IGridConnection connection, String description) {
        try {
            connection.destroy();
            return true;
        } catch (Exception exception) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to destroy " + description, exception);
            return false;
        }
    }

    @Nullable
    public IGridConnection get(IGridNode node) {
        return connections.get(node);
    }

    public void register(IGridNode node, IGridConnection connection) {
        IGridConnection previous = connections.put(
                Objects.requireNonNull(node, "node"), Objects.requireNonNull(connection, "connection"));
        if (previous != null && previous != connection) {
            retire(node, previous);
        }
    }

    @Nullable
    public IGridConnection remove(IGridNode node) {
        return connections.remove(node);
    }

    public boolean remove(IGridNode node, IGridConnection expected) {
        return connections.remove(node, expected);
    }

    public boolean destroy(IGridNode node) {
        receivers.remove(node);
        IGridConnection removed = connections.remove(node);
        return removed != null && retire(node, removed);
    }

    public List<Map.Entry<IGridNode, IGridConnection>> snapshot() {
        List<Map.Entry<IGridNode, IGridConnection>> result = new ArrayList<>(connections.size());
        for (Map.Entry<IGridNode, IGridConnection> entry : connections.entrySet()) {
            result.add(new AbstractMap.SimpleImmutableEntry<>(entry));
        }
        return result;
    }

    public int connectionCount() {
        return connections.size();
    }

    @Override
    public void close() {
        receivers.clear();
        List<IGridConnection> oldConnections = new ArrayList<>(connections.values());
        oldConnections.addAll(cleanup.values());
        cleanup.clear();
        connections.clear();
        for (IGridConnection connection : oldConnections) {
            if (!detached(connection)) destroySafely(connection, "wireless connection during server shutdown");
        }
    }
}

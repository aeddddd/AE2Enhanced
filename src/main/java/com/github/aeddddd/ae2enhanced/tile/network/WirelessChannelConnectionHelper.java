package com.github.aeddddd.ae2enhanced.tile.network;

import appeng.api.AEApi;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridConnection;
import appeng.api.networking.IGridNode;
import appeng.api.networking.pathing.IPathingGrid;
import appeng.helpers.DualityInterface;
import appeng.fluids.helper.DualityFluidInterface;
import appeng.parts.AEBasePart;
import appeng.parts.automation.PartUpgradeable;
import appeng.util.Platform;
import appeng.util.inv.IAEAppEngInventory;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.config.ServerConfig;
import com.github.aeddddd.ae2enhanced.item.ItemChannelReceiverCard;
import com.github.aeddddd.ae2enhanced.pathing.GridValidationBatcher;
import com.github.aeddddd.ae2enhanced.tile.TileWirelessChannelTransmitter;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.items.IItemHandler;

import java.util.Map;

/**
 * 无线频道接收卡的远程网格连接管理器.
 * 此类不是 Mixin,可被任意 Mixin 安全引用,避免类加载器隔离问题.
 */
public class WirelessChannelConnectionHelper {

    public static void destroyConnection(IAEAppEngInventory parent) {
        WirelessChannelConnectionRegistry registry = WirelessChannelConnectionRegistry.activeInstance();
        if (registry == null) return;
        IGridNode node = getNodeFromParent(parent);
        if (node == null) return;
        registry.destroy(node);
    }

    public static void onInvalidated(IGridNode node) {
        WirelessChannelConnectionRegistry registry = WirelessChannelConnectionRegistry.activeInstance();
        if (registry != null) registry.forget(node);
    }

    /**
     * 验证所有缓存的无线连接,销毁已失效的连接并从缓存中移除.
     * 由定时 tick handler 调用.
     *
     * <p>批量销毁期间通过 {@link GridValidationBatcher} 推迟每条连接销毁时的
     * 双侧 validateGrid 全图 BFS,全部销毁完成后统一做一次分裂检测,
     * 避免大量连接同时失效(如发射器被破坏后的首次扫描)造成的卡顿尖刺.</p>
     */
    public static void validateAllConnections() {
        WirelessChannelConnectionRegistry registry = WirelessChannelConnectionRegistry.activeInstance();
        if (registry == null) return;
        registry.retryCleanup();
        if (registry.connectionCount() > 0) validateEdges(registry);
        registry.retryReceivers((node, parent) -> {
            try {
                if (getNodeFromParent(parent) != node) registry.destroy(node);
                else reconcile(registry, node, parent);
            } catch (RuntimeException failure) {
                AE2Enhanced.LOGGER.warn("Wireless receiver refresh failed", failure);
            }
        });
    }

    private static void validateEdges(WirelessChannelConnectionRegistry registry) {
        GridValidationBatcher.begin();
        try {
            for (Map.Entry<IGridNode, IGridConnection> entry : registry.snapshot()) {
                IGridConnection conn = entry.getValue();
                if (!isConnectionValid(conn) && registry.remove(entry.getKey(), conn)) {
                    registry.retire(entry.getKey(), conn);
                }
            }
        } finally {
            GridValidationBatcher.end(null);
        }
    }

    private static boolean attached(IGridConnection conn) {
        try {
            return conn.a().getConnections().contains(conn) && conn.b().getConnections().contains(conn);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    static boolean isConnectionValid(IGridConnection conn) {
        if (conn == null) return false;
        try {
            IGridNode a = conn.a();
            IGridNode b = conn.b();
            if (a == null || b == null) return false;
            IGrid gridA = a.getGrid();
            IGrid gridB = b.getGrid();
            return gridA != null && gridA == gridB && attached(conn);
        } catch (Exception e) {
            return false;
        }
    }

    public static void tryConnect(IAEAppEngInventory parent) {
        if (parent == null || !Platform.isServer()) return;
        WirelessChannelConnectionRegistry registry = WirelessChannelConnectionRegistry.activeInstance();
        if (registry == null) return;

        IGridNode node = getNodeFromParent(parent);
        if (node == null) {
            AE2Enhanced.LOGGER.debug("[AE2E] tryConnect: node is null for {}",
                    parent.getClass().getSimpleName());
            return;
        }

        reconcile(registry, node, parent);
    }

    private static void reconcile(WirelessChannelConnectionRegistry registry, IGridNode node, IAEAppEngInventory parent) {
        IItemHandler upgrades = getUpgradesFromParent(parent);
        TileEntity tile = upgrades == null ? null : getTileFromParent(parent, node);
        if (tile == null || tile.isInvalid() || tile.getWorld() == null) {
            registry.destroy(node);
            return;
        }

        for (int i = 0; i < upgrades.getSlots(); i++) {
            ItemStack stack = upgrades.getStackInSlot(i);
            if (stack.isEmpty()) continue;
            if (!(stack.getItem() instanceof ItemChannelReceiverCard)) continue;
            if (!ItemChannelReceiverCard.isBound(stack)) continue;

            BlockPos pos = ItemChannelReceiverCard.getTransmitterPos(stack);
            int dim = ItemChannelReceiverCard.getTransmitterDim(stack);
            if (pos == null) continue;

            registry.track(node, parent);
            ServerConfig.WirelessChannel config = ServerConfig.current().wirelessChannel;
            boolean allowed = (config.crossDimension || dim == tile.getWorld().provider.getDimension())
                    && (config.maxRange <= 0 || tile.getPos().getDistance(pos.getX(), pos.getY(), pos.getZ()) <= config.maxRange);
            IGridNode transmitterNode = allowed ? findTransmitterNode(pos, dim) : null;
            IGridConnection existing = registry.get(node);
            if (existing != null) {
                if (allowed && isConnectionValid(existing)) {
                    IGridNode remote = existing.a() == node ? existing.b() : existing.a();
                    if (remote == transmitterNode) return;
                    if (transmitterNode == null && remote.getMachine() instanceof TileWirelessChannelTransmitter) {
                        TileEntity previous = (TileEntity) remote.getMachine();
                        if (!previous.isInvalid() && previous.getWorld() != null && pos.equals(previous.getPos())
                                && previous.getWorld().provider.getDimension() == dim) return;
                    }
                }
                if (registry.remove(node, existing)) registry.retire(node, existing);
            }
            if (transmitterNode == null || transmitterNode == node || registry.awaitingCleanup(node)) return;

            IGridConnection conn = null;
            boolean registered = false;
            boolean connected = false;
            try {
                conn = AEApi.instance().grid().createGridConnection(node, transmitterNode);
                registry.register(node, conn);
                registered = true;
                AE2Enhanced.LOGGER.debug("[AE2E] Created wireless grid connection for {} -> transmitter at {}",
                        parent.getClass().getSimpleName(), pos);

                // AE2 的 createGridConnection 在 addConnection 之前调用 repath(),
                // 导致路径系统看不到这条新连接,从而无法分配频道.
                // 手动再触发一次 repath() 以修正路径计算.
                IGrid grid = node.getGrid();
                if (grid != null) {
                    IPathingGrid pathing = grid.getCache(IPathingGrid.class);
                    if (pathing != null) {
                        pathing.repath();
                    }
                }
                connected = true;
            } catch (Exception e) {
                AE2Enhanced.LOGGER.warn("[AE2E] Failed to create wireless channel connection", e);
            } finally {
                if (!connected && conn != null && (!registered || registry.remove(node, conn))) {
                    registry.retire(node, conn);
                }
            }
            return;
        }
        registry.destroy(node);
    }

    private static IGridNode getNodeFromParent(IAEAppEngInventory parent) {
        // 1. PartUpgradeable
        if (parent instanceof PartUpgradeable) {
            return ((PartUpgradeable) parent).getProxy().getNode();
        }
        // 2. IActionHost
        if (parent instanceof appeng.api.networking.security.IActionHost) {
            return ((appeng.api.networking.security.IActionHost) parent).getActionableNode();
        }
        // 3. IGridProxyable
        if (parent instanceof appeng.me.helpers.IGridProxyable) {
            appeng.me.helpers.AENetworkProxy proxy = ((appeng.me.helpers.IGridProxyable) parent).getProxy();
            return proxy != null ? proxy.getNode() : null;
        }
        // 4. getProxy() method
        try {
            java.lang.reflect.Method m = parent.getClass().getMethod("getProxy");
            appeng.me.helpers.AENetworkProxy proxy = (appeng.me.helpers.AENetworkProxy) m.invoke(parent);
            return proxy != null ? proxy.getNode() : null;
        } catch (Exception ignored) {
        }
        // 5. gridProxy field (DualityInterface etc.)
        try {
            java.lang.reflect.Field f = parent.getClass().getDeclaredField("gridProxy");
            f.setAccessible(true);
            appeng.me.helpers.AENetworkProxy proxy = (appeng.me.helpers.AENetworkProxy) f.get(parent);
            return proxy != null ? proxy.getNode() : null;
        } catch (Exception ignored) {
        }
        // 6. proxy field (TileAENetworkBase etc.)
        try {
            java.lang.reflect.Field f = parent.getClass().getDeclaredField("proxy");
            f.setAccessible(true);
            appeng.me.helpers.AENetworkProxy proxy = (appeng.me.helpers.AENetworkProxy) f.get(parent);
            return proxy != null ? proxy.getNode() : null;
        } catch (Exception ignored) {
        }
        return null;
    }

    public static IItemHandler getUpgradesFromParent(IAEAppEngInventory parent) {
        // 1. ISegmentedInventory
        if (parent instanceof appeng.api.implementations.tiles.ISegmentedInventory) {
            IItemHandler handler = ((appeng.api.implementations.tiles.ISegmentedInventory) parent).getInventoryByName("upgrades");
            if (handler != null) return handler;
        }
        // 2. getInventoryByName method
        try {
            java.lang.reflect.Method m = parent.getClass().getMethod("getInventoryByName", String.class);
            IItemHandler inv = (IItemHandler) m.invoke(parent, "upgrades");
            if (inv != null) return inv;
        } catch (Exception ignored) {
        }
        // 3. getUpgrades / getUpgradeInventory method
        try {
            java.lang.reflect.Method m = parent.getClass().getMethod("getUpgrades");
            Object result = m.invoke(parent);
            if (result instanceof IItemHandler) return (IItemHandler) result;
        } catch (Exception ignored) {
        }
        try {
            java.lang.reflect.Method m = parent.getClass().getMethod("getUpgradeInventory");
            Object result = m.invoke(parent);
            if (result instanceof IItemHandler) return (IItemHandler) result;
        } catch (Exception ignored) {
        }
        return null;
    }

    private static TileEntity getTileFromParent(IAEAppEngInventory parent, IGridNode node) {
        if (parent instanceof TileEntity) {
            return (TileEntity) parent;
        }
        if (parent instanceof PartUpgradeable) {
            return ((PartUpgradeable) parent).getTile();
        }
        if (parent instanceof DualityInterface || parent instanceof DualityFluidInterface) {
            Object host = node.getMachine();
            if (host instanceof TileEntity) return (TileEntity) host;
            if (host instanceof AEBasePart) return ((AEBasePart) host).getTile();
        }
        // try getTile() / getTileEntity()
        try {
            java.lang.reflect.Method m = parent.getClass().getMethod("getTile");
            Object result = m.invoke(parent);
            if (result instanceof TileEntity) return (TileEntity) result;
        } catch (Exception ignored) {
        }
        try {
            java.lang.reflect.Method m = parent.getClass().getMethod("getTileEntity");
            Object result = m.invoke(parent);
            if (result instanceof TileEntity) return (TileEntity) result;
        } catch (Exception ignored) {
        }
        // try host.getTileEntity() (DualityCentralInterface etc.)
        try {
            java.lang.reflect.Field f = parent.getClass().getDeclaredField("host");
            f.setAccessible(true);
            Object host = f.get(parent);
            if (host instanceof TileEntity) return (TileEntity) host;
            if (host != null) {
                java.lang.reflect.Method m = host.getClass().getMethod("getTileEntity");
                Object result = m.invoke(host);
                if (result instanceof TileEntity) return (TileEntity) result;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static IGridNode findTransmitterNode(BlockPos pos, int dim) {
        World world = DimensionManager.getWorld(dim);
        if (world == null) {
            AE2Enhanced.LOGGER.debug("[AE2E] findTransmitterNode: world is null for dim={}", dim);
            return null;
        }
        if (!world.isBlockLoaded(pos)) {
            AE2Enhanced.LOGGER.debug("[AE2E] findTransmitterNode: block at {} not loaded", pos);
            return null;
        }

        TileEntity te = world.getTileEntity(pos);
        if (te == null) {
            AE2Enhanced.LOGGER.debug("[AE2E] findTransmitterNode: no TileEntity at {}", pos);
            return null;
        }
        if (!(te instanceof TileWirelessChannelTransmitter)) {
            AE2Enhanced.LOGGER.debug("[AE2E] findTransmitterNode: TileEntity at {} is {}, expected TileWirelessChannelTransmitter",
                    pos, te.getClass().getName());
            // 旧坐标处可能已经换成其他设备，不能接入该位置的任意线缆部件。
            return null;
        }

        TileWirelessChannelTransmitter tile = (TileWirelessChannelTransmitter) te;
        if (tile.isInvalid() || tile.needsReady()) return null;
        try {
            IGridNode node = tile.getGridNode(appeng.api.util.AEPartLocation.INTERNAL);
            if (node == null) {
                AE2Enhanced.LOGGER.debug("[AE2E] findTransmitterNode: tile.getGridNode() returned null at {}", pos);
            }
            return node;
        } catch (Exception e) {
            AE2Enhanced.LOGGER.warn("[AE2E] findTransmitterNode: getGridNode threw exception at {}", pos, e);
            return null;
        }
    }
}

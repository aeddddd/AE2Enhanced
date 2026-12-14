package com.github.aeddddd.ae2enhanced.tile;

import appeng.api.AEApi;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.events.MENetworkCellArrayUpdate;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.ICellContainer;
import appeng.api.storage.ICellInventory;
import appeng.api.storage.IMEInventoryHandler;
import appeng.api.util.AECableType;
import appeng.api.util.AEPartLocation;
import appeng.me.GridAccessException;
import appeng.me.helpers.AENetworkProxy;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.observation.Observations;
import com.github.aeddddd.ae2enhanced.storage.*;
import com.github.aeddddd.ae2enhanced.storage.access.mixin.INetworkMonitorAccessor;
import com.github.aeddddd.ae2enhanced.storage.channel.ChannelRegistrationManager;
import com.github.aeddddd.ae2enhanced.storage.energy.EnergyChannelResolver;
import com.github.aeddddd.ae2enhanced.storage.mana.ManaChannelResolver;
import net.minecraft.block.state.IBlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * 超维度仓储中枢核心控制器.
 * 实现 IGridProxyable + ICellContainer,AE2-UEL 通过 ICellContainer 发现存储.
 */
public class TileHyperdimensionalController extends TileAENetworkBase implements ICellContainer, ITickable {

    private boolean formed = false;

    private UUID nexusId;
    /** 服务器级常驻会话（文件+adapter+索引），attach/detach 时镜像到下方字段 */
    private com.github.aeddddd.ae2enhanced.storage.HyperdimensionalStorageManager.NexusSession session;
    private ItemStorageAdapter itemAdapter;
    /** 激活后限时重扫，覆盖 ME 接口区块晚加载和网络重组。 */
    private static final long CELL_ARRAY_NOTIFY_WINDOW_TICKS = 20L * 120;
    private IGrid attachedGrid;
    private FluidStorageAdapter fluidAdapter;
    private IStorageAdapter energyAdapter;
    private IStorageAdapter manaAdapter;
    private StarlightStorageAdapter starlightAdapter;
    private OptionalStorageManager optionalStorage;
    private SimpleMEMonitor itemMonitor;
    private static final java.util.Map<Object, LegacySubscription> LEGACY_SUBSCRIPTIONS =
            new java.util.WeakHashMap<>();

    private boolean networkActive = false;
    private boolean networkPowered = false;
    private boolean clientSafeMode = false;
    private int tickCounter = 0;
    private ItemStorageAdapter attachedAdapter;
    private int delayedNotifyTick = 0;
    private boolean cellArrayUpdatePending;
    private static final long CELL_ARRAY_NOTIFY_INTERVAL_TICKS = 100L;
    /** 有存储但持续无网格超过该时长时输出一次诊断警告。 */
    private static final long STORAGE_GRID_MISSING_WARN_TICKS = 200L;
    private long cellArrayNotifyDeadline = Long.MIN_VALUE;
    private long nextCellArrayNotifyTick;
    private long storageGridMissingSinceTick = -1L;
    private boolean storageGridMissingWarned = false;

    // 缓存 MachineSource,避免每次 postAlteration 都重新创建
    private final appeng.me.helpers.MachineSource machineSource = new appeng.me.helpers.MachineSource(this);

    // 客户端同步的存储统计
    private int clientStorageTypes = 0;
    private String clientStorageTotal = "0";
    private String clientStorageTotalRaw = "0";

    public boolean isFormed() {
        return formed;
    }

    public UUID getNexusId() {
        return nexusId;
    }

    public void setNexusId(UUID nexusId) {
        this.nexusId = nexusId;
        initStorage();
        markDirty();
    }

    public ItemStorageAdapter getItemAdapter() {
        return itemAdapter;
    }

    public FluidStorageAdapter getFluidAdapter() {
        return fluidAdapter;
    }

    public SimpleMEMonitor getItemMonitor() {
        return itemMonitor;
    }

    @Override
    protected String getProxyName() {
        return "hyperdimensional_controller";
    }
    private AttachmentToken sessionAttachments;

    @Nonnull
    @Override
    public AECableType getCableConnectionType(@Nonnull AEPartLocation dir) {
        return AECableType.NONE;
    }

    /**
     * 优先使用多附着接口；旧 adapter 没有该接口时保留单回调兼容，但只有最后附着者生效，
     * 且注销仍按附着身份判空，不能清掉后继附着者。
     */
    @SuppressWarnings("rawtypes")
    private static AttachmentToken attachSubscriber(Object adapter, Runnable onChange,
                                                     java.util.function.BiConsumer postChange) {
        if (adapter == null) return null;
        try {
            Object token = adapter.getClass()
                    .getMethod("attachSubscriber", Runnable.class, java.util.function.BiConsumer.class)
                    .invoke(adapter, onChange, postChange);
            if (token instanceof AttachmentToken) return (AttachmentToken) token;
            throw new IllegalStateException("attachSubscriber did not return AttachmentToken");
        } catch (NoSuchMethodException e) {
            return attachLegacySubscriber(adapter, onChange, postChange);
        } catch (Exception e) {
            com.github.aeddddd.ae2enhanced.AE2Enhanced.LOGGER.warn(
                    "[AE2E] Failed to attach adapter subscriber", e);
            return null;
        }
    }

    // ---- IActionHost (via ICellContainer) ----

    @Override
    public IGridNode getActionableNode() {
        return getProxy().getNode();
    }

    // ---- ICellProvider (via ICellContainer) ----

    @Override
    public List<appeng.api.storage.IMEInventoryHandler> getCellArray(appeng.api.storage.IStorageChannel<?> channel) {
        if (!formed) return Collections.emptyList();
        if (channel instanceof appeng.api.storage.channels.IItemStorageChannel && itemAdapter != null) {
            return Collections.singletonList(itemAdapter);
        }
        if (channel instanceof appeng.api.storage.channels.IFluidStorageChannel && fluidAdapter != null) {
            return Collections.singletonList(fluidAdapter);
        }
        if (ChannelRegistrationManager.isEnergyChannel(channel) && energyAdapter != null) {
            return Collections.singletonList((IMEInventoryHandler) energyAdapter);
        }
        if (ChannelRegistrationManager.isManaChannel(channel) && manaAdapter != null) {
            return Collections.singletonList((IMEInventoryHandler) manaAdapter);
        }
        if (ChannelRegistrationManager.isStarlightChannel(channel) && starlightAdapter != null) {
            return Collections.singletonList(starlightAdapter);
        }
        if (optionalStorage != null) {
            List<IMEInventoryHandler> optional = optionalStorage.getHandlers(channel);
            if (!optional.isEmpty()) {
                return optional;
            }
        }
        return Collections.emptyList();
    }

    @Override
    public int getPriority() {
        return 0;
    }

    @Override
    public void blinkCell(int slot) {
    }

    // ---- ISaveProvider (via ICellContainer) ----

    @Override
    public void saveChanges(ICellInventory<?> inv) {
        // 我们的存储不是 cell-based,由 ItemStorageAdapter 自行管理持久化
    }

    // ---- Lifecycle ----

    @Override
    protected void onProxyInvalidate() {
        closeStorage();
    }

    @Override
    protected void onProxyChunkUnload() {
        closeStorage();
    }

    public void assemble() {
        if (!formed) {
            formed = true;
            if (nexusId == null) {
                nexusId = UUID.randomUUID();
            }
            initStorage();
            markDirty();
            if (world != null && !world.isRemote) {
                world.notifyBlockUpdate(pos, world.getBlockState(pos), world.getBlockState(pos), 2);
            }
            readyNetwork();
        }
    }

    private void readyNetwork() {
        needsReady = false;
        getProxy().onReady();
        notifyMeInterfacesOfStateChange();
        updateCableConnections();
        delayedNotifyTick = 5;
        cellArrayUpdatePending = true;
    }

    public void disassemble() {
        if (formed) {
            formed = false;
            markDirty();
            if (world != null && !world.isRemote) {
                world.notifyBlockUpdate(pos, world.getBlockState(pos), world.getBlockState(pos), 2);
            }
            if (proxy != null) {
                proxy.invalidate();
            }
            closeStorage();
        }
    }

    private void initStorage() {
        if (world == null || world.isRemote) return;
        if (session == null && nexusId != null) {
            // 服务器级常驻会话：同一 nexus 重复 attach 不再重读磁盘/重建索引
            session = com.github.aeddddd.ae2enhanced.storage.HyperdimensionalStorageManager.acquire(world, nexusId);
            attachSession();
        }
    }

    @SuppressWarnings("rawtypes")
    private static AttachmentToken attachLegacySubscriber(Object adapter, Runnable onChange,
                                                           java.util.function.BiConsumer postChange) {
        LegacySubscription subscription = new LegacySubscription(adapter, onChange, postChange);
        synchronized (LEGACY_SUBSCRIPTIONS) {
            LEGACY_SUBSCRIPTIONS.put(adapter, subscription);
            try {
                setLegacyCallbacks(subscription);
            } catch (Exception e) {
                LEGACY_SUBSCRIPTIONS.remove(adapter);
                com.github.aeddddd.ae2enhanced.AE2Enhanced.LOGGER.warn(
                        "[AE2E] Failed to attach legacy adapter subscriber", e);
                return null;
            }
        }
        return new AttachmentToken(() -> detachLegacySubscriber(subscription));
    }

    private static void detachLegacySubscriber(LegacySubscription subscription) {
        synchronized (LEGACY_SUBSCRIPTIONS) {
            if (LEGACY_SUBSCRIPTIONS.get(subscription.adapter) != subscription) return;
            LEGACY_SUBSCRIPTIONS.remove(subscription.adapter);
            try {
                subscription.adapter.getClass().getMethod("setOnChangeCallback", Runnable.class)
                        .invoke(subscription.adapter, (Runnable) null);
                subscription.adapter.getClass()
                        .getMethod("setPostChangeCallback", java.util.function.BiConsumer.class)
                        .invoke(subscription.adapter, (Object) null);
            } catch (Exception e) {
                com.github.aeddddd.ae2enhanced.AE2Enhanced.LOGGER.warn(
                        "[AE2E] Failed to detach legacy adapter subscriber", e);
            }
        }
    }

    private static void setLegacyCallbacks(LegacySubscription subscription) throws ReflectiveOperationException {
        subscription.adapter.getClass().getMethod("setOnChangeCallback", Runnable.class)
                .invoke(subscription.adapter, subscription.subscribedOnChange);
        subscription.adapter.getClass()
                .getMethod("setPostChangeCallback", java.util.function.BiConsumer.class)
                .invoke(subscription.adapter, subscription.subscribedPostChange);
    }

    private static boolean isLegacyCurrent(LegacySubscription subscription) {
        synchronized (LEGACY_SUBSCRIPTIONS) {
            return LEGACY_SUBSCRIPTIONS.get(subscription.adapter) == subscription;
        }
    }

    @Override
    protected ItemStack getProxyRepresentation() {
        return new ItemStack(getBlockType());
    }

    @Override
    public void securityBreak() {
        if (world != null) com.github.aeddddd.ae2enhanced.block.HyperdimensionalStructure.disassemble(world, pos);
        else disassemble();
    }

    /** 把会话镜像到本 tile 字段并绑定独立订阅（attach）。 */
    private void attachSession() {
        if (sessionAttachments != null) sessionAttachments.close();
        this.itemAdapter = session.getItemAdapter();
        this.itemMonitor = session.getItemMonitor();
        this.fluidAdapter = session.getFluidAdapter();
        this.energyAdapter = session.getEnergyAdapter();
        this.manaAdapter = session.getManaAdapter();
        this.starlightAdapter = session.getStarlightAdapter();
        this.optionalStorage = session.getOptionalStorage();

        java.util.List<AttachmentToken> attachments = new java.util.ArrayList<>();
        java.util.function.BiConsumer<appeng.api.storage.data.IAEItemStack, appeng.api.networking.security.IActionSource> itemCallback = this::postItemAlteration;
        attachments.add(itemAdapter.attachSubscriber(null, itemCallback));
        java.util.function.BiConsumer<appeng.api.storage.data.IAEFluidStack, appeng.api.networking.security.IActionSource> fluidCallback = this::postFluidAlteration;
        attachments.add(fluidAdapter.attachSubscriber(null, fluidCallback));
        java.util.function.BiConsumer<appeng.api.storage.data.IAEStack<?>, appeng.api.networking.security.IActionSource> energyCallback = this::postEnergyAlteration;
        attachments.add(attachSubscriber(energyAdapter, null, energyCallback));
        if (manaAdapter != null) {
            java.util.function.BiConsumer<appeng.api.storage.data.IAEStack<?>, appeng.api.networking.security.IActionSource> manaCallback = this::postManaAlteration;
            attachments.add(attachSubscriber(manaAdapter, null, manaCallback));
        }
        if (starlightAdapter != null) {
            java.util.function.BiConsumer<com.github.aeddddd.ae2enhanced.storage.starlight.IAEStarlightStack, appeng.api.networking.security.IActionSource> starlightCallback = this::postStarlightAlteration;
            attachments.add(starlightAdapter.attachSubscriber(null, starlightCallback));
        }
        java.util.function.BiConsumer<Object, appeng.api.networking.security.IActionSource> gasCallback = this::postGasAlteration;
        attachments.add(attachSubscriber(optionalStorage.getGasAdapter(), null, gasCallback));
        java.util.function.BiConsumer<Object, appeng.api.networking.security.IActionSource> essentiaCallback = this::postEssentiaAlteration;
        attachments.add(attachSubscriber(optionalStorage.getEssentiaAdapter(), null, essentiaCallback));
        sessionAttachments = AttachmentToken.combine(attachments.toArray(new AttachmentToken[0]));
    }

    /** 只注销本 tile 的订阅并清空字段镜像；共享会话和外部网络附着不受影响。 */
    private void detachSession() {
        if (session == null) return;
        try {
            if (sessionAttachments != null) sessionAttachments.close();
        } finally {
            sessionAttachments = null;
            itemAdapter = null;
            fluidAdapter = null;
            energyAdapter = null;
            manaAdapter = null;
            starlightAdapter = null;
            itemMonitor = null;
            optionalStorage = null;
        }
    }

    private void notifyMeInterfacesOfStateChange() {
        if (world == null || world.isRemote) return;
        IBlockState controllerState = world.getBlockState(pos);
        if (!(TileBlockStates.is(controllerState, TileBlockStates.HYPERDIMENSIONAL_CONTROLLER))) return;
        EnumFacing facing = TileBlockStates.facing(controllerState);
        for (net.minecraft.util.math.BlockPos rel : com.github.aeddddd.ae2enhanced.block.HyperdimensionalStructure.ME_INTERFACE_SET) {
            net.minecraft.util.math.BlockPos actual = pos.add(com.github.aeddddd.ae2enhanced.block.HyperdimensionalStructure.rotate(rel, facing));
            if (!world.isBlockLoaded(actual)) continue;
            IBlockState state = world.getBlockState(actual);
            world.notifyBlockUpdate(actual, state, state, 2);
            world.notifyNeighborsOfStateChange(actual, state.getBlock(), false);
        }
    }

    // 缓存可选存储通道的 Class 与实例,避免每次变更都反射查找
    private static final Class<?> GAS_STORAGE_CHANNEL_CLASS = optionalChannelClass("com.mekeng.github.common.me.storage.IGasStorageChannel");
    private static final Object GAS_STORAGE_CHANNEL = optionalChannelInstance(GAS_STORAGE_CHANNEL_CLASS);
    private static final Class<?> ESSENTIA_STORAGE_CHANNEL_CLASS = optionalChannelClass("thaumicenergistics.api.storage.IEssentiaStorageChannel");
    private static final Object ESSENTIA_STORAGE_CHANNEL = optionalChannelInstance(ESSENTIA_STORAGE_CHANNEL_CLASS);

    private static Class<?> optionalChannelClass(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Object optionalChannelInstance(Class<?> clazz) {
        if (clazz == null) return null;
        try {
            return appeng.api.AEApi.instance().storage().getStorageChannel((Class) clazz);
        } catch (Exception e) {
            com.github.aeddddd.ae2enhanced.AE2Enhanced.LOGGER.warn("[AE2E] Failed to get optional storage channel for {}", clazz.getName(), e);
            return null;
        }
    }

    /**
     * 兜底全量刷新 AE2 NetworkMonitor 缓存.
     *
     * <p>正常流程下,{@code postAlterationOfStoredItems} 已通过增量更新
     * 实时维护了 NetworkMonitor 的 {@code cachedList} 与 {@code sendEvent},
     * 终端在下一次 {@code onTick()} 即可收到 {@code MENetworkStorageEvent}.</p>
     *
     * <p>此方法仅在配置的 {@code monitorFullScanIntervalTicks} 间隔触发,
     * 作为安全网纠正极端边缘场景(chunk 加载竞争、网络分裂等)下可能产生的
     * 缓存漂移.日常高频读写不会调用它.</p>
     */
    private void refreshNetworkMonitor(IStorageGrid storageGrid) {
        try {
            refreshSingleMonitor(storageGrid.getInventory(
                appeng.api.AEApi.instance().storage().getStorageChannel(appeng.api.storage.channels.IItemStorageChannel.class)
            ));
            refreshSingleMonitor(storageGrid.getInventory(
                appeng.api.AEApi.instance().storage().getStorageChannel(appeng.api.storage.channels.IFluidStorageChannel.class)
            ));
            refreshSingleMonitor(storageGrid.getInventory(EnergyChannelResolver.getChannel()));

            if (manaAdapter != null) {
                refreshSingleMonitor(storageGrid.getInventory(ManaChannelResolver.getChannel()));
            }
            if (starlightAdapter != null) {
                refreshOptionalMonitor(storageGrid, starlightAdapter,
                        "com.github.aeddddd.ae2enhanced.storage.starlight.IStarlightStorageChannel", "starlight");
            }
            if (optionalStorage != null) {
                refreshOptionalMonitor(storageGrid, optionalStorage.getGasAdapter(),
                        "com.mekeng.github.common.me.storage.IGasStorageChannel", "gas");
                refreshOptionalMonitor(storageGrid, optionalStorage.getEssentiaAdapter(),
                        "thaumicenergistics.api.storage.IEssentiaStorageChannel", "essentia");
            }
        } catch (RuntimeException e) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to refresh NetworkMonitor cache", e);
        }
    }

    private void refreshSingleMonitor(Object monitor) {
        if (!(monitor instanceof appeng.me.cache.NetworkMonitor)) return;
        try {
            appeng.me.cache.NetworkMonitor nm = (appeng.me.cache.NetworkMonitor) monitor;
            nm.forceUpdate = true;
            INetworkMonitorAccessor acc = (INetworkMonitorAccessor) nm;
            acc.ae2e$setSendEvent(true);
            acc.ae2e$onTick();
        } catch (RuntimeException e) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to refresh monitor", e);
        }
    }

    private void refreshOptionalMonitor(appeng.api.networking.storage.IStorageGrid storageGrid,
                                         Object adapter, String channelClassName, String typeName) {
        if (adapter == null) return;
        try {
            Class<?> channelClass = Class.forName(channelClassName);
            java.lang.reflect.Method getChannel = AEApi.instance().storage().getClass().getMethod("getStorageChannel", Class.class);
            Object channel = getChannel.invoke(AEApi.instance().storage(), channelClass);
            java.lang.reflect.Method getInventory = storageGrid.getClass().getMethod("getInventory", appeng.api.storage.IStorageChannel.class);
            Object monitor = getInventory.invoke(storageGrid, channel);
            refreshSingleMonitor(monitor);
        } catch (ReflectiveOperationException | RuntimeException e) {
            AE2Enhanced.LOGGER.warn("[AE2E] Failed to refresh {} monitor", typeName, e);
        }
    }

    /**
     * 通过 IStorageGrid.postAlterationOfStoredItems 通知 AE2 网络物品发生变化.
     * 这是 AE2 标准的增量更新路径,能正确处理物品完全消失的情况(forceUpdate 全量扫描无法处理).
     *
     * <p>变更先按通道累积到 {@link #pendingAlterations},在 {@link #update()} 末尾统一冲刷,
     * 避免高频存取下每次都走一遍 grid 查询与单次通知.</p>
     */
    private void postItemAlteration(appeng.api.storage.data.IAEItemStack change, appeng.api.networking.security.IActionSource src) {
        queueAlteration(
            appeng.api.AEApi.instance().storage().getStorageChannel(appeng.api.storage.channels.IItemStorageChannel.class),
            change);
    }

    private void postEnergyAlteration(appeng.api.storage.data.IAEStack<?> change, appeng.api.networking.security.IActionSource src) {
        queueAlteration(EnergyChannelResolver.getChannel(), change);
    }

    private void postManaAlteration(appeng.api.storage.data.IAEStack<?> change, appeng.api.networking.security.IActionSource src) {
        queueAlteration(ManaChannelResolver.getChannel(), change);
    }

    private void postStarlightAlteration(com.github.aeddddd.ae2enhanced.storage.starlight.IAEStarlightStack change, appeng.api.networking.security.IActionSource src) {
        queueAlteration(
            AEApi.instance().storage().getStorageChannel(com.github.aeddddd.ae2enhanced.storage.starlight.IStarlightStorageChannel.class),
            change);
    }

    private void postFluidAlteration(appeng.api.storage.data.IAEFluidStack change, appeng.api.networking.security.IActionSource src) {
        queueAlteration(
            appeng.api.AEApi.instance().storage().getStorageChannel(appeng.api.storage.channels.IFluidStorageChannel.class),
            change);
    }

    private void postGasAlteration(Object change, appeng.api.networking.security.IActionSource src) {
        if (GAS_STORAGE_CHANNEL == null) return;
        queueAlteration(GAS_STORAGE_CHANNEL, change);
    }

    private void postEssentiaAlteration(Object change, appeng.api.networking.security.IActionSource src) {
        if (ESSENTIA_STORAGE_CHANNEL == null) return;
        queueAlteration(ESSENTIA_STORAGE_CHANNEL, change);
    }

    /** 待冲刷的变更通知: key 为 IStorageChannel(可选通道以 Object 持有),value 为该通道本 tick 的变更列表 */
    private java.util.Map<Object, java.util.List<Object>> pendingAlterations = new java.util.LinkedHashMap<>();

    /**
     * pendingAlterations 的访问锁.
     * StellarCore 等 mod 会并行化 FluxNetworks 能量传输,receiveEnergy → injectItems
     * 可能从非主线程并发调用 queueAlteration,普通 LinkedHashMap 会抛 CME.
     */
    private final Object alterationLock = new Object();

    private void queueAlteration(Object channel, Object change) {
        if (channel == null || change == null) return;
        synchronized (alterationLock) {
            pendingAlterations.computeIfAbsent(channel, k -> new java.util.ArrayList<>()).add(change);
        }
    }

    /**
     * 将本 tick 累积的变更按通道合并为一次 postAlterationOfStoredItems 调用.
     * 使用 MachineSource 替代原始 src，避免 CELLS Subnet Proxy 因 origin grid 判定而过滤通知.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void flushPendingAlterations(@Nullable IStorageGrid storageGrid) {
        // 在锁内原子交换 map,冲刷期间新入队的通知落到下一 tick,既不丢通知也不会 CME
        java.util.Map<Object, java.util.List<Object>> batch;
        synchronized (alterationLock) {
            if (pendingAlterations.isEmpty()) return;
            // 离线期间的变更已在 adapter 中，重新挂载时由 AE2 全量扫描，不能再回放增量。
            if (storageGrid == null) {
                pendingAlterations.clear();
                return;
            }
            batch = pendingAlterations;
            pendingAlterations = new java.util.LinkedHashMap<>();
        }
        try {
            for (java.util.Map.Entry<Object, java.util.List<Object>> entry : batch.entrySet()) {
                storageGrid.postAlterationOfStoredItems(
                    (appeng.api.storage.IStorageChannel) entry.getKey(),
                    (Iterable) entry.getValue(), machineSource);
            }
        } catch (Exception e) {
            com.github.aeddddd.ae2enhanced.AE2Enhanced.LOGGER.warn("[AE2E] Failed to post batched alterations", e);
        }
    }

    /**
     * 直接刷新 ME 接口相邻位置的 AE2 线缆连接.
     * ComputationCore 使用相同机制(调用 CableBusContainer.updateConnections),
     * 比依赖 Minecraft 的 neighbor notification 更可靠,能确保时序不一致时仍能正确连接.
     */
    private void updateCableConnections() {
        if (world == null || world.isRemote) return;
        IBlockState controllerState = world.getBlockState(pos);
        if (!(TileBlockStates.is(controllerState, TileBlockStates.HYPERDIMENSIONAL_CONTROLLER))) return;
        EnumFacing facing = TileBlockStates.facing(controllerState);
        for (net.minecraft.util.math.BlockPos rel : com.github.aeddddd.ae2enhanced.block.HyperdimensionalStructure.ME_INTERFACE_SET) {
            net.minecraft.util.math.BlockPos actual = pos.add(com.github.aeddddd.ae2enhanced.block.HyperdimensionalStructure.rotate(rel, facing));
            if (!world.isBlockLoaded(actual)) continue;
            for (EnumFacing dir : EnumFacing.values()) {
                net.minecraft.util.math.BlockPos neighborPos = actual.offset(dir);
                if (!world.isBlockLoaded(neighborPos)) continue;
                net.minecraft.tileentity.TileEntity te = world.getTileEntity(neighborPos);
                if (te instanceof appeng.tile.networking.TileCableBus) {
                    appeng.parts.CableBusContainer cbc = ((appeng.tile.networking.TileCableBus) te).getCableBus();
                    if (cbc != null) {
                        cbc.updateConnections();
                    }
                }
            }
        }
    }

    @Override
    public void update() {
        if (world == null) return;
        if (world.isRemote) {            // Client-side: energy flow particles converging toward the multiblock center
            if (formed && networkActive && world.rand.nextInt(6) == 0) {
                EnumFacing facing = EnumFacing.NORTH;
                if (TileBlockStates.is(world.getBlockState(pos), TileBlockStates.HYPERDIMENSIONAL_CONTROLLER)) {
                    facing = TileBlockStates.facing(world.getBlockState(pos));
                }
                double offX, offZ;
                switch (facing) {
                    case SOUTH: offX = 0; offZ = -2.0; break;
                    case EAST:  offX = -2.0; offZ = 0; break;
                    case WEST:  offX = 2.0; offZ = 0; break;
                    default:    offX = 0; offZ = 2.0; break;
                }
                double cx = pos.getX() + 0.5 + offX;
                double cy = pos.getY() + 1.5;
                double cz = pos.getZ() + 0.5 + offZ;
                double px = cx + (world.rand.nextDouble() - 0.5) * 4.0;
                double py = cy + (world.rand.nextDouble() - 0.5) * 2.0;
                double pz = cz + (world.rand.nextDouble() - 0.5) * 4.0;
                world.spawnParticle(net.minecraft.util.EnumParticleTypes.ENCHANTMENT_TABLE,
                    px, py, pz,
                    (cx - px) * 0.05,
                    (cy - py) * 0.05,
                    (cz - pz) * 0.05);
            }
            return;
        }

        // 性能埋点：采样率 1/20,总开关 /ae2e debug perf off
        Observations.Timer perfTimer = null;
        long perfStart = 0L;
        if (Observations.isEnabled("perf")) {
            perfTimer = Observations.timer("storage.hdc.update");
            if (perfTimer.shouldSample()) {
                perfStart = System.nanoTime();
            } else {
                perfTimer = null;
            }
        }

        if (needsReady && formed) {
            initStorage();
            if (session == null) {
                AE2Enhanced.LOGGER.warn("[AE2E] 超维度仓储控制器已成型但存储会话为空: nexus={}, pos={}",
                        nexusId, pos);
            }
            readyNetwork();
        } else if (formed && world.getTotalWorldTime() % 20 == 0) {
            updateCableConnections();
        }

        if (delayedNotifyTick > 0) {
            delayedNotifyTick--;
            if (delayedNotifyTick == 0 && formed) {
                notifyMeInterfacesOfStateChange();
            }
        }

        tickCounter++;

        // 驱动持久化层每 tick 把累积变更写入 WAL（耐久窗口约 1 tick）
        if (session != null) {
            session.getFile().onServerTick();
        }

        // 冲刷本 tick 累积的存储变更通知(按通道合并,替代每次存取单独通知)
        IStorageGrid storageGrid = tickStorageGridAttachment();
        flushPendingAlterations(storageGrid);

        // 兜底全量扫描：由配置控制间隔,日常高频读写不会触发
        if (storageGrid != null && com.github.aeddddd.ae2enhanced.config.ServerConfig.current().storage.monitorFullScanIntervalTicks > 0
                && tickCounter % com.github.aeddddd.ae2enhanced.config.ServerConfig.current().storage.monitorFullScanIntervalTicks == 0) {
            refreshNetworkMonitor(storageGrid);
        }

        if (tickCounter % 20 == 0) {
            boolean newActive = false;
            boolean newPowered = false;
            if (formed) {
                AENetworkProxy p = getProxy();
                if (p != null) {
                    newActive = p.isActive();
                    newPowered = p.isPowered();
                }
            }

            boolean needUpdate = newActive != networkActive || newPowered != networkPowered;
            networkActive = newActive;
            networkPowered = newPowered;

            // 更新存储统计并同步到客户端(物品 + 流体 + 可选存储)
            int newTypes = 0;
            com.github.aeddddd.ae2enhanced.storage.HugeCount newTotal = com.github.aeddddd.ae2enhanced.storage.HugeCount.ZERO;
            if (itemAdapter != null) {
                newTypes += itemAdapter.getStorageMap().size();
                newTotal = newTotal.add(itemAdapter.getTotalCount());
            }
            if (fluidAdapter != null) {
                newTypes += fluidAdapter.getStorageMap().size();
                newTotal = newTotal.add(fluidAdapter.getTotalCount());
            }
            if (energyAdapter != null) {
                newTypes += energyAdapter.getStorageMap().size();
                newTotal = newTotal.add(energyAdapter.getTotalCount());
            }
            if (optionalStorage != null) {
                newTypes += optionalStorage.getTotalTypeCount();
                newTotal = newTotal.add(optionalStorage.getTotalCount());
            }
            String newTotalStr = formatBigNumber(newTotal.toBigInteger());
            String newTotalRaw = newTotal.toString();
            if (newTypes != clientStorageTypes || !newTotalStr.equals(clientStorageTotal) || !newTotalRaw.equals(clientStorageTotalRaw)) {
                clientStorageTypes = newTypes;
                clientStorageTotal = newTotalStr;
                clientStorageTotalRaw = newTotalRaw;
                needUpdate = true;
            }

            boolean newSafeMode = isSafeMode();
            if (newSafeMode != clientSafeMode) {
                clientSafeMode = newSafeMode;
                needUpdate = true;
            }
            if (needUpdate) {
                markDirty();
                world.notifyBlockUpdate(pos, world.getBlockState(pos), world.getBlockState(pos), 2);
            }
        }

        if (perfTimer != null) {
            perfTimer.record(System.nanoTime() - perfStart);
        }
    }

    // AE2 重建拓扑时可能在同一 tick 内多次回调，等到服务端 tick 再统一刷新。
    @Override
    public void gridChanged() {
        cellArrayUpdatePending = true;
    }

    @appeng.api.networking.events.MENetworkEventSubscribe
    public void onBootingStateChange(appeng.api.networking.events.MENetworkBootingStatusChange event) {
        cellArrayUpdatePending = true;
    }

    @appeng.api.networking.events.MENetworkEventSubscribe
    public void onChannelStateChange(appeng.api.networking.events.MENetworkChannelsChanged event) {
        cellArrayUpdatePending = true;
    }

    /**
     * 控制器先加载时可能已有临时网格。与 AE2 的 GridStorageCache 一样，以节点激活为准，
     * 即使错过启动事件或直接从一个网格并入另一个网格，也能在下一 tick 挂载。
     */
    @Nullable
    private IStorageGrid tickStorageGridAttachment() {
        if (!formed || itemAdapter == null) {
            unregisterHugeStock();
            return null;
        }
        AENetworkProxy network = getProxy();
        IGrid grid = null;
        try {
            grid = network.getGrid();
        } catch (GridAccessException ignored) {
            // 节点尚未入网。
        }
        IStorageGrid storage = grid == null ? null : grid.getCache(IStorageGrid.class);
        if (storage == null) {
            unregisterHugeStock();
            long now = world.getTotalWorldTime();
            if (storageGridMissingSinceTick < 0L) {
                storageGridMissingSinceTick = now;
            } else if (!storageGridMissingWarned
                    && now - storageGridMissingSinceTick >= STORAGE_GRID_MISSING_WARN_TICKS) {
                storageGridMissingWarned = true;
                AE2Enhanced.LOGGER.warn(
                        "[AE2E] 超维度仓储已挂载但控制器在 {} tick 内没有加入网格: formed={}, nexus={}, pos={}",
                        STORAGE_GRID_MISSING_WARN_TICKS, formed, nexusId, pos);
            }
            return null;
        }
        storageGridMissingSinceTick = -1L;
        storageGridMissingWarned = false;
        if (!network.isActive()) {
            boolean wasActive = grid == attachedGrid;
            unregisterHugeStock();
            if (wasActive) grid.postEvent(new MENetworkCellArrayUpdate());
            return null;
        }
        boolean newAttachment = grid != attachedGrid || itemAdapter != attachedAdapter;
        if (newAttachment) {
            unregisterHugeStock();
            // AE2 挂载时会读取完整库存。先清除旧网格和离线期间的增量，保留挂载回调中新产生的变更。
            synchronized (alterationLock) {
                pendingAlterations.clear();
            }
            HugeStockViews.register(grid, itemAdapter);
            attachedGrid = grid;
            attachedAdapter = itemAdapter;
        }
        long now = world.getTotalWorldTime();
        if (newAttachment || cellArrayUpdatePending) {
            cellArrayUpdatePending = false;
            cellArrayNotifyDeadline = now + CELL_ARRAY_NOTIFY_WINDOW_TICKS;
        } else if (now >= cellArrayNotifyDeadline || now < nextCellArrayNotifyTick) {
            return storage;
        }
        nextCellArrayNotifyTick = now + CELL_ARRAY_NOTIFY_INTERVAL_TICKS;
        grid.postEvent(new MENetworkCellArrayUpdate());
        return storage;
    }

    private void closeStorage() {
        cellArrayUpdatePending = false;
        cellArrayNotifyDeadline = Long.MIN_VALUE;
        nextCellArrayNotifyTick = 0L;
        delayedNotifyTick = 0;
        storageGridMissingSinceTick = -1L;
        storageGridMissingWarned = false;
        unregisterHugeStock();
        if (session != null) {
            detachSession();
            com.github.aeddddd.ae2enhanced.storage.HyperdimensionalStorageManager.release(session);
            session = null;
        }
    }

    private void unregisterHugeStock() {
        if (attachedGrid != null) {
            HugeStockViews.unregister(attachedGrid, attachedAdapter);
            attachedGrid = null;
            attachedAdapter = null;
        }
    }

    @Override
    public void invalidate() {
        unregisterHugeStock();
        super.invalidate();
    }

    @Override
    @Nonnull
    public AxisAlignedBB getRenderBoundingBox() {
        if (world == null) return super.getRenderBoundingBox();
        if (!(TileBlockStates.is(world.getBlockState(pos), TileBlockStates.HYPERDIMENSIONAL_CONTROLLER))) {
            return super.getRenderBoundingBox();
        }
        EnumFacing facing = TileBlockStates.facing(world.getBlockState(pos));
        double offX, offZ;
        switch (facing) {
            case SOUTH: offX = 0; offZ = -2.0; break;
            case EAST:  offX = -2.0; offZ = 0; break;
            case WEST:  offX = 2.0; offZ = 0; break;
            default:    offX = 0; offZ = 2.0; break;
        }
        double cx = pos.getX() + 0.5 + offX;
        double cy = pos.getY() + 4.0;
        double cz = pos.getZ() + 0.5 + offZ;
        double r = 5.5; // 覆盖超立方体全部渲染范围(半径约 4.5,留余量)
        return new AxisAlignedBB(cx - r, cy - r, cz - r, cx + r, cy + r, cz + r);
    }

    public boolean isNetworkActive() {
        return networkActive;
    }

    public boolean isNetworkPowered() {
        return networkPowered;
    }

    public int getClientStorageTypes() {
        return clientStorageTypes;
    }

    public String getClientStorageTotal() {
        return clientStorageTotal;
    }

    public String getClientStorageTotalRaw() {
        return clientStorageTotalRaw;
    }

    public boolean isSafeMode() {
        return (itemAdapter != null && itemAdapter.isSafeMode())
            || (fluidAdapter != null && fluidAdapter.isSafeMode())
            || (energyAdapter != null && energyAdapter.isSafeMode())
            || (manaAdapter != null && manaAdapter.isSafeMode())
            || (starlightAdapter != null && starlightAdapter.isSafeMode())
            || (optionalStorage != null && optionalStorage.isSafeMode());
    }

    public boolean getClientSafeMode() {
        return clientSafeMode;
    }

    private static final String[] NUMBER_UNITS = {"", "K", "M", "G", "T", "P", "E", "Z", "Y"};
    private static final java.math.BigInteger ONE_E27 = new java.math.BigInteger("1000000000000000000000000000");

    public static String toScientificNotation(java.math.BigInteger num) {
        String s = num.toString();
        int len = s.length();
        if (len <= 1) return s;
        StringBuilder sb = new StringBuilder();
        sb.append(s.charAt(0));
        if (len > 1) {
            sb.append('.');
            int end = Math.min(len, 4);
            sb.append(s.substring(1, end));
            while (sb.charAt(sb.length() - 1) == '0') {
                sb.setLength(sb.length() - 1);
            }
            if (sb.charAt(sb.length() - 1) == '.') {
                sb.setLength(sb.length() - 1);
            }
        }
        sb.append(" × 10^").append(len - 1);
        return sb.toString();
    }

    private static String formatBigNumber(java.math.BigInteger num) {
        if (num.compareTo(ONE_E27) >= 0) {
            return toScientificNotation(num);
        }
        if (num.compareTo(java.math.BigInteger.valueOf(1000)) < 0) {
            return num.toString();
        }
        java.math.BigInteger thousand = java.math.BigInteger.valueOf(1000);
        int unitIndex = 0;
        java.math.BigInteger whole = num;
        java.math.BigInteger frac = java.math.BigInteger.ZERO;
        while (whole.compareTo(thousand) >= 0 && unitIndex < NUMBER_UNITS.length - 1) {
            frac = whole.mod(thousand);
            whole = whole.divide(thousand);
            unitIndex++;
        }
        // 保留一位小数(如 1.2K),当整数部分小于 100 时
        if (whole.compareTo(java.math.BigInteger.valueOf(100)) < 0 && unitIndex > 0) {
            int decimal = frac.multiply(java.math.BigInteger.valueOf(10)).divide(thousand).intValue();
            return whole + "." + decimal + NUMBER_UNITS[unitIndex];
        }
        return whole + NUMBER_UNITS[unitIndex];
    }

    // ---- NBT ----

    @Override
    public void readFromNBT(NBTTagCompound compound) {
        super.readFromNBT(compound);
        formed = compound.getBoolean("formed");
        if (compound.hasUniqueId("nexusId")) {
            nexusId = compound.getUniqueId("nexusId");
        }
        getProxy().readFromNBT(compound);
    }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound compound) {
        super.writeToNBT(compound);
        compound.setBoolean("formed", formed);
        if (nexusId != null) {
            compound.setUniqueId("nexusId", nexusId);
        }
        getProxy().writeToNBT(compound);
        return compound;
    }

    @Override
    public boolean shouldRefresh(World world, BlockPos pos, IBlockState oldState, IBlockState newState) {
        return oldState.getBlock() != newState.getBlock();
    }

    @Nullable
    @Override
    public net.minecraft.network.play.server.SPacketUpdateTileEntity getUpdatePacket() {
        return new net.minecraft.network.play.server.SPacketUpdateTileEntity(pos, 0, getUpdateTag());
    }

    @Override
    public NBTTagCompound getUpdateTag() {
        // 确保在客户端请求同步前,存储已初始化(避免重载后信息面板显示 0)
        if (formed && itemAdapter == null && nexusId != null && world != null && !world.isRemote) {
            initStorage();
        }
        NBTTagCompound tag = super.getUpdateTag();
        tag.setBoolean("formed", formed);
        tag.setBoolean("networkActive", networkActive);
        tag.setBoolean("networkPowered", networkPowered);
        tag.setInteger("storageTypes", clientStorageTypes);
        tag.setString("storageTotal", clientStorageTotal);
        tag.setString("storageTotalRaw", clientStorageTotalRaw);
        tag.setBoolean("safeMode", clientSafeMode);
        if (nexusId != null) {
            tag.setUniqueId("nexusId", nexusId);
        }
        return tag;
    }

    @Override
    public void onDataPacket(net.minecraft.network.NetworkManager net, net.minecraft.network.play.server.SPacketUpdateTileEntity pkt) {
        NBTTagCompound tag = pkt.getNbtCompound();
        formed = tag.getBoolean("formed");
        networkActive = tag.getBoolean("networkActive");
        networkPowered = tag.getBoolean("networkPowered");
        clientStorageTypes = tag.getInteger("storageTypes");
        clientStorageTotal = tag.getString("storageTotal");
        clientStorageTotalRaw = tag.getString("storageTotalRaw");
        clientSafeMode = tag.getBoolean("safeMode");
        if (tag.hasUniqueId("nexusId")) {
            nexusId = tag.getUniqueId("nexusId");
        }
    }

    @SuppressWarnings("rawtypes")
    private static final class LegacySubscription {
        final Object adapter;
        final Runnable subscribedOnChange;
        final java.util.function.BiConsumer subscribedPostChange;

        LegacySubscription(Object adapter, Runnable onChange, java.util.function.BiConsumer postChange) {
            this.adapter = adapter;
            this.subscribedOnChange = onChange == null ? null : () -> {
                if (isLegacyCurrent(this)) onChange.run();
            };
            this.subscribedPostChange = postChange == null ? null : (change, source) -> {
                if (isLegacyCurrent(this)) postChange.accept(change, source);
            };
        }
    }

    @Override
    public double getMaxRenderDistanceSquared() {
        return 65536.0; // 256 格渲染距离
    }
}

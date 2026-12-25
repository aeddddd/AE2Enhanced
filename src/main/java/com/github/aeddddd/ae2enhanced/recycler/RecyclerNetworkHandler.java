package com.github.aeddddd.ae2enhanced.recycler;

import appeng.api.config.AccessRestriction;
import appeng.api.config.Actionable;
import appeng.api.networking.IGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.IMEInventoryHandler;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.IMEMonitorHandlerReceiver;
import appeng.api.storage.IStorageChannel;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.me.GridAccessException;
import appeng.me.helpers.MachineSource;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.storage.ItemStorageAdapter;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.Constants;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * ME 网络回收节点向 AE2 网络注册的单一 handler.
 *
 * <p>对 AE2 网络表现为一个存储源,实际回收操作直接写入超维度仓储中枢.</p>
 */
public class RecyclerNetworkHandler implements IMEInventoryHandler<IAEItemStack>, IMEMonitor<IAEItemStack> {

    private final TileMENetworkRecycler tile;
    private final RecyclerIndex index = new RecyclerIndex();
    private final Map<TargetManager.TargetRef, TargetAdapter> adapters = new Object2ObjectOpenHashMap<>();
    private final Map<TargetManager.TargetRef, RecyclerIndex.TargetAdapterSnapshot> snapshots = new Object2ObjectOpenHashMap<>();
    private final BulkCollector collector = new BulkCollector();
    private final HyperStorageLink hyperStorageLink = new HyperStorageLink();
    private final IActionSource actionSource;
    private final List<NBTTagCompound> orphanedOutboxEntries = new ArrayList<>();

    private long lastRecycledCount = 0;
    private int tickCounter = 0;

    public RecyclerNetworkHandler(TileMENetworkRecycler tile) {
        this.tile = tile;
        this.actionSource = new MachineSource(tile);
    }

    public void onLoad() {
        // handler 由 tile 在接入网络时注册
    }

    public void readOutbox(NBTTagCompound outbox) {
        collector.drain();
        orphanedOutboxEntries.clear();
        NBTTagList items = outbox.getTagList("Items", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < items.tagCount(); i++) {
            NBTTagCompound entry = items.getCompoundTagAt(i);
            IAEItemStack stack = null;
            try {
                stack = AEItemStack.fromNBT(entry);
            } catch (RuntimeException ignored) {
                // 缺失模组或损坏条目按原样保留，不能影响其余待注入物品。
            }
            if (stack != null && stack.getStackSize() > 0) {
                collector.add(stack);
            } else {
                orphanedOutboxEntries.add(entry.copy());
            }
        }
    }

    public void writeOutbox(NBTTagCompound outbox) {
        NBTTagList items = new NBTTagList();
        for (NBTTagCompound orphaned : orphanedOutboxEntries) {
            items.appendTag(orphaned.copy());
        }
        for (IAEItemStack stack : collector.snapshot()) {
            NBTTagCompound entry = new NBTTagCompound();
            stack.writeToNBT(entry);
            items.appendTag(entry);
        }
        outbox.setTag("Items", items);
    }

    public void onInvalidate() {
        hyperStorageLink.invalidate();
        adapters.values().forEach(TargetAdapter::invalidate);
        adapters.clear();
        snapshots.clear();
        index.clear();
    }

    /**
     * 尝试把机器产物直接注入当前网络的超维度仓储（或普通网络存储）。
     *
     * @param output 产物堆叠
     * @return 未能注入的部分；全部注入成功返回 {@link ItemStack#EMPTY}
     */
    public ItemStack tryInjectMachineOutput(ItemStack output) {
        if (output.isEmpty()) {
            return ItemStack.EMPTY;
        }
        if (tile.isInvalid() || tile.getWorld() == null || !tile.isActive()) {
            return output;
        }

        IAEItemStack toInject = AEItemStack.fromItemStack(output);
        if (toInject == null) {
            return output;
        }

        IAEItemStack remainder;
        try {
            ItemStorageAdapter hyperAdapter = hyperStorageLink.find(
                    tile.getProxy(), tile.getWorld().getTotalWorldTime());
            if (hyperAdapter != null) {
                syncHyperStorageAdapter(hyperAdapter);
                remainder = hyperAdapter.injectItems(toInject.copy(), Actionable.MODULATE, actionSource);
            } else if (!com.github.aeddddd.ae2enhanced.config.ServerConfig.current().recycler.requireHyperStorageForRedirect) {
                remainder = injectToNetwork(toInject);
            } else {
                return output;
            }
        } catch (GridAccessException | RuntimeException e) {
            return output;
        }

        long requested = output.getCount();
        long remaining = remainder == null ? 0 : remainder.getStackSize();
        if (remaining < 0 || remaining > requested) {
            return output;
        }
        long injectedCount = requested - remaining;
        if (injectedCount > 0) {
            IAEItemStack change = toInject.copy();
            change.setStackSize(injectedCount);
            postItemAlterations(java.util.Collections.singletonList(change));
        }

        if (remaining == 0) {
            return ItemStack.EMPTY;
        }
        ItemStack result = output.copy();
        result.setCount((int) remaining);
        return result;
    }

    /**
     * 把当前找到的超维度物品适配器同步给 RecyclerBindingRegistry，
     * 使机器 Hook 侧无需实时查询网格即可快速判断是否能直注。
     */
    private void syncHyperStorageAdapter(ItemStorageAdapter adapter) {
        RecyclerBindingRegistry registry = RecyclerBindingRegistry.getInstance();
        for (TargetManager.TargetRef ref : tile.getTargetManager().getTargets()) {
            registry.updateAdapter(ref, adapter);
        }
    }

    /**
     * 向网络发送物品存储变化通知。
     */
    private void postItemAlterations(List<IAEItemStack> changes) {
        try {
            IGrid grid = tile.getProxy().getGrid();
            if (grid == null) return;
            IStorageGrid storageGrid = grid.getCache(IStorageGrid.class);
            if (storageGrid == null) return;
            storageGrid.postAlterationOfStoredItems(
                    appeng.api.AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class),
                    changes, actionSource);
        } catch (GridAccessException e) {
            AE2Enhanced.LOGGER.warn("[AE2E] Recycler failed to post machine output alterations", e);
        }
    }

    public void tick(int tickCounter) {
        this.tickCounter = tickCounter;
        if (!tile.isActive()) return;

        // 1. 检查并维护目标适配器
        refreshAdapters();

        // 2. 执行回收
        collectFromTargets();

        // 3. 批量注入
        flushCollector();

        // 4. 全量校验（低频）
        int fullScanInterval = com.github.aeddddd.ae2enhanced.config.ServerConfig.current().recycler.fullScanIntervalTicks;
        if (fullScanInterval > 0 && tickCounter % fullScanInterval == 0) {
            rebuildIndex();
        }
    }

    public long getLastRecycledCount() {
        return lastRecycledCount;
    }

    // ---- 目标管理 ----

    private void refreshAdapters() {
        // 移除失效目标
        boolean removed = adapters.entrySet().removeIf(entry -> {
            TargetManager.TargetRef ref = entry.getKey();
            if (!tile.getTargetManager().getTargets().contains(ref) || !entry.getValue().isCurrent(ref)) {
                entry.getValue().invalidate();
                snapshots.remove(ref);
                return true;
            }
            return false;
        });

        if (removed) index.rebuild(snapshots);
        // 添加新目标
        for (TargetManager.TargetRef ref : tile.getTargetManager().getTargets()) {
            if (adapters.containsKey(ref)) continue;
            TargetAdapter adapter = createAdapter(ref);
            if (adapter != null) {
                adapters.put(ref, adapter);
            }
        }
    }

    private TargetAdapter createAdapter(TargetManager.TargetRef ref) {
        World targetWorld = DimensionManager.getWorld(ref.dimId);
        if (targetWorld == null || !targetWorld.isBlockLoaded(ref.pos)) return null;
        TileEntity te = targetWorld.getTileEntity(ref.pos);
        if (te == null) return null;
        return AdapterFactory.create(te, ref.face);
    }

    private void rebuildIndex() {
        snapshots.clear();
        for (Map.Entry<TargetManager.TargetRef, TargetAdapter> entry : adapters.entrySet()) {
            List<ItemStack> contents = entry.getValue().scan(true);
            snapshots.put(entry.getKey(), new RecyclerIndex.TargetAdapterSnapshot(contents));
        }
        index.rebuild(snapshots);
    }

    // ---- 回收逻辑 ----

    private void collectFromTargets() {
        boolean changed = false;
        boolean heartbeat = tickCounter % com.github.aeddddd.ae2enhanced.config.ServerConfig.current().recycler.heartbeatIntervalTicks == 0;

        for (Map.Entry<TargetManager.TargetRef, TargetAdapter> entry : adapters.entrySet()) {
            TargetManager.TargetRef ref = entry.getKey();
            TargetAdapter adapter = entry.getValue();

            // 每 tick 只扫描一次；未变化时这份结果直接用于跳过判断，不再重扫。
            RecyclerIndex.TargetAdapterSnapshot oldSnapshot = snapshots.get(ref);
            List<ItemStack> current = adapter.scanSnapshot(oldSnapshot == null ? null : oldSnapshot.contents);

            if (!heartbeat && oldSnapshot != null && isSnapshotEqual(oldSnapshot.contents, current)) {
                continue; // 无变化，跳过
            }

            List<ItemStack> remaining = new ArrayList<>(current.size());
            boolean incremental = true;
            for (ItemStack stack : current) {
                if (stack.isEmpty()) continue;
                IAEItemStack request = AEItemStack.fromItemStack(stack);
                if (request == null) {
                    remaining.add(stack);
                    continue;
                }
                // 无过滤：直接提取全部
                ItemStack extracted = adapter.extract(request, false);
                if (extracted == null || extracted.isEmpty()) {
                    remaining.add(stack);
                    continue;
                }
                collector.add(extracted);
                tile.markDirty();

                // 从扫描结果扣减实际提取量即可得到提取后的快照；仅当适配器返回
                // 与请求类型/数量不一致时无法安全扣减，退回提取后重扫。
                if (extracted.getCount() > stack.getCount()
                        || !ItemStack.areItemsEqual(extracted, stack)
                        || !ItemStack.areItemStackTagsEqual(extracted, stack)) {
                    incremental = false;
                    continue;
                }
                long left = stack.getCount() - (long) extracted.getCount();
                if (left > 0) {
                    ItemStack kept = stack.copy();
                    kept.setCount((int) left);
                    remaining.add(kept);
                }
            }

            List<ItemStack> nextContents = incremental ? remaining : adapter.scan(true);
            changed |= oldSnapshot == null || !isSnapshotEqual(oldSnapshot.contents, nextContents);
            snapshots.put(ref, new RecyclerIndex.TargetAdapterSnapshot(nextContents));
        }
        if (changed) index.rebuild(snapshots);
    }

    /**
     * 按顺序逐槽比较快照内容（item、metadata、数量、NBT）。
     *
     * <p>只比较总数量会把“内容/槽位变了但总数不变”误判为无变化，导致本 tick
     * 漏回收；这里改为内容比较，代价只是比较两份已扫描的副本，不再重扫容器。</p>
     */
    private boolean isSnapshotEqual(List<ItemStack> old, List<ItemStack> current) {
        if (old == current) return true;
        if (old.size() != current.size()) return false;
        for (int i = 0; i < old.size(); i++) {
            if (!ItemStack.areItemStacksEqual(old.get(i), current.get(i))) return false;
        }
        return true;
    }

    private void flushCollector() {
        if (collector.isEmpty()) return;

        ItemStorageAdapter adapter = com.github.aeddddd.ae2enhanced.config.ServerConfig.current().recycler.forceHyperdimensionalStorage
                ? hyperStorageLink.find(tile.getProxy(), tile.getWorld().getTotalWorldTime()) : null;
        if (adapter != null) syncHyperStorageAdapter(adapter);
        List<IAEItemStack> requests = collector.drain();
        List<IAEItemStack> acceptedChanges = new ArrayList<>();
        lastRecycledCount = 0;
        for (IAEItemStack stack : requests) {
            IAEItemStack remainder;
            try {
                if (adapter != null) {
                    remainder = adapter.injectItems(stack.copy(), Actionable.MODULATE, actionSource);
                } else {
                    remainder = injectToNetwork(stack);
                }
            } catch (GridAccessException | RuntimeException e) {
                AE2Enhanced.LOGGER.warn("[AE2E] Recycler item injection failed; retaining buffered stack", e);
                remainder = stack;
            }

            long requested = stack.getStackSize();
            long remaining = remainder == null ? 0 : remainder.getStackSize();
            if (remaining < 0 || remaining > requested) {
                remaining = requested;
            }
            long accepted = requested - remaining;
            if (accepted > 0) {
                IAEItemStack change = stack.copy();
                change.setStackSize(accepted);
                acceptedChanges.add(change);
                lastRecycledCount += accepted;
            }
            if (remaining > 0) {
                IAEItemStack retry = stack.copy();
                retry.setStackSize(remaining);
                collector.add(retry);
            }
        }
        tile.markDirty();
        if (!acceptedChanges.isEmpty()) {
            postItemAlterations(acceptedChanges);
        }
    }

    private IAEItemStack injectToNetwork(IAEItemStack stack) throws GridAccessException {
        IStorageGrid storageGrid = tile.getProxy().getGrid().getCache(IStorageGrid.class);
        if (storageGrid == null) {
            return stack;
        }
        IMEMonitor<IAEItemStack> inv = storageGrid.getInventory(
                appeng.api.AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class));
        return inv.injectItems(stack.copy(), Actionable.MODULATE, actionSource);
    }

    public void dropBufferedContents(World world, net.minecraft.util.math.BlockPos pos) {
        List<IAEItemStack> buffered = collector.drain();
        if (!buffered.isEmpty()) {
            tile.markDirty();
        }
        for (IAEItemStack stack : buffered) {
            long remaining = stack.getStackSize();
            int limit = Math.max(1, Math.min(127, stack.getDefinition().getMaxStackSize()));
            while (remaining > 0) {
                IAEItemStack part = stack.copy();
                part.setStackSize(Math.min(remaining, limit));
                if (!world.spawnEntity(new net.minecraft.entity.item.EntityItem(world,
                        pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, part.createItemStack()))) {
                    AE2Enhanced.LOGGER.error("Recycler at {} failed to spawn {} x {}", pos, stack, remaining);
                    break;
                }
                remaining -= part.getStackSize();
            }
        }
    }

    // ---- IMEInventoryHandler ----

    @Override
    public IAEItemStack injectItems(IAEItemStack input, Actionable type, IActionSource src) {
        return input; // 回收节点不接受外部注入
    }

    @Override
    public IAEItemStack extractItems(IAEItemStack request, Actionable type, IActionSource src) {
        if (!tile.isActive() || tile.isInvalid()) return null;
        // 从目标容器提取
        List<TargetManager.TargetRef> refs = new ArrayList<>(index.getTargets(new com.github.aeddddd.ae2enhanced.storage.ItemDescriptor(request.createItemStack())));
        if (refs.isEmpty()) return null;

        long requestedCount = Math.min(Integer.MAX_VALUE, request.getStackSize());
        ItemStack collected = ItemStack.EMPTY;

        for (TargetManager.TargetRef ref : refs) {
            TargetAdapter adapter = adapters.get(ref);
            if (adapter == null || !adapter.isCurrent(ref)) continue;
            IAEItemStack remainingRequest = request.copy();
            remainingRequest.setStackSize(requestedCount);
            ItemStack got = adapter.extract(remainingRequest, type == Actionable.SIMULATE);
            if (got == null || got.isEmpty()) continue;
            if (type == Actionable.MODULATE) {
                snapshots.put(ref, new RecyclerIndex.TargetAdapterSnapshot(adapter.scan(true)));
            }

            if (collected.isEmpty()) {
                collected = got;
            } else {
                collected.grow(got.getCount());
            }

            requestedCount -= got.getCount();
            if (requestedCount <= 0) break;
        }

        if (collected.isEmpty()) return null;
        if (type == Actionable.MODULATE) index.rebuild(snapshots);

        IAEItemStack result = AEItemStack.fromItemStack(collected);
        return result;
    }

    @Override
    public IItemList<IAEItemStack> getAvailableItems(IItemList<IAEItemStack> out) {
        for (com.github.aeddddd.ae2enhanced.storage.ItemDescriptor desc : index.getAllTypes()) {
            long total = 0;
            for (TargetManager.TargetRef ref : index.getTargets(desc)) {
                RecyclerIndex.TargetAdapterSnapshot snap = snapshots.get(ref);
                if (snap == null) continue;
                for (ItemStack stack : snap.contents) {
                    if (new com.github.aeddddd.ae2enhanced.storage.ItemDescriptor(stack).equals(desc)) {
                        total += stack.getCount();
                    }
                }
            }
            if (total > 0) {
                IAEItemStack stack = AEItemStack.fromItemStack(desc.toItemStack());
                if (stack != null) {
                    stack = stack.copy();
                    stack.setStackSize(total);
                    out.add(stack);
                }
            }
        }
        return out;
    }

    @Override
    public IStorageChannel<IAEItemStack> getChannel() {
        return appeng.api.AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
    }

    @Override
    public AccessRestriction getAccess() {
        return AccessRestriction.READ;
    }

    @Override
    public boolean isPrioritized(IAEItemStack input) {
        return false;
    }

    @Override
    public boolean canAccept(IAEItemStack input) {
        return false; // 不接受注入
    }

    @Override
    public int getPriority() {
        return 0;
    }

    @Override
    public int getSlot() {
        return 0;
    }

    @Override
    public boolean validForPass(int i) {
        return true;
    }

    @Override
    public IItemList<IAEItemStack> getStorageList() {
        return getAvailableItems(getChannel().createList());
    }

    // ---- IMEMonitor ----

    @Override
    public void addListener(IMEMonitorHandlerReceiver<IAEItemStack> l, Object verificationToken) {
    }

    @Override
    public void removeListener(IMEMonitorHandlerReceiver<IAEItemStack> l) {
    }
}

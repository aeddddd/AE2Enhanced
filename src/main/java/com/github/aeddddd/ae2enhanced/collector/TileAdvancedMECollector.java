package com.github.aeddddd.ae2enhanced.collector;

import appeng.api.config.*;
import appeng.api.networking.IGridNode;
import appeng.api.networking.events.MENetworkChannelsChanged;
import appeng.api.networking.events.MENetworkEventSubscribe;
import appeng.api.networking.events.MENetworkPowerStatusChange;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.util.AECableType;
import appeng.api.util.AEPartLocation;
import appeng.api.util.DimensionalCoord;
import appeng.me.GridAccessException;
import appeng.me.helpers.MachineSource;
import appeng.parts.automation.StackUpgradeInventory;
import appeng.tile.inventory.AppEngInternalAEInventory;
import appeng.util.Platform;
import appeng.util.item.AEItemStack;
import appeng.util.inv.IAEAppEngInventory;
import appeng.util.inv.InvOperation;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.tile.TileAENetworkBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.util.ITickable;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemStackHandler;

import javax.annotation.Nonnull;
import java.util.List;

/**
 * 先进 ME 收集器的 TileEntity.
 *
 * <p>接入 AE 网络,维护一个 63 槽的过滤库存(7×9)和 5 个升级槽(容量卡扩展过滤行),
 * 以及一个 27 槽内部缓冲区(每槽 4096).</p>
 *
 * <p>核心设计:在 EntityItem 加入世界之前就尝试把物品注入 AE 网络;网络吃不下时,
 * 物品暂存到内部缓冲区,每 tick 继续注入.只有在缓冲区也放不下时才生成实体.</p>
 */
public class TileAdvancedMECollector extends TileAENetworkBase
        implements ITickable, IAEAppEngInventory, appeng.api.implementations.IUpgradeableHost,
        appeng.api.networking.security.IActionHost, appeng.util.IConfigManagerHost {

    public static final int CONFIG_SIZE = 63;
    public static final int UPGRADE_SLOTS = 5;
    public static final int BUFFER_SIZE = 27;
    public static final int BUFFER_STACK_LIMIT = 4096;

    /** 客户端需要渲染区域线框的收集器集合(仅客户端填充,由渲染器读取). */
    public static final java.util.Set<TileAdvancedMECollector> CLIENT_BOUNDS_VISIBLE =
            java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    private final AppEngInternalAEInventory config;
    private final ItemStackHandler buffer;
    private StackUpgradeInventory upgrades;
    // 收集区域:中心点(相对方块坐标的偏移) + 每轴相对中心的 min/max 延伸(min ≤ 0 ≤ max)
    private int centerOffsetX = 0;
    private int centerOffsetY = 0;
    private int centerOffsetZ = 0;
    private int rangeMinX = -com.github.aeddddd.ae2enhanced.config.ServerConfig.current().collector.defaultRange;
    private int rangeMinY = -com.github.aeddddd.ae2enhanced.config.ServerConfig.current().collector.defaultRange;
    private int rangeMinZ = -com.github.aeddddd.ae2enhanced.config.ServerConfig.current().collector.defaultRange;
    private int rangeMaxX = com.github.aeddddd.ae2enhanced.config.ServerConfig.current().collector.defaultRange;
    private int rangeMaxY = com.github.aeddddd.ae2enhanced.config.ServerConfig.current().collector.defaultRange;
    private int rangeMaxZ = com.github.aeddddd.ae2enhanced.config.ServerConfig.current().collector.defaultRange;
    private boolean showBounds = false;
    private int tickCounter = 0;
    private boolean collectionSuspended = false;
    private boolean previousSignal;
    private long pulseTick = Long.MIN_VALUE;

    // 性能统计(调试用)
    private long statItemsInjected = 0;
    private long statEntitiesPrevented = 0;
    private long statItemsBuffered = 0;
    private long statBufferOverflows = 0;
    private int statLogCounter = 0;
    // isActive 每 tick 记忆化: CollectorRegistry 在每次掉落物生成时都会调用,
    // proxy 查询每 tick 最多一次即可(网络状态变化以 tick 为粒度)
    private boolean activeCacheServer = false;

    // ---- TileAENetworkBase ----
    private long activeCacheTick = Long.MIN_VALUE;
    // getCollectionArea 缓存: 以 9 个区域参数做快照校验(比较开销远低于每次新建
    // BlockPos + AxisAlignedBB),参数被 setRegion/readFromNBT 等修改后自动重建
    private AxisAlignedBB cachedArea = null;
    private int areaSnapshotCenterX, areaSnapshotCenterY, areaSnapshotCenterZ;
    private int areaSnapshotMinX, areaSnapshotMinY, areaSnapshotMinZ;
    private int areaSnapshotMaxX, areaSnapshotMaxY, areaSnapshotMaxZ;
    private appeng.util.ConfigManager configManager;

    public TileAdvancedMECollector() {
        this.config = new AppEngInternalAEInventory(this, CONFIG_SIZE);
        this.buffer = new ItemStackHandler(BUFFER_SIZE) {
            @Override
            public int getSlotLimit(int slot) {
                return BUFFER_STACK_LIMIT;
            }

            @Override
            protected int getStackLimit(int slot, ItemStack stack) {
                return BUFFER_STACK_LIMIT;
            }

            @Override
            public NBTTagCompound serializeNBT() {
                NBTTagCompound tag = super.serializeNBT();
                NBTTagList items = tag.getTagList("Items", 10);
                for (int i = 0; i < items.tagCount(); i++) {
                    NBTTagCompound entry = items.getCompoundTagAt(i);
                    int count = getStackInSlot(entry.getInteger("Slot")).getCount();
                    if (count > Byte.MAX_VALUE) {
                        entry.setByte("Count", (byte) 1);
                        entry.setInteger("BufferCount", count);
                    }
                }
                return tag;
            }

            @Override
            public void deserializeNBT(NBTTagCompound tag) {
                super.deserializeNBT(tag);
                NBTTagList items = tag.getTagList("Items", 10);
                for (int i = 0; i < items.tagCount(); i++) {
                    NBTTagCompound entry = items.getCompoundTagAt(i);
                    int slot = entry.getInteger("Slot");
                    int count = entry.getInteger("BufferCount");
                    if (slot >= 0 && slot < getSlots() && count > 0 && count <= BUFFER_STACK_LIMIT) {
                        ItemStack stack = getStackInSlot(slot);
                        if (!stack.isEmpty()) stack.setCount(count);
                    }
                }
            }

            @Override
            protected void onContentsChanged(int slot) {
                TileAdvancedMECollector.this.markDirty();
            }
        };
    }

    // ---- 生命周期 ----

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(v, max));
    }

    private static void dropInventory(IItemHandler inv, World world, BlockPos pos) {
        if (inv == null) return;
        for (int i = 0; i < inv.getSlots(); i++) {
            ItemStack stack = inv.getStackInSlot(i);
            if (!stack.isEmpty()) {
                ItemStack drop = stack.copy();
                ((net.minecraftforge.items.IItemHandlerModifiable) inv).setStackInSlot(i, ItemStack.EMPTY);
                while (!drop.isEmpty()) {
                    ItemStack part = drop.splitStack(Math.max(1, Math.min(127, drop.getMaxStackSize())));
                    world.spawnEntity(new EntityItem(world,
                            pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, part));
                }
            }
        }
    }

    @Override
    protected String getProxyName() {
        return "advanced_me_collector";
    }

    @Override
    protected ItemStack getProxyRepresentation() {
        return new ItemStack(getBlockType());
    }

    @Override
    public void disassemble() {
        if (world != null && !world.isRemote) {
            dropContents();
        }
    }

    @Override
    public void securityBreak() {
        if (world != null && !world.isRemote) {
            world.destroyBlock(pos, false);
        }
    }

    @Override
    public AECableType getCableConnectionType(@Nonnull AEPartLocation dir) {
        return AECableType.SMART;
    }

    @Override
    public IGridNode getGridNode(@Nonnull AEPartLocation dir) {
        return getProxy().getNode();
    }

    @Override
    public DimensionalCoord getLocation() {
        return new DimensionalCoord(this);
    }

    // ---- AE 网络事件 ----

    @Override
    public void onLoad() {
        super.onLoad();
        activeCacheTick = Long.MIN_VALUE;
        if (!world.isRemote) {
            CollectorRegistry.register(this);
        }
    }

    @Override
    public void invalidate() {
        super.invalidate();
        CollectorRegistry.unregister(this);
        CLIENT_BOUNDS_VISIBLE.remove(this);
    }

    // ---- 状态访问 ----

    @Override
    public void onChunkUnload() {
        super.onChunkUnload();
        CollectorRegistry.unregister(this);
        CLIENT_BOUNDS_VISIBLE.remove(this);
    }

    /**
     * 根据同步下来的 showBounds 状态维护客户端渲染集合.
     */
    private void updateClientBoundsRegistration() {
        if (world == null || !world.isRemote) return;
        if (this.showBounds) {
            CLIENT_BOUNDS_VISIBLE.add(this);
        } else {
            CLIENT_BOUNDS_VISIBLE.remove(this);
        }
    }

    @Override
    public void update() {
        if (world == null || world.isRemote) return;

        if (needsReady()) {
            clearNeedsReady();
            getProxy().setFlags(appeng.api.networking.GridFlags.REQUIRE_CHANNEL);
            getProxy().setIdlePowerUsage(com.github.aeddddd.ae2enhanced.config.ServerConfig.current().collector.idlePower);
            getProxy().onReady();
        }

        boolean signal = getInstalledUpgrades(Upgrades.REDSTONE) > 0 && world.isBlockPowered(pos);
        if (signal && !previousSignal) pulseTick = world.getTotalWorldTime();
        previousSignal = signal;
        syncClientState(isPowered(), isActive());

        // 每 tick 尝试把缓冲区物品注入网络
        if (isActive()) {
            flushBuffer();
        }

        // 兜底扫描:每 5 tick 一次,清理漏网之鱼
        if (++tickCounter >= 5 || pulseTick == world.getTotalWorldTime()) {
            tickCounter = 0;
            collectExistingItems();
        }

        // 每 200 tick(10 秒)输出一次统计日志
        if (++statLogCounter >= 200) {
            statLogCounter = 0;
            logStats();
        }
    }

    private void collectExistingItems() {
        if (!isActive()) return;
        AxisAlignedBB area = getCollectionArea();
        List<EntityItem> items = world.getEntitiesWithinAABB(EntityItem.class, area);
        for (EntityItem item : items) {
            if (item.isDead) continue;
            for (TileAdvancedMECollector candidate : CollectorRegistry.findCollectorsFor(item)) {
                if (candidate.tryCollect(item)) break;
            }
        }
    }

    /**
     * 将缓冲区物品尽量注入网络.注入前先做同物品合并,
     * 把同类型分散堆叠聚拢为大堆,减少每 tick 的注网次数(spark 热点).
     */
    private void flushBuffer() {
        boolean changed = false;
        for (int i = 0; i < this.buffer.getSlots(); i++) {
            ItemStack stack = this.buffer.getStackInSlot(i);
            if (stack.isEmpty()) continue;

            ItemStack remaining = injectToNetwork(stack, Actionable.MODULATE);
            if (remaining.isEmpty()) {
                this.buffer.setStackInSlot(i, ItemStack.EMPTY);
                changed = true;
            } else if (remaining.getCount() < stack.getCount()) {
                this.buffer.setStackInSlot(i, remaining);
                changed = true;
            }
        }
        if (changed) {
            markDirty();
        }
    }

    /**
     * 合并缓冲区内相同物品(物品+meta+NBT 一致)的堆叠,向前面的槽位聚拢.
     * 返回是否有合并发生.
     */
    private boolean mergeBufferStacks() {
        boolean changed = false;
        for (int i = 0; i < this.buffer.getSlots(); i++) {
            ItemStack a = this.buffer.getStackInSlot(i);
            if (a.isEmpty() || a.getCount() >= BUFFER_STACK_LIMIT) continue;
            for (int j = i + 1; j < this.buffer.getSlots(); j++) {
                ItemStack b = this.buffer.getStackInSlot(j);
                if (b.isEmpty()) continue;
                if (!ItemStack.areItemsEqual(a, b) || !ItemStack.areItemStackTagsEqual(a, b)) continue;
                int move = Math.min(BUFFER_STACK_LIMIT - a.getCount(), b.getCount());
                if (move <= 0) break;
                a.grow(move);
                b.shrink(move);
                if (b.isEmpty()) {
                    this.buffer.setStackInSlot(j, ItemStack.EMPTY);
                }
                changed = true;
                if (a.getCount() >= BUFFER_STACK_LIMIT) break;
            }
        }
        return changed;
    }

    @MENetworkEventSubscribe
    public void chanRender(MENetworkChannelsChanged c) {
        activeCacheTick = Long.MIN_VALUE;
        if (world != null && !world.isRemote) {
            net.minecraft.block.state.IBlockState state = world.getBlockState(pos);
            world.notifyBlockUpdate(pos, state, state, 2);
        }
    }

    @MENetworkEventSubscribe
    public void powerRender(MENetworkPowerStatusChange c) {
        activeCacheTick = Long.MIN_VALUE;
        if (world != null && !world.isRemote) {
            net.minecraft.block.state.IBlockState state = world.getBlockState(pos);
            world.notifyBlockUpdate(pos, state, state, 2);
        }
    }

    public boolean isPowered() {
        if (world != null && world.isRemote) {
            return (this.clientFlags & 1) == 1;
        }
        try {
            return getProxy().getEnergy().isNetworkPowered();
        } catch (GridAccessException e) {
            return false;
        }
    }

    public boolean isActive() {
        if (collectionSuspended) return false;
        if (world != null && world.isRemote) {
            return isPowered() && (this.clientFlags & 2) == 2;
        }
        long now = world != null ? world.getTotalWorldTime() : Long.MIN_VALUE;
        if (world != null && getInstalledUpgrades(Upgrades.REDSTONE) > 0) {
            RedstoneMode mode = (RedstoneMode) getConfigManager().getSetting(Settings.REDSTONE_CONTROLLED);
            if (mode == RedstoneMode.SIGNAL_PULSE && pulseTick != now) return false;
            if (mode == RedstoneMode.HIGH_SIGNAL && !world.isBlockPowered(pos)) return false;
            if (mode == RedstoneMode.LOW_SIGNAL && world.isBlockPowered(pos)) return false;
        }
        if (now == activeCacheTick) {
            return activeCacheServer;
        }
        boolean active;
        try {
            active = getProxy().isActive();
        } catch (Exception e) {
            active = false;
        }
        activeCacheServer = active;
        activeCacheTick = now;
        return active;
    }

    public int getCenterOffsetX() { return this.centerOffsetX; }

    public int getCenterOffsetY() { return this.centerOffsetY; }

    public int getCenterOffsetZ() { return this.centerOffsetZ; }

    public int getRangeMinX() { return this.rangeMinX; }

    public int getRangeMinY() { return this.rangeMinY; }

    public int getRangeMinZ() { return this.rangeMinZ; }

    public int getRangeMaxX() { return this.rangeMaxX; }

    public int getRangeMaxY() { return this.rangeMaxY; }

    public int getRangeMaxZ() { return this.rangeMaxZ; }

    public int getDimX() { return this.rangeMaxX - this.rangeMinX + 1; }

    public int getDimY() { return this.rangeMaxY - this.rangeMinY + 1; }

    public int getDimZ() { return this.rangeMaxZ - this.rangeMinZ + 1; }

    public boolean isShowBounds() {
        return this.showBounds;
    }

    public void setShowBounds(boolean show) {
        if (show != this.showBounds) {
            this.showBounds = show;
            markDirty();
            notifyClient();
        }
    }

    /**
     * 设置收集区域.中心偏移每轴限制在 ±maxCenterOffset,每轴延伸限制在 [-maxRange, 0] / [0, maxRange].
     */
    public void setRegion(int cx, int cy, int cz,
                          int minX, int minY, int minZ,
                          int maxX, int maxY, int maxZ) {
        int maxOffset = com.github.aeddddd.ae2enhanced.config.ServerConfig.current().collector.maxCenterOffset;
        int maxRange = com.github.aeddddd.ae2enhanced.config.ServerConfig.current().collector.maxRange;
        int ncx = clamp(cx, -maxOffset, maxOffset);
        int ncy = clamp(cy, -maxOffset, maxOffset);
        int ncz = clamp(cz, -maxOffset, maxOffset);
        int nMinX = clamp(minX, -maxRange, 0);
        int nMinY = clamp(minY, -maxRange, 0);
        int nMinZ = clamp(minZ, -maxRange, 0);
        int nMaxX = clamp(maxX, 0, maxRange);
        int nMaxY = clamp(maxY, 0, maxRange);
        int nMaxZ = clamp(maxZ, 0, maxRange);
        if (ncx == this.centerOffsetX && ncy == this.centerOffsetY && ncz == this.centerOffsetZ
                && nMinX == this.rangeMinX && nMinY == this.rangeMinY && nMinZ == this.rangeMinZ
                && nMaxX == this.rangeMaxX && nMaxY == this.rangeMaxY && nMaxZ == this.rangeMaxZ) {
            return;
        }
        this.centerOffsetX = ncx;
        this.centerOffsetY = ncy;
        this.centerOffsetZ = ncz;
        this.rangeMinX = nMinX;
        this.rangeMinY = nMinY;
        this.rangeMinZ = nMinZ;
        this.rangeMaxX = nMaxX;
        this.rangeMaxY = nMaxY;
        this.rangeMaxZ = nMaxZ;
        markDirty();
        notifyClient();
    }

    private void notifyClient() {
        if (world != null && !world.isRemote) {
            net.minecraft.block.state.IBlockState state = world.getBlockState(pos);
            world.notifyBlockUpdate(pos, state, state, 2);
        }
    }

    // ---- 过滤库存与升级槽 ----

    public BlockPos getRegionCenter() {
        return pos.add(this.centerOffsetX, this.centerOffsetY, this.centerOffsetZ);
    }

    public AxisAlignedBB getCollectionArea() {
        if (cachedArea == null
                || areaSnapshotCenterX != centerOffsetX || areaSnapshotCenterY != centerOffsetY || areaSnapshotCenterZ != centerOffsetZ
                || areaSnapshotMinX != rangeMinX || areaSnapshotMinY != rangeMinY || areaSnapshotMinZ != rangeMinZ
                || areaSnapshotMaxX != rangeMaxX || areaSnapshotMaxY != rangeMaxY || areaSnapshotMaxZ != rangeMaxZ) {
            areaSnapshotCenterX = centerOffsetX; areaSnapshotCenterY = centerOffsetY; areaSnapshotCenterZ = centerOffsetZ;
            areaSnapshotMinX = rangeMinX; areaSnapshotMinY = rangeMinY; areaSnapshotMinZ = rangeMinZ;
            areaSnapshotMaxX = rangeMaxX; areaSnapshotMaxY = rangeMaxY; areaSnapshotMaxZ = rangeMaxZ;
            BlockPos c = getRegionCenter();
            cachedArea = new AxisAlignedBB(
                    c.getX() + this.rangeMinX, c.getY() + this.rangeMinY, c.getZ() + this.rangeMinZ,
                    c.getX() + this.rangeMaxX + 1, c.getY() + this.rangeMaxY + 1, c.getZ() + this.rangeMaxZ + 1
            );
        }
        return cachedArea;
    }

    public AppEngInternalAEInventory getConfig() {
        return this.config;
    }

    public ItemStackHandler getBuffer() {
        return this.buffer;
    }

    private StackUpgradeInventory getUpgrades() {
        if (this.upgrades == null) {
            this.upgrades = new StackUpgradeInventory(getProxy().getMachineRepresentation(), this, UPGRADE_SLOTS);
        }
        return this.upgrades;
    }

    @Override
    public int getInstalledUpgrades(Upgrades u) {
        return getUpgrades().getInstalledUpgrades(u);
    }

    @Override
    public IItemHandler getInventoryByName(String name) {
        if ("config".equals(name)) {
            return this.config;
        }
        if ("upgrades".equals(name)) {
            return getUpgrades();
        }
        return null;
    }

    @Override
    public net.minecraft.tileentity.TileEntity getTile() {
        return this;
    }

    @Override
    public appeng.api.util.IConfigManager getConfigManager() {
        if (this.configManager == null) {
            this.configManager = new appeng.util.ConfigManager(this);
            this.configManager.registerSetting(Settings.REDSTONE_CONTROLLED, RedstoneMode.IGNORE);
            this.configManager.registerSetting(Settings.FUZZY_MODE, FuzzyMode.IGNORE_ALL);
            this.configManager.registerSetting(Settings.CRAFT_ONLY, YesNo.NO);
        }
        return this.configManager;
    }

    @Override
    public void updateSetting(appeng.api.util.IConfigManager manager, Enum settingName, Enum newValue) {
        this.markDirty();
    }

    @Override
    public appeng.api.networking.IGridNode getActionableNode() {
        return getProxy().getNode();
    }

    // ---- 收集逻辑 ----

    @Override
    public void saveChanges() {
        this.markDirty();
    }

    /**
     * 尝试收集单个已存在的物品实体.成功时销毁实体并返回 true.
     */
    public boolean tryCollect(EntityItem entityItem) {
        if (world == null || world.isRemote) return false;

        ItemStack stack = entityItem.getItem();
        if (stack.isEmpty()) return false;

        ItemStack remaining = tryCollectStack(stack);
        if (remaining.isEmpty()) {
            entityItem.setDead();
            this.statEntitiesPrevented++;
            return true;
        }

        if (remaining.getCount() < stack.getCount()) {
            entityItem.setItem(remaining);
            this.statEntitiesPrevented++;
            return false; // 实体仍存在,但数量减少
        }

        return false;
    }

    /**
     * 尝试收集一个 ItemStack.
     * 返回 ItemStack.EMPTY 表示全部处理(进网或进缓冲区).
     * 返回非空表示缓冲区也放不下,只能生成实体.
     */
    public ItemStack tryCollectStack(ItemStack stack) {
        if (world == null || world.isRemote) return stack;
        if (stack.isEmpty()) return ItemStack.EMPTY;
        if (!isActive()) return stack;
        if (!matchesFilter(stack)) return stack;

        // 第一步:尝试注入网络
        ItemStack remaining = injectToNetwork(stack, Actionable.MODULATE);
        if (remaining.isEmpty()) {
            return ItemStack.EMPTY;
        }

        // 第二步:剩余部分放入内部缓冲区
        if (isActive()) {
            ItemStack bufferRemain = insertToBuffer(remaining);
            if (bufferRemain.isEmpty()) {
                return ItemStack.EMPTY;
            }
            // 缓冲区部分能放下:记录统计
            this.statItemsBuffered += remaining.getCount() - bufferRemain.getCount();
            return bufferRemain;
        }

        return remaining;
    }

    /**
     * 强制收集:范围内有收集器且匹配过滤时,绝不生成实体.
     * 返回剩余物品(仅当缓冲区满时).
     */
    public ItemStack tryCollectStackForced(ItemStack stack) {
        if (world == null || world.isRemote) return stack;
        if (stack.isEmpty()) return ItemStack.EMPTY;
        if (!isActive()) return stack;
        if (!matchesFilter(stack)) return stack;

        // 插入时合并到已有堆叠，flushBuffer 只负责注网。
        // 事件路径(方块破坏/实体掉落)调用频率高,逐次 poweredInsert 全网络遍历是 spark 热点
        ItemStack bufferRemain = insertToBuffer(stack);
        int buffered = stack.getCount() - bufferRemain.getCount();
        if (buffered > 0) {
            this.statItemsBuffered += buffered;
        }
        if (bufferRemain.isEmpty()) {
            this.statEntitiesPrevented++;
            return ItemStack.EMPTY;
        }

        // 缓冲区放不下时回退直接注网,保持"范围内有收集器绝不生成实体"的保证
        ItemStack remaining = injectToNetwork(bufferRemain, Actionable.MODULATE);
        if (remaining.isEmpty()) {
            this.statEntitiesPrevented++;
            return ItemStack.EMPTY;
        }

        this.statBufferOverflows++;
        return remaining;
    }

    private ItemStack injectToNetwork(ItemStack stack, Actionable mode) {
        try {
            IItemStorageChannel channel = appeng.api.AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
            IAEItemStack toInsert = channel.createStack(stack);
            if (toInsert == null) return stack;

            IAEItemStack remaining = Platform.poweredInsert(
                    getProxy().getEnergy(),
                    getProxy().getStorage().getInventory(channel),
                    toInsert,
                    new MachineSource(this)
            );

            if (remaining != null && remaining.getStackSize() > 0) {
                return remaining.createItemStack();
            }
            this.statItemsInjected += stack.getCount();
            return ItemStack.EMPTY;
        } catch (GridAccessException e) {
            return stack;
        }
    }

    private ItemStack insertToBuffer(ItemStack stack) {
        ItemStack current = stack.copy();
        for (int i = 0; i < this.buffer.getSlots() && !current.isEmpty(); i++) {
            current = this.buffer.insertItem(i, current, false);
        }
        return current;
    }

    /**
     * 判断物品是否匹配过滤槽.过滤槽为空时收集所有物品.
     */
    public boolean matchesFilter(ItemStack stack) {
        if (stack.isEmpty()) return false;
        int activeSlots = getAvailableFilterSlots();
        FuzzyMode fuzzy = getInstalledUpgrades(Upgrades.FUZZY) > 0
                ? (FuzzyMode) getConfigManager().getSetting(Settings.FUZZY_MODE) : null;
        boolean damageable = fuzzy != null && (stack.getItem().isDamageable()
                || Platform.isGTDamageableItem(stack.getItem()));
        IAEItemStack actual = damageable ? AEItemStack.fromItemStack(stack) : null;
        boolean hasAnyFilter = false;
        for (int i = 0; i < activeSlots; i++) {
            IAEItemStack filter = this.config.getAEStackInSlot(i);
            if (filter == null) continue;
            hasAnyFilter = true;
            if (actual != null ? filter.fuzzyComparison(actual, fuzzy) : isFilterMatch(filter, stack)) {
                return true;
            }
        }
        return !hasAnyFilter;
    }

    private boolean isFilterMatch(IAEItemStack filter, ItemStack stack) {
        if (filter == null) return false;
        ItemStack filterStack = filter.getDefinition();
        if (filterStack.isEmpty()) return false;

        if (filterStack.getItem() != stack.getItem()) return false;

        if (filterStack.getHasSubtypes() && filterStack.getMetadata() != stack.getMetadata()) {
            return false;
        }

        if (filterStack.hasTagCompound()) {
            if (!filterStack.getTagCompound().equals(stack.getTagCompound())) {
                return false;
            }
        }

        return true;
    }

    // ---- 统计 ----

    public int getAvailableFilterSlots() {
        int capacityUpgrades = getInstalledUpgrades(Upgrades.CAPACITY);
        return Math.min(18 + capacityUpgrades * 9, CONFIG_SIZE);
    }

    // ---- 物品栏变化回调 ----

    private void logStats() {
        if (statItemsInjected == 0 && statEntitiesPrevented == 0 && statItemsBuffered == 0 && statBufferOverflows == 0) {
            return;
        }
        AE2Enhanced.LOGGER.debug("[AE2E] Collector at {} stats: injected={}, prevented={}, buffered={}, overflows={}",
                this.pos, this.statItemsInjected, this.statEntitiesPrevented, this.statItemsBuffered, this.statBufferOverflows);
    }

    // ---- NBT ----

    @Override
    public void onChangeInventory(IItemHandler inv, int slot, InvOperation mc, ItemStack removed, ItemStack added) {
        this.markDirty();
    }

    @Override
    public void readFromNBT(NBTTagCompound compound) {
        super.readFromNBT(compound);
        if (compound.hasKey("rangeMinX")) {
            this.centerOffsetX = compound.getInteger("centerOffsetX");
            this.centerOffsetY = compound.getInteger("centerOffsetY");
            this.centerOffsetZ = compound.getInteger("centerOffsetZ");
            this.rangeMinX = compound.getInteger("rangeMinX");
            this.rangeMinY = compound.getInteger("rangeMinY");
            this.rangeMinZ = compound.getInteger("rangeMinZ");
            this.rangeMaxX = compound.getInteger("rangeMaxX");
            this.rangeMaxY = compound.getInteger("rangeMaxY");
            this.rangeMaxZ = compound.getInteger("rangeMaxZ");
            this.showBounds = compound.getBoolean("showBounds");
        } else if (compound.hasKey("range")) {
            // 旧版本兼容:单一对称半径
            int r = compound.getInteger("range");
            this.rangeMinX = this.rangeMinY = this.rangeMinZ = -r;
            this.rangeMaxX = this.rangeMaxY = this.rangeMaxZ = r;
        }
        this.config.readFromNBT(compound, "config");
        getUpgrades().readFromNBT(compound, "upgrades");
        this.clientFlags = compound.getInteger("clientFlags");
        // 持久化 GUI 设置（红石控制/模糊模式/CRAFT_ONLY 等）,ConfigManager 自带 NBT 支持
        getConfigManager().readFromNBT(compound);
        if (compound.hasKey("buffer")) {
            this.buffer.deserializeNBT(compound.getCompoundTag("buffer"));
            mergeBufferStacks();
        }
    }

    // ---- 客户端同步 ----

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound compound) {
        super.writeToNBT(compound);
        compound.setInteger("centerOffsetX", this.centerOffsetX);
        compound.setInteger("centerOffsetY", this.centerOffsetY);
        compound.setInteger("centerOffsetZ", this.centerOffsetZ);
        compound.setInteger("rangeMinX", this.rangeMinX);
        compound.setInteger("rangeMinY", this.rangeMinY);
        compound.setInteger("rangeMinZ", this.rangeMinZ);
        compound.setInteger("rangeMaxX", this.rangeMaxX);
        compound.setInteger("rangeMaxY", this.rangeMaxY);
        compound.setInteger("rangeMaxZ", this.rangeMaxZ);
        compound.setBoolean("showBounds", this.showBounds);
        this.config.writeToNBT(compound, "config");
        getUpgrades().writeToNBT(compound, "upgrades");
        compound.setInteger("clientFlags", this.clientFlags);
        // 持久化 GUI 设置（红石控制/模糊模式/CRAFT_ONLY 等）
        getConfigManager().writeToNBT(compound);
        compound.setTag("buffer", this.buffer.serializeNBT());
        return compound;
    }

    @Override
    public NBTTagCompound getUpdateTag() {
        NBTTagCompound tag = super.getUpdateTag();
        writeRegionToNBT(tag);
        tag.setInteger("clientFlags", this.clientFlags);
        return tag;
    }

    @Override
    public void handleUpdateTag(NBTTagCompound tag) {
        super.handleUpdateTag(tag);
        readRegionFromNBT(tag);
        this.clientFlags = tag.getInteger("clientFlags");
        updateClientBoundsRegistration();
    }

    private void writeRegionToNBT(NBTTagCompound tag) {
        tag.setInteger("centerOffsetX", this.centerOffsetX);
        tag.setInteger("centerOffsetY", this.centerOffsetY);
        tag.setInteger("centerOffsetZ", this.centerOffsetZ);
        tag.setInteger("rangeMinX", this.rangeMinX);
        tag.setInteger("rangeMinY", this.rangeMinY);
        tag.setInteger("rangeMinZ", this.rangeMinZ);
        tag.setInteger("rangeMaxX", this.rangeMaxX);
        tag.setInteger("rangeMaxY", this.rangeMaxY);
        tag.setInteger("rangeMaxZ", this.rangeMaxZ);
        tag.setBoolean("showBounds", this.showBounds);
    }

    private void readRegionFromNBT(NBTTagCompound tag) {
        this.centerOffsetX = tag.getInteger("centerOffsetX");
        this.centerOffsetY = tag.getInteger("centerOffsetY");
        this.centerOffsetZ = tag.getInteger("centerOffsetZ");
        this.rangeMinX = tag.getInteger("rangeMinX");
        this.rangeMinY = tag.getInteger("rangeMinY");
        this.rangeMinZ = tag.getInteger("rangeMinZ");
        this.rangeMaxX = tag.getInteger("rangeMaxX");
        this.rangeMaxY = tag.getInteger("rangeMaxY");
        this.rangeMaxZ = tag.getInteger("rangeMaxZ");
        this.showBounds = tag.getBoolean("showBounds");
    }

    @Override
    public SPacketUpdateTileEntity getUpdatePacket() {
        return new SPacketUpdateTileEntity(this.pos, 0, getUpdateTag());
    }

    // ---- 掉落物 ----

    @Override
    public void onDataPacket(NetworkManager net, SPacketUpdateTileEntity pkt) {
        handleUpdateTag(pkt.getNbtCompound());
    }

    public void dropContents() {
        if (world == null || world.isRemote) return;
        collectionSuspended = true;
        activeCacheServer = false;
        CollectorRegistry.unregister(this);
        dropInventory(getUpgrades(), world, pos);
        dropInventory(this.buffer, world, pos);
    }
}

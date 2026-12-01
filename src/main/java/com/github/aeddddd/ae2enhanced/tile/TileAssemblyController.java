package com.github.aeddddd.ae2enhanced.tile;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.implementations.ICraftingPatternItem;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.crafting.ICraftingProviderHelper;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.api.util.AECableType;
import appeng.api.util.AEPartLocation;
import appeng.me.helpers.AENetworkProxy;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.config.AE2EnhancedConfig;
import com.github.aeddddd.ae2enhanced.config.ServerConfig;
import com.github.aeddddd.ae2enhanced.crafting.*;
import com.github.aeddddd.ae2enhanced.item.ItemUpgradeCard;
import com.github.aeddddd.ae2enhanced.storage.ItemDescriptor;
import com.github.aeddddd.ae2enhanced.util.FeEnergyPayment;
import com.github.aeddddd.ae2enhanced.util.ForceKillHelper;
import com.github.aeddddd.ae2enhanced.util.compat.Ae2fcFluidPatternHelper;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.SoundEvents;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.*;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandlerModifiable;
import net.minecraftforge.items.ItemStackHandler;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.*;

public class TileAssemblyController extends TileAENetworkBase implements ICraftingProvider, ITickable, IActionHost {

    public static final int UPGRADE_SLOTS = 6;
    public static final int PATTERN_SLOTS_PER_PAGE = 102; // 17×6
    public static final int PATTERN_PAGES_BASE = 5;               // 基础页数
    public static final int PATTERN_PAGES_PER_CAPACITY = 5;       // 每张扩容升级卡增加的页数
    public static final int PATTERN_PAGES_MAX = 30;               // 普通页数上限
    /** 满级容量卡的逻辑无限容量；仍保留 100,000 条硬上限防止误操作耗尽内存. */
    public static final int PATTERN_SLOTS_INFINITE = 100_000;
    public static final int PATTERN_PAGES_INFINITE =
            (PATTERN_SLOTS_INFINITE + PATTERN_SLOTS_PER_PAGE - 1) / PATTERN_SLOTS_PER_PAGE;
    public static final int PATTERN_SLOTS_MAX = PATTERN_SLOTS_PER_PAGE * PATTERN_PAGES_INFINITE;
    public static final int TOTAL_SLOTS_MAX = UPGRADE_SLOTS + PATTERN_SLOTS_MAX;            // 2886
    public static final int TOTAL_SLOTS_BASE = UPGRADE_SLOTS + PATTERN_SLOTS_PER_PAGE * PATTERN_PAGES_BASE; // 486

    /** 单 tick 内可同时推进的配方数上限（跨配方并行模块满级 = 不限）. */
    public static final int CONCURRENT_RECIPES_LIMIT_MAX = Integer.MAX_VALUE;

    private static final IActionSource MACHINE_SOURCE = new IActionSource() {
        @Override public Optional<EntityPlayer> player() { return Optional.empty(); }
        @Override public Optional<appeng.api.networking.security.IActionHost> machine() { return Optional.empty(); }
        @Override public <T> Optional<T> context(Class<T> clazz) { return Optional.empty(); }
    };

    private int tickCounter = 0;
    private boolean formed = false;
    private BlockPos activeMeInterfacePos = null;

    private boolean networkActive = false;
    private boolean networkPowered = false;
    /**
     * 跨配方并行预算：并行上限被拆成多份「在途占用」，同一结算周期内由多个样板共享，
     * 而不是被单个样板吃满后整枢纽空等（见 {@link AssemblyParallelBudget}）.
     */
    private final AssemblyParallelBudget parallelBudget = new AssemblyParallelBudget();
    /** world 不可用时的兜底时钟（正常路径恒为 world.getTotalWorldTime()）. */
    private long parallelFallbackTick = 0;
    /** 能耗计时：{@code energyTick} 为当前计费 tick，换 tick 时清零 {@code energyUsedThisTick}. */
    private long energyTick = Long.MIN_VALUE;
    private long energyUsedThisTick = 0;
    private final PatternItemHandler itemHandler = new PatternItemHandler();
    private boolean batchBusy = false;

    /** 黑洞合成缓存：事件视界内的物品被吸入到这里,每 20 ticks 尝试匹配配方 */
    private final List<ItemStack> blackHoleBuffer = new ArrayList<>();
    private int blackHoleCraftTicks = 0;
    private long energyCarry = 0L;
    private AssemblyPatternIndex patterns = new AssemblyPatternIndex(0);
    @Nullable
    private UUID patternStoreId;
    private boolean patternStoreLoaded;
    private boolean suppressStoreSave;
    private long patternLayoutRevision = Long.MIN_VALUE;
    private int unlockedPatternRows;
    private int syncedPatternCount;
    private int syncedUniqueCount;
    private int syncedUnlockedRows;

    private static long saturatedAddEnergy(long a, long b) {
        long sum = a + b;
        return sum < 0L ? Long.MAX_VALUE : sum;
    }

    /** 缓存样板是否为纯虚拟合成(getRemainingItems 全空),String key 避免 hash 碰撞 */
    private final Map<ICraftingPatternDetails, Boolean> patternVirtualCache = new HashMap<>();
    /** 虚拟轨道输出模板缓存: PatternHelper.getOutput 的返回值为构造期快照(outputs[0]),与输入栏位无关,
     *  其 9 槽校验循环对固定样板恒得同一结果——按 pattern 实例缓存可整体跳过(spark 热点 ~5%).
     *  /ct reload 不改变已有 PatternHelper 实例的行为(standardRecipe 为构造期 final),缓存与原生等价;
     *  失效随实例生命周期(样板重新解码 = 新实例). */
    private final Map<ICraftingPatternDetails, ItemStack> patternOutputCache = new HashMap<>();
    /** getParallelCap 缓存:槽位 0 内容变化或升级注册表修订时失效(-1 = 未缓存).
     *  isBusy() 每 tick 调用,未缓存时 keyOf 的字符串拼接是 spark 采样热点之一. */
    private long cachedParallelCap = -1;
    private long cachedParallelCapRevision = -1;
    /** 样板解码缓存: 槽位 -> (物品快照, 解码结果). 避免网格每次重算都重建 PatternHelper + 配方匹配 */
    private final List<ItemStack> pendingOutputs = new ArrayList<>();
    private final List<NBTTagCompound> pendingOutputUnknownEntries = new ArrayList<>();
    private final List<NBTTagCompound> blackHoleUnknownEntries = new ArrayList<>();
    private static final int MAX_PENDING_OUTPUTS = 4096;
    private static final int BLACK_HOLE_OVERFLOW_TYPES = 5;

    /** 真实合成 batch 信息缓存：配方、催化剂槽位、槽位物品模板 */
    public static class PatternBatchInfo {
        public IRecipe recipe;
        public java.util.BitSet catalystSlots;  // 真催化剂：remaining 与 input 完全一致(NBT 不变)
        public java.util.BitSet transformSlots; // 消耗性转换：remaining 与 input 同一物品但 NBT 不同(如耐久扣减)
        public IAEItemStack[] slotTemplates;    // 每个槽位实际提取的物品模板(用于构造 InventoryCrafting)
    }
    private final Map<ICraftingPatternDetails, PatternBatchInfo> patternBatchInfoCache = new HashMap<>();
    private final List<Integer> jobTimers = new ArrayList<>();
    // eventHorizonStrikes removed: banish-to-overworld fallback no longer exists
    private boolean patternsDirty = false;
    private int patternRefreshTicks = 0;
    /** 槽位变化的客户端同步脏标记：onContentsChanged 置位,update() 中每 tick 最多合并通知一次 */
    private boolean clientSyncDirty = false;
    /** 事件视界实体扫描/物品吸入的 tick 节流计数器,每 5 tick 执行一次以减轻 TPS 压力 */
    private int eventHorizonTickCounter = 0;
    /**
     * canAcceptPattern 命中的第一个空样板槽提示：tryAutoUploadPattern 校验后直接写该槽,
     * 自动上传路径因此只保留 canAcceptPattern 的一次必要扫描（去重必须按槽位顺序判断）.
     * 仅在服务端样板库已加载时记录；样板索引实例、revision、容量任一变化即失效.
     */
    private AssemblyPatternIndex uploadHintIndex;
    private long uploadHintRevision = Long.MIN_VALUE;
    private int uploadHintCapacity = -1;
    private int uploadHintSlot = -1;
    /** 当前合成任务的 ActionSource(由 Mixin 在 pushPattern 前设置),用于让 AE2 正确追踪产物 */
    private IActionSource currentSource = null;

    public void setCurrentActionSource(IActionSource source) {
        this.currentSource = source;
    }

    private IActionSource getEffectiveSource() {
        return currentSource != null ? currentSource : MACHINE_SOURCE;
    }

    public boolean isFormed() {
        return formed;
    }

    @Override
    public double getMaxRenderDistanceSquared() {
        return 65536.0; // 256 格渲染距离,确保远处也能看到黑洞效果
    }

    public PatternItemHandler getItemHandler() {
        return itemHandler;
    }

    // ---------- 样板库 / 持久化 ----------

    private void ensurePatternStorage() {
        if (patternStoreLoaded || world == null || world.isRemote) {
            return;
        }
        if (patternStoreId == null) {
            patternStoreId = UUID.randomUUID();
        }
        patterns.setCapacity(getPatternSlotCount());
        AssemblyPatternIndex loaded = AssemblyPatternStorageFile.load(world, patternStoreId);
        if (loaded != null) {
            patterns = loaded;
            patterns.setCapacity(getPatternSlotCount());
            clearUploadHint();
        }
        // 无论 base 是否存在都重试迁移：上次迁移失败的 legacy 槽会随 items 保存，
        // 不能在 store 已存在时直接清除。
        migrateLegacyPatterns();
        patternStoreLoaded = true;
        patternsDirty = true;
    }

    private void migrateLegacyPatterns() {
        if (world == null || world.isRemote) {
            return;
        }
        patterns.setCapacity(getPatternSlotCount());
        Map<Integer, ItemStack> legacy = itemHandler.snapshotLegacyPatterns();
        if (legacy.isEmpty()) {
            return;
        }
        for (Map.Entry<Integer, ItemStack> entry : legacy.entrySet()) {
            int slot = entry.getKey();
            if (slot < UPGRADE_SLOTS) {
                continue;
            }
            ItemStack stack = entry.getValue();
            if (stack.isEmpty()) {
                itemHandler.clearLegacyPattern(slot);
                continue;
            }
            int index = slot - UPGRADE_SLOTS;
            if (patterns.recordAt(index) != null) {
                ItemStack existing = patterns.patternAt(index);
                if (!existing.isEmpty() && ItemStack.areItemStacksEqual(existing, stack)) {
                    itemHandler.clearLegacyPattern(slot);
                }
                continue;
            }
            if (addPatternRecord(index, stack)) {
                itemHandler.clearLegacyPattern(slot);
            } else {
                AE2Enhanced.LOGGER.warn("[AE2E] Could not migrate assembly pattern in legacy slot {}: {}",
                        slot, stack);
            }
        }
    }

    private void savePatternStorage() {
        if (world == null || world.isRemote) {
            return;
        }
        ensurePatternStorage();
        if (patternStoreId != null) {
            AssemblyPatternStorageFile.save(world, patternStoreId, patterns);
        }
    }

    private void deletePatternStorage() {
        if (world != null && !world.isRemote && patternStoreId != null) {
            AssemblyPatternStorageFile.delete(world, patternStoreId);
        }
        patternStoreId = null;
        patternStoreLoaded = false;
    }

    private boolean addPatternRecord(int index, ItemStack stack) {
        if (world == null || world.isRemote || stack.isEmpty()) {
            return false;
        }
        if (!(stack.getItem() instanceof ICraftingPatternItem)) {
            return false;
        }
        ICraftingPatternDetails details = ((ICraftingPatternItem) stack.getItem())
                .getPatternForItem(stack, world);
        if (details == null) {
            return false;
        }
        boolean virtual = isVirtualRecipe(details);
        boolean fluid = Ae2fcFluidPatternHelper.isFluidCraftPattern(details);
        AssemblyPatternRecord record;
        try {
            record = AssemblyPatternRecord.create(stack, details, virtual, fluid);
        } catch (RuntimeException e) {
            AE2Enhanced.LOGGER.warn("[AE2E] Rejected assembly pattern {}: {}", stack, e.toString());
            return false;
        }
        int capacity = getPatternSlotCount();
        if (index < 0 || index >= capacity) {
            return false;
        }
        if (patterns.capacity() < capacity) {
            patterns.setCapacity(capacity);
        }
        if (!patterns.add(index, record)) {
            return false;
        }
        if (patternStoreId != null) {
            AssemblyPatternStorageFile.appendAdd(world, patternStoreId, index, record);
        }
        patternsDirty = true;
        clientSyncDirty = true;
        markDirty();
        return true;
    }

    private ItemStack removePatternRecord(int index) {
        ItemStack removed = patterns.remove(index);
        if (!removed.isEmpty()) {
            clientSyncDirty = true;
            patternsDirty = true;
            if (patternStoreId != null) {
                AssemblyPatternStorageFile.appendRemove(world, patternStoreId, index);
            }
        }
        return removed;
    }

    public int getPatternCount() {
        return world != null && world.isRemote ? syncedPatternCount : patterns.occupied();
    }

    public int getUniquePatternCount() {
        return world != null && world.isRemote ? syncedUniqueCount : patterns.uniqueRecords().size();
    }

    public int getPatternRowCount() {
        return (getPatternSlotCount() + 8) / 9;
    }

    /** 当前已解锁的样板行数：行满 9 槽才解锁下一行，最少 1 行. */
    public int getUnlockedPatternRows() {
        if (world != null && world.isRemote) {
            return Math.max(1, syncedUnlockedRows);
        }
        long revision = patterns.revision();
        if (patternLayoutRevision == revision) {
            return unlockedPatternRows;
        }
        int rows = getPatternRowCount();
        int fullRows = 0;
        for (int row = 0; row < rows; row++) {
            boolean full = true;
            for (int col = 0; col < 9; col++) {
                if (isPatternSlotEmpty(row * 9 + col)) {
                    full = false;
                    break;
                }
            }
            if (!full) {
                break;
            }
            fullRows++;
        }
        unlockedPatternRows = Math.max(1, Math.min(rows, fullRows + 1));
        patternLayoutRevision = revision;
        return unlockedPatternRows;
    }

    /**
     * 样板槽是否为空。服务端样板库已加载时直接查索引,避免 {@code patternAt} 复制 ItemStack/NBT；
     * mirror 视图（客户端/样板库未加载）仍按槽位内容判断,与原 {@code getStackInSlot().isEmpty()} 等价.
     */
    private boolean isPatternSlotEmpty(int index) {
        if (index < 0 || index >= getPatternSlotCount()) {
            return true;
        }
        if (world == null || world.isRemote || !patternStoreLoaded) {
            return itemHandler.getStackInSlot(UPGRADE_SLOTS + index).isEmpty();
        }
        return patterns.recordAt(index) == null;
    }

    public int findPatternRow(String query) {
        if (query == null || query.trim().isEmpty()) {
            return -1;
        }
        String needle = query.trim().toLowerCase(Locale.ROOT);
        int patternSlots = getPatternSlotCount();
        for (int slot = 0; slot < patternSlots; slot++) {
            if (isPatternSlotEmpty(slot)) {
                continue;
            }
            AssemblyPatternRecord record = patterns.recordAt(slot);
            String haystack;
            if (record != null) {
                haystack = patternSearchText(record.patternCopy(), record);
            } else {
                ItemStack pattern = itemHandler.getStackInSlot(UPGRADE_SLOTS + slot);
                if (pattern.isEmpty()) {
                    continue;
                }
                haystack = patternSearchText(pattern, null);
            }
            if (haystack.contains(needle)) {
                return slot / 9;
            }
        }
        return -1;
    }

    /** 名称 + 各输出名的小写匹配文本；用文本输入不可能出现的 NUL 分隔,避免匹配跨越两条名称. */
    private static String patternSearchText(ItemStack pattern, @Nullable AssemblyPatternRecord record) {
        StringBuilder builder = new StringBuilder(pattern.getDisplayName().toLowerCase(Locale.ROOT));
        if (record != null) {
            for (IAEItemStack output : record.outputs()) {
                if (output == null || output.getDefinition() == null) {
                    continue;
                }
                builder.append('\u0000').append(output.getDefinition().getDisplayName().toLowerCase(Locale.ROOT));
            }
        }
        return builder.toString();
    }

    public int importPatternsFromNetwork(EntityPlayer player) {
        if (world == null || world.isRemote || player == null) {
            return 0;
        }
        IGridNode node = getProxy() == null ? null : getProxy().getNode();
        if (node == null || node.getGrid() == null) {
            return 0;
        }
        IStorageGrid storage = node.getGrid().getCache(IStorageGrid.class);
        if (storage == null) {
            return 0;
        }
        IItemStorageChannel channel = AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
        IMEMonitor<IAEItemStack> monitor = storage.getInventory(channel);
        IItemList<IAEItemStack> list = monitor.getStorageList();
        List<IAEItemStack> candidates = new ArrayList<>();
        for (IAEItemStack stack : list) {
            if (stack == null || stack.getStackSize() <= 0) {
                continue;
            }
            if (isValidPattern(stack.getDefinition())) {
                candidates.add(stack.copy());
            }
        }
        int imported = 0;
        // 首次适配语义：scanFrom 只在前缀槽位确定占用后前移；提取/写入失败时保持原位,与每次从 0 重扫等价.
        int scanFrom = 0;
        for (IAEItemStack candidate : candidates) {
            int slot = findFreePatternSlot(scanFrom);
            if (slot < 0) {
                break;
            }
            scanFrom = slot;
            IAEItemStack request = candidate.copy();
            request.setStackSize(1);
            IAEItemStack extracted = monitor.extractItems(request, Actionable.MODULATE, MACHINE_SOURCE);
            if (extracted == null || extracted.getStackSize() <= 0) {
                continue;
            }
            ItemStack pattern = extracted.createItemStack();
            if (!addPatternRecord(slot, pattern)) {
                monitor.injectItems(extracted, Actionable.MODULATE, MACHINE_SOURCE);
                continue;
            }
            imported++;
            scanFrom = slot + 1;
        }
        if (imported > 0) {
            patternsDirty = true;
            markDirty();
        }
        return imported;
    }

    public int optimizePatterns(EntityPlayer player) {
        if (world == null || world.isRemote) {
            return 0;
        }
        List<ItemStack> removed = new ArrayList<>();
        int count = patterns.optimize(removed::add);
        for (ItemStack stack : removed) {
            returnPatternToNetworkOrPlayer(stack, player);
        }
        if (count > 0) {
            patternsDirty = true;
            clientSyncDirty = true;
            markDirty();
            savePatternStorage();
        }
        return count;
    }

    private int findFreePatternSlot(int fromIndex) {
        int capacity = Math.min(getPatternSlotCount(), getUnlockedPatternRows() * 9);
        for (int slot = Math.max(0, fromIndex); slot < capacity; slot++) {
            if (patterns.recordAt(slot) == null) {
                return slot;
            }
        }
        return -1;
    }

    private void returnPatternToNetworkOrPlayer(ItemStack stack, EntityPlayer player) {
        if (stack.isEmpty()) {
            return;
        }
        IAEItemStack aeStack = AEItemStack.fromItemStack(stack);
        if (aeStack != null) {
            IGridNode node = getProxy() == null ? null : getProxy().getNode();
            if (node != null && node.getGrid() != null) {
                IStorageGrid storage = node.getGrid().getCache(IStorageGrid.class);
                if (storage != null) {
                    IItemStorageChannel channel = AEApi.instance().storage()
                            .getStorageChannel(IItemStorageChannel.class);
                    IAEItemStack remainder = storage.getInventory(channel)
                            .injectItems(aeStack, Actionable.MODULATE, MACHINE_SOURCE);
                    if (remainder == null || remainder.getStackSize() <= 0) {
                        return;
                    }
                    stack = remainder.createItemStack();
                }
            }
        }
        if (player != null && player.inventory.addItemStackToInventory(stack)) {
            return;
        }
        if (world != null) {
            dropStack(stack);
        }
    }

    private boolean isVirtualRecipe(ICraftingPatternDetails details) {
        if (details == null || !details.isCraftable()
                || Ae2fcFluidPatternHelper.isFluidCraftPattern(details)) {
            return false;
        }
        IAEItemStack[] inputs = details.getInputs();
        InventoryCrafting ic = new InventoryCrafting(new Container() {
            @Override
            public boolean canInteractWith(net.minecraft.entity.player.EntityPlayer playerIn) {
                return false;
            }
        }, 3, 3);
        for (int i = 0; i < inputs.length && i < 9; i++) {
            if (inputs[i] != null) {
                ic.setInventorySlotContents(i, inputs[i].createItemStack());
            }
        }
        IRecipe recipe = CraftingManager.findMatchingRecipe(ic, world);
        if (recipe == null) {
            return false;
        }
        return recipe.getRemainingItems(ic).stream().allMatch(ItemStack::isEmpty);
    }

    /**
     * 获取当前并行上限.并行升级卡固定在槽位 0,堆叠数量即为安装数量.
     * 0 张 = 64,每多 1 张 ×32,5 张 = Long.MAX_VALUE.
     * 若槽位中放置的是 CraftTweaker 注册的自定义并行升级卡,则使用注册表的值.
     */
    public long getParallelCap() {
        long revision = AssemblyHubUpgradeRegistry.getRevision();
        if (cachedParallelCap >= 0 && cachedParallelCapRevision == revision) {
            return cachedParallelCap;
        }
        long result = computeParallelCap();
        cachedParallelCap = result;
        cachedParallelCapRevision = revision;
        return result;
    }

    private long computeParallelCap() {
        ItemStack stack = itemHandler.getStackInSlot(0);
        if (stack.isEmpty()) {
            return 64;
        }
        // 注册表自定义并行升级
        long custom = AssemblyHubUpgradeRegistry.getParallelValue(stack, stack.getCount());
        if (custom >= 0) {
            return custom;
        }
        // 原生并行升级卡
        if (stack.getItem() instanceof ItemUpgradeCard && stack.getMetadata() == ItemUpgradeCard.META_PARALLEL) {
            int count = stack.getCount();
            if (count >= 5) return Long.MAX_VALUE;
            long cap = 64;
            for (int i = 0; i < count; i++) {
                cap = cap * 32;
                if (cap > 67108864) return 67108864;
            }
            return cap;
        }
        return 64;
    }

    /**
     * 获取当前可用的样板页数.基础 5 页,每张扩容升级卡 +5 页,上限 30 页.
     */
    public int getPatternPages() {
        ItemStack stack = itemHandler.getStackInSlot(ItemUpgradeCard.META_CAPACITY);
        int count = 0;
        if (!stack.isEmpty() && stack.getItem() instanceof ItemUpgradeCard
                && stack.getMetadata() == ItemUpgradeCard.META_CAPACITY) {
            count = stack.getCount();
        }
        if (count >= 5) {
            return PATTERN_PAGES_INFINITE;
        }
        int pages = PATTERN_PAGES_BASE + count * PATTERN_PAGES_PER_CAPACITY;
        return Math.min(pages, PATTERN_PAGES_MAX);
    }

    public boolean isPatternCapacityInfinite() {
        ItemStack stack = itemHandler.getStackInSlot(ItemUpgradeCard.META_CAPACITY);
        return !stack.isEmpty() && stack.getItem() instanceof ItemUpgradeCard
                && stack.getMetadata() == ItemUpgradeCard.META_CAPACITY
                && stack.getCount() >= 5;
    }

    private static void appendStackChunks(List<ItemStack> destination, ItemStack prototype, long count) {
        while (count > 0) {
            int chunk = (int) Math.min(count, Integer.MAX_VALUE);
            ItemStack stack = prototype.copy();
            stack.setCount(chunk);
            destination.add(stack);
            count -= chunk;
        }
    }

    /**
     * 获取当前总样板槽数(可用页数 × 每页槽数)
     */
    public int getPatternSlotCount() {
        return getPatternPages() * PATTERN_SLOTS_PER_PAGE;
    }

    /**
     * 检查是否安装了样板自动上传模块升级(META_RESERVED1,槽位 4).
     */
    public boolean hasAutoUploadUpgrade() {
        ItemStack stack = itemHandler.getStackInSlot(ItemUpgradeCard.META_RESERVED1);
        return !stack.isEmpty() && stack.getItem() instanceof ItemUpgradeCard
                && stack.getMetadata() == ItemUpgradeCard.META_RESERVED1;
    }

    /**
     * 检查控制器是否能接受指定样板(不重复且有空位).
     */
    public boolean canAcceptPattern(ItemStack pattern) {
        if (world == null || world.isRemote || !formed) return false;
        int patternSlots = getPatternSlotCount();
        for (int index = 0; index < patternSlots; index++) {
            ItemStack existing = itemHandler.getStackInSlot(UPGRADE_SLOTS + index);
            if (existing.isEmpty()) {
                rememberUploadSlot(index);
                return true; // 有空位
            }
            if (ItemStack.areItemsEqual(existing, pattern)
                    && java.util.Objects.equals(existing.getTagCompound(), pattern.getTagCompound())) {
                clearUploadHint();
                return false; // 重复
            }
        }
        clearUploadHint();
        return false; // 满且无空位
    }

    /**
     * 尝试将样板自动上传到本控制器的第一个空样板槽位.
     * 上传成功后触发 patternsDirty 通知 AE2 网络重新扫描.
     * @return true 如果上传成功
     */
    public boolean tryAutoUploadPattern(ItemStack pattern) {
        if (world == null || world.isRemote || !formed || pattern.isEmpty()) return false;
        // 防御性检查：仅接受合成样板(crafting=1),拒绝处理样板
        if (pattern.hasTagCompound()) {
            NBTTagCompound tag = pattern.getTagCompound();
            if (!tag.hasKey("crafting", Constants.NBT.TAG_BYTE) || tag.getByte("crafting") != 1) {
                return false;
            }
        } else {
            return false;
        }
        int patternSlots = getPatternSlotCount();
        // canAcceptPattern 刚定位过的空槽优先复用；提示失效时退回全槽扫描,首次适配结果不变.
        for (int index = hintedUploadSlot(patternSlots); index < patternSlots; index++) {
            if (!isPatternSlotEmpty(index)) {
                continue;
            }
            int slot = UPGRADE_SLOTS + index;
            itemHandler.setStackInSlot(slot, pattern.copy());
            ItemStack stored = itemHandler.getStackInSlot(slot);
            if (stored.isEmpty() || !ItemStack.areItemStacksEqual(stored, pattern)) {
                continue;
            }
            patternsDirty = true;
            markDirty();
            if (world != null && !world.isRemote) {
                world.notifyBlockUpdate(pos, world.getBlockState(pos), world.getBlockState(pos), 2);
            }
            return true;
        }
        return false;
    }

    /** 记录 canAcceptPattern 命中的空槽；mirror 视图（客户端/样板库未加载）不记录. */
    private void rememberUploadSlot(int index) {
        if (world == null || world.isRemote || !patternStoreLoaded) {
            clearUploadHint();
            return;
        }
        uploadHintIndex = patterns;
        uploadHintRevision = patterns.revision();
        uploadHintCapacity = getPatternSlotCount();
        uploadHintSlot = index;
    }

    private void clearUploadHint() {
        uploadHintIndex = null;
        uploadHintRevision = Long.MIN_VALUE;
        uploadHintCapacity = -1;
        uploadHintSlot = -1;
    }

    /**
     * 取可复用的空槽下标：样板索引实例、revision、容量一致且该槽仍为空时才信任,
     * 否则返回 0 退回全槽扫描.
     */
    private int hintedUploadSlot(int patternSlots) {
        int index = uploadHintSlot;
        if (index < 0 || index >= patternSlots
                || uploadHintIndex != patterns
                || uploadHintRevision != patterns.revision()
                || uploadHintCapacity != getPatternSlotCount()
                || !isPatternSlotEmpty(index)) {
            clearUploadHint();
            return 0;
        }
        uploadHintSlot = -1;
        return index;
    }

    /**
     * 检查扩容升级能否减少到 newCapacityCount 张.
     * 如果被移除的扩展页面中任意槽位留有样板,返回 false.
     */
    public boolean canReduceCapacity(int newCapacityCount) {
        int oldPages = getPatternPages();
        int newPages = PATTERN_PAGES_BASE + newCapacityCount * PATTERN_PAGES_PER_CAPACITY;
        newPages = Math.min(newPages, PATTERN_PAGES_MAX);
        if (newPages >= oldPages) return true;

        int startSlot = UPGRADE_SLOTS + newPages * PATTERN_SLOTS_PER_PAGE;
        int endSlot = UPGRADE_SLOTS + oldPages * PATTERN_SLOTS_PER_PAGE;
        for (int i = startSlot; i < endSlot && i < itemHandler.getSlots(); i++) {
            if (!itemHandler.getStackInSlot(i).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /**
     * 扩容升级增加时扩展 ItemStackHandler 容量.减少时由 extractItem 阻止,此处不收缩.
     */
    private void ensurePatternCapacity() {
        int pages = getPatternPages();
        int targetSlots = pages * PATTERN_SLOTS_PER_PAGE;
        if (patterns.capacity() != targetSlots) {
            patterns.setCapacity(targetSlots);
        }
        itemHandler.ensureMirror();
    }

    public synchronized boolean isMeInterfaceActive(BlockPos mePos) {
        if (!formed || world == null) return false;
        if (activeMeInterfacePos != null && activeMeInterfacePos.equals(mePos)) {
            return true;
        }
        if (activeMeInterfacePos != null) {
            if (world.getTileEntity(activeMeInterfacePos) instanceof TileAssemblyMeInterface) {
                TileAssemblyMeInterface activeMe = (TileAssemblyMeInterface) world.getTileEntity(activeMeInterfacePos);
                if (activeMe.getControllerPos() != null && activeMe.getControllerPos().equals(pos)) {
                    return false;
                }
            }
        }
        activeMeInterfacePos = mePos;
        markDirty();
        return true;
    }

    @Override
    protected String getProxyName() {
        return "assembly_controller";
    }

    private static int requiredPendingSlots(Iterable<IAEItemStack> outputs) {
        int requiredSlots = 0;
        for (IAEItemStack output : outputs) {
            if (output == null) continue;
            long count = output.getStackSize();
            if (count < 0) return -1;
            if (count == 0) continue;
            long chunks = (count - 1) / Integer.MAX_VALUE + 1;
            if (chunks > MAX_PENDING_OUTPUTS || requiredSlots > MAX_PENDING_OUTPUTS - (int) chunks) {
                return -1;
            }
            requiredSlots += (int) chunks;
        }
        return requiredSlots;
    }

    @Nonnull
    @Override
    public AECableType getCableConnectionType(@Nonnull AEPartLocation dir) {
        return formed ? AECableType.SMART : AECableType.NONE;
    }

    private static void readQueuedStacks(NBTTagCompound compound, String key, List<ItemStack> destination,
            List<NBTTagCompound> unknownEntries) {
        destination.clear();
        unknownEntries.clear();
        NBTTagList list = compound.getTagList(key, Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < list.tagCount(); i++) {
            NBTTagCompound tag = list.getCompoundTagAt(i);
            if (Item.getByNameOrId(tag.getString("id")) == null) {
                unknownEntries.add(tag.copy());
                AE2Enhanced.LOGGER.warn("[AE2E] Preserving orphaned item '{}' in {}, mod may have been removed.",
                        tag.getString("id"), key);
                continue;
            }
            ItemStack stack = new ItemStack(tag);
            stack.setCount(tag.getInteger("Count"));
            destination.add(stack);
        }
    }

    public void assemble() {
        if (!formed) {
            formed = true;
            markDirty();
            if (world != null && !world.isRemote) {
                world.notifyBlockUpdate(pos, world.getBlockState(pos), world.getBlockState(pos), 2);
            }
            getProxy().onReady();
        }
    }

    private static NBTTagList writeQueuedStacks(List<ItemStack> stacks, List<NBTTagCompound> unknownEntries) {
        NBTTagList list = new NBTTagList();
        for (NBTTagCompound unknown : unknownEntries) {
            list.appendTag(unknown.copy());
        }
        for (ItemStack stack : stacks) {
            if (stack.isEmpty()) {
                continue;
            }
            NBTTagCompound tag = stack.serializeNBT();
            tag.setInteger("Count", stack.getCount());
            list.appendTag(tag);
        }
        return list;
    }

    /**
     * 客户端：在几何中心周围生成紫色 REDSTONE 粒子,模拟黑洞粒子光环.
     * 粒子沿切向运动并螺旋向内,颜色为偏紫的随机色调.
     */
    private void spawnBlackHoleParticles() {
        if (world == null || !(TileBlockStates.is(world.getBlockState(pos), TileBlockStates.ASSEMBLY_CONTROLLER))) return;
        EnumFacing controllerFacing = TileBlockStates.facing(world.getBlockState(pos));
        BlockPos origin = AssemblyStructure.getOriginFromController(pos, controllerFacing);
        double cx = origin.getX() + 0.5;
        double cy = origin.getY() + 0.5;
        double cz = origin.getZ() + 0.5;

        for (int i = 0; i < 8; i++) {
            double angle = world.rand.nextDouble() * Math.PI * 2;
            double radius = 2.8 + world.rand.nextDouble() * 1.8;
            double px = cx + Math.cos(angle) * radius;
            double pz = cz + Math.sin(angle) * radius;
            double py = cy + (world.rand.nextDouble() - 0.5) * 0.4;

            double tangentSpeed = 0.05 + world.rand.nextDouble() * 0.03;
            double inwardSpeed = 0.01 + world.rand.nextDouble() * 0.01;

            // 切向速度(逆时针)+ 径向速度(向内)
            double vx = -Math.sin(angle) * tangentSpeed - Math.cos(angle) * inwardSpeed;
            double vz = Math.cos(angle) * tangentSpeed - Math.sin(angle) * inwardSpeed;
            double vy = (world.rand.nextDouble() - 0.5) * 0.005;

            // REDSTONE 粒子的 velocity 参数解释为颜色 (R, G, B)
            float red = 0.4f + world.rand.nextFloat() * 0.2f;
            float green = 0.05f + world.rand.nextFloat() * 0.1f;
            float blue = 0.7f + world.rand.nextFloat() * 0.2f;

            world.spawnParticle(EnumParticleTypes.REDSTONE, px, py, pz, red, green, blue);
        }
    }

    @Override
    protected ItemStack getProxyRepresentation() {
        return new ItemStack(getBlockType());
    }

    @Override
    public void securityBreak() {
        if (world != null) AssemblyStructure.disassemble(world, pos);
        else disassemble();
    }

    public boolean isNetworkActive() {
        return networkActive;
    }

    public boolean isNetworkPowered() {
        return networkPowered;
    }

    public void disassemble() {
        if (world != null && !world.isRemote) {
            tryInjectPendingOutputs();
            dropStoredContents();
            if (patterns.occupied() == 0) {
                patterns.clear();
                itemHandler.clearPatterns();
                deletePatternStorage();
            } else {
                savePatternStorage();
            }
        }
        if (formed) {
            formed = false;
            markDirty();
            jobTimers.clear();
            parallelBudget.clear();
            patternVirtualCache.clear();
            patternOutputCache.clear();
            clearUploadHint();
            if (world != null && !world.isRemote) {
                world.notifyBlockUpdate(pos, world.getBlockState(pos), world.getBlockState(pos), 2);
            }
            getProxy().invalidate();
        }
    }

    private void dropStoredContents() {
        for (int slot = 0; slot < itemHandler.getSlots(); slot++) {
            ItemStack stack = itemHandler.getStackInSlot(slot);
            if (dropStack(stack)) {
                itemHandler.setStackInSlot(slot, ItemStack.EMPTY);
            }
        }
        dropQueuedStacks(pendingOutputs);
        dropQueuedStacks(blackHoleBuffer);
    }

    // ---------- 产物注入(BatchExporter 风格,合并后批量注入) ----------

    private void dropQueuedStacks(List<ItemStack> stacks) {
        boolean changed = false;
        Iterator<ItemStack> iterator = stacks.iterator();
        while (iterator.hasNext()) {
            if (dropStack(iterator.next())) {
                iterator.remove();
                changed = true;
            }
        }
        if (changed) markDirty();
    }

    private boolean dropStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return true;
        if (world == null || world.isRemote) return false;
        EntityItem drop = new EntityItem(world,
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack.copy());
        drop.setDefaultPickupDelay();
        return world.spawnEntity(drop);
    }

    // ---------- ICraftingMedium ----------

    @Override
    public boolean pushPattern(ICraftingPatternDetails patternDetails, InventoryCrafting table) {
        if (world == null || world.isRemote || isBusy()) return false;
        // ae2fc 流体替换合成样板:走专用分支(批量 Mixin 不可用时的逐次回退路径)
        if (Ae2fcFluidPatternHelper.isFluidCraftPattern(patternDetails)) {
            return executeFluidCrafting(patternDetails, table);
        }
        if (!patternDetails.isCraftable()) return false;

        Boolean cached = patternVirtualCache.get(patternDetails);
        boolean isVirtual;
        IRecipe recipe = null;
        NonNullList<ItemStack> remaining = null;

        if (cached != null) {
            isVirtual = cached;
        } else {
            recipe = CraftingManager.findMatchingRecipe(table, world);
            if (recipe == null) return false;
            remaining = recipe.getRemainingItems(table);
            isVirtual = remaining.stream().allMatch(ItemStack::isEmpty);
            patternVirtualCache.put(patternDetails, isVirtual);
        }

        if (isVirtual) {
            return executeVirtualCrafting(patternDetails, table);
        } else {
            if (recipe == null) {
                recipe = CraftingManager.findMatchingRecipe(table, world);
                if (recipe == null) return false;
                remaining = recipe.getRemainingItems(table);
            }
            return executeRealCrafting(patternDetails, table, recipe, remaining);
        }
    }

    @Override
    @Nonnull
    public AxisAlignedBB getRenderBoundingBox() {
        if (world == null) return super.getRenderBoundingBox();
        // 防御性检查：TileEntity 可能残留但 Block 已被移除(如死亡重生时区块加载异常)
        if (!(TileBlockStates.is(world.getBlockState(pos), TileBlockStates.ASSEMBLY_CONTROLLER))) {
            return super.getRenderBoundingBox();
        }
        EnumFacing controllerFacing = TileBlockStates.facing(world.getBlockState(pos));
        BlockPos origin = AssemblyStructure.getOriginFromController(pos, controllerFacing);
        // 黑洞半径最大约 6.5,bounding box 必须完全覆盖渲染区域(origin 为中心 ±7)
        return new AxisAlignedBB(
            origin.getX() - 7, origin.getY() - 7, origin.getZ() - 7,
            origin.getX() + 8, origin.getY() + 8, origin.getZ() + 8
        );
    }

    /**
     * ae2fc 流体替换合成样板的逐次派发路径.
     * ae2fc 的 CPU Mixin 已将传入 table Packet 化(FLUID_DROP -> FluidPacket,
     * Packet 带流体容器 capability,可命中原版流体容器配方),因此直接按真实合成处理：
     * 被流体替换的槽位 Packet 被消耗、不产生空容器；未替换的容器槽位按配方 remaining 返还.
     */
    private boolean executeFluidCrafting(ICraftingPatternDetails patternDetails, InventoryCrafting table) {
        IRecipe recipe = CraftingManager.findMatchingRecipe(table, world);
        if (recipe == null) return false;
        return executeRealCrafting(patternDetails, table, recipe, recipe.getRemainingItems(table));
    }

    @Override
    public void update() {
        if (world == null) return;

        // 客户端：生成黑洞粒子光环
        if (world.isRemote) {
            if (formed) {
                spawnBlackHoleParticles();
            }
            return;
        }

        if (!patternStoreLoaded) {
            ensurePatternStorage();
        }

        // 网络代理就绪
        if (needsReady && formed) {
            clearNeedsReady();
            getProxy().onReady();
        }

        // 黑洞事件视界：秒杀进入中心区域的生物(每 5 tick 节流,仅节流本块,不影响后续每 tick 逻辑)
        if (formed) {
            eventHorizonTickCounter++;
            if (eventHorizonTickCounter >= 5
                    && TileBlockStates.is(world.getBlockState(pos), TileBlockStates.ASSEMBLY_CONTROLLER)) {
            eventHorizonTickCounter = 0;
            EnumFacing controllerFacing = TileBlockStates.facing(world.getBlockState(pos));
            BlockPos origin = AssemblyStructure.getOriginFromController(pos, controllerFacing);
            AxisAlignedBB eventHorizon = new AxisAlignedBB(
                origin.getX() - 2, origin.getY() - 2, origin.getZ() - 2,
                origin.getX() + 3, origin.getY() + 3, origin.getZ() + 3
            );
            if (ServerConfig.current().blackHole.getDamageMode() != AE2EnhancedConfig.BlackHole.DamageMode.NONE) {
                DamageSource spacetime = new DamageSource("spacetime") {
                    @Override
                    public ITextComponent getDeathMessage(EntityLivingBase entityLivingBaseIn) {
                        return new TextComponentTranslation("death.spacetime.blackHole", entityLivingBaseIn.getDisplayName());
                    }
                }.setDamageBypassesArmor().setDamageAllowedInCreativeMode();
                List<EntityLivingBase> inHorizon = world.getEntitiesWithinAABB(EntityLivingBase.class, eventHorizon);
                for (EntityLivingBase entity : inHorizon) {
                    if (!entity.isEntityAlive()) continue;
                    if (ServerConfig.current().blackHole.getDamageMode() == AE2EnhancedConfig.BlackHole.DamageMode.NON_CREATIVE) {
                        if (entity instanceof EntityPlayer && ((EntityPlayer) entity).isCreative()) {
                            continue;
                        }
                    }
                    // 统一调用 ForceKillHelper 的环境伤害入口，内部自动区分玩家与实体
                    ForceKillHelper.applyEnvironmentDamage(entity, spacetime, Float.MAX_VALUE);
                }
            }

            // 黑洞合成：自动吸入物品到缓存,立即尝试配方匹配(一次性输出)
            AxisAlignedBB craftArea = new AxisAlignedBB(
                    origin.getX() - 1, origin.getY() - 1, origin.getZ() - 1,
                    origin.getX() + 2, origin.getY() + 2, origin.getZ() + 2
            );
            List<net.minecraft.entity.item.EntityItem> craftItems = world.getEntitiesWithinAABB(
                    net.minecraft.entity.item.EntityItem.class, craftArea);
            for (net.minecraft.entity.item.EntityItem ei : craftItems) {
                ItemStack stack = ei.getItem();
                if (!stack.isEmpty()) {
                    blackHoleBuffer.add(stack.copy());
                    ei.setDead();
                }
            }
            // 有新材料吸入时立即尝试合成,循环处理直到缓存中不再匹配任何配方
            if (!craftItems.isEmpty()) {
                tryBlackHoleCraftAll();
            }
            }
        }

        // 黑洞缓存周期性重试：部分消耗可能导致材料滞留,每 20 tick 重新尝试匹配配方
        if (formed && !blackHoleBuffer.isEmpty()) {
            if (++blackHoleCraftTicks >= 20) {
                blackHoleCraftTicks = 0;
                tryBlackHoleCraftAll();
            }
        }

        // 槽位变化的客户端同步合并：同一 tick 内的批量写入只通知一次
        if (clientSyncDirty) {
            clientSyncDirty = false;
            world.notifyBlockUpdate(pos, world.getBlockState(pos), world.getBlockState(pos), 2);
        }

        // 样板变化时触发 AE 网络重新扫描,1 tick 延迟合并同一 tick 内的连续变化
        // 如果 activeMeInterfacePos 为 null,先尝试从结构坐标恢复,避免死锁：
        // patternsDirty=true → 无法发送事件 → AE2 不扫描 → provideCrafting 不调用 → 永远无法恢复
        if (patternsDirty && activeMeInterfacePos == null && formed) {
            EnumFacing controllerFacing = TileBlockStates.facing(world.getBlockState(pos));
            BlockPos origin = AssemblyStructure.getOriginFromController(pos, controllerFacing);
            for (BlockPos rel : AssemblyStructure.PART1_SET) {
                BlockPos mePos = origin.add(rel);
                TileEntity te = world.getTileEntity(mePos);
                if (te instanceof TileAssemblyMeInterface) {
                    TileAssemblyMeInterface me = (TileAssemblyMeInterface) te;
                    if (me.getControllerPos() != null && me.getControllerPos().equals(pos)) {
                        activeMeInterfacePos = mePos;
                        markDirty();
                        break;
                    }
                }
            }
        }
        if (patternsDirty && activeMeInterfacePos != null) {
            patternsDirty = false;
            patternRefreshTicks = 1;
        }
        if (patternRefreshTicks > 0) {
            if (--patternRefreshTicks == 0) {
                AENetworkProxy proxy = getProxy();
                IGridNode node = proxy.getNode();
                if (node != null && node.getGrid() != null) {
                    node.getGrid().postEvent(new appeng.api.networking.events.MENetworkCraftingPatternChange(this, node));
                }
            }
        }

        // 注入待输出物品(批量)
        if (!pendingOutputs.isEmpty()) {
            tryInjectPendingOutputs();
        }

        // 回收到期的并行在途占用（CPU 侧每趟也会清理一次,此处保证空闲时也能回收）
        parallelBudget.sweep(parallelClock());

        // 递减所有 job timer
        List<Integer> nextTimers = new ArrayList<>();
        for (int ticks : jobTimers) {
            int next = ticks - 1;
            if (next > 0) {
                nextTimers.add(next);
            }
        }
        jobTimers.clear();
        jobTimers.addAll(nextTimers);

        // 重置 batchBusy,允许下一 tick 继续 batch
        this.batchBusy = false;

        // 每 20 ticks 刷新网络状态
        tickCounter++;
        if (tickCounter % 20 != 0) return;

        boolean newActive = false;
        boolean newPowered = false;
        if (formed) {
            AENetworkProxy proxy = getProxy();
            if (proxy != null) {
                newActive = proxy.isActive();
                newPowered = proxy.isPowered();
            }
        }

        if (newActive != networkActive || newPowered != networkPowered) {
            networkActive = newActive;
            networkPowered = newPowered;
            markDirty();
            world.notifyBlockUpdate(pos, world.getBlockState(pos), world.getBlockState(pos), 2);
        }
    }

    private void tryInjectPendingOutputs() {
        AENetworkProxy proxy = getProxy();
        if (proxy == null) return;

        IGridNode node = proxy.getNode();
        if (node == null || node.getGrid() == null) return;

        IStorageGrid storage = node.getGrid().getCache(IStorageGrid.class);
        if (storage == null) return;

        IItemStorageChannel channel = AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
        IMEMonitor<IAEItemStack> monitor = storage.getInventory(channel);

        // 合并相同物品的 stack,避免逐个注入
        Map<ItemDescriptor, Long> merged = new LinkedHashMap<>();
        Map<ItemDescriptor, ItemStack> prototypes = new HashMap<>();

        for (ItemStack stack : pendingOutputs) {
            if (stack.isEmpty()) continue;
            ItemDescriptor key = new ItemDescriptor(stack);
            merged.merge(key, (long) stack.getCount(), Long::sum);
            prototypes.putIfAbsent(key, stack.copy());
        }
        pendingOutputs.clear();

        for (Map.Entry<ItemDescriptor, Long> entry : merged.entrySet()) {
            ItemStack proto = prototypes.get(entry.getKey());
            long count = entry.getValue();

            try {
                IAEItemStack aeStack = channel.createStack(proto);
                if (aeStack == null) {
                    appendStackChunks(pendingOutputs, proto, count);
                    continue;
                }

                while (count > 0) {
                    long batch = Math.min(count, Integer.MAX_VALUE);
                    aeStack.setStackSize(batch);
                    IAEItemStack remainder = monitor.injectItems(aeStack, Actionable.MODULATE, getEffectiveSource());

                    if (remainder == null || remainder.getStackSize() == 0) {
                        count = 0;
                    } else {
                        count = remainder.getStackSize();
                        appendStackChunks(pendingOutputs, proto, count);
                        break;
                    }
                }
            } catch (RuntimeException e) {
                appendStackChunks(pendingOutputs, proto, count);
                AE2Enhanced.LOGGER.error("[AE2E] Failed to inject assembly output; preserving remainder", e);
            }
        }
        markDirty();
    }

    /**
     * 循环执行黑洞合成,直到缓存中的物品不再匹配任何配方.
     * 用于正式黑洞一次性输出所有可合成产物.
     */
    private void tryBlackHoleCraftAll() {
        int maxIterations = 100;
        for (int i = 0; i < maxIterations; i++) {
            // 本次未实际执行合成(缓存为空/溢出销毁/配方不匹配)即退出;
            // 注意部分消耗(stack.shrink)不会改变列表大小,不能以 size 变化为退出条件
            if (!tryBlackHoleCraft()) {
                break;
            }
        }
    }

    /**
     * 获取当前合成延迟 tick 数.速度升级卡固定在槽位 1,堆叠数量即为安装数量.
     * 每张减半,最低 1 tick.
     * 若槽位中放置的是 CraftTweaker 注册的自定义速度升级卡,则使用注册表的值.
     */
    public int getCraftingTicks() {
        ItemStack stack = itemHandler.getStackInSlot(1);
        if (stack.isEmpty()) {
            return 20;
        }
        // 注册表自定义速度升级
        int custom = AssemblyHubUpgradeRegistry.getSpeedValue(stack, stack.getCount());
        if (custom >= 0) {
            return custom;
        }
        // 原生速度升级卡
        if (stack.getItem() instanceof ItemUpgradeCard && stack.getMetadata() == ItemUpgradeCard.META_SPEED) {
            int ticks = 20;
            for (int i = 0; i < stack.getCount() && ticks > 1; i++) {
                ticks = Math.max(ticks / 2, 1);
            }
            return ticks;
        }
        return 20;
    }

    /**
     * 供 Mixin 调用：开始一趟并行预算分配（每趟 executeCrafting 前调用一次）.
     *
     * <p>预算是「可变现的并行额度」：没有在途占用的样板拿 1/N 份额，已有在途的样板
     * 让位给首轮竞争者，首轮分配完毕后才消化剩余额度。这样同一周期内可服务多个配方，
     * 且额度不会被某个剩余量很小的样板浪费。</p>
     *
     * @param pending 本趟该控制器将尝试服务的样板集合（同一趟内仅用于统计竞争者数量）
     */
    public void beginParallelPass(java.util.Collection<ICraftingPatternDetails> pending) {
        parallelBudget.beginPass(parallelClock(), getParallelCap(), getCraftingTicks(),
                getConcurrentRecipeLimit(), pending);
    }

    /**
     * 供 Mixin 调用：本趟该样板可结算的最大份数，0 表示本趟不结算（预算耗尽 / 并发槽位已满 / 仍需让位）.
     */
    public long allowanceFor(ICraftingPatternDetails pattern) {
        return parallelBudget.allowance(pattern);
    }

    /**
     * 供 Mixin 调用：结算成功后登记实际在途份数，占用在 {@link #getCraftingTicks()} 后释放.
     */
    public void claimParallel(ICraftingPatternDetails pattern, long ops) {
        parallelBudget.claim(pattern, ops);
    }

    /**
     * 同时持有在途占用的配方数上限（跨配方并行模块，槽位 5）.
     * 未安装 = 1（等价「一次只处理一种配方」）；每张 ×2；满级不限（{@link #CONCURRENT_RECIPES_LIMIT_MAX}）.
     */
    public int getConcurrentRecipeLimit() {
        ItemStack stack = itemHandler.getStackInSlot(ItemUpgradeCard.META_RESERVED2);
        if (stack.isEmpty() || !(stack.getItem() instanceof ItemUpgradeCard)
                || stack.getMetadata() != ItemUpgradeCard.META_RESERVED2) {
            return 1;
        }
        int cards = stack.getCount();
        if (cards >= ItemUpgradeCard.getMaxStackForMeta(ItemUpgradeCard.META_RESERVED2)) {
            return CONCURRENT_RECIPES_LIMIT_MAX;
        }
        int limit = 1;
        for (int i = 0; i < cards && limit < CONCURRENT_RECIPES_LIMIT_MAX / 2; i++) {
            limit *= 2;
        }
        return limit;
    }

    // ---------- 能耗（能量优化模块，槽位 2） ----------

    /** 已安装的能量优化模块数量. */
    public int getEfficiencyCards() {
        ItemStack stack = itemHandler.getStackInSlot(ItemUpgradeCard.META_EFFICIENCY);
        if (stack.isEmpty() || !(stack.getItem() instanceof ItemUpgradeCard)
                || stack.getMetadata() != ItemUpgradeCard.META_EFFICIENCY) {
            return 0;
        }
        return stack.getCount();
    }

    /**
     * 虚拟轨道：普通合成,产出 1 份产物.
     * 并行度由 isBusy() 控制：AE2 会多次调用 pushPattern,每次 1 份.
     * 网络未就绪时返回 false,让 AE2 重试.
     *
     * <p>产物必须经 pendingOutputs 异步弹出（与 executeRealCrafting 一致），
     * 不得在 pushPattern 内同步注入网络：CPU 在 pushPattern 返回后才登记
     * waitingFor 预期（CraftingCPUCluster 原生 :595-599），同步注入的回流产物
     * 会因找不到预期而落入网络存储，预期永不消解——任务残留"合成中"无法完成。</p>
     */
    private boolean executeVirtualCrafting(ICraftingPatternDetails patternDetails, InventoryCrafting table) {
        // 输出为构造期快照,9 槽校验结果对固定样板不变:命中缓存时整体跳过 getOutput
        ItemStack output = patternOutputCache.get(patternDetails);
        if (output == null) {
            output = patternDetails.getOutput(table, world);
            if (output.isEmpty()) return false;
            patternOutputCache.put(patternDetails, output.copy());
        }

        // 网络未就绪：拒绝,让 AE2 稍后重试
        AENetworkProxy proxy = getProxy();
        IGridNode node = proxy.getNode();
        if (node == null || node.getGrid() == null) return false;

        pendingOutputs.add(output.copy());
        markDirty();
        jobTimers.add(getCraftingTicks());
        return true;
    }

    /**
     * 真实轨道：特例合成(含耐久扣减、容器返还等).
     * 输出和剩余物品均加入 pendingOutputs,由 tryInjectPendingOutputs 统一注入.
     */
    private boolean executeRealCrafting(ICraftingPatternDetails patternDetails, InventoryCrafting table,
                                        IRecipe recipe, NonNullList<ItemStack> remaining) {
        ItemStack output = recipe.getCraftingResult(table);
        if (output.isEmpty()) return false;

        pendingOutputs.add(output.copy());

        for (ItemStack rem : remaining) {
            if (!rem.isEmpty()) {
                pendingOutputs.add(rem.copy());
            }
        }
        markDirty();

        jobTimers.add(getCraftingTicks());
        return true;
    }

    /**
     * 供 Mixin 调用：为本次结算计费（只计费不限流,不影响本次结算份数）.
     *
     * <p>单价按能量优化模块递减，单 tick 总额不超过额定上限（2.1G），超出上限的合成不再
     * 额外计费；网络能付多少付多少（部分支付遵循存储语义）。支付路径为 ME 网络 FE 存量 →
     * AE 能源网（见 {@link FeEnergyPayment}）.</p>
     */
    public void chargeCraftEnergy(long ops) {
        if (ops <= 0L) {
            return;
        }
        long now = parallelClock();
        if (now != energyTick) {
            energyTick = now;
            energyUsedThisTick = 0L;
        }
        int modules = getEfficiencyCards();
        if (modules >= AssemblyHubEnergy.FREE_MODULE_COUNT) {
            energyCarry = 0L; // 满级能量优化模块：不耗能
            return;
        }
        long room = Math.max(0L, getEnergyCapPerTick() - energyUsedThisTick);
        if (room <= 0L) {
            return; // 本 tick 已达额定功耗上限：超出部分不计费
        }
        long baseCost = ServerConfig.current()
                .assemblyHub.energyPerCraft;
        AssemblyHubEnergy.Bill bill = AssemblyHubEnergy.bill(ops, baseCost, modules, room, energyCarry);
        energyCarry = bill.carry;
        if (bill.demand <= 0L) {
            return;
        }
        long paid = FeEnergyPayment.pay(this, bill.demand, false);
        energyUsedThisTick = saturatedAddEnergy(energyUsedThisTick, paid);
    }

    private long parallelClock() {
        if (world != null) {
            return world.getTotalWorldTime();
        }
        return ++parallelFallbackTick;
    }

    @Override
    @Nonnull
    public IGridNode getActionableNode() {
        return getProxy().getNode();
    }

    /**
     * 供 Mixin 调用：检查指定样板是否已被缓存为纯虚拟合成(无剩余物品).
     */
    public boolean isVirtualPattern(ICraftingPatternDetails details) {
        if (details instanceof CompactPatternDetails) {
            return ((CompactPatternDetails) details).record().isVirtual();
        }
        Boolean cached = patternVirtualCache.get(details);
        return cached != null && cached;
    }

    /**
     * 供 Mixin 调用：标记当前 tick 已有 batch 任务被执行,
     * 让原生 executeCrafting 在同一 tick 内跳过该控制器,避免双重扣减.
     */
    public void setBatchBusy(boolean busy) {
        this.batchBusy = busy;
    }

    @Override
    public boolean isBusy() {
        long cap = getParallelCap();
        int intCap = (cap >= Integer.MAX_VALUE) ? Integer.MAX_VALUE : (int) cap;
        return jobTimers.size() >= intCap || batchBusy;
    }

    /**
     * 供 Mixin 调用：检查指定样板是否为 ae2fc 流体替换合成样板.
     */
    public boolean isFluidPattern(ICraftingPatternDetails details) {
        if (details instanceof CompactPatternDetails) {
            return ((CompactPatternDetails) details).record().isFluid();
        }
        return Ae2fcFluidPatternHelper.isFluidCraftPattern(details);
    }

    public PatternBatchInfo getPatternBatchInfo(ICraftingPatternDetails details,
                                                 appeng.crafting.MECraftingInventory meInv,
                                                 appeng.api.networking.security.IActionSource source) {
        PatternBatchInfo cached = patternBatchInfoCache.get(details);
        if (cached != null) return cached;

        IAEItemStack[] inputs = details.getInputs();
        if (inputs == null) return null;

        PatternBatchInfo info = new PatternBatchInfo();
        info.slotTemplates = new IAEItemStack[inputs.length];

        InventoryCrafting ic = new InventoryCrafting(new Container() {
            @Override
            public boolean canInteractWith(net.minecraft.entity.player.EntityPlayer playerIn) {
                return false;
            }
        }, 3, 3);

        // SIMULATE 提取 1 份原料填充 InventoryCrafting
        for (int i = 0; i < inputs.length && i < 9; i++) {
            if (inputs[i] == null) continue;
            IAEItemStack need = inputs[i].copy();
            need.setStackSize(1);
            IAEItemStack extracted = meInv.extractItems(need, appeng.api.config.Actionable.SIMULATE, source);
            if (extracted != null) {
                info.slotTemplates[i] = extracted.copy();
                ic.setInventorySlotContents(i, extracted.createItemStack());
            }
        }

        info.recipe = CraftingManager.findMatchingRecipe(ic, world);
        if (info.recipe == null) {
            patternBatchInfoCache.put(details, info); // 缓存 null recipe 避免重复查找
            return info;
        }

        NonNullList<ItemStack> remaining = info.recipe.getRemainingItems(ic);
        info.catalystSlots = new java.util.BitSet(inputs.length);
        info.transformSlots = new java.util.BitSet(inputs.length);
        for (int i = 0; i < ic.getSizeInventory(); i++) {
            ItemStack input = ic.getStackInSlot(i);
            ItemStack rem = i < remaining.size() ? remaining.get(i) : ItemStack.EMPTY;
            if (rem.isEmpty()) continue;
            if (ItemStack.areItemsEqual(input, rem) && input.getMetadata() == rem.getMetadata()) {
                if (areNbtEquivalent(input.getTagCompound(), rem.getTagCompound())) {
                    info.catalystSlots.set(i); // 真催化剂：NBT 完全不变
                } else if (!input.isItemStackDamageable()) {
                    // 不可损坏物品(如神秘农业终极注魔水晶)：getRemainingItems 返回的 NBT 可能有差异,
                    // 但物品本身在合成中无损耗,应视为催化剂而非消耗性转换
                    info.catalystSlots.set(i);
                } else if (input.getItem().hasContainerItem(input)
                    && ItemStack.areItemStacksEqual(input.getItem().getContainerItem(input), rem)) {
                    // getContainerItem 明确返回同一物品：视为催化剂(处理某些 mod 的 getRemainingItems 实现)
                    info.catalystSlots.set(i);
                } else {
                    info.transformSlots.set(i); // 消耗性转换：同一物品但 NBT 变化(耐久、能量等)
                }
            }
        }

        patternBatchInfoCache.put(details, info);
        return info;
    }

    /**
     * 尝试用黑洞缓存中的物品匹配配方并产出.
     * 缓存物品种类超过 5 种时触发溢出销毁；
     * 配方不匹配时保留缓存,等待更多材料.
     * @return 本次是否实际执行了合成(消耗材料并产出)
     */
    private boolean tryBlackHoleCraft() {
        if (blackHoleBuffer.isEmpty()) return false;

        // 统计物品种类(区分 metadata)
        Set<String> uniqueTypes = new HashSet<>();
        for (ItemStack stack : blackHoleBuffer) {
            if (!stack.isEmpty()) {
                uniqueTypes.add(BlackHoleRecipe.keyOf(stack));
            }
        }
        if (uniqueTypes.size() > BLACK_HOLE_OVERFLOW_TYPES) {
            // 溢出销毁：清空缓存并释放特效
            blackHoleBuffer.clear();
            EnumFacing controllerFacing = TileBlockStates.facing(world.getBlockState(pos));
            BlockPos origin = AssemblyStructure.getOriginFromController(pos, controllerFacing);
            world.spawnParticle(EnumParticleTypes.EXPLOSION_HUGE,
                    origin.getX() + 0.5, origin.getY() + 0.5, origin.getZ() + 0.5, 0, 0, 0);
            world.playSound(null, origin, SoundEvents.ENTITY_GENERIC_EXPLODE,
                    SoundCategory.BLOCKS, 2.0f, 0.5f);
            return false;
        }

        // 累加物品数量(区分 metadata)
        Map<String, Integer> found = new HashMap<>();
        for (ItemStack stack : blackHoleBuffer) {
            if (!stack.isEmpty()) {
                found.merge(BlackHoleRecipe.keyOf(stack), stack.getCount(), Integer::sum);
            }
        }

        // 匹配配方
        BlackHoleRecipe recipe = com.github.aeddddd.ae2enhanced.chamber.RecipeCatalog.findBlackHole(found);
        if (recipe != null) {
            // 消耗材料
            Map<String, Integer> remaining = new HashMap<>(recipe.getInputs());
            Iterator<ItemStack> it = blackHoleBuffer.iterator();
            while (it.hasNext()) {
                ItemStack stack = it.next();
                if (stack.isEmpty()) {
                    it.remove();
                    continue;
                }
                String key = BlackHoleRecipe.keyOf(stack);
                int needed = remaining.getOrDefault(key, 0);
                if (needed > 0) {
                    int consume = Math.min(needed, stack.getCount());
                    stack.shrink(consume);
                    remaining.put(key, needed - consume);
                    if (stack.isEmpty()) {
                        it.remove();
                    }
                }
            }
            // 生成产物(控制器上方)
            EntityItem result = new EntityItem(world,
                    pos.getX() + 0.5, pos.getY() + 1.5, pos.getZ() + 0.5,
                    recipe.getOutput().copy());
            result.setNoPickupDelay();
            world.spawnEntity(result);
            return true;
        }
        // 配方不匹配时保留缓存,等待玩家继续丢入材料
        return false;
    }

    /**
     * 供 Mixin 调用：获取或创建 PatternBatchInfo(含催化剂识别).
     * 首次调用时从 MECraftingInventory SIMULATE 提取 1 份原料构造 InventoryCrafting,
     * 执行 getRemainingItems() 识别催化剂槽位(remaining 与 input 完全一致).
     */
    /**
     * 宽松比较两个 NBT：null 与空 tag 视为等价.
     */
    private static boolean areNbtEquivalent(@Nullable NBTTagCompound a, @Nullable NBTTagCompound b) {
        if (Objects.equals(a, b)) return true;
        if (a == null) return b == null || b.getKeySet().isEmpty();
        if (b == null) return a.getKeySet().isEmpty();
        return false;
    }

    /** 单份合成能耗（FE）：基础单价每级减半，满级不耗能（{@link AssemblyHubEnergy}）. */
    public long getEnergyPerCraft() {
        return AssemblyHubEnergy.perCraftCost(ServerConfig.current().assemblyHub.energyPerCraft, getEfficiencyCards());
    }

    /** 单 tick 额定功耗上限（FE，默认 2.1G）. */
    public long getEnergyCapPerTick() {
        return ServerConfig.current().assemblyHub.energyCapPerTick;
    }

    @Override
    public void onLoad() {
        if (world != null && !world.isRemote) {
            ensurePatternStorage();
            // 强制同步 formed 状态到客户端,避免加载后客户端 formed 仍为默认值 false,
            // 导致容器槽位数量不一致(服务端 78 槽 vs 客户端 36 槽),引发槽位索引映射错误
            world.notifyBlockUpdate(pos, world.getBlockState(pos), world.getBlockState(pos), 2);
        }
    }

    /**
     * 供 Mixin 调用：批量执行虚拟合成,一次性扣除原材料并注入 batchSize 份产物.
     */
    /**
     * 供 Mixin 调用：检查 pendingOutputs 是否还能接受指定数量的 stack.
     */
    public boolean canAcceptRealBatch(int stackCount) {
        return stackCount >= 0 && pendingOutputs.size() + stackCount <= MAX_PENDING_OUTPUTS;
    }

    /**
     * 供 Mixin 调用：安全地将产物加入 pendingOutputs.
     */
    public boolean addPendingOutputForTest(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return true;
        if (stack.getCount() <= 0 || pendingOutputs.size() >= MAX_PENDING_OUTPUTS) {
            AE2Enhanced.LOGGER.error("[AE2E] Rejecting invalid or overflowed assembly output: {}", stack);
            return false;
        }
        pendingOutputs.add(stack.copy());
        markDirty();
        return true;
    }

    public boolean addPendingOutputForTest(IAEItemStack stack) {
        return addPendingOutputs(Collections.singletonList(stack));
    }

    // ---------- ICraftingProvider ----------

    public boolean canAcceptPendingOutputs(Iterable<IAEItemStack> outputs) {
        int requiredSlots = requiredPendingSlots(outputs);
        return requiredSlots >= 0 && pendingOutputs.size() <= MAX_PENDING_OUTPUTS - requiredSlots;
    }

    /** 样板解码缓存条目: 以物品快照做命中校验(忽略数量),避免槽位内容变化后误用旧解码结果 */
    private static final class PatternCacheEntry {
        final ItemStack snapshot;
        final ICraftingPatternDetails details;

        PatternCacheEntry(ItemStack snapshot, ICraftingPatternDetails details) {
            this.snapshot = snapshot;
            this.details = details;
        }
    }

    /**
     * 获取槽位样板的解码结果,命中缓存(物品快照一致)则直接复用,
     * 否则调用 {@link ICraftingPatternItem#getPatternForItem} 解码并写入缓存.
     */
    /** long 数量拆成多个 int 堆；容量不足或数量非法时整批不入队。 */
    public boolean addPendingOutputs(Iterable<IAEItemStack> outputs) {
        if (!canAcceptPendingOutputs(outputs)) return false;
        for (IAEItemStack request : outputs) {
            if (request == null) continue;
            long count = request.getStackSize();
            while (count > 0) {
                long chunk = Math.min(count, Integer.MAX_VALUE);
                IAEItemStack part = request.copy();
                part.setStackSize(chunk);
                pendingOutputs.add(part.createItemStack());
                count -= chunk;
            }
        }
        markDirty();
        return true;
    }

    // ---------- Capability ----------

    /**
     * 判断一个物品是否为合法的合成样板（仅接受 crafting=1 的合成样板，拒绝处理样板）。
     */
    public static boolean isValidPattern(ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof ICraftingPatternItem)) {
            return false;
        }
        if (!stack.hasTagCompound()) {
            return false;
        }
        NBTTagCompound tag = stack.getTagCompound();
        return tag.hasKey("crafting", Constants.NBT.TAG_BYTE) && tag.getByte("crafting") == 1;
    }

    @Override
    public boolean hasCapability(Capability<?> capability, @Nullable EnumFacing facing) {
        return capability == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY || super.hasCapability(capability, facing);
    }

    @Nullable
    @Override
    public <T> T getCapability(Capability<T> capability, @Nullable EnumFacing facing) {
        if (capability == CapabilityItemHandler.ITEM_HANDLER_CAPABILITY) {
            return CapabilityItemHandler.ITEM_HANDLER_CAPABILITY.cast(itemHandler);
        }
        return super.getCapability(capability, facing);
    }

    // ---------- NBT ----------

    @Override
    public void onChunkUnload() {
        savePatternStorage();
        super.onChunkUnload();
    }

    @Override
    public void provideCrafting(ICraftingProviderHelper craftingTracker) {
        if (world == null || world.isRemote) return;

        // 旧存档可能未保存 activeMeInterfacePos,尝试从结构坐标恢复
        if (activeMeInterfacePos == null && formed) {
            EnumFacing controllerFacing = TileBlockStates.facing(world.getBlockState(pos));
            BlockPos origin = AssemblyStructure.getOriginFromController(pos, controllerFacing);
            for (BlockPos rel : AssemblyStructure.PART1_SET) {
                BlockPos mePos = origin.add(rel);
                TileEntity te = world.getTileEntity(mePos);
                if (te instanceof TileAssemblyMeInterface) {
                    TileAssemblyMeInterface me = (TileAssemblyMeInterface) te;
                    if (me.getControllerPos() != null && me.getControllerPos().equals(pos)) {
                        activeMeInterfacePos = mePos;
                        markDirty();
                        break;
                    }
                }
            }
        }

        // 使用 TileAssemblyMeInterface 作为 medium 注册样板,
        // 这样 CraftingGridCache.getMediums() 返回的是 TileAssemblyMeInterface 而不是 TileAssemblyController
        appeng.api.networking.crafting.ICraftingMedium medium = this;
        if (activeMeInterfacePos != null) {
            TileEntity te = world.getTileEntity(activeMeInterfacePos);
            if (te instanceof TileAssemblyMeInterface) {
                medium = (TileAssemblyMeInterface) te;
            }
        }

        ensurePatternStorage();
        for (AssemblyPatternRecord record : patterns.uniqueRecords()) {
            CompactPatternDetails pattern = record.details();
            if (!pattern.isCraftable() && !record.isFluid()) {
                continue;
            }
            craftingTracker.addCraftingOption(medium, pattern);
            patternVirtualCache.put(pattern, record.isVirtual());
        }
    }

    /**
     * 预填充 patternVirtualCache,避免 CPU 首次派发任务时因缓存未命中而回退到 AE2 原生 pushPattern 路径.
     * 回退会导致：1) 性能骤降(逐次处理)；2) waitingFor 残留(原生逻辑添加记录但产物直接进网络,无法被 injectItems 清除).
     */
    @Override
    public void readFromNBT(NBTTagCompound compound) {
        super.readFromNBT(compound);
        this.formed = compound.getBoolean("formed");
        this.networkActive = compound.getBoolean("networkActive");
        this.networkPowered = compound.getBoolean("networkPowered");
        if (compound.hasKey("activeMeX")) {
            activeMeInterfacePos = new BlockPos(
                compound.getInteger("activeMeX"),
                compound.getInteger("activeMeY"),
                compound.getInteger("activeMeZ")
            );
        }
        if (compound.hasKey("items")) {
            NBTTagCompound itemsTag = compound.getCompoundTag("items");
            // 旧存档 Size 可能小于当前基础容量(从 42/96/102 升级),先扩展为基础容量避免越界
            if (itemsTag.hasKey("Size", Constants.NBT.TAG_INT)) {
                int oldSize = itemsTag.getInteger("Size");
                if (oldSize < TOTAL_SLOTS_BASE) {
                    itemsTag.setInteger("Size", TOTAL_SLOTS_BASE);
                }
            }
            itemHandler.deserializeNBT(itemsTag);
            // 加载扩容升级后,根据实际数量扩展容量
            ensurePatternCapacity();
        }
        if (compound.hasKey("patternStoreHigh", Constants.NBT.TAG_LONG)
                && compound.hasKey("patternStoreLow", Constants.NBT.TAG_LONG)) {
            patternStoreId = new UUID(compound.getLong("patternStoreHigh"),
                    compound.getLong("patternStoreLow"));
        } else {
            patternStoreId = null;
        }
        patternStoreLoaded = false;
        patterns = new AssemblyPatternIndex(0);
        if (compound.hasKey("pendingOutputs")) {
            readQueuedStacks(compound, "pendingOutputs", pendingOutputs, pendingOutputUnknownEntries);
        }
        if (compound.hasKey("blackHoleBuffer")) {
            readQueuedStacks(compound, "blackHoleBuffer", blackHoleBuffer, blackHoleUnknownEntries);
        }
        if (compound.hasKey("blackHoleCraftTicks")) {
            blackHoleCraftTicks = compound.getInteger("blackHoleCraftTicks");
        }
        if (compound.hasKey("energyCarry", Constants.NBT.TAG_LONG)) {
            energyCarry = Math.max(0L, compound.getLong("energyCarry"));
        }
        syncedPatternCount = compound.getInteger("syncedPatternCount");
        syncedUniqueCount = compound.getInteger("syncedUniqueCount");
        syncedUnlockedRows = compound.getInteger("syncedUnlockedRows");
        if (compound.hasKey("proxy")) {
            getProxy().readFromNBT(compound.getCompoundTag("proxy"));
        }
    }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound compound) {
        super.writeToNBT(compound);
        compound.setBoolean("formed", formed);
        compound.setBoolean("networkActive", networkActive);
        compound.setBoolean("networkPowered", networkPowered);
        if (activeMeInterfacePos != null) {
            compound.setInteger("activeMeX", activeMeInterfacePos.getX());
            compound.setInteger("activeMeY", activeMeInterfacePos.getY());
            compound.setInteger("activeMeZ", activeMeInterfacePos.getZ());
        }
        compound.setTag("items", itemHandler.serializeNBT());
        if (!suppressStoreSave) {
            savePatternStorage();
        }
        if (patternStoreId != null) {
            compound.setLong("patternStoreHigh", patternStoreId.getMostSignificantBits());
            compound.setLong("patternStoreLow", patternStoreId.getLeastSignificantBits());
        }

        compound.setTag("pendingOutputs", writeQueuedStacks(pendingOutputs, pendingOutputUnknownEntries));
        compound.setTag("blackHoleBuffer", writeQueuedStacks(blackHoleBuffer, blackHoleUnknownEntries));
        compound.setInteger("blackHoleCraftTicks", blackHoleCraftTicks);
        compound.setLong("energyCarry", Math.max(0L, energyCarry));
        if (world != null && !world.isRemote) {
            syncedPatternCount = patterns.occupied();
            syncedUniqueCount = patterns.uniqueRecords().size();
            syncedUnlockedRows = getUnlockedPatternRows();
        }
        compound.setInteger("syncedPatternCount", syncedPatternCount);
        compound.setInteger("syncedUniqueCount", syncedUniqueCount);
        compound.setInteger("syncedUnlockedRows", syncedUnlockedRows);
        if (proxy != null) {
            NBTTagCompound proxyTag = new NBTTagCompound();
            proxy.writeToNBT(proxyTag);
            compound.setTag("proxy", proxyTag);
        }
        return compound;
    }

    @Override
    public NBTTagCompound getUpdateTag() {
        // 使用 writeToNBT 保证字段完整,再移除大体积标签避免网络包膨胀.
        // 方块更新包不能触发样板文件落盘.
        boolean previous = suppressStoreSave;
        suppressStoreSave = true;
        NBTTagCompound tag;
        try {
            tag = writeToNBT(new NBTTagCompound());
        } finally {
            suppressStoreSave = previous;
        }
        tag.removeTag("pendingOutputs");
        tag.removeTag("blackHoleBuffer");
        return tag;
    }

    /** 升级 6 槽 + 样板索引视图；样板槽不保存 ItemStack。 */
    public class PatternItemHandler implements IItemHandlerModifiable {

        private final ItemStackHandler upgrades;
        private final Map<Integer, ItemStack> legacy = new HashMap<>();
        private ItemStack[] mirror = new ItemStack[0];

        PatternItemHandler() {
            this.upgrades = new ItemStackHandler(UPGRADE_SLOTS) {
                @Override
                protected void onContentsChanged(int slot) {
                    onUpgradeChanged(slot);
                }

                @Override
                public boolean isItemValid(int slot, @Nonnull ItemStack stack) {
                    return isUpgradeValid(slot, stack);
                }

                @Override
                public int getSlotLimit(int slot) {
                    return upgradeSlotLimit(slot);
                }
            };
        }

        private boolean useMirror() {
            return world == null || world.isRemote || !patternStoreLoaded;
        }

        private int patternCapacity() {
            return Math.max(0, getPatternSlotCount());
        }

        private void ensureMirror() {
            int capacity = patternCapacity();
            if (mirror.length == capacity) {
                return;
            }
            ItemStack[] next = new ItemStack[capacity];
            Arrays.fill(next, ItemStack.EMPTY);
            System.arraycopy(mirror, 0, next, 0, Math.min(mirror.length, capacity));
            mirror = next;
            for (Map.Entry<Integer, ItemStack> entry : legacy.entrySet()) {
                int index = entry.getKey() - UPGRADE_SLOTS;
                if (index >= 0 && index < mirror.length && !entry.getValue().isEmpty()) {
                    mirror[index] = entry.getValue().copy();
                }
            }
        }

        public void clearLegacyPatterns() {
            legacy.clear();
            ensureMirror();
            Arrays.fill(mirror, ItemStack.EMPTY);
        }

        public void clearPatterns() {
            clearLegacyPatterns();
        }

        public void clearLegacyPattern(int slot) {
            legacy.remove(slot);
            int index = slot - UPGRADE_SLOTS;
            if (index >= 0 && index < mirror.length) {
                mirror[index] = ItemStack.EMPTY;
            }
        }

        public Map<Integer, ItemStack> snapshotLegacyPatterns() {
            Map<Integer, ItemStack> result = new HashMap<>(legacy);
            ensureMirror();
            for (int i = 0; i < mirror.length; i++) {
                if (!mirror[i].isEmpty()) {
                    result.put(UPGRADE_SLOTS + i, mirror[i].copy());
                }
            }
            return result;
        }

        private boolean isUpgradeValid(int slot, ItemStack stack) {
            if (stack.isEmpty()) {
                return false;
            }
            if (stack.getItem() instanceof ItemUpgradeCard && stack.getMetadata() == slot) {
                return true;
            }
            AssemblyHubUpgradeRegistry.UpgradeDefinition def = AssemblyHubUpgradeRegistry.findFor(stack);
            if (def != null) {
                if (slot == 0 && def.type == AssemblyHubUpgradeRegistry.UpgradeType.PARALLEL) return true;
                if (slot == 1 && def.type == AssemblyHubUpgradeRegistry.UpgradeType.SPEED) return true;
            }
            return false;
        }

        private int upgradeSlotLimit(int slot) {
            ItemStack current = upgrades.getStackInSlot(slot);
            if (!current.isEmpty()) {
                int custom = AssemblyHubUpgradeRegistry.getCustomMaxStack(current);
                if (custom > 0) return custom;
            }
            if (slot == ItemUpgradeCard.META_PARALLEL || slot == ItemUpgradeCard.META_SPEED) {
                return 5;
            }
            if (slot == ItemUpgradeCard.META_EFFICIENCY || slot == ItemUpgradeCard.META_RESERVED2) {
                return ItemUpgradeCard.getMaxStackForMeta(slot);
            }
            if (slot == ItemUpgradeCard.META_RESERVED1) {
                return 1;
            }
            return 10;
        }

        private void onUpgradeChanged(int slot) {
            markDirty();
            if (world != null && !world.isRemote) {
                clientSyncDirty = true;
            }
            if (slot == ItemUpgradeCard.META_PARALLEL) {
                cachedParallelCap = -1;
            }
            if (slot == ItemUpgradeCard.META_CAPACITY && world != null && !world.isRemote) {
                ensurePatternCapacity();
            }
        }

        @Override
        public int getSlots() {
            return UPGRADE_SLOTS + patternCapacity();
        }

        @Override
        @Nonnull
        public ItemStack getStackInSlot(int slot) {
            if (slot < 0) {
                return ItemStack.EMPTY;
            }
            if (slot < UPGRADE_SLOTS) {
                return upgrades.getStackInSlot(slot);
            }
            int index = slot - UPGRADE_SLOTS;
            if (index >= patternCapacity()) {
                return ItemStack.EMPTY;
            }
            if (useMirror()) {
                ensureMirror();
                return index < mirror.length ? mirror[index] : ItemStack.EMPTY;
            }
            return patterns.patternAt(index);
        }

        @Override
        public void setStackInSlot(int slot, @Nonnull ItemStack stack) {
            if (slot < 0) {
                return;
            }
            if (slot < UPGRADE_SLOTS) {
                if (!stack.isEmpty() && !isUpgradeValid(slot, stack)) {
                    return;
                }
                upgrades.setStackInSlot(slot, stack);
                return;
            }
            int index = slot - UPGRADE_SLOTS;
            if (index >= patternCapacity()) {
                return;
            }
            if (stack.isEmpty()) {
                if (useMirror()) {
                    ensureMirror();
                    if (index < mirror.length) mirror[index] = ItemStack.EMPTY;
                } else {
                    removePatternRecord(index);
                }
                return;
            }
            if (!isValidPattern(stack)) {
                return;
            }
            ItemStack single = stack.copy();
            single.setCount(1);
            if (useMirror()) {
                ensureMirror();
                if (index < mirror.length) mirror[index] = single;
            } else {
                addPatternRecord(index, single);
            }
        }

        @Override
        @Nonnull
        public ItemStack insertItem(int slot, @Nonnull ItemStack stack, boolean simulate) {
            if (slot < 0 || stack.isEmpty()) {
                return stack;
            }
            if (slot < UPGRADE_SLOTS) {
                return upgrades.insertItem(slot, stack, simulate);
            }
            int index = slot - UPGRADE_SLOTS;
            if (index >= patternCapacity() || !isValidPattern(stack)) {
                return stack;
            }
            ItemStack single = stack.copy();
            single.setCount(1);
            ItemStack remainder;
            if (stack.getCount() > 1) {
                remainder = stack.copy();
                remainder.setCount(stack.getCount() - 1);
            } else {
                remainder = ItemStack.EMPTY;
            }
            if (useMirror()) {
                ensureMirror();
                if (index >= mirror.length || !mirror[index].isEmpty()) {
                    return stack;
                }
                if (!simulate) mirror[index] = single;
                return remainder;
            }
            if (patterns.recordAt(index) != null) {
                return stack;
            }
            if (!simulate && !addPatternRecord(index, single)) {
                return stack;
            }
            return remainder;
        }

        @Override
        @Nonnull
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            if (slot < 0 || amount <= 0) {
                return ItemStack.EMPTY;
            }
            if (slot < UPGRADE_SLOTS) {
                return upgrades.extractItem(slot, amount, simulate);
            }
            int index = slot - UPGRADE_SLOTS;
            if (index >= patternCapacity()) {
                return ItemStack.EMPTY;
            }
            if (useMirror()) {
                ensureMirror();
                if (index >= mirror.length || mirror[index].isEmpty()) {
                    return ItemStack.EMPTY;
                }
                ItemStack result = mirror[index].copy();
                if (!simulate) mirror[index] = ItemStack.EMPTY;
                return result;
            }
            return simulate ? patterns.patternAt(index) : removePatternRecord(index);
        }

        @Override
        public int getSlotLimit(int slot) {
            if (slot < UPGRADE_SLOTS) {
                return upgradeSlotLimit(slot);
            }
            return 1;
        }

        @Override
        public boolean isItemValid(int slot, @Nonnull ItemStack stack) {
            if (slot < UPGRADE_SLOTS) {
                return isUpgradeValid(slot, stack);
            }
            return isValidPattern(stack);
        }

        public NBTTagCompound serializeNBT() {
            NBTTagCompound root = new NBTTagCompound();
            NBTTagList list = new NBTTagList();
            int size = UPGRADE_SLOTS;
            for (int i = 0; i < UPGRADE_SLOTS; i++) {
                ItemStack stack = upgrades.getStackInSlot(i);
                if (stack.isEmpty()) continue;
                NBTTagCompound tag = stack.writeToNBT(new NBTTagCompound());
                tag.setInteger("Count", stack.getCount());
                tag.setByte("Slot", (byte) i);
                list.appendTag(tag);
            }
            // 迁移失败的 legacy 槽必须继续随 items 保存，否则下一次区块保存后丢失。
            for (Map.Entry<Integer, ItemStack> entry : legacy.entrySet()) {
                int slot = entry.getKey();
                ItemStack stack = entry.getValue();
                if (slot < UPGRADE_SLOTS || stack.isEmpty()) continue;
                NBTTagCompound tag = stack.writeToNBT(new NBTTagCompound());
                tag.setInteger("Count", stack.getCount());
                if (slot <= 255) {
                    tag.setByte("Slot", (byte) slot);
                } else {
                    tag.setInteger("Slot", slot);
                }
                list.appendTag(tag);
                size = Math.max(size, slot + 1);
            }
            root.setTag("Items", list);
            root.setInteger("Size", size);
            return root;
        }

        public void deserializeUpgradesOnly(NBTTagCompound root) {
            for (int i = 0; i < UPGRADE_SLOTS; i++) {
                upgrades.setStackInSlot(i, ItemStack.EMPTY);
            }
            if (root == null) {
                return;
            }
            NBTTagList list = root.getTagList("Items", Constants.NBT.TAG_COMPOUND);
            for (int i = 0; i < list.tagCount(); i++) {
                NBTTagCompound tag = list.getCompoundTagAt(i);
                int slot = tag.getByte("Slot") & 0xFF;
                if (slot >= UPGRADE_SLOTS) continue;
                ItemStack stack = new ItemStack(tag);
                if (!stack.isEmpty()) {
                    upgrades.setStackInSlot(slot, stack);
                }
            }
        }

        public void deserializeNBT(NBTTagCompound root) {
            for (int i = 0; i < UPGRADE_SLOTS; i++) {
                upgrades.setStackInSlot(i, ItemStack.EMPTY);
            }
            legacy.clear();
            ensureMirror();
            Arrays.fill(mirror, ItemStack.EMPTY);
            if (root == null) {
                return;
            }
            NBTTagList list = root.getTagList("Items", Constants.NBT.TAG_COMPOUND);
            for (int i = 0; i < list.tagCount(); i++) {
                NBTTagCompound tag = list.getCompoundTagAt(i);
                int slot = tag.getTagId("Slot") == Constants.NBT.TAG_INT
                        ? tag.getInteger("Slot") : tag.getByte("Slot") & 0xFF;
                ItemStack stack = new ItemStack(tag);
                if (stack.isEmpty()) continue;
                if (slot < UPGRADE_SLOTS) {
                    upgrades.setStackInSlot(slot, stack);
                } else {
                    legacy.put(slot, stack);
                }
            }
        }
    }

    @Override
    public void handleUpdateTag(NBTTagCompound tag) {
        if (tag.getBoolean("clientSync")) {
            readClientSync(tag);
            return;
        }
        readFromNBT(tag);
    }

    /**
     * 方块更新包只同步升级槽与状态计数，不清空客户端样板窗口缓存。
     * 完整 readFromNBT 会把 mirror 清空，而服务端不会重发未变化的容器槽位。
     */
    private void readClientSync(NBTTagCompound compound) {
        this.formed = compound.getBoolean("formed");
        this.networkActive = compound.getBoolean("networkActive");
        this.networkPowered = compound.getBoolean("networkPowered");
        activeMeInterfacePos = compound.hasKey("activeMeX")
                ? new BlockPos(
                        compound.getInteger("activeMeX"),
                        compound.getInteger("activeMeY"),
                        compound.getInteger("activeMeZ"))
                : null;
        if (compound.hasKey("items")) {
            itemHandler.deserializeUpgradesOnly(compound.getCompoundTag("items"));
        }
        if (compound.hasKey("energyCarry", Constants.NBT.TAG_LONG)) {
            energyCarry = Math.max(0L, compound.getLong("energyCarry"));
        }
        syncedPatternCount = compound.getInteger("syncedPatternCount");
        syncedUniqueCount = compound.getInteger("syncedUniqueCount");
        syncedUnlockedRows = compound.getInteger("syncedUnlockedRows");
        if (compound.hasKey("proxy")) {
            getProxy().readFromNBT(compound.getCompoundTag("proxy"));
        }
    }

    @Override
    public SPacketUpdateTileEntity getUpdatePacket() {
        NBTTagCompound tag = getUpdateTag();
        tag.setBoolean("clientSync", true);
        return new SPacketUpdateTileEntity(pos, 0, tag);
    }

    @Override
    public void onDataPacket(NetworkManager net, SPacketUpdateTileEntity pkt) {
        handleUpdateTag(pkt.getNbtCompound());
    }
}

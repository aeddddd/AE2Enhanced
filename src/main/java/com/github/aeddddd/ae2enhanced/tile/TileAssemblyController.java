package com.github.aeddddd.ae2enhanced.tile;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.implementations.ICraftingPatternItem;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.ICraftingMedium;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.crafting.ICraftingProviderHelper;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.util.AECableType;
import appeng.api.util.AEPartLocation;
import appeng.me.helpers.AENetworkProxy;
import appeng.tile.misc.TileInterface;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.config.AE2EnhancedConfig;
import com.github.aeddddd.ae2enhanced.config.ServerConfig;
import com.github.aeddddd.ae2enhanced.crafting.*;
import com.github.aeddddd.ae2enhanced.item.ItemUpgradeCard;
import com.github.aeddddd.ae2enhanced.storage.ItemDescriptor;
import com.github.aeddddd.ae2enhanced.util.FeEnergyPayment;
import com.github.aeddddd.ae2enhanced.util.ForceKillHelper;
import com.github.aeddddd.ae2enhanced.util.PinyinSearch;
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
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.IItemHandlerModifiable;
import net.minecraftforge.items.ItemStackHandler;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.*;
import java.util.function.Supplier;

public class TileAssemblyController extends TileAENetworkBase implements ICraftingProvider, ITickable, IActionHost {

    public static final int UPGRADE_SLOTS = 6;
    public static final int PATTERN_SLOTS_PER_PAGE = 102;          // 页面 GUI 每页槽数（17×6）
    public static final int PATTERN_PAGES_BASE = 5;                // 基础页数
    public static final int PATTERN_SLOTS_BASE = PATTERN_SLOTS_PER_PAGE * PATTERN_PAGES_BASE; // 510
    public static final int PATTERN_SLOTS_PER_CAPACITY_CARD = 256; // 每张扩容升级卡增加的槽位
    public static final int PATTERN_CAPACITY_CARDS_INFINITE = 10;  // 满 10 张后逻辑无限
    /** 满级容量卡的逻辑无限容量；仍保留 100,000 条硬上限防止误操作耗尽内存. */
    public static final int PATTERN_SLOTS_INFINITE = 100_000;
    public static final int TOTAL_SLOTS_BASE = UPGRADE_SLOTS + PATTERN_SLOTS_BASE; // 516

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
    private boolean patternStoreReadOnly;
    private boolean suppressStoreSave;
    /** 一屏样板行数；可见行数至少为一屏，且覆盖最后一个有样板的行（索引不预留空槽）. */
    private static final int PATTERN_WINDOW_ROWS = 6;
    private long unlockedRowsRevision = Long.MIN_VALUE;
    private int cachedUnlockedRows = PATTERN_WINDOW_ROWS;
    private int syncedPatternCount;
    private int syncedUniqueCount;
    private int syncedUnlockedRows;
    private int syncedPatternCapacity;
    private long syncedCountRevision = Long.MIN_VALUE;
    private int cachedUniqueCount;
    private int cachedDuplicateOutputs;
    private int cachedSubstitutePatterns;
    private int syncedDuplicateOutputs;
    private int syncedSubstitutePatterns;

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
    /** 一键导入的每 tick 写入预算；同一 tick 内重复点击不叠加，跨 tick 会话续传共用. */
    private final AssemblyImportBudget importBudget = new AssemblyImportBudget();
    /** 未完成的一键导入来源；只保存“如何取接口样板槽”，不跨 tick 保存 ItemStack. */
    @Nullable
    private Supplier<List<IItemHandler>> importSessionSource;
    /** 导入写入位置提示：索引实例、revision 与槽位内容一致时才信任，避免每轮重扫全部已占用槽. */
    @Nullable
    private AssemblyPatternIndex importTargetHintIndex;
    private long importTargetHintRevision = Long.MIN_VALUE;
    private int importTargetHint = -1;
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
        if (world == null || world.isRemote) {
            return;
        }
        if (patternStoreLoaded) {
            if (!patternStoreReadOnly) {
                retryLegacyMigration();
            }
            return;
        }
        if (patternStoreId == null) {
            patternStoreId = UUID.randomUUID();
        }
        patterns.setCapacity(getPatternSlotCount());
        AssemblyPatternIndex loaded = AssemblyPatternStorageFile.load(world, patternStoreId);
        if (loaded != null) {
            patterns = loaded;
            for (AssemblyPatternRecord record : patterns.uniqueRecords()) {
                record.bindWorld(world);
            }
            // 加载后只扩不缩：base 容量可能大于当前卡数，直接收缩会隐藏高位记录.
            growPatternCapacity();
            invalidatePatternCaches();
            clearUploadHint();
        }
        patternStoreReadOnly = AssemblyPatternStorageFile.isReadOnly(patternStoreId);
        if (!patternStoreReadOnly) {
            migrateLegacyPatterns();
        }
        patternStoreLoaded = true;
        patternsDirty = true;
    }

    private void retryLegacyMigration() {
        if (!itemHandler.hasLegacyPatterns()) {
            return;
        }
        int before = patterns.occupied();
        migrateLegacyPatterns();
        if (patterns.occupied() != before) {
            patternsDirty = true;
            clientSyncDirty = true;
            markDirty();
        }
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
        // 旧存档可能在当前容量卡曲线之外仍存有样板（旧版 5 张卡即无限），
        // 迁移前先把索引扩到能容纳最大旧槽位，避免被容量校验拒绝.
        int required = 0;
        for (Integer legacySlot : legacy.keySet()) {
            required = Math.max(required, legacySlot - UPGRADE_SLOTS + 1);
        }
        if (required > patterns.capacity()) {
            patterns.setCapacity(required);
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
        if (world == null || world.isRemote || patternStoreReadOnly) {
            return;
        }
        ensurePatternStorage();
        if (patternStoreId != null) {
            AssemblyPatternStorageFile.save(world, patternStoreId, patterns);
        }
    }

    private boolean addPatternRecord(int index, ItemStack stack) {
        if (world == null || world.isRemote || stack.isEmpty() || patternStoreReadOnly) {
            return false;
        }
        if (!(stack.getItem() instanceof ICraftingPatternItem)) {
            return false;
        }
        ICraftingPatternDetails source = ((ICraftingPatternItem) stack.getItem())
                .getPatternForItem(stack, world);
        if (source == null) {
            return false;
        }
        // ae2fc 流体类样板只有真正使用流体替换时才走流体分支，其余按普通合成样板处理.
        boolean fluid = Ae2fcFluidPatternHelper.isNecessaryFluidPattern(source);
        ICraftingPatternDetails details = normalizePatternDetails(source);
        boolean virtual = isVirtualRecipe(details);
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
            AssemblyPatternStorageFile.appendAdd(world, patternStoreId, index, record, patterns);
        }
        patternsDirty = true;
        clientSyncDirty = true;
        markDirty();
        return true;
    }

    private ItemStack removePatternRecord(int index) {
        if (patternStoreReadOnly) {
            return ItemStack.EMPTY;
        }
        ItemStack removed = patterns.remove(index);
        if (!removed.isEmpty()) {
            clientSyncDirty = true;
            patternsDirty = true;
            if (patternStoreId != null) {
                AssemblyPatternStorageFile.appendRemove(world, patternStoreId, index, patterns);
            }
        }
        return removed;
    }

    public int getPatternCount() {
        return world != null && world.isRemote ? syncedPatternCount : patterns.occupied();
    }

    /** 样板索引修订号；容器据此判断过滤窗口是否需要重建. */
    public long getPatternRevision() {
        return patterns.revision();
    }

    public int getUniquePatternCount() {
        return world != null && world.isRemote ? syncedUniqueCount : patterns.uniqueRecords().size();
    }

    public int getPatternRowCount() {
        return (getPatternSlotCount() + 8) / 9;
    }

    /** 当前可见的样板行数：覆盖最后一个有样板的行，最少一屏；按索引 revision 缓存. */
    public int getUnlockedPatternRows() {
        if (world != null && world.isRemote) {
            return Math.max(PATTERN_WINDOW_ROWS, syncedUnlockedRows);
        }
        int rows = getPatternRowCount();
        if (rows <= PATTERN_WINDOW_ROWS) {
            return rows;
        }
        long revision = patterns.revision() * 31L + itemHandler.legacyRevision();
        if (revision == unlockedRowsRevision) {
            return Math.min(cachedUnlockedRows, rows);
        }
        int highest = -1;
        for (int row = rows - 1; row >= 0; row--) {
            boolean occupied = false;
            for (int col = 0; col < 9; col++) {
                if (!isPatternSlotEmpty(row * 9 + col)) {
                    occupied = true;
                    break;
                }
            }
            if (occupied) {
                highest = row;
                break;
            }
        }
        cachedUnlockedRows = Math.min(rows, Math.max(PATTERN_WINDOW_ROWS, highest + 1));
        unlockedRowsRevision = revision;
        return cachedUnlockedRows;
    }

    /**
     * 样板槽是否为空。服务端样板库已加载时直接查索引,避免 {@code patternAt} 复制 ItemStack/NBT；
     * mirror 视图（客户端/样板库未加载）仍按槽位内容判断,与原 {@code getStackInSlot().isEmpty()} 等价.
     */
    private boolean isPatternSlotEmpty(int index) {
        if (index < 0 || index >= getPatternSlotCount()) {
            return true;
        }
        if (world == null || world.isRemote) {
            return itemHandler.legacyPattern(UPGRADE_SLOTS + index).isEmpty();
        }
        if (patterns.recordAt(index) != null) {
            return false;
        }
        return itemHandler.legacyPattern(UPGRADE_SLOTS + index).isEmpty();
    }

    /**
     * 样板槽读视图：服务端优先取索引，再回退迁移期 legacy 槽；客户端不持有样板。
     */
    @Nonnull
    public ItemStack getPatternSlotStack(int index) {
        if (index < 0 || index >= getPatternSlotCount()) {
            return ItemStack.EMPTY;
        }
        if (world == null || world.isRemote) {
            ItemStack legacyStack = itemHandler.legacyPattern(UPGRADE_SLOTS + index);
            return legacyStack.isEmpty() ? ItemStack.EMPTY : legacyStack.copy();
        }
        ItemStack indexed = patterns.patternAt(index);
        if (!indexed.isEmpty()) {
            return indexed;
        }
        ItemStack legacyStack = itemHandler.legacyPattern(UPGRADE_SLOTS + index);
        return legacyStack.isEmpty() ? ItemStack.EMPTY : legacyStack.copy();
    }

    /**
     * 覆盖写入单个样板槽；空栈表示移除。服务端索引是唯一事实源。
     */
    public boolean setPatternSlotStack(int index, @Nonnull ItemStack stack) {
        if (index < 0 || index >= getPatternSlotCount()) {
            return false;
        }
        if (stack.isEmpty()) {
            itemHandler.clearLegacyPattern(UPGRADE_SLOTS + index);
            if (patterns.recordAt(index) != null) {
                removePatternRecord(index);
            }
            mergePatternGap(index);
            return true;
        }
        if (!isValidPattern(stack)) {
            return false;
        }
        ItemStack single = stack.copy();
        single.setCount(1);
        if (!addPatternRecord(index, single)) {
            return false;
        }
        itemHandler.clearLegacyPattern(UPGRADE_SLOTS + index);
        return true;
    }

    /**
     * 往样板索引插入一个样板；槽位只决定"是否可写"，实际写入第一个空索引以保证无空洞.
     */
    @Nonnull
    public ItemStack insertPatternSlotStack(int index, @Nonnull ItemStack stack, boolean simulate) {
        if (index < 0 || index >= getPatternSlotCount()
                || stack.isEmpty() || !isValidPattern(stack)) {
            return stack;
        }
        int target = findFreePatternSlot(0);
        if (target < 0) {
            return stack;
        }
        ItemStack single = stack.copy();
        single.setCount(1);
        if (!simulate && !setPatternSlotStack(target, single)) {
            return stack;
        }
        if (stack.getCount() <= 1) {
            return ItemStack.EMPTY;
        }
        ItemStack remainder = stack.copy();
        remainder.setCount(stack.getCount() - 1);
        return remainder;
    }

    /**
     * 删除后把末尾记录搬到空槽（自动合并空槽），并把这次移动写进 WAL.
     */
    private void mergePatternGap(int removedIndex) {
        int last = patterns.occupied();
        if (removedIndex < 0 || removedIndex >= last || last >= patterns.capacity()) {
            return;
        }
        AssemblyPatternRecord record = patterns.recordAt(last);
        if (record == null || !patterns.fillGap(removedIndex)) {
            return;
        }
        if (patternStoreId != null) {
            AssemblyPatternStorageFile.appendRemove(world, patternStoreId, last);
            AssemblyPatternStorageFile.appendAdd(world, patternStoreId, removedIndex, record);
        }
    }

    /**
     * 从指定样板槽取出样板；simulate 时只物化不删除。
     */
    @Nonnull
    public ItemStack extractPatternSlotStack(int index, int amount, boolean simulate) {
        if (index < 0 || index >= getPatternSlotCount() || amount <= 0) {
            return ItemStack.EMPTY;
        }
        ItemStack current = getPatternSlotStack(index);
        if (current.isEmpty()) {
            return ItemStack.EMPTY;
        }
        if (!simulate) {
            itemHandler.clearLegacyPattern(UPGRADE_SLOTS + index);
            if (patterns.recordAt(index) != null) {
                removePatternRecord(index);
                mergePatternGap(index);
            }
        }
        return current;
    }

    /** 搜索命中的样板槽索引（保持槽位顺序）；空查询返回 null 表示不过滤. */
    public int[] findMatchingSlots(String query) {
        if (query == null || query.trim().isEmpty()) {
            return null;
        }
        String needle = query.trim();
        int patternSlots = getPatternSlotCount();
        List<Integer> matches = new ArrayList<>();
        for (int slot = 0; slot < patternSlots; slot++) {
            if (isPatternSlotEmpty(slot)) {
                continue;
            }
            AssemblyPatternRecord record = patterns.recordAt(slot);
            ItemStack pattern;
            if (record != null) {
                pattern = record.patternCopy();
            } else {
                pattern = getPatternSlotStack(slot);
                if (pattern.isEmpty()) {
                    continue;
                }
            }
            ICraftingPatternDetails details = record == null ? decodePattern(pattern) : null;
            String haystack = AssemblyPatternSearch.text(pattern, details, record);
            if (PinyinSearch.contains(haystack, needle)) {
                matches.add(slot);
            }
        }
        int[] result = new int[matches.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = matches.get(i);
        }
        return result;
    }

    /**
     * 样板编码质量统计：主产物重复的样板数、声明可替换的样板数.
     * 只在索引 revision 变化时重算（见 writeToNBT 的缓存块）.
     */
    private void computePatternQualityStats() {
        List<AssemblyPatternRecord> unique = patterns.uniqueRecords();
        cachedUniqueCount = unique.size();
        Map<ItemStack, Integer> outputs = new HashMap<>();
        int substitute = 0;
        for (AssemblyPatternRecord record : unique) {
            if (record.canSubstitute()) {
                substitute++;
            }
            IAEItemStack[] outs = record.outputs();
            if (outs == null || outs.length == 0 || outs[0] == null) {
                continue;
            }
            ItemStack primary = outs[0].createItemStack();
            if (primary.isEmpty()) {
                continue;
            }
            primary.setCount(1);
            outputs.merge(primary, 1, Integer::sum);
        }
        int duplicates = 0;
        for (Integer count : outputs.values()) {
            if (count > 1) {
                duplicates += count;
            }
        }
        cachedDuplicateOutputs = duplicates;
        cachedSubstitutePatterns = substitute;
    }

    /** 主产物与其他样板重复的样板数（编码质量提示）. */
    public int getDuplicateOutputPatterns() {
        return world != null && world.isRemote ? syncedDuplicateOutputs : cachedDuplicateOutputs;
    }

    /** 声明了可替换输入的样板数（编码质量提示）. */
    public int getSubstitutePatterns() {
        return world != null && world.isRemote ? syncedSubstitutePatterns : cachedSubstitutePatterns;
    }

    /** 名称 + 各输出名的小写匹配文本；用文本输入不可能出现的 NUL 分隔,避免匹配跨越两条名称. */
    @Nullable
    private ICraftingPatternDetails decodePattern(ItemStack pattern) {
        if (pattern.isEmpty() || !(pattern.getItem() instanceof ICraftingPatternItem)) {
            return null;
        }
        try {
            return ((ICraftingPatternItem) pattern.getItem()).getPatternForItem(pattern, world);
        } catch (RuntimeException exception) {
            AE2Enhanced.LOGGER.debug("[AE2E] 装配样板搜索解码失败: {}", exception.toString());
            return null;
        }
    }

    /**
     * 从网络里的样板供应器（ME 接口）导入合成样板：只移动接口样板槽中的 crafting=1 样板，
     * 不扫描 ME 物品存储。样板索引不预留空槽，导入按首个空索引追加.
     */
    public int importPatternsFromNetwork(EntityPlayer player) {
        if (world == null || world.isRemote || player == null) {
            return 0;
        }
        if (!hasConnectedGrid()) {
            return 0;
        }
        return importPatternsFromSources(() -> collectNetworkPatternInventories());
    }

    /** 收集同一网络里所有 ME 接口的样板槽；每轮导入都重新收集，避免持有已卸载接口. */
    private List<IItemHandler> collectNetworkPatternInventories() {
        IGridNode node = getProxy() == null ? null : getProxy().getNode();
        if (node == null || node.getGrid() == null) {
            return Collections.emptyList();
        }
        List<IItemHandler> inventories = new ArrayList<>();
        for (IGridNode machineNode : node.getGrid().getMachines(TileInterface.class)) {
            if (!(machineNode.getMachine() instanceof TileInterface)) {
                continue;
            }
            TileInterface iface = (TileInterface) machineNode.getMachine();
            IItemHandler patternInventory = iface.getInventoryByName("patterns");
            if (patternInventory != null) {
                inventories.add(patternInventory);
            }
        }
        return inventories;
    }

    /**
     * 执行一轮样板导入并维护跨 tick 会话.
     *
     * <p>首轮同步写入，IMPORT 状态文案仍取本轮计数；预算用完时由
     * {@link #tickImportSession()} 在后续 tick 继续。来源每轮从头扫描，已提取的槽位
     * 自然为空，因此不需要跨 tick 的机器/来源槽位游标，也不跨 tick 持有 ItemStack.</p>
     */
    int importPatternsFromSources(Supplier<List<IItemHandler>> source) {
        if (world == null || world.isRemote || source == null) {
            return 0;
        }
        if (importSessionSource == null) {
            importSessionSource = source;
        }
        ImportBatchResult result = runImportBatch(importSessionSource.get());
        if (!result.morePending) {
            endImportSession();
        }
        return result.imported;
    }

    /** update() 每 tick 调用；formed/网络断开时安全结束会话，已写入的样板保持不动. */
    void tickImportSession() {
        if (importSessionSource == null) {
            return;
        }
        if (world == null || world.isRemote || !formed || !hasConnectedGrid()) {
            endImportSession();
            return;
        }
        ImportBatchResult result = runImportBatch(importSessionSource.get());
        if (!result.morePending) {
            endImportSession();
        }
    }

    private void endImportSession() {
        importSessionSource = null;
    }

    private ImportBatchResult runImportBatch(@Nullable List<IItemHandler> sources) {
        if (sources == null || sources.isEmpty()) {
            return new ImportBatchResult(0, false);
        }
        long serverTick = world.getTotalWorldTime();
        int imported = 0;
        int target = importTarget();
        if (target < 0) {
            return new ImportBatchResult(0, false);
        }
        boolean morePending = false;
        outer:
        for (IItemHandler inventory : sources) {
            if (inventory == null) {
                continue;
            }
            for (int slot = 0; slot < inventory.getSlots(); slot++) {
                if (!isValidPattern(inventory.getStackInSlot(slot))) {
                    continue;
                }
                if (importBudget.claim(serverTick, 1) == 0) {
                    morePending = true;
                    break outer;
                }
                ItemStack extracted = inventory.extractItem(slot, 1, false);
                if (extracted.isEmpty()) {
                    continue;
                }
                if (!addPatternRecord(target, extracted)) {
                    returnExtractedToSource(inventory, slot, extracted);
                    continue;
                }
                imported++;
                int next = target + 1;
                if (next < getPatternSlotCount() && isPatternSlotEmpty(next)) {
                    target = next;
                    rememberImportTarget(next);
                } else {
                    target = importTarget();
                }
                if (target < 0) {
                    // 容量已满：剩余样板留在接口槽，会话结束
                    break outer;
                }
            }
        }
        return new ImportBatchResult(imported, morePending);
    }

    /**
     * 可信时复用上次导入位置，否则从 0 扫描一次；提示随索引实例/revision 失效，
     * 因此导入全程的写入位置查找是 O(槽位) 而不是每条样板 O(槽位).
     */
    private int importTarget() {
        int hint = importTargetHint;
        if (hint >= 0 && hint < getPatternSlotCount()
                && importTargetHintIndex == patterns
                && importTargetHintRevision == patterns.revision()
                && isPatternSlotEmpty(hint)) {
            return hint;
        }
        importTargetHintIndex = null;
        importTargetHintRevision = Long.MIN_VALUE;
        importTargetHint = -1;
        return findFreePatternSlot(0);
    }

    private void rememberImportTarget(int target) {
        importTargetHintIndex = patterns;
        importTargetHintRevision = patterns.revision();
        importTargetHint = target;
    }

    private void returnExtractedToSource(IItemHandler inventory, int slot, ItemStack extracted) {
        ItemStack remainder = inventory.insertItem(slot, extracted, false);
        if (!remainder.isEmpty()) {
            returnPatternToNetworkOrPlayer(remainder, null);
        }
    }

    private static final class ImportBatchResult {
        final int imported;
        final boolean morePending;

        ImportBatchResult(int imported, boolean morePending) {
            this.imported = imported;
            this.morePending = morePending;
        }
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

    /** 索引实例被替换（加载/读档）时让行数/唯一数缓存失效. */
    private void invalidatePatternCaches() {
        unlockedRowsRevision = Long.MIN_VALUE;
        syncedCountRevision = Long.MIN_VALUE;
        patternBatchInfoCache.clear();
    }

    private int findFreePatternSlot(int fromIndex) {
        int capacity = getPatternSlotCount();
        for (int slot = Math.max(0, fromIndex); slot < capacity; slot++) {
            if (isPatternSlotEmpty(slot)) {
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
     * 获取当前可用的样板页数；容量以槽位为单位，页数由槽位反推（末页可能不满）.
     */
    public int getPatternPages() {
        return (getPatternSlotCount() + PATTERN_SLOTS_PER_PAGE - 1) / PATTERN_SLOTS_PER_PAGE;
    }

    /** 已安装的扩容升级卡数量（槽位 3）; 上限由物品堆叠上限约束. */
    public int getCapacityCardCount() {
        ItemStack stack = itemHandler.getStackInSlot(ItemUpgradeCard.META_CAPACITY);
        if (stack.isEmpty() || !(stack.getItem() instanceof ItemUpgradeCard)
                || stack.getMetadata() != ItemUpgradeCard.META_CAPACITY) {
            return 0;
        }
        return stack.getCount();
    }

    public boolean isPatternCapacityInfinite() {
        return getCapacityCardCount() >= PATTERN_CAPACITY_CARDS_INFINITE;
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
     * 当前有效样板槽数：容量卡曲线与索引实际容量的较大者.
     *
     * <p>旧存档可能带着更大的 store 容量（旧版 5 张卡即无限），必须继续可见、可迁移；
     * 新存档的索引容量由容量卡曲线决定.</p>
     */
    public int getPatternSlotCount() {
        int byCards = capacitySlotsFor(getCapacityCardCount());
        if (world != null && world.isRemote) {
            return Math.max(byCards, syncedPatternCapacity);
        }
        return Math.max(byCards, patterns.capacity());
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
            ItemStack existing = getPatternSlotStack(index);
            if (existing.isEmpty()) {
                rememberUploadSlot(index);
                return true; // 有空位
            }
            if (ItemStack.areItemsEqual(existing, pattern)
                    && Objects.equals(existing.getTagCompound(), pattern.getTagCompound())) {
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
        ItemStack single = pattern.copy();
        single.setCount(1);
        // canAcceptPattern 刚定位过的空槽优先复用；提示失效时退回全槽扫描,首次适配结果不变.
        for (int index = hintedUploadSlot(patternSlots); index < patternSlots; index++) {
            if (!isPatternSlotEmpty(index)) {
                continue;
            }
            if (!setPatternSlotStack(index, single)) {
                continue;
            }
            ItemStack stored = getPatternSlotStack(index);
            if (stored.isEmpty() || !ItemStack.areItemStacksEqual(stored, single)) {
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
     * 如果被移除的容量区间内仍有样板,返回 false.
     */
    public boolean canReduceCapacity(int newCapacityCount) {
        int oldSlots = getPatternSlotCount();
        int newSlots = capacitySlotsFor(Math.max(0, newCapacityCount));
        if (newSlots >= oldSlots) {
            return true;
        }
        if (patterns.occupied() == 0 && itemHandler.snapshotLegacyPatterns().isEmpty()) {
            return true;
        }
        for (int index = newSlots; index < oldSlots; index++) {
            if (!isPatternSlotEmpty(index)) {
                return false;
            }
        }
        return true;
    }

    /** 指定扩容卡数量下的样板槽位数（不含升级槽）. */
    private static int capacitySlotsFor(int cardCount) {
        if (cardCount >= PATTERN_CAPACITY_CARDS_INFINITE) {
            return PATTERN_SLOTS_INFINITE;
        }
        return PATTERN_SLOTS_BASE + cardCount * PATTERN_SLOTS_PER_CAPACITY_CARD;
    }

    /**
     * 扩容升级增加时扩展 ItemStackHandler 容量.减少时由 extractItem 阻止,此处不收缩.
     */
    /** 只扩大索引容量；收缩必须走 ensurePatternCapacity 的空槽校验. */
    private void growPatternCapacity() {
        int slots = capacitySlotsFor(getCapacityCardCount());
        if (slots > patterns.capacity()) {
            patterns.setCapacity(slots);
        }
    }

    private void ensurePatternCapacity() {
        int targetSlots = capacitySlotsFor(getCapacityCardCount());
        int current = patterns.capacity();
        if (targetSlots >= current) {
            if (targetSlots != current) {
                patterns.setCapacity(targetSlots);
            }
            return;
        }
        // 收缩前必须确认超出新容量的槽位确实为空，否则保留原容量，避免记录被隐藏或落盘截断.
        // 注意不能复用 isPatternSlotEmpty：它按新容量判界，越界索引会直接返回"空".
        for (int index = targetSlots; index < current; index++) {
            if (patterns.recordAt(index) != null
                    || !itemHandler.legacyPattern(UPGRADE_SLOTS + index).isEmpty()) {
                AE2Enhanced.LOGGER.warn("[AE2E] 拒绝收缩样板容量 {} -> {}: 槽位 {} 仍占用",
                        current, targetSlots, index);
                return;
            }
        }
        patterns.setCapacity(targetSlots);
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

    /** 节点是否已连上网络（用于导入前置判断，不依赖每 20 tick 刷新的活跃状态）. */
    public boolean hasConnectedGrid() {
        IGridNode node = getProxy() == null ? null : getProxy().getNode();
        return node != null && node.getGrid() != null;
    }

    public boolean isNetworkPowered() {
        return networkPowered;
    }

    public void disassemble() {
        endImportSession();
        if (world != null && !world.isRemote) {
            tryInjectPendingOutputs();
            dropStoredContents();
            if (patterns.occupied() == 0) {
                patterns.clear();
                itemHandler.clearPatterns();
                // 拆除不删除存储目录，也不覆盖最后一份快照，保留恢复/审计依据.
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
        // 先掉样板再掉升级卡：清空扩容卡会让容量收缩，之后的样板会掉不全.
        int patternSlots = getPatternSlotCount();
        dropIndexedPatterns(patternSlots);
        for (int slot = 0; slot < itemHandler.getSlots(); slot++) {
            ItemStack stack = itemHandler.getStackInSlot(slot);
            if (dropStack(stack)) {
                itemHandler.setStackInSlot(slot, ItemStack.EMPTY);
            }
        }
        dropQueuedStacks(pendingOutputs);
        dropQueuedStacks(blackHoleBuffer);
    }

    /** 按槽位重建并掉落索引里的样板；掉落成功的槽位才从索引移除. */
    private void dropIndexedPatterns(int slots) {
        if (world == null || world.isRemote) {
            return;
        }
        boolean changed = false;
        for (int index = 0; index < slots; index++) {
            ItemStack stack = getPatternSlotStack(index);
            if (stack.isEmpty()) {
                continue;
            }
            if (dropStack(stack)) {
                itemHandler.clearLegacyPattern(UPGRADE_SLOTS + index);
                if (patterns.recordAt(index) != null) {
                    removePatternRecord(index);
                }
                changed = true;
            }
        }
        // 容量之外残留的迁移槽同样要掉落，不能随 clearPatterns 静默清除.
        for (Map.Entry<Integer, ItemStack> entry : itemHandler.snapshotLegacyPatterns().entrySet()) {
            if (dropStack(entry.getValue())) {
                itemHandler.clearLegacyPattern(entry.getKey());
                changed = true;
            }
        }
        if (changed) {
            patternsDirty = true;
            clientSyncDirty = true;
            markDirty();
        }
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
        // ae2fc 流体替换合成样板:索引重建后 details 是 CompactPatternDetails,
        // 必须用 record.isFluid() 识别，不能只看原始类名.
        if (isFluidPattern(patternDetails)) {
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

        // 一键导入会话：本 tick 继续写入；结束当 tick 再放行下面的合并刷新
        tickImportSession();
        boolean importInProgress = importSessionSource != null;

        // 槽位变化的客户端同步合并：同一 tick 内的批量写入只通知一次
        // 导入会话期间暂缓，结束时统一刷新一次
        if (clientSyncDirty && !importInProgress) {
            clientSyncDirty = false;
            world.notifyBlockUpdate(pos, world.getBlockState(pos), world.getBlockState(pos), 2);
        }

        // 样板变化时触发 AE 网络重新扫描,1 tick 延迟合并同一 tick 内的连续变化。
        // activeMeInterfacePos 可能粘滞或指向尚未加载的接口,每 20 tick 校验一次。
        if (formed && !importInProgress
                && (activeMeInterfacePos == null || patternsDirty
                        || world.getTotalWorldTime() % 20L == 0L)) {
            resolveActiveMeInterface();
        }
        if (patternsDirty && !importInProgress && activeMeInterfacePos != null) {
            patternsDirty = false;
            patternRefreshTicks = 1;
        }
        if (!importInProgress && patternRefreshTicks > 0) {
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
        return Ae2fcFluidPatternHelper.isNecessaryFluidPattern(details);
    }

    /**
     * ae2fc 流体类样板只有在真正使用流体替换时才保留原 details；
     * 其余包成普通可合成视图，避免 isCraftable() 恒 false 导致计划里被当成处理样板.
     */
    private static ICraftingPatternDetails normalizePatternDetails(ICraftingPatternDetails details) {
        if (Ae2fcFluidPatternHelper.isFluidCraftPattern(details)
                && !Ae2fcFluidPatternHelper.isNecessaryFluidPattern(details)) {
            return new CraftablePatternView(details);
        }
        return details;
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
            // 不缓存 null：首次执行时库存可能尚未取到输入，缓存后该样板会永久失败。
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
                } else {
                    // 同物品但 NBT 变化：必须按转换物处理，返还 remainder 本身，
                    // 不能回注输入快照，否则会复制原物品并吞掉转换产物。
                    info.transformSlots.set(i);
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
    public int pendingOutputsSize() {
        return pendingOutputs.size();
    }

    public void truncatePendingOutputs(int size) {
        while (pendingOutputs.size() > size) {
            pendingOutputs.remove(pendingOutputs.size() - 1);
        }
        markDirty();
    }

    public boolean canAcceptRealBatch(int stackCount) {
        return stackCount >= 0 && pendingOutputs.size() + stackCount <= MAX_PENDING_OUTPUTS;
    }

    /**
     * 测试接缝：直接写入样板索引，跳过样板 NBT 解码（样板库文件不参与单元测试）.
     */
    public boolean addPatternRecordForTest(int index, ItemStack stack, ICraftingPatternDetails details) {
        if (stack.isEmpty() || details == null) {
            return false;
        }
        int capacity = getPatternSlotCount();
        if (index < 0 || index >= capacity) {
            return false;
        }
        if (patterns.capacity() < capacity) {
            patterns.setCapacity(capacity);
        }
        boolean virtual = isVirtualRecipe(details);
        boolean fluid = Ae2fcFluidPatternHelper.isNecessaryFluidPattern(details);
        details = normalizePatternDetails(details);
        if (!patterns.add(index, AssemblyPatternRecord.create(stack, details, virtual, fluid))) {
            return false;
        }
        patternsDirty = true;
        markDirty();
        return true;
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
        endImportSession();
        savePatternStorage();
        super.onChunkUnload();
    }

    @Override
    protected void onProxyInvalidate() {
        endImportSession();
    }

    /**
     * 校验/恢复当前 ME 接口坐标；粘滞坐标或接口尚未加载时清空并重扫。
     */
    private void resolveActiveMeInterface() {
        if (world == null || world.isRemote) {
            return;
        }
        if (activeMeInterfacePos != null) {
            if (!world.isBlockLoaded(activeMeInterfacePos)) {
                // 接口所在区块尚未加载：保留坐标，等加载后再校验。
                return;
            }
            TileEntity current = world.getTileEntity(activeMeInterfacePos);
            if (current instanceof TileAssemblyMeInterface
                    && pos.equals(((TileAssemblyMeInterface) current).getControllerPos())) {
                return;
            }
            activeMeInterfacePos = null;
            patternsDirty = true;
            markDirty();
        }
        if (!formed) {
            return;
        }
        EnumFacing controllerFacing = TileBlockStates.facing(world.getBlockState(pos));
        BlockPos origin = AssemblyStructure.getOriginFromController(pos, controllerFacing);
        for (BlockPos rel : AssemblyStructure.PART1_SET) {
            BlockPos mePos = origin.add(rel);
            TileEntity te = world.getTileEntity(mePos);
            if (te instanceof TileAssemblyMeInterface) {
                TileAssemblyMeInterface me = (TileAssemblyMeInterface) te;
                if (me.getControllerPos() != null && me.getControllerPos().equals(pos)) {
                    activeMeInterfacePos = mePos;
                    patternsDirty = true;
                    patternRefreshTicks = 1;
                    markDirty();
                    break;
                }
            }
        }
    }

    @Override
    public void provideCrafting(ICraftingProviderHelper craftingTracker) {
        if (world == null || world.isRemote) return;

        resolveActiveMeInterface();

        // 使用 TileAssemblyMeInterface 作为 medium 注册样板,
        // 这样 CraftingGridCache.getMediums() 返回的是 TileAssemblyMeInterface 而不是 TileAssemblyController
        ICraftingMedium medium = this;
        if (activeMeInterfacePos != null) {
            TileEntity te = world.getTileEntity(activeMeInterfacePos);
            if (te instanceof TileAssemblyMeInterface) {
                medium = (TileAssemblyMeInterface) te;
            }
        }

        ensurePatternStorage();
        ICraftingMedium providedMedium = medium;
        patterns.forEachUnique(record -> {
            CompactPatternDetails pattern = record.details();
            if (!pattern.isCraftable() && !record.isFluid()) {
                return;
            }
            craftingTracker.addCraftingOption(providedMedium, pattern);
            patternVirtualCache.put(pattern, record.isVirtual());
        });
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
        invalidatePatternCaches();
        endImportSession();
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
        syncedDuplicateOutputs = compound.getInteger("syncedDuplicateOutputs");
        syncedSubstitutePatterns = compound.getInteger("syncedSubstitutePatterns");
        syncedUnlockedRows = compound.getInteger("syncedUnlockedRows");
        syncedPatternCapacity = compound.getInteger("syncedPatternCapacity");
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
            syncedPatternCapacity = getPatternSlotCount();
            if (syncedCountRevision != patterns.revision()) {
                computePatternQualityStats();
                syncedCountRevision = patterns.revision();
            }
            syncedUniqueCount = cachedUniqueCount;
            syncedDuplicateOutputs = cachedDuplicateOutputs;
            syncedSubstitutePatterns = cachedSubstitutePatterns;
            syncedUnlockedRows = getUnlockedPatternRows();
        }
        compound.setInteger("syncedPatternCount", syncedPatternCount);
        compound.setInteger("syncedPatternCapacity", syncedPatternCapacity);
        compound.setInteger("syncedUniqueCount", syncedUniqueCount);
        compound.setInteger("syncedDuplicateOutputs", syncedDuplicateOutputs);
        compound.setInteger("syncedSubstitutePatterns", syncedSubstitutePatterns);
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
        // 更新包只带 6 个升级槽；样板正文与迁移期 legacy 槽不进客户端同步.
        tag.setTag("items", itemHandler.serializeUpgradesOnly());
        return tag;
    }

    /** 升级 6 槽；样板区是索引，不在此 handler 内物化，也不随 getSlots() 暴露。 */
    public class PatternItemHandler implements IItemHandlerModifiable {

        private final ItemStackHandler upgrades;
        private final Map<Integer, ItemStack> legacy = new HashMap<>();
        private int legacyRevision;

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

        public void clearLegacyPatterns() {
            legacy.clear();
            legacyRevision++;
        }

        public void clearPatterns() {
            clearLegacyPatterns();
        }

        public void clearLegacyPattern(int slot) {
            if (legacy.remove(slot) != null) {
                legacyRevision++;
            }
        }

        public int legacyRevision() {
            return legacyRevision;
        }

        public Map<Integer, ItemStack> snapshotLegacyPatterns() {
            Map<Integer, ItemStack> result = new HashMap<>();
            for (Map.Entry<Integer, ItemStack> entry : legacy.entrySet()) {
                if (!entry.getValue().isEmpty()) {
                    result.put(entry.getKey(), entry.getValue().copy());
                }
            }
            return result;
        }

        /** 迁移期未导出到索引的旧槽内容（绝对槽位：UPGRADE_SLOTS + index）。 */
        @Nonnull
        public ItemStack legacyPattern(int absoluteSlot) {
            ItemStack stack = legacy.get(absoluteSlot);
            return stack == null ? ItemStack.EMPTY : stack;
        }

        /** 是否还有未迁移成功的旧槽样板. */
        public boolean hasLegacyPatterns() {
            return !legacy.isEmpty();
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
            return UPGRADE_SLOTS;
        }

        @Override
        @Nonnull
        public ItemStack getStackInSlot(int slot) {
            if (slot < 0 || slot >= UPGRADE_SLOTS) {
                return ItemStack.EMPTY;
            }
            return upgrades.getStackInSlot(slot);
        }

        @Override
        public void setStackInSlot(int slot, @Nonnull ItemStack stack) {
            if (slot < 0 || slot >= UPGRADE_SLOTS) {
                return;
            }
            if (!stack.isEmpty() && !isUpgradeValid(slot, stack)) {
                return;
            }
            if (slot == ItemUpgradeCard.META_CAPACITY) {
                int next = stack.isEmpty() ? 0 : stack.getCount();
                int current = upgrades.getStackInSlot(slot).getCount();
                if (next < current && !canReduceCapacity(next)) {
                    return;
                }
            }
            upgrades.setStackInSlot(slot, stack);
        }

        @Override
        @Nonnull
        public ItemStack insertItem(int slot, @Nonnull ItemStack stack, boolean simulate) {
            if (slot < 0 || slot >= UPGRADE_SLOTS || stack.isEmpty()) {
                return stack;
            }
            return upgrades.insertItem(slot, stack, simulate);
        }

        @Override
        @Nonnull
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            if (slot < 0 || slot >= UPGRADE_SLOTS || amount <= 0) {
                return ItemStack.EMPTY;
            }
            if (slot == ItemUpgradeCard.META_CAPACITY) {
                ItemStack current = upgrades.getStackInSlot(slot);
                if (!current.isEmpty()) {
                    int remaining = current.getCount() - Math.min(amount, current.getCount());
                    if (!canReduceCapacity(remaining)) {
                        return ItemStack.EMPTY;
                    }
                }
            }
            return upgrades.extractItem(slot, amount, simulate);
        }

        @Override
        public int getSlotLimit(int slot) {
            if (slot < 0 || slot >= UPGRADE_SLOTS) {
                return 0;
            }
            return upgradeSlotLimit(slot);
        }

        @Override
        public boolean isItemValid(int slot, @Nonnull ItemStack stack) {
            return slot >= 0 && slot < UPGRADE_SLOTS && isUpgradeValid(slot, stack);
        }

        public NBTTagCompound serializeUpgradesOnly() {
            NBTTagCompound root = new NBTTagCompound();
            NBTTagList list = new NBTTagList();
            for (int i = 0; i < UPGRADE_SLOTS; i++) {
                ItemStack stack = upgrades.getStackInSlot(i);
                if (stack.isEmpty()) {
                    continue;
                }
                NBTTagCompound tag = stack.writeToNBT(new NBTTagCompound());
                tag.setInteger("Count", stack.getCount());
                tag.setByte("Slot", (byte) i);
                list.appendTag(tag);
            }
            root.setTag("Items", list);
            root.setInteger("Size", UPGRADE_SLOTS);
            return root;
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
            legacyRevision++;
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
                    legacyRevision++;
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
        syncedDuplicateOutputs = compound.getInteger("syncedDuplicateOutputs");
        syncedSubstitutePatterns = compound.getInteger("syncedSubstitutePatterns");
        syncedUnlockedRows = compound.getInteger("syncedUnlockedRows");
        syncedPatternCapacity = compound.getInteger("syncedPatternCapacity");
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

package com.github.aeddddd.ae2enhanced.verification.scenario;

import appeng.api.AEApi;
import appeng.api.config.AccessRestriction;
import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.IMEMonitorHandlerReceiver;
import appeng.api.storage.IStorageChannel;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeProjection;
import com.github.aeddddd.ae2enhanced.storage.ItemDescriptor;
import com.github.aeddddd.ae2enhanced.storage.TerminalQueryService;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.WorldServer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * T5 core.terminal-gui 服务端查询基准：对大型合成库存驱动
 * {@link TerminalQueryService#query(TerminalQueryService.Query)} 的分页排序、名称搜索和
 * 视图过滤三条路径。
 *
 * <p>每个样本先 {@link TerminalQueryService#markDirty()} 再查询，因此测量的是一次“存储变化后
 * 重建快照 + 排序/搜索/过滤 + 分页复制”的完整服务端调用；这与终端在网络内容变化后收到分页
 * 请求时的真实路径一致。库存由固定 vanilla 物品名 × 固定 NBT 变体构成，数量混用普通值和
 * {@link HugeCount} 的网络聚合封顶值（{@link HugeCount#AE2_VIEW_CAP}），后者求和会越过
 * {@link Long#MAX_VALUE}，因此完整性校验覆盖 BigInteger 升级路径。数据不依赖
 * {@code research/} 快照、随机数或世界内容。</p>
 *
 * <p><b>不测量</b>客户端渲染、widget 布局、滚动帧率和输入处理；这些属于 T3/T4。本类也不启动
 * 客户端，只使用专用服已加载的 AE2 storage API。</p>
 */
public final class TerminalPerfVerifier extends AbstractPerfVerifier {
    public static final String VERIFIER_ID = "terminal-perf";

    private static final Logger LOGGER = LogManager.getLogger("ae2enhancedperf");

    private static final String TAG_KEY = "ae2ePerfEntry";
    private static final String SEARCH_TERM = "diamond";
    private static final int NBT_VARIANTS = 64;
    private static final int DAMAGE_VARIANTS = 16;
    private static final int HUGE_EVERY = 512;
    private static final int FILTER_EVERY = 8;
    private static final int PAGE_LIMIT = 1_000_000;
    private static final String[] ITEM_NAMES = {
            "minecraft:diamond", "minecraft:emerald", "minecraft:gold_ingot", "minecraft:iron_ingot",
            "minecraft:coal", "minecraft:redstone", "minecraft:glowstone_dust", "minecraft:quartz",
            "minecraft:dye", "minecraft:nether_star", "minecraft:ender_pearl", "minecraft:blaze_rod",
            "minecraft:ghast_tear", "minecraft:slime_ball", "minecraft:sugar", "minecraft:paper",
            "minecraft:book", "minecraft:arrow", "minecraft:apple", "minecraft:bread",
            "minecraft:cooked_beef", "minecraft:wheat", "minecraft:carrot", "minecraft:potato",
            "minecraft:stick", "minecraft:string", "minecraft:feather", "minecraft:leather",
            "minecraft:clay_ball", "minecraft:brick", "minecraft:flint", "minecraft:gunpowder"
    };

    private final Set<ItemDescriptor> filterDescriptors = new HashSet<>();
    private final List<Map<String, Object>> perfAssertions = new ArrayList<>();

    private TerminalQueryService service;
    private TerminalQueryService.Query pageQuery;
    private TerminalQueryService.Query searchQuery;
    private TerminalQueryService.Query filterQuery;
    private int expectedEntries;
    private int expectedSearchHits;
    private int expectedFilterEntries;
    private int expectedHugeEntries;
    private HugeCount expectedTotal = HugeCount.ZERO;

    private long[] queryNanos = new long[0];
    private long[] searchNanos = new long[0];
    private long[] filterNanos = new long[0];
    private int queryCount;
    private int searchCount;
    private int filterCount;

    public TerminalPerfVerifier(String mode, WorldServer world, Path workspace) {
        super(VERIFIER_ID, "core.terminal-gui", world, workspace, mode);
    }

    @Override
    protected void onStart() {
        buildWorkload();
        int measured = samples * iterations;
        queryNanos = new long[measured];
        searchNanos = new long[measured];
        filterNanos = new long[measured];
    }

    @Override
    protected String logTag() {
        return "TERMINAL_PERF";
    }

    @Override
    protected String resultPrefix() {
        return "terminal";
    }

    @Override
    protected void warmupOnce() {
        execute(pageQuery, expectedEntries);
        execute(searchQuery, expectedSearchHits);
        execute(filterQuery, expectedFilterEntries);
        checkDeadline();
    }

    @Override
    protected void warmupFinished() {
        LOGGER.info("TERMINAL_PERF_WARMUP warmup={} entries={} hugeEntries={} total={}",
                warmup, expectedEntries, expectedHugeEntries, expectedTotal);
    }

    @Override
    protected void measureSample(int index) {
        for (int i = 0; i < iterations; i++) {
            checkDeadline();
            queryNanos[queryCount++] = execute(pageQuery, expectedEntries);
        }
        for (int i = 0; i < iterations; i++) {
            checkDeadline();
            searchNanos[searchCount++] = execute(searchQuery, expectedSearchHits);
        }
        for (int i = 0; i < iterations; i++) {
            checkDeadline();
            filterNanos[filterCount++] = execute(filterQuery, expectedFilterEntries);
        }
    }

    @Override
    protected void finishMeasurements() {
        double queryP50 = percentileUs(queryNanos, queryCount, 0.50);
        double queryP95 = percentileUs(queryNanos, queryCount, 0.95);
        double queryP99 = percentileUs(queryNanos, queryCount, 0.99);
        double queryMax = percentileUs(queryNanos, queryCount, 1.0);
        double searchP50 = percentileUs(searchNanos, searchCount, 0.50);
        double searchP95 = percentileUs(searchNanos, searchCount, 0.95);
        double searchP99 = percentileUs(searchNanos, searchCount, 0.99);
        double searchMax = percentileUs(searchNanos, searchCount, 1.0);
        double filterP50 = percentileUs(filterNanos, filterCount, 0.50);
        double filterP95 = percentileUs(filterNanos, filterCount, 0.95);
        double filterP99 = percentileUs(filterNanos, filterCount, 0.99);
        double filterMax = percentileUs(filterNanos, filterCount, 1.0);

        addBudgetedAssertion(perfAssertions, "perf.terminal.query.p95Us", queryP95);
        addBudgetedAssertion(perfAssertions, "perf.terminal.search.p95Us", searchP95);
        addBudgetedAssertion(perfAssertions, "perf.terminal.filter.p95Us", filterP95);
        addRecordedAssertion(perfAssertions, "perf.terminal.query.p99Us", queryP99);
        addRecordedAssertion(perfAssertions, "perf.terminal.search.p99Us", searchP99);
        addRecordedAssertion(perfAssertions, "perf.terminal.filter.p99Us", filterP99);
        addAllocAssertion(perfAssertions);
        addIntegrityAssertion(perfAssertions);

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("p50Ms", queryP50 / 1000.0);
        metrics.put("p95Ms", queryP95 / 1000.0);
        metrics.put("p99Ms", queryP99 / 1000.0);
        metrics.put("maxMs", queryMax / 1000.0);
        metrics.put("allocBytes", allocBytes);
        metrics.put("query.p50Us", queryP50);
        metrics.put("query.p95Us", queryP95);
        metrics.put("query.p99Us", queryP99);
        metrics.put("query.maxUs", queryMax);
        metrics.put("query.count", queryCount);
        metrics.put("search.p50Us", searchP50);
        metrics.put("search.p95Us", searchP95);
        metrics.put("search.p99Us", searchP99);
        metrics.put("search.maxUs", searchMax);
        metrics.put("search.count", searchCount);
        metrics.put("filter.p50Us", filterP50);
        metrics.put("filter.p95Us", filterP95);
        metrics.put("filter.p99Us", filterP99);
        metrics.put("filter.maxUs", filterMax);
        metrics.put("filter.count", filterCount);
        metrics.put("entries", expectedEntries);
        metrics.put("itemTypes", ITEM_NAMES.length);
        metrics.put("nbtVariants", NBT_VARIANTS);
        metrics.put("hugeEntries", expectedHugeEntries);
        metrics.put("searchHits", expectedSearchHits);
        metrics.put("filterEntries", expectedFilterEntries);
        metrics.put("totalCount", expectedTotal.toString());
        metrics.put("throughputPerSec", throughput(queryNanos, queryCount));

        Map<String, Object> operations = new LinkedHashMap<>();
        operations.put("query", operation(queryP50, queryP95, queryP99, queryMax, queryCount));
        operations.put("search", operation(searchP50, searchP95, searchP99, searchMax, searchCount));
        operations.put("filter", operation(filterP50, filterP95, filterP99, filterMax, filterCount));

        Map<String, Object> budget = new LinkedHashMap<>();
        if (budgetP95Us > 0.0) {
            budget.put("p95Ms", budgetP95Us / 1000.0);
        }

        Map<String, Object> perf = basePerf();
        perf.put("metrics", metrics);
        perf.put("operations", operations);
        perf.put("budget", budget);
        perf.put("assertions", perfAssertions);
        publishPerf(perf);

        LOGGER.info("TERMINAL_PERF_DONE queryP95Us={} searchP95Us={} filterP95Us={} allocBytes={} passed={}",
                queryP95, searchP95, filterP95, allocBytes, isPassed());
    }

    private void buildWorkload() {
        IItemStorageChannel channel = AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
        IItemList<IAEItemStack> aggregate = channel.createList();
        int index = 0;
        for (String name : ITEM_NAMES) {
            Item item = Item.REGISTRY.getObject(new ResourceLocation(name));
            if (item == null) {
                throw new IllegalStateException("terminal-perf item is not registered: " + name);
            }
            for (int variant = 0; variant < NBT_VARIANTS; variant++) {
                ItemStack definition = new ItemStack(item, 1, variant % DAMAGE_VARIANTS);
                NBTTagCompound tag = new NBTTagCompound();
                tag.setInteger(TAG_KEY, index);
                definition.setTagCompound(tag);
                IAEItemStack stack = channel.createStack(definition);
                if (stack == null) {
                    throw new IllegalStateException("storage channel refused synthetic stack " + name + "#" + variant);
                }
                HugeCount count;
                if (index % HUGE_EVERY == 0) {
                    // 终端从网络聚合视图读到的就是封顶后的 long；多个 Huge 条目求和会超过
                    // Long.MAX_VALUE，正好覆盖 HugeCount 的 BigInteger 升级路径。
                    count = HugeCount.of(HugeCount.AE2_VIEW_CAP - (index % 7));
                    stack.setStackSize(HugeProjection.toLong(count, HugeProjection.Mode.AGGREGATE_VIEW));
                    expectedHugeEntries++;
                } else {
                    count = HugeCount.of(1L + (index * 7919L) % 4096L);
                    stack.setStackSize(HugeProjection.toLong(count, HugeProjection.Mode.SINGLE_OPERATION));
                }
                aggregate.add(stack);
                expectedTotal = expectedTotal.add(count);
                if (index % FILTER_EVERY == 0) {
                    filterDescriptors.add(new ItemDescriptor(stack.getDefinition()));
                }
                String displayName = stack.getDefinition().getDisplayName().toLowerCase(Locale.ROOT);
                if (displayName.contains(SEARCH_TERM)) {
                    expectedSearchHits++;
                }
                index++;
            }
        }
        expectedEntries = index;
        expectedFilterEntries = filterDescriptors.size();
        service = new TerminalQueryService(new FixedItemMonitor(aggregate, channel));
        pageQuery = new TerminalQueryService.Query("", (byte) 0, (byte) 0, (byte) 0, (byte) 0,
                0, PAGE_LIMIT, null, null);
        searchQuery = new TerminalQueryService.Query(SEARCH_TERM, (byte) 0, (byte) 0, (byte) 0,
                (byte) 0, 0, PAGE_LIMIT, null, null);
        filterQuery = new TerminalQueryService.Query("", (byte) 0, (byte) 0, (byte) 0, (byte) 0,
                0, PAGE_LIMIT, null, filterDescriptors);
        LOGGER.info("TERMINAL_PERF_WORKLOAD entries={} searchHits={} filterEntries={} hugeEntries={}",
                expectedEntries, expectedSearchHits, expectedFilterEntries, expectedHugeEntries);
    }

    private long execute(TerminalQueryService.Query query, int expectedTotalCount) {
        service.markDirty();
        long start = System.nanoTime();
        TerminalQueryService.PageResult result = service.query(query);
        long elapsed = System.nanoTime() - start;
        if (result.totalCount != expectedTotalCount) {
            throw new IllegalStateException("terminal query totalCount=" + result.totalCount
                    + ", expected " + expectedTotalCount);
        }
        return elapsed;
    }

    private void addIntegrityAssertion(List<Map<String, Object>> assertionsOut) {
        service.markDirty();
        TerminalQueryService.PageResult full = service.query(pageQuery);
        HugeCount sum = HugeCount.ZERO;
        Set<ItemDescriptor> keys = new HashSet<>();
        for (IAEItemStack stack : full.items) {
            keys.add(new ItemDescriptor(stack.getDefinition()));
            sum = sum.add(HugeProjection.fromStack(stack));
        }
        boolean ok = full.totalCount == expectedEntries
                && full.items.size() == expectedEntries
                && keys.size() == expectedEntries
                && sum.equals(expectedTotal);
        String expectedText = "entries=" + expectedEntries + ", uniqueKeys=" + expectedEntries
                + ", total=" + expectedTotal;
        String actualText = "totalCount=" + full.totalCount + ", page=" + full.items.size()
                + ", uniqueKeys=" + keys.size() + ", total=" + sum;
        String message = ok
                ? "perf.terminal.integrity: query result matches synthetic inventory"
                : "perf.terminal.integrity: query result diverged from synthetic inventory";
        assertions.add(ok
                ? AssertionResult.pass(OP, message, expectedText, actualText)
                : AssertionResult.fail(OP, message, expectedText, actualText));
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", "perf.terminal.integrity");
        entry.put("status", ok ? ScenarioStatus.PASS.name() : ScenarioStatus.FAIL.name());
        entry.put("value", actualText);
        entry.put("expected", expectedText);
        assertionsOut.add(entry);
    }

    /** 只提供 {@code getStorageList()} 的固定库存视图；不启动网络、不注入真实存储。 */
    private static final class FixedItemMonitor implements IMEMonitor<IAEItemStack> {
        private final IItemList<IAEItemStack> list;
        private final IStorageChannel<IAEItemStack> channel;

        private FixedItemMonitor(IItemList<IAEItemStack> list, IStorageChannel<IAEItemStack> channel) {
            this.list = list;
            this.channel = channel;
        }

        @Override
        public IAEItemStack injectItems(IAEItemStack input, Actionable type, IActionSource src) {
            return input;
        }

        @Override
        public IAEItemStack extractItems(IAEItemStack request, Actionable type, IActionSource src) {
            return null;
        }

        @Override
        public IItemList<IAEItemStack> getAvailableItems(IItemList<IAEItemStack> out) {
            for (IAEItemStack stack : list) {
                out.add(stack.copy());
            }
            return out;
        }

        @Override
        public IItemList<IAEItemStack> getStorageList() {
            return list;
        }

        @Override
        public IStorageChannel<IAEItemStack> getChannel() {
            return channel;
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
            return false;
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
        public boolean validForPass(int pass) {
            return false;
        }

        @Override
        public void addListener(IMEMonitorHandlerReceiver<IAEItemStack> listener, Object verificationToken) {
        }

        @Override
        public void removeListener(IMEMonitorHandlerReceiver<IAEItemStack> listener) {
        }
    }
}

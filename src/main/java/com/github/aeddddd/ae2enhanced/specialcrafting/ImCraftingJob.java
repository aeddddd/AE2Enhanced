package com.github.aeddddd.ae2enhanced.specialcrafting;

import appeng.api.AEApi;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingCallback;
import appeng.api.networking.crafting.ICraftingGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.crafting.CraftingJob;
import appeng.crafting.CraftingTreeNode;
import appeng.crafting.MECraftingInventory;
import appeng.hooks.TickHandler;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.craftingapi.CraftingJobBudgetAccess;
import com.github.aeddddd.ae2enhanced.im.*;
import com.github.aeddddd.ae2enhanced.observation.Observations;
import com.github.aeddddd.ae2enhanced.storage.*;
import net.minecraft.world.World;

import javax.annotation.Nullable;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** IM 计划 Job；原生树只承载已验证结果，不是备用求解器。 */
public class ImCraftingJob extends CraftingJob
        implements CraftingJobBudgetAccess {
    private static final Object MATERIALIZATION_REJECT_LOCK = new Object();
    private static long lastMaterializationRejectMs;
    private static int suppressedMaterializationRejects;
    protected final World world;
    private final IGrid grid;
    protected boolean hasCycleBoundary;
    @Nullable
    private RequestConfigSnapshot requestConfig;
    private int unresolvedUnits;
    @Nullable
    private ResolvedPlan resolvedPlan;
    private final HugeCount requested;
    @Nullable
    private IntegerPlanMaterializer.Report materializationReport;
    @Nullable
    private IntegerPlan integerPlan;
    private long nativeCalcDeadlineNanos;
    private boolean nativeCalcAborted;
    private final long createdAt = System.nanoTime();
    private long jobFinishedAt;
    @Nullable
    private String unresolvedReason;

    public ImCraftingJob(World world, IGrid grid, IActionSource source, IAEItemStack what,
            ICraftingCallback callback) {
        super(world, grid, source, what, callback);
        this.requested = HugeProjection.fromStack(what);
        this.world = world;
        this.grid = grid;
    }

    public HugeCount requested() {
        return this.requested;
    }

    /** 原生 dive 仍负责登记任务，但其 int 节点计数不能作为容量判断依据。 */
    @Override
    public long getByteTotal() {
        return this.resolvedPlan == null ? super.getByteTotal()
                : HugeProjection.toLong(this.resolvedPlan.byteTotal(), HugeProjection.Mode.SINGLE_OPERATION);
    }

    private static BigInteger exactAmount(IAEItemStack stack) {
        return HugeProjection.fromStack(stack).toBigInteger();
    }

    private Map<IAEItemStack, BigInteger> requestStock(MECraftingInventory original, Set<IAEItemStack> keys, SearchBudget budget)
            throws InterruptedException {
        budget.check();
        // CraftingJob 构造时已经复制了网格库存。这里仅读取，物化使用独立的 availableCheck。
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        int visited = 0;
        for (IAEItemStack stack : original.getItemList()) {
            if ((visited++ & 255) == 0) {
                budget.check();
            }
            if (!keys.contains(stack)) continue;
            BigInteger amount = exactAmount(stack);
            if (amount.signum() > 0) {
                stock.merge(RecursiveCraftingHelper.canon(stack), amount, BigInteger::add);
            }
        }
        HugeStockViews.Snapshot exact = HugeStockViews.capture(this.grid, budget::check);
        if (!exact.stock.isEmpty()) {
            IItemStorageChannel channel = AEApi.instance().storage()
                    .getStorageChannel(IItemStorageChannel.class);
            for (HugeStack stack : exact.stock.stacks()) {
                if ((visited++ & 255) == 0) {
                    budget.check();
                }
                IAEItemStack template = channel.createStack(stack.key().toItemStack());
                if (template != null && keys.contains(template)) {
                    IAEItemStack key = RecursiveCraftingHelper.canon(template);
                    HugeCount aggregate = HugeCount.of(stock.getOrDefault(key, BigInteger.ZERO));
                    stock.put(key, exact.networkAmount(stack.key(), aggregate).toBigInteger());
                }
            }
        }
        return stock;
    }

    @Nullable
    IntegerPlan displayPlan() {
        return this.integerPlan;
    }

    public int unresolvedUnits() {
        return this.unresolvedUnits;
    }

    @Nullable
    public ResolvedPlan resolvedPlan() {
        return this.resolvedPlan;
    }

    @Nullable
    public IntegerPlanMaterializer.Report materializationReport() {
        return this.materializationReport;
    }

    @Nullable
    public IntegerPlan integerPlanForTest() {
        return this.integerPlan;
    }

    @Nullable
    public String unresolvedReasonForTest() {
        return this.unresolvedReason;
    }

    @Override
    public long ae2enhanced$nativeCalcDeadlineNanos() {
        return this.nativeCalcDeadlineNanos;
    }

    @Override
    public void ae2enhanced$armNativeCalcBudget(long deadlineNanos) {
        this.nativeCalcDeadlineNanos = deadlineNanos;
    }

    @Override
    public void ae2enhanced$markNativeCalcAborted() {
        this.nativeCalcAborted = true;
    }

    @Override
    public boolean ae2enhanced$nativeCalcAborted() {
        return this.nativeCalcAborted;
    }

    @Override
    public void run() {
        long planStart = System.nanoTime();
        RequestConfigSnapshot config = requestConfig();
        if (config.imFuseMs > 0) {
            NativeCalcBudget.arm(this, config.imFuseMs);
        }
        try {
            TickHandler.INSTANCE.registerCraftingSimulation(this.world, this);
            Ae2CraftingReflect.handlePausing(this);
            long ready = System.nanoTime();
            CraftingTreeNode root = computeImPlan(config);
            if (root == null) {
                markUnresolved(this.unresolvedReason, planStart);
                return;
            }
            Ae2CraftingReflect.setTree(this, root);
            Ae2CraftingReflect.nodeDive(root, this);
            revalidateMaterialization(root);
            if (this.hasCycleBoundary && !this.isSimulation() && config.specialCrafting) {
                SpecialPlanMarker.mark(this);
            }
            long displayStart = System.nanoTime();
            SpecialPlanDisplayHook.sendPlanInfo(this);
            this.jobFinishedAt = System.nanoTime();
            if (config.imDebug) {
                AE2Enhanced.LOGGER.info("[IM profile] {} ms: queue={} pause={} computeAndValidate={} display={} total={}",
                        this.getOutput(), (planStart - createdAt) / 1000000L, (ready - planStart) / 1000000L,
                        (displayStart - ready) / 1000000L, (jobFinishedAt - displayStart) / 1000000L,
                        (jobFinishedAt - createdAt) / 1000000L);
            }
            Ae2CraftingReflect.finish(this);
        } catch (SearchBudget.BudgetException e) {
            this.integerPlan = null;
            markUnresolved(e.getMessage(), planStart);
        } catch (InterruptedException e) {
            this.integerPlan = null;
            this.resolvedPlan = null;
            this.materializationReport = null;
            this.hasCycleBoundary = false;
            // 取消不等于缺料模拟。只有原生心跳超时时保留已设置的模拟态。
            boolean timedOut = NativeCalcBudget.warnIfAborted(this, config.imFuseMs);
            this.unresolvedUnits = timedOut ? 1 : 0;
            this.unresolvedReason = timedOut ? "timeout" : "cancelled";
            SpecialLog.info("[IM计划] 计算被取消");
            Ae2CraftingReflect.finish(this);
        } catch (Throwable t) {
            this.integerPlan = null;
            AE2Enhanced.LOGGER.warn("IM 计划异常，标记未解决", t);
            markUnresolved("exception", planStart);
        } finally {
            PlanObservationFactory.onJobComputed(this, System.nanoTime() - planStart);
        }
    }

    final boolean validateSubmission() {
        if (this.isSimulation() || this.materializationReport == null || this.resolvedPlan == null
                || !this.resolvedPlan.materializable() || !this.resolvedPlan.longProjectionAvailable()
                || this.requested.exceedsLong()) {
            return false;
        }
        revalidateMaterialization(getTree());
        return this.materializationReport.committable();
    }

    protected final void revalidateMaterialization(CraftingTreeNode root) {
        if (this.materializationReport == null) {
            return;
        }
        this.materializationReport = this.materializationReport.revalidate(root);
        if (!this.materializationReport.committable()) {
            Ae2CraftingReflect.setSimulate(this, true);
            logMaterializationRejected(this.materializationReport.reasons());
        }
    }

    /** 同一拒绝原因 10 秒内只打一条；计划重算可能每秒触发多次。 */
    private static void logMaterializationRejected(List<String> reasons) {
        int suppressed;
        synchronized (MATERIALIZATION_REJECT_LOCK) {
            long now = System.currentTimeMillis();
            if (now - lastMaterializationRejectMs < 10_000L) {
                suppressedMaterializationRejects++;
                return;
            }
            lastMaterializationRejectMs = now;
            suppressed = suppressedMaterializationRejects;
            suppressedMaterializationRejects = 0;
        }
        if (suppressed > 0) {
            AE2Enhanced.LOGGER.warn("[IM计划] 物化契约拒绝提交: {}（此前 10 秒内另有 {} 次同类拒绝）",
                    reasons, suppressed);
        } else {
            AE2Enhanced.LOGGER.warn("[IM计划] 物化契约拒绝提交: {}", reasons);
        }
    }

    private void markUnresolved(@Nullable String reason, long planStart) {
        this.unresolvedReason = reason == null ? "unknown" : reason;
        SpecialLog.warn("[IM计划] 未解出：目标 {}，原因 {}", this.getOutput(), this.unresolvedReason);
        this.unresolvedUnits = Math.max(1, this.unresolvedUnits);
        this.resolvedPlan = null;
        this.materializationReport = null;
        this.hasCycleBoundary = false;
        // 阻塞样板、物品键和数量只进入诊断日志，避免产生逐单指标。
        int details = this.unresolvedReason.indexOf(" [#");
        String metric = (details < 0 ? this.unresolvedReason : this.unresolvedReason.substring(0, details))
                .replaceAll("[^A-Za-z0-9_.-]", "_");
        if (metric.length() > 80) {
            metric = metric.substring(0, 80);
        }
        Observations.counter("plan.unresolved." + metric).increment();
        Observations.timer("plan.computeMs.imPhase").record(System.nanoTime() - planStart);
        ICraftingGrid cc = Ae2CraftingReflect.getCc(this);
        Ae2CraftingReflect.setTree(this, new CraftingTreeNode(cc, this, this.getOutput().copy(), null, -1, 0));
        Ae2CraftingReflect.setAvailableCheck(this, null);
        Ae2CraftingReflect.setSimulate(this, true);
        SpecialPlanDisplayHook.sendPlanInfo(this);
        Ae2CraftingReflect.finish(this);
    }

    protected final RequestConfigSnapshot requestConfig() {
        if (this.requestConfig == null) {
            this.requestConfig = RequestConfigSnapshot.capture();
        }
        return this.requestConfig;
    }

    @Nullable
    protected CraftingTreeNode computeImPlan(RequestConfigSnapshot config) throws InterruptedException {
        this.unresolvedUnits = 0;
        this.unresolvedReason = null;
        SearchBudget budget = config.newSearchBudget();
        long started = System.nanoTime();
        ICraftingGrid cc = Ae2CraftingReflect.getCc(this);
        NetworkPatternIndex index = NetworkPatternIndex.of(cc);
        if (index == null) {
            this.unresolvedReason = "no_pattern_index";
            return null;
        }
        long indexed = System.nanoTime();
        MECraftingInventory original = Ae2CraftingReflect.getOriginal(this);
        Ae2CraftingReflect.setAvailableCheck(this, new MECraftingInventory(original, false, false, false));
        IAEItemStack output = this.getOutput();
        Map<IAEItemStack, BigInteger> stock = requestStock(original, index.requestKeys(output, budget), budget);
        long stocked = System.nanoTime();
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, output, this.requested.toBigInteger(), stock, budget);
        long solved = System.nanoTime();
        if (config.imDebug) {
            AE2Enhanced.LOGGER.info("[IM profile] {} ms: index={} stock={} planner={} {} status={} nodes={} pivots={}",
                    output, (indexed - started) / 1000000L, (stocked - indexed) / 1000000L,
                    (solved - stocked) / 1000000L, budget.phaseMillis(), plan.status, plan.nodes, plan.pivots);
        }
        this.integerPlan = plan;
        if (plan.status == IntegerPlan.Status.UNRESOLVED
                || (plan.status == IntegerPlan.Status.FEASIBLE || plan.status == IntegerPlan.Status.OPTIMAL)
                        && !plan.materializable()) {
            this.unresolvedReason = plan.reason == null ? "im_incomplete" : plan.reason;
            this.unresolvedUnits = 1;
            return null;
        }
        this.resolvedPlan = ResolvedPlan.of(output, plan, index);
        CraftingTreeNode root = new CraftingTreeNode(cc, this, output.copy(), null, -1, 0);
        this.hasCycleBoundary = this.resolvedPlan.hasCycleBoundary();
        if (!this.requested.exceedsLong() && this.resolvedPlan.longProjectionAvailable()) {
            for (Map.Entry<IAEItemStack, Long> entry : this.resolvedPlan.initialExtractionsView().entrySet()) {
                IAEItemStack used = entry.getKey().copy();
                used.setStackSize(entry.getValue());
                Ae2CraftingReflect.getNodeUsed(root).add(used);
            }
            this.materializationReport = IntegerPlanMaterializer.attach(cc, this, root, this.resolvedPlan);
            if (!this.materializationReport.committable()) {
                Ae2CraftingReflect.setSimulate(this, true);
            }
        } else {
            /*
             * 原生 CraftingTreeNode/CraftingTreeProcess 的计数仍是 long，超 long 计划不能物化到原生树。
             * 计划本身保留（仅用于展示），但 Job 明确标记为模拟，
             * 不允许原生 CPU 把它当成可提交结果。
             */
            Ae2CraftingReflect.setSimulate(this, true);
        }
        if (config.imDebug) {
            AE2Enhanced.LOGGER.info("[IM profile] {} ms: materialize={}", output, (System.nanoTime() - solved) / 1000000L);
        }
        SpecialLog.info("[IM计划] 状态 {}, 执行 {}, 缺料 {}, 节点 {}, 主元 {}, 耗时 {}ms", plan.status,
                plan.executions.size(), plan.missing.size(), plan.nodes, plan.pivots, plan.wallMs);
        return root;
    }

    public long displayShortage(IAEItemStack key, long nativeShortage) {
        IntegerPlan view = displayPlan();
        if (view == null || key.getStackSize() != Long.MAX_VALUE) {
            return nativeShortage;
        }
        BigInteger total = view.simulatedExtractions.getOrDefault(key, BigInteger.ZERO)
                .add(view.missing.getOrDefault(key, BigInteger.ZERO));
        if (total.bitLength() <= 63) {
            return nativeShortage;
        }
        // 原生提取达到 long 上限时无法判断剩余库存，按原始精确快照投影缺口。
        if (nativeShortage == 0) {
            return HugeCount.of(view.missing.getOrDefault(key, BigInteger.ZERO)).toLongSaturated();
        }
        return HugeCount.of(total.subtract(BigInteger.valueOf(Long.MAX_VALUE - nativeShortage))).toLongSaturated();
    }

    @Override
    public void populatePlan(IItemList<IAEItemStack> plan) {
        long started = System.nanoTime();
        IntegerPlan view = displayPlan();
        if (view == null) {
            return;
        }
        // AE2 按总需求模拟提取；库存与缺料先精确合并，再投影到原生 long 列表。
        Map<IAEItemStack, BigInteger> required = new LinkedHashMap<>(view.simulatedExtractions);
        view.missing.forEach((key, amount) -> required.merge(key, amount, BigInteger::add));
        required.forEach((key, amount) -> {
            IAEItemStack stack = RecursiveCraftingHelper.canon(key);
            stack.setStackSize(HugeCount.of(amount).toLongSaturated());
            plan.add(stack);
        });
        Map<IAEItemStack, BigInteger> produced = new LinkedHashMap<>(view.simulatedEmissions);
        for (IntegerPlan.Execution execution : view.executions) {
            for (IAEItemStack output : execution.pattern.getOutputs()) {
                if (output != null && output.getStackSize() > 0) {
                    produced.merge(output, execution.count.multiply(BigInteger.valueOf(output.getStackSize())),
                            BigInteger::add);
                }
            }
        }
        produced.forEach((key, amount) -> {
            IAEItemStack stack = RecursiveCraftingHelper.canon(key);
            stack.setCountRequestable(HugeCount.of(amount).toLongSaturated());
            plan.addRequestable(stack);
        });
        if (requestConfig().imDebug) {
            AE2Enhanced.LOGGER.info("[IM profile] {} ms: waitForContainer={} populate={} inputs={} outputs={}",
                    this.getOutput(), jobFinishedAt == 0L ? -1L : (started - jobFinishedAt) / 1000000L,
                    (System.nanoTime() - started) / 1000000L, required.size(), produced.size());
        }
    }
}

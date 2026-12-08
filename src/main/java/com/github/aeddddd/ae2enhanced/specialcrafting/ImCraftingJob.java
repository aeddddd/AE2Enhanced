package com.github.aeddddd.ae2enhanced.specialcrafting;

import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.im.NetworkPatternIndex;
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
import appeng.crafting.CraftingTreeProcess;
import appeng.crafting.MECraftingInventory;
import appeng.hooks.TickHandler;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.craftingapi.CraftingJobBudgetAccess;
import com.github.aeddddd.ae2enhanced.observation.Observations;
import com.github.aeddddd.ae2enhanced.im.IntegerCraftingPlanner;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeProjection;
import com.github.aeddddd.ae2enhanced.storage.HugeStack;
import com.github.aeddddd.ae2enhanced.storage.HugeStock;
import com.github.aeddddd.ae2enhanced.storage.HugeStockViews;
import com.github.aeddddd.ae2enhanced.im.IntegerPlan;
import com.github.aeddddd.ae2enhanced.im.SearchBudget;
import net.minecraft.world.World;

import javax.annotation.Nullable;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
    @Nullable
    private IntegerPlanMaterializer.Report materializationReport;
    @Nullable
    private IntegerPlan integerPlan;
    private long nativeCalcDeadlineNanos;
    private boolean nativeCalcAborted;
    @Nullable
    private String unresolvedReason;

    public ImCraftingJob(World world, IGrid grid, IActionSource source, IAEItemStack what,
            ICraftingCallback callback) {
        super(world, grid, source, what, callback);
        this.world = world;
        this.grid = grid;
    }

    private static BigInteger exactAmount(IAEItemStack stack) {
        return HugeProjection.fromStack(stack).toBigInteger();
    }

    private Map<IAEItemStack, BigInteger> fullStock(MECraftingInventory original) {
        MECraftingInventory copy = new MECraftingInventory(original, true, false, true);
        Map<IAEItemStack, BigInteger> stock = new HashMap<>();
        for (IAEItemStack stack : copy.getItemList()) {
            BigInteger amount = exactAmount(stack);
            if (amount.signum() > 0) {
                stock.merge(RecursiveCraftingHelper.canon(stack), amount, BigInteger::add);
            }
        }
        HugeStock exact = HugeStockViews.snapshot(this.grid);
        if (!exact.isEmpty()) {
            IItemStorageChannel channel = AEApi.instance().storage()
                    .getStorageChannel(IItemStorageChannel.class);
            for (HugeStack stack : exact.stacks()) {
                IAEItemStack template = channel.createStack(stack.key().toItemStack());
                if (template != null) {
                    stock.put(RecursiveCraftingHelper.canon(template), stack.count().toBigInteger());
                }
            }
        }
        return stock;
    }

    private static void collectMissingNodes(CraftingTreeNode node, List<CraftingTreeNode> out) {
        if (node == null) {
            return;
        }
        if (Ae2CraftingReflect.getNodeMissing(node) > 0) {
            out.add(node);
        }
        for (CraftingTreeProcess process : Ae2CraftingReflect.getNodeProcesses(node)) {
            for (CraftingTreeNode child : Ae2CraftingReflect.sortedProcessNodes(process)) {
                collectMissingNodes(child, out);
            }
        }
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
            SpecialPlanDisplayHook.sendPlanInfo(this);
            Ae2CraftingReflect.finish(this);
        } catch (InterruptedException e) {
            NativeCalcBudget.warnIfAborted(this, config.imFuseMs);
            SpecialLog.info("[IM计划] 计算被取消");
            Ae2CraftingReflect.finish(this);
        } catch (Throwable t) {
            AE2Enhanced.LOGGER.warn("IM 计划异常，标记未解决", t);
            markUnresolved("exception", planStart);
        } finally {
            PlanObservationFactory.onJobComputed(this, System.nanoTime() - planStart);
        }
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
        this.unresolvedUnits = Math.max(1, this.unresolvedUnits);
        this.resolvedPlan = null;
        this.materializationReport = null;
        this.hasCycleBoundary = false;
        String metric = this.unresolvedReason.replaceAll("[^A-Za-z0-9_.-]", "_");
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
        ICraftingGrid cc = Ae2CraftingReflect.getCc(this);
        NetworkPatternIndex index = NetworkPatternIndex.of(cc);
        if (index == null) {
            this.unresolvedReason = "no_pattern_index";
            return null;
        }
        MECraftingInventory original = Ae2CraftingReflect.getOriginal(this);
        Ae2CraftingReflect.setAvailableCheck(this, new MECraftingInventory(original, false, false, false));
        Map<IAEItemStack, BigInteger> stock = fullStock(original);
        IAEItemStack output = this.getOutput();
        IntegerPlan plan = IntegerCraftingPlanner.solve(index, output, exactAmount(output), stock, budget);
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
        if (this.resolvedPlan.longProjectionAvailable()) {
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
        SpecialLog.info("[IM计划] 状态 {}, 执行 {}, 缺料 {}, 节点 {}, 主元 {}, 耗时 {}ms", plan.status,
                plan.executions.size(), plan.missing.size(), plan.nodes, plan.pivots, plan.wallMs);
        return root;
    }

    @Override
    public void populatePlan(IItemList<IAEItemStack> plan) {
        List<CraftingTreeNode> missingNodes = new ArrayList<>();
        collectMissingNodes(this.getTree(), missingNodes);
        if (missingNodes.isEmpty()) {
            super.populatePlan(plan);
            appendInitialExtractions(plan);
            return;
        }
        List<Long> saved = new ArrayList<>(missingNodes.size());
        for (CraftingTreeNode node : missingNodes) {
            saved.add(Ae2CraftingReflect.getNodeMissing(node));
            Ae2CraftingReflect.setNodeMissing(node, 0L);
        }
        try {
            super.populatePlan(plan);
        } finally {
            for (int i = 0; i < missingNodes.size(); i++) {
                Ae2CraftingReflect.setNodeMissing(missingNodes.get(i), saved.get(i));
            }
        }
        for (int i = 0; i < missingNodes.size(); i++) {
            IAEItemStack output = Ae2CraftingReflect.getNodeWhat(missingNodes.get(i)).copy();
            output.setStackSize(saved.get(i));
            plan.add(output);
        }
        appendInitialExtractions(plan);
    }

    /**
     * 超 long 计划不物化原生树，确认界面因此看不到自动提取的种子。
     * 把计划权威视图里的初始提取并入“已使用”列表，GUI 可直接显示和悬停。
     */
    private void appendInitialExtractions(IItemList<IAEItemStack> plan) {
        ResolvedPlan planView = this.resolvedPlan;
        if (planView == null || planView.longProjectionAvailable()) {
            return;
        }
        for (Map.Entry<IAEItemStack, HugeCount> entry : planView.initialExtractionsHuge().entrySet()) {
            IAEItemStack stack = entry.getKey().copy();
            IAEItemStack existing = plan.findPrecise(stack);
            long already = existing == null ? 0L : existing.getStackSize();
            long amount = entry.getValue().toLongSaturated();
            if (amount <= already) {
                continue;
            }
            stack.setStackSize(amount - already);
            stack.setCountRequestable(0L);
            plan.add(stack);
        }
    }
}

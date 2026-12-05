package com.github.aeddddd.ae2enhanced.mixin.late.ae2;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.*;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.networking.security.IActionSource;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.crafting.CraftingLink;
import appeng.me.cache.CraftingGridCache;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import appeng.me.helpers.MachineSource;
import appeng.me.helpers.PlayerSource;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.crafting.*;
import com.github.aeddddd.ae2enhanced.crafting.access.IComputationCoreAccess;
import com.github.aeddddd.ae2enhanced.craftingapi.CraftingGridAccess;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuHost;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuPlan;
import com.github.aeddddd.ae2enhanced.integration.storage.GridHugeStockFactory;
import com.github.aeddddd.ae2enhanced.mixin.bridge.ICraftingGridCacheAccess;
import com.github.aeddddd.ae2enhanced.specialcrafting.HugeCpuPlanCodec;
import com.github.aeddddd.ae2enhanced.specialcrafting.HugeCpuPlans;
import com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob;
import com.github.aeddddd.ae2enhanced.specialcrafting.ResolvedPlan;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.tile.TileCentralMEInterface;
import com.github.aeddddd.ae2enhanced.storage.HugeProjection;
import com.github.aeddddd.ae2enhanced.storage.HugeStockSource;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.math.BigInteger;
import java.util.*;

/**
 * AE2E CPU 的超 long 作业桥接：原生 long 任务表不承载这些数量，提交/推进/注入/取消
 * 全部委托 {@link HugeCpuExecutionService}。
 */
@Mixin(value = CraftingCPUCluster.class, remap = false, priority = 1000)
public abstract class MixinCraftingCPUClusterHuge implements HugeCpuHost {

    @Shadow
    private Map<ICraftingPatternDetails, Object> tasks;
    @Shadow
    private IItemList<IAEItemStack> waitingFor;
    @Shadow
    private IAEItemStack finalOutput;
    @Shadow
    private boolean isComplete;
    @Shadow
    private ICraftingLink myLastLink;
    @Shadow
    private MachineSource machineSrc;
    @Shadow
    private int accelerator;
    @Shadow
    private long availableStorage;
    @Shadow
    private UUID requestingPlayerUUID;
    @Unique
    private IEnergyGrid ae2e$energy;
    @Unique
    private CraftingGridCache ae2e$cache;
    @Unique
    private HugeCpuInventory ae2e$recovery;
    @Unique
    private final java.util.List<HugeCpuInventory> ae2e$recoveryOverflow = new java.util.ArrayList<>();
    @Unique
    private NBTTagCompound ae2e$pendingHugeResume;
    @Unique
    private HugeCpuInventory ae2e$resumeInventory;
    @Unique
    private NBTTagCompound ae2e$recoveryFallback;
    @Unique
    private boolean ae2e$resumeErrorLogged;
    @Unique
    private int ae2e$resumeAttempts;
    @Unique
    private int ae2e$recoveryCooldown;
    @Unique
    private HugeCpuInventory ae2e$recoveryBackoffFor;
    @Unique
    private Map<ResourceKey, HugeCount> ae2e$recoveryRefused;

    @Unique
    private static final int RESUME_RETRY_TICKS = 200;
    @Unique
    private static final int RECOVERY_RETRY_TICKS = 20;

    @Unique
    private static UUID playerUuid(IActionSource src) {
        if (src instanceof PlayerSource && ((PlayerSource) src).player().isPresent()) {
            return ((PlayerSource) src).player().get().getUniqueID();
        }
        return null;
    }

    @Shadow
    private void markDirty() {
    }

    @Shadow
    private void updateCPU() {
    }

    @Shadow
    private void completeJob() {
    }

    @Shadow
    private void notifyRequester(boolean cancelled) {
    }

    @Shadow
    private String generateCraftingID() {
        return null;
    }

    @Shadow
    private NBTTagCompound generateLinkData(String craftingID, boolean standalone, boolean req) {
        return null;
    }

    @Shadow
    private void submitLink(ICraftingLink link) {
    }

    @Shadow
    private void prepareElapsedTime() {
    }

    @Shadow
    private IGrid getGrid() {
        return null;
    }

    @Shadow
    private net.minecraft.world.World getWorld() {
        return null;
    }

    @Shadow
    public abstract boolean isActive();

    @Unique
    private CraftingCpuExecutionContext ae2e$hugeContext() {
        return CraftingCpuAdapter.of(this).context();
    }

    @Unique
    private HugeCpuJob ae2e$huge() {
        return ae2e$hugeContext().hugeJob();
    }

    @Override
    public IActionSource actionSource() {
        return this.machineSrc;
    }

    @Override
    public int operationBudget() {
        return Math.max(1, this.accelerator + 1);
    }

    @Override
    public IEnergyGrid energy() {
        return this.ae2e$energy;
    }

    @Override
    public boolean canPush(ICraftingPatternDetails details) {
        if (this.ae2e$cache == null) {
            return false;
        }
        List<ICraftingMedium> mediums = ((ICraftingGridCacheAccess) this.ae2e$cache)
                .ae2enhanced$getMediumsMemo(details);
        for (ICraftingMedium medium : mediums) {
            if (medium != null && !PushCooldownService.isBusy(ae2e$hugeContext(), medium, details, getWorld(),
                    medium::isBusy)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean push(ICraftingPatternDetails details, InventoryCrafting table) {
        if (this.ae2e$cache == null) {
            return false;
        }
        List<ICraftingMedium> mediums = ((ICraftingGridCacheAccess) this.ae2e$cache)
                .ae2enhanced$getMediumsMemo(details);
        for (ICraftingMedium medium : mediums) {
            if (medium == null || PushCooldownService.isBusy(ae2e$hugeContext(), medium, details, getWorld(),
                    medium::isBusy)) {
                continue;
            }
            boolean pushed = AggregateCraftingService.dispatch(CraftingCpuAdapter.of(this), true, medium, details,
                    table, this.ae2e$energy, (ICreativeEnergyAccess) this,
                    this::ae2e$pushHugeSingle, this::ae2e$pushHugeSingle, this::ae2e$pushHugeSingle);
            if (pushed) {
                return true;
            }
        }
        return false;
    }

    @Unique
    private boolean ae2e$pushHugeSingle(ICraftingMedium medium, ICraftingPatternDetails details,
            InventoryCrafting table) {
        RemainingItemsService.beginPush(ae2e$hugeContext(), details, table);
        VirtualBatchCraftingHandler duality = medium instanceof TileCentralMEInterface
                ? ((TileCentralMEInterface) medium).getInterfaceDuality() : null;
        HugeCpuJob job = ae2e$huge();
        HugeCpuInventoryAEAdapter inventory = job == null ? null : new HugeCpuInventoryAEAdapter(job.inventory());
        return VirtualBatchCraftingService.dispatchHuge(inventory, duality, details, () -> {
            boolean accepted;
            try {
                accepted = medium.pushPattern(details, table);
            } catch (RuntimeException failure) {
                PushCooldownService.pushed(ae2e$hugeContext(), medium, details, getWorld(), false);
                throw failure;
            }
            return PushCooldownService.pushed(ae2e$hugeContext(), medium, details, getWorld(), accepted);
        });
    }

    @Override
    public void markCpuDirty() {
        markDirty();
    }

    @Override
    public BigInteger deliverFinal(IAEItemStack delivered) {
        IAEItemStack leftover = delivered;
        HugeCpuJob job = ae2e$huge();
        if (job != null) {
            job.beginRootDelivery();
        }
        try {
            if (this.myLastLink instanceof CraftingLink) {
                leftover = ((CraftingLink) this.myLastLink).injectItems(delivered.copy(), Actionable.MODULATE);
            }
            if (leftover != null && leftover.getStackSize() > 0) {
                IGrid grid = getGrid();
                if (grid != null) {
                    IStorageGrid storage = grid.getCache(IStorageGrid.class);
                    leftover = storage.getInventory(AEApi.instance().storage()
                            .getStorageChannel(IItemStorageChannel.class))
                            .injectItems(leftover, Actionable.MODULATE, this.machineSrc);
                }
            }
        } finally {
            if (job != null) {
                job.endRootDelivery();
            }
        }
        return leftover == null ? BigInteger.ZERO : HugeProjection.fromStack(leftover).toBigInteger();
    }

    @Override
    public void retainHuge(IAEItemStack template, BigInteger amount) {
        if (template == null || amount == null || amount.signum() <= 0) {
            return;
        }
        HugeCount count = HugeCount.of(amount);
        HugeCount left = count;
        try {
            IGrid grid = getGrid();
            if (grid != null) {
                left = GridHugeStockFactory.fromGrid(grid).injectStock(template, count, this.machineSrc);
            }
        } catch (Throwable failure) {
            AE2Enhanced.LOGGER.warn("[HugeCPU] 退回非根余量失败，转入 recovery: {}", failure.toString());
            left = count;
        }
        if (!left.isZero()) {
            if (this.ae2e$recovery == null) {
                this.ae2e$recovery = new HugeCpuInventory();
            }
            this.ae2e$recovery.injectStock(template, left, this.machineSrc);
        }
    }

    @Override
    public void completeHuge() {
        HugeCpuJob job = ae2e$huge();
        HugeCount rootAmount = job == null ? HugeCount.ZERO : job.rootAmount();
        ae2e$hugeContext().hugeJob(null);
        if (this.finalOutput != null) {
            this.finalOutput.decStackSize(rootAmount.toLongSaturated());
        }
        if (this.finalOutput == null || this.finalOutput.getStackSize() <= 0L) {
            completeJob();
        }
        updateCPU();
        markDirty();
    }

    @Override
    public void rejectHuge(String reason) {
        AE2Enhanced.LOGGER.warn("[HugeCPU] 作业失败: {}", reason);
        HugeCpuJob job = ae2e$huge();
        if (job != null) {
            ae2e$recordHugeFailure(reason, ResourceKey.from(job.rootOutput()));
        }
        ae2e$cancelHuge(true);
    }

    @Unique
    private void ae2e$cancelHuge(boolean notify) {
        HugeCpuJob job = ae2e$huge();
        if (job == null) {
            return;
        }
        ae2e$hugeContext().hugeJob(null);
        IGrid grid = getGrid();
        if (grid != null) {
            List<HugeStockSource> sources = Collections.singletonList(GridHugeStockFactory.fromGrid(grid));
            Map<ResourceKey, HugeCount> rejected = HugeCpuExecutionService.refund(job, sources, this.machineSrc);
            if (!rejected.isEmpty()) {
                if (this.ae2e$recovery == null) {
                    this.ae2e$recovery = job.inventory();
                } else {
                    ae2e$mergeRecovery(job.inventory());
                }
                AE2Enhanced.LOGGER.error("[HugeCPU] 取消退款被拒收，已保存待重试: {}", rejected);
            }
        } else if (this.ae2e$recovery == null) {
            this.ae2e$recovery = job.inventory();
        } else {
            ae2e$mergeRecovery(job.inventory());
        }
        if (this.myLastLink != null) {
            this.myLastLink.cancel();
        }
        if (notify) {
            notifyRequester(true);
        }
        this.isComplete = true;
        this.myLastLink = null;
        this.finalOutput = null;
        this.requestingPlayerUUID = null;
        updateCPU();
        markDirty();
    }

    @Unique
    private void ae2e$recordHugeFailure(String reason, ResourceKey key) {
        BlockReason.Code code = reason != null && reason.contains("缺料") ? BlockReason.Code.WAITING_STOCK
                : reason != null && reason.contains("持久化") ? BlockReason.Code.PLAN_UNRESOLVED
                : BlockReason.Code.CAPACITY_LIMIT;
        ae2e$hugeContext().resources().recordKey(code, key, getWorldTime(), null, 0L);
    }

    @Inject(method = "submitJob", at = @At("HEAD"), cancellable = true)
    private void ae2e$submitHuge(IGrid grid, ICraftingJob job, IActionSource src,
            ICraftingRequester requestingMachine, CallbackInfoReturnable<ICraftingLink> cir) {
        if (!(job instanceof ImCraftingJob)
                || ((IComputationCoreAccess) this).ae2enhanced$getComputationCore() == null) {
            return;
        }
        ResolvedPlan plan = ((ImCraftingJob) job).resolvedPlan();
        if (plan == null || plan.longProjectionAvailable()) {
            return;
        }
        if (!this.isComplete || ae2e$huge() != null || this.ae2e$pendingHugeResume != null
                || !this.tasks.isEmpty() || !this.waitingFor.isEmpty() || !isActive() || grid == null) {
            cir.setReturnValue(null);
            return;
        }
        HugeCpuPlan view = HugeCpuPlans.of(plan);
        AE2Enhanced.LOGGER.info("[HugeCPU] 超 long 提交: 初始提取 {} 字节，样板 {} 种",
                plan.initialExtractedBytesHuge(), plan.executions().size());
        List<HugeStockSource> sources = Collections.singletonList(GridHugeStockFactory.fromGrid(grid));
        HugeCpuExecutionService.SubmitResult result = HugeCpuExecutionService.submit(view, sources, src);
        if (!result.started()) {
            if (result.recovery() != null && !result.recovery().isEmpty()) {
                if (this.ae2e$recovery == null) {
                    this.ae2e$recovery = result.recovery();
                } else {
                    ae2e$mergeRecovery(result.recovery());
                }
            }
            ResourceKey key = ResourceKey.from(job.getOutput());
            ae2e$recordHugeFailure(result.failure(), key);
            AE2Enhanced.LOGGER.warn("[HugeCPU] 提交失败: {} 缺料 {} 拒收 {}",
                    result.failure(), result.missing(), result.rejected());
            cir.setReturnValue(null);
            return;
        }
        if (result.recovery() != null) {
            if (this.ae2e$recovery == null) {
                this.ae2e$recovery = result.recovery();
            } else {
                ae2e$mergeRecovery(result.recovery());
            }
        }
        ae2e$hugeContext().resources().clear(null);
        ae2e$hugeContext().hugeJob(result.job());
        this.finalOutput = job.getOutput().copy();
        this.isComplete = false;
        this.requestingPlayerUUID = playerUuid(src);
        markDirty();
        updateCPU();
        String craftID = generateCraftingID();
        this.myLastLink = new CraftingLink(generateLinkData(craftID, requestingMachine == null, false),
                (ICraftingCPU) (Object) this);
        prepareElapsedTime();
        if (requestingMachine == null) {
            cir.setReturnValue(this.myLastLink);
            return;
        }
        CraftingLink whatLink = new CraftingLink(generateLinkData(craftID, false, true), requestingMachine);
        submitLink(this.myLastLink);
        submitLink(whatLink);
        cir.setReturnValue(whatLink);
    }

    @Unique
    private long getWorldTime() {
        net.minecraft.world.World world = getWorld();
        return world == null ? 0L : world.getTotalWorldTime();
    }

    @Inject(method = "updateCraftingLogic", at = @At("HEAD"), order = 1100, cancellable = true)
    private void ae2e$tickHuge(IGrid grid, IEnergyGrid eg, CraftingGridCache cc, CallbackInfo ci) {
        if (this.ae2e$recovery != null) {
            ae2e$tickRecovery();
        }
        if (this.ae2e$pendingHugeResume != null) {
            ae2e$tryResume(grid);
        }
        HugeCpuJob huge = ae2e$huge();
        if (huge == null) {
            return;
        }
        if (!isActive()) {
            return;
        }
        ci.cancel();
        if (this.myLastLink != null && this.myLastLink.isCanceled()) {
            this.myLastLink = null;
            ae2e$cancelHuge(true);
            return;
        }
        this.ae2e$energy = eg;
        this.ae2e$cache = cc;
        AggregateCraftingService.begin(ae2e$hugeContext());
        try {
            HugeCpuExecutionService.tick(this, huge);
        } finally {
            AggregateCraftingService.end(ae2e$hugeContext());
        }
    }

    /**
     * Huge 作业不填充原生 {@code waitingFor}，介质产物回灌会先经过
     * {@code CraftingGridCache.canAccept}；只对本作业已登记的待回收产物放行，
     * 其余情况保持原生 waitingFor 语义。SIMULATE 与 MODULATE 共用本判定。
     */
    @Override
    public boolean hasHugeJob() {
        return ae2e$huge() != null;
    }

    @Override
    public IAEItemStack injectHuge(IAEItemStack input, Actionable type) {
        HugeCpuJob job = ae2e$huge();
        return job == null ? input : HugeCpuExecutionService.inject(input, type, job, this.machineSrc);
    }

    @Override
    public boolean drainHugeRecovery(appeng.api.storage.IMEMonitor<IAEItemStack> network, IActionSource source,
            java.util.function.Predicate<net.minecraft.item.ItemStack> drop) {
        if (this.ae2e$pendingHugeResume != null) {
            HugeCpuInventory pending = HugeCpuJobCodec.readInventory(this.ae2e$pendingHugeResume);
            if (pending == null) {
                return false;
            }
            if (this.ae2e$recovery == null) {
                this.ae2e$recovery = pending;
            } else {
                ae2e$mergeRecovery(pending);
            }
            this.ae2e$pendingHugeResume = null;
            markDirty();
        }
        if (this.ae2e$recovery == null) {
            return this.ae2e$recoveryFallback == null;
        }
        if (this.ae2e$recovery.hasPreservedEntries()) {
            return false;
        }
        boolean drained = CpuInventoryRecovery.drain(new HugeCpuInventoryAEAdapter(this.ae2e$recovery),
                network, source, drop);
        if (drained && this.ae2e$recovery.isEmpty()) {
            this.ae2e$recovery = null;
            if (!this.ae2e$recoveryOverflow.isEmpty()) {
                this.ae2e$recovery = this.ae2e$recoveryOverflow.remove(0);
            }
            markDirty();
        }
        return drained && this.ae2e$recovery == null && this.ae2e$recoveryFallback == null;
    }

    @Inject(method = "injectItems", at = @At("HEAD"), cancellable = true, order = 1100)
    private void ae2e$injectHugeItems(IAEItemStack input, Actionable type, IActionSource src,
            CallbackInfoReturnable<IAEItemStack> cir) {
        HugeCpuJob job = ae2e$huge();
        if (job == null) {
            return;
        }
        IAEItemStack result = HugeCpuExecutionService.inject(input, type, job, this.machineSrc);
        if (result != input) {
            cir.setReturnValue(result);
        }
    }

    @Inject(method = "canAccept", at = @At("HEAD"), cancellable = true)
    private void ae2e$canAcceptHuge(IAEItemStack input, CallbackInfoReturnable<Boolean> cir) {
        HugeCpuJob job = ae2e$huge();
        if (job != null && !job.deliveringRoot() && job.expectsOutput(input)) {
            cir.setReturnValue(Boolean.TRUE);
        }
    }

    /**
     * 退款队列按 tick 退避重试：新队列立即尝试，失败后每 {@link #RECOVERY_RETRY_TICKS} tick
     * 重试一次，避免每 tick 复制快照、逐条重建模板并重复刷日志。
     */
    @Unique
    private void ae2e$mergeRecovery(HugeCpuInventory other) {
        if (other == null) {
            return;
        }
        if (this.ae2e$recovery == null) {
            this.ae2e$recovery = other;
            return;
        }
        try {
            this.ae2e$recovery.mergeFrom(other);
        } catch (IllegalStateException overflow) {
            this.ae2e$recoveryOverflow.add(other);
            AE2Enhanced.LOGGER.error("[HugeCPU] 恢复队列超过单批上限，已保留为后续独立批次", overflow);
        }
    }

    @Unique
    private void ae2e$tickRecovery() {
        if (this.ae2e$recovery == null && !this.ae2e$recoveryOverflow.isEmpty()) {
            this.ae2e$recovery = this.ae2e$recoveryOverflow.remove(0);
        }
        HugeCpuInventory recovery = this.ae2e$recovery;
        if (recovery == null) {
            this.ae2e$recoveryBackoffFor = null;
            this.ae2e$recoveryCooldown = 0;
            this.ae2e$recoveryRefused = null;
            return;
        }
        if (recovery != this.ae2e$recoveryBackoffFor) {
            this.ae2e$recoveryBackoffFor = recovery;
            this.ae2e$recoveryCooldown = 0;
            this.ae2e$recoveryRefused = null;
        }
        if (this.ae2e$recoveryCooldown > 0) {
            this.ae2e$recoveryCooldown--;
            return;
        }
        this.ae2e$recoveryCooldown = RECOVERY_RETRY_TICKS - 1;
        ae2e$flushRecovery(recovery);
    }

    @Unique
    private void ae2e$flushRecovery(HugeCpuInventory recovery) {
        IGrid grid = getGrid();
        if (grid == null) {
            return;
        }
        HugeStockSource source = GridHugeStockFactory.fromGrid(grid);
        Map<ResourceKey, HugeCount> rejected = new TreeMap<>();
        boolean acceptedAny = false;
        HugeCpuJob activeJob = ae2e$huge();
        if (activeJob != null) {
            activeJob.beginRootDelivery();
        }
        try {
        for (Map.Entry<ResourceKey, HugeCount> entry : recovery.snapshot().entrySet()) {
            HugeCount remaining = entry.getValue();
            try {
                IAEItemStack template = appeng.util.item.AEItemStack.fromItemStack(entry.getKey().toItemStack());
                if (template == null) {
                    rejected.merge(entry.getKey(), remaining, HugeCount::add);
                    continue;
                }
                HugeCount left = source.injectStock(template, remaining, this.machineSrc);
                HugeCount accepted = remaining.subtract(left);
                if (!accepted.isZero()) {
                    recovery.extractStock(template, accepted, Actionable.MODULATE, this.machineSrc);
                    acceptedAny = true;
                }
                remaining = left;
            } catch (RuntimeException exception) {
                // 单项失败保留在恢复队列，后续资源继续重放。
            }
            if (!remaining.isZero()) {
                rejected.merge(entry.getKey(), remaining, HugeCount::add);
            }
        }
        } finally {
            if (activeJob != null) {
                activeJob.endRootDelivery();
            }
        }
        if (rejected.isEmpty() && recovery.isEmpty()) {
            this.ae2e$recovery = null;
            this.ae2e$recoveryRefused = null;
            markDirty();
            return;
        }
        if (rejected.isEmpty() && recovery.hasPreservedEntries()) {
            AE2Enhanced.LOGGER.error("[HugeCPU] 退款队列仍含未注册或损坏条目，保留原始 NBT，不清空队列");
        }
        Map<ResourceKey, HugeCount> previous = this.ae2e$recoveryRefused;
        boolean stateChanged = !rejected.equals(previous);
        if (stateChanged) {
            this.ae2e$recoveryRefused = new TreeMap<>(rejected);
            if (!rejected.isEmpty()) {
                AE2Enhanced.LOGGER.error("[HugeCPU] 恢复退款仍被拒收（每 {} tick 重试，拒绝状态变化时记录）: {}",
                        RECOVERY_RETRY_TICKS, rejected);
            }
        }
        if (acceptedAny || stateChanged) {
            markDirty();
        }
    }

    @Inject(method = "cancel", at = @At("HEAD"), order = 1050)
    private void ae2e$onCancel(CallbackInfo ci) {
        if (ae2e$huge() != null) {
            /*
             * 先由本路径发一次取消提示并清空 finalOutput，原生 cancel() 随后的
             * notifyRequester 因 finalOutput 已空不会重复提示。
             */
            ae2e$cancelHuge(true);
        }
    }

    @Inject(method = "getListOfItem", at = @At("HEAD"), cancellable = true)
    private void ae2e$getHugeList(IItemList<IAEItemStack> list, CraftingItemList whichList, CallbackInfo ci) {
        HugeCpuJob job = ae2e$huge();
        if (job == null) {
            return;
        }
        ci.cancel();
        HugeCpuExecutionService.collectList(job, list, whichList);
    }

    @Inject(method = "isBusy", at = @At("HEAD"), cancellable = true)
    private void ae2e$isBusy(CallbackInfoReturnable<Boolean> cir) {
        if (ae2e$huge() != null || this.ae2e$pendingHugeResume != null
                || this.ae2e$recovery != null || this.ae2e$recoveryFallback != null
                || !this.ae2e$recoveryOverflow.isEmpty()) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "writeToNBT", at = @At("RETURN"), order = 1050)
    private void ae2e$writeHugeState(NBTTagCompound data, CallbackInfo ci) {
        HugeCpuJob job = ae2e$huge();
        try {
            if (this.ae2e$recovery != null) {
                data.setTag("ae2eHugeRecovery", this.ae2e$recovery.writeNbt());
            }
            if (!this.ae2e$recoveryOverflow.isEmpty()) {
                NBTTagList overflow = new NBTTagList();
                for (HugeCpuInventory inventory : this.ae2e$recoveryOverflow) {
                    overflow.appendTag(inventory.writeNbt());
                }
                data.setTag("ae2eHugeRecoveryOverflow", overflow);
            }
            if (this.ae2e$recoveryFallback != null) {
                data.setTag("ae2eHugeCorruptResume", this.ae2e$recoveryFallback.copy());
            }
            if (job != null) {
                data.setTag(HugeCpuJobCodec.KEY, HugeCpuJobCodec.write(job));
            }
            if (this.ae2e$pendingHugeResume != null) {
                data.setTag(HugeCpuJobCodec.PENDING_KEY, this.ae2e$pendingHugeResume.copy());
            }
        } catch (RuntimeException exception) {
            if (job == null) {
                throw exception;
            }
            try {
                // 先退款再落盘: cancelHuge 会按实际拒收更新 recovery, 若先落盘旧快照,
                // 重载后已退回网络的物品会被再次退款.
                ae2e$cancelHuge(false);
                data.removeTag(HugeCpuJobCodec.KEY);
                data.removeTag(HugeCpuJobCodec.PENDING_KEY);
                data.removeTag("ae2eHugeRecovery");
                data.removeTag("ae2eHugeRecoveryOverflow");
                if (this.ae2e$recovery != null) {
                    data.setTag("ae2eHugeRecovery", this.ae2e$recovery.writeNbt());
                }
                if (!this.ae2e$recoveryOverflow.isEmpty()) {
                    NBTTagList overflow = new NBTTagList();
                    for (HugeCpuInventory inventory : this.ae2e$recoveryOverflow) {
                        overflow.appendTag(inventory.writeNbt());
                    }
                    data.setTag("ae2eHugeRecoveryOverflow", overflow);
                }
                data.setString("ae2eHugePersistenceError", exception.toString());
                AE2Enhanced.LOGGER.error("[HugeCPU] 作业持久化失败，已取消并转入退款恢复", exception);
            } catch (RuntimeException recoveryFailure) {
                exception.addSuppressed(recoveryFailure);
                throw exception;
            }
        }
    }

    @Inject(method = "readFromNBT", at = @At("RETURN"), order = 1050)
    private void ae2e$readHugeState(NBTTagCompound data, CallbackInfo ci) {
        NBTTagCompound pending = data.hasKey(HugeCpuJobCodec.PENDING_KEY, 10)
                ? data.getCompoundTag(HugeCpuJobCodec.PENDING_KEY) : data.getCompoundTag(HugeCpuJobCodec.KEY);
        if (HugeCpuJobCodec.present(pending)) {
            this.ae2e$pendingHugeResume = pending.copy();
            this.ae2e$resumeInventory = null;
            this.ae2e$resumeAttempts = 0;
            this.isComplete = true;
            this.finalOutput = null;
            this.requestingPlayerUUID = null;
            AE2Enhanced.LOGGER.info("[HugeCPU] 检测到中断的 Huge 作业，等待网络样板重新绑定");
        }
        if (data.hasKey("ae2eHugeRecoveryOverflow", 9)) {
            NBTTagList overflow = data.getTagList("ae2eHugeRecoveryOverflow", 10);
            for (int index = 0; index < overflow.tagCount(); index++) {
                net.minecraft.nbt.NBTBase raw = overflow.get(index);
                if (!(raw instanceof NBTTagCompound)) {
                    AE2Enhanced.LOGGER.error("[HugeCPU] 后续恢复批次第 {} 项不是 compound，已跳过", index);
                    continue;
                }
                NBTTagCompound entry = (NBTTagCompound) raw;
                try {
                    HugeCpuInventory inventory = new HugeCpuInventory();
                    inventory.readNbt(entry);
                    this.ae2e$recoveryOverflow.add(inventory);
                } catch (RuntimeException exception) {
                    ae2e$preserveCorrupt(entry);
                    AE2Enhanced.LOGGER.error("[HugeCPU] 后续恢复批次损坏，保留原始 NBT", exception);
                }
            }
        }
        if (data.hasKey("ae2eHugeCorruptResume", 10)) {
            NBTTagCompound preserved = data.getCompoundTag("ae2eHugeCorruptResume");
            if (preserved.hasKey("ae2eCorruptEntries", 9)) {
                NBTTagList entries = preserved.getTagList("ae2eCorruptEntries", 10);
                for (int index = 0; index < entries.tagCount(); index++) {
                    net.minecraft.nbt.NBTBase raw = entries.get(index);
                    if (raw instanceof NBTTagCompound) {
                        ae2e$preserveCorrupt((NBTTagCompound) raw);
                    }
                }
            } else {
                ae2e$preserveCorrupt(preserved);
            }
        }
        if (data.hasKey("ae2eHugeRecovery", 10)) {
            NBTTagCompound serialized = data.getCompoundTag("ae2eHugeRecovery");
            try {
                HugeCpuInventory recovery = new HugeCpuInventory();
                recovery.readNbt(serialized);
                this.ae2e$recovery = recovery;
            } catch (RuntimeException exception) {
                ae2e$preserveCorrupt(serialized);
                AE2Enhanced.LOGGER.error("[HugeCPU] 无法读取 Huge 退款队列，保留原始 NBT 待人工处理", exception);
            }
        }
    }

    /** 保留无法解析的原始 NBT；已有保留项时并入列表，避免后一次损坏覆盖前一次。 */
    @Unique
    private void ae2e$preserveCorrupt(NBTTagCompound candidate) {
        if (candidate == null) {
            return;
        }
        if (this.ae2e$recoveryFallback == null) {
            this.ae2e$recoveryFallback = candidate.copy();
            return;
        }
        NBTTagCompound merged;
        NBTTagList entries;
        if (this.ae2e$recoveryFallback.hasKey("ae2eCorruptEntries", 9)) {
            merged = this.ae2e$recoveryFallback.copy();
            entries = merged.getTagList("ae2eCorruptEntries", 10);
        } else {
            merged = new NBTTagCompound();
            entries = new NBTTagList();
            entries.appendTag(this.ae2e$recoveryFallback.copy());
            merged.setTag("ae2eCorruptEntries", entries);
        }
        entries.appendTag(candidate.copy());
        this.ae2e$recoveryFallback = merged;
    }

    @Unique
    private void ae2e$failCorruptResume() {
        NBTTagCompound pending = this.ae2e$pendingHugeResume;
        HugeCpuInventory inventory = this.ae2e$resumeInventory;
        this.ae2e$pendingHugeResume = null;
        this.ae2e$resumeInventory = null;
        this.ae2e$resumeAttempts = 0;
        this.ae2e$resumeErrorLogged = false;
        if (inventory == null) {
            this.ae2e$recoveryFallback = pending == null ? null : pending.copy();
        } else if (this.ae2e$recovery == null) {
            this.ae2e$recovery = inventory;
        } else {
            ae2e$mergeRecovery(inventory);
        }
        if (this.myLastLink != null) {
            this.myLastLink.cancel();
            this.myLastLink = null;
        }
        this.isComplete = true;
        this.finalOutput = null;
        this.requestingPlayerUUID = null;
        markDirty();
    }

    @Unique
    private void ae2e$tryResume(IGrid grid) {
        if (grid == null || ae2e$huge() != null || !this.tasks.isEmpty() || !this.waitingFor.isEmpty()) {
            return;
        }
        NBTTagCompound pending = this.ae2e$pendingHugeResume;
        if (pending == null) {
            return;
        }
        if (this.ae2e$resumeInventory == null) {
            this.ae2e$resumeInventory = HugeCpuJobCodec.readInventory(pending);
        }
        HugeCpuInventory inventory = this.ae2e$resumeInventory;
        if (inventory == null) {
            AE2Enhanced.LOGGER.error("[HugeCPU] 中断作业的整单库存无法读取，原始 NBT 转入恢复队列");
            ae2e$failCorruptResume();
            return;
        }
        HugeCount delivered = HugeCpuJobCodec.readDeliveredRoot(pending);
        if (delivered == null) {
            AE2Enhanced.LOGGER.error("[HugeCPU] 中断作业的根交付计数损坏，库存转入退款队列");
            ae2e$failCorruptResume();
            return;
        }
        this.ae2e$resumeAttempts++;
        if (this.ae2e$resumeAttempts % 20 != 1 && this.ae2e$resumeAttempts < RESUME_RETRY_TICKS) {
            return;
        }
        ICraftingGrid crafting = grid.getCache(ICraftingGrid.class);
        HugeCpuPlan plan = crafting instanceof CraftingGridAccess
                ? HugeCpuPlanCodec.read(pending, (CraftingGridAccess) crafting) : null;
        if (plan != null) {
            try {
                java.util.Map<ResourceKey, HugeCount> expected = HugeCpuJobCodec.readExpectedOutputs(pending);
                java.util.Map<ResourceKey, HugeCount> received = HugeCpuJobCodec.readReceivedOutputs(pending);
                if (expected == null || received == null) {
                    throw new IllegalArgumentException("Huge 输出义务损坏");
                }
                HugeCpuJob resumed = HugeCpuJob.resume(plan, inventory, delivered, expected, received);
                resumed.preserveUnknownRoot(pending);
                ae2e$hugeContext().hugeJob(resumed);
                this.finalOutput = plan.rootOutput();
                this.isComplete = false;
                this.ae2e$pendingHugeResume = null;
                this.ae2e$resumeInventory = null;
                this.ae2e$resumeErrorLogged = false;
                this.ae2e$resumeAttempts = 0;
                prepareElapsedTime();
                markDirty();
                updateCPU();
                AE2Enhanced.LOGGER.info("[HugeCPU] 已恢复中断作业: {} 步", plan.steps().size());
                return;
            } catch (RuntimeException exception) {
                AE2Enhanced.LOGGER.error("[HugeCPU] 恢复作业失败，转入退款", exception);
            }
        } else if (this.ae2e$resumeAttempts < RESUME_RETRY_TICKS) {
            return;
        }
        this.ae2e$pendingHugeResume = null;
        this.ae2e$resumeInventory = null;
        this.ae2e$resumeAttempts = 0;
        this.ae2e$resumeErrorLogged = false;
        if (this.ae2e$recovery == null) {
            this.ae2e$recovery = inventory;
        } else {
            ae2e$mergeRecovery(inventory);
        }
        if (this.myLastLink != null) {
            this.myLastLink.cancel();
            this.myLastLink = null;
        }
        this.isComplete = true;
        this.finalOutput = null;
        this.requestingPlayerUUID = null;
        AE2Enhanced.LOGGER.warn("[HugeCPU] 无法重建中断作业，库存转入退款队列");
        markDirty();
    }
}

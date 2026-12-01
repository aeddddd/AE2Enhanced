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
import com.github.aeddddd.ae2enhanced.storage.HugeStockSource;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.nbt.NBTTagCompound;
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
    private NBTTagCompound ae2e$pendingHugeResume;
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
    public boolean push(ICraftingPatternDetails details, InventoryCrafting table) {
        if (this.ae2e$cache == null) {
            return false;
        }
        List<ICraftingMedium> mediums = ((ICraftingGridCacheAccess) this.ae2e$cache)
                .ae2enhanced$getMediumsMemo(details);
        for (ICraftingMedium medium : mediums) {
            if (medium == null || medium.isBusy()) {
                continue;
            }
            if (medium.pushPattern(details, table)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void markCpuDirty() {
        markDirty();
    }

    @Override
    public BigInteger deliverFinal(IAEItemStack delivered) {
        IAEItemStack leftover = delivered;
        if (this.myLastLink instanceof CraftingLink) {
            leftover = ((CraftingLink) this.myLastLink).injectItems(delivered.copy(), Actionable.MODULATE);
        }
        if (leftover != null && leftover.getStackSize() > 0) {
            IGrid grid = getGrid();
            if (grid != null) {
                IStorageGrid storage = grid.getCache(IStorageGrid.class);
                // 交付回落不能被本 CPU 的 canAccept/inject 重新吞回作业库存。
                HugeCpuJob job = ae2e$huge();
                if (job != null) {
                    job.beginRootDelivery();
                }
                try {
                    leftover = storage.getInventory(AEApi.instance().storage()
                            .getStorageChannel(IItemStorageChannel.class))
                            .injectItems(leftover, Actionable.MODULATE, this.machineSrc);
                } finally {
                    if (job != null) {
                        job.endRootDelivery();
                    }
                }
            }
        }
        return leftover == null ? BigInteger.ZERO
                : BigInteger.valueOf(Math.max(0L, leftover.getStackSize()));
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
            ae2e$hugeContext().resources().recordKey(BlockReason.Code.CAPACITY_LIMIT,
                    ResourceKey.from(job.rootOutput()), getWorldTime(), null, 0L);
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
                this.ae2e$recovery = job.inventory();
                AE2Enhanced.LOGGER.error("[HugeCPU] 取消退款被拒收，已保存待重试: {}", rejected);
            }
        } else {
            this.ae2e$recovery = job.inventory();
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

    @Inject(method = "submitJob", at = @At("HEAD"), cancellable = true)
    private void ae2e$submitHuge(IGrid grid, ICraftingJob job, IActionSource src,
            ICraftingRequester requestingMachine, CallbackInfoReturnable<ICraftingLink> cir) {
        if (!(job instanceof ImCraftingJob)) {
            return;
        }
        ResolvedPlan plan = ((ImCraftingJob) job).resolvedPlan();
        if (plan == null || plan.longProjectionAvailable()) {
            return;
        }
        if (!this.isComplete || ae2e$huge() != null || !this.tasks.isEmpty() || !this.waitingFor.isEmpty()
                || grid == null || this.availableStorage < job.getByteTotal()) {
            cir.setReturnValue(null);
            return;
        }
        HugeCpuPlan view = HugeCpuPlans.of(plan);
        List<HugeStockSource> sources = Collections.singletonList(GridHugeStockFactory.fromGrid(grid));
        HugeCpuExecutionService.SubmitResult result = HugeCpuExecutionService.submit(view, sources, src);
        if (!result.started()) {
            if (result.recovery() != null && !result.recovery().isEmpty()) {
                if (this.ae2e$recovery == null) {
                    this.ae2e$recovery = result.recovery();
                } else {
                    this.ae2e$recovery.mergeFrom(result.recovery());
                }
            }
            ResourceKey key = ResourceKey.from(job.getOutput());
            ae2e$hugeContext().resources().recordKey(BlockReason.Code.CAPACITY_LIMIT, key, getWorldTime(), null, 0L);
            AE2Enhanced.LOGGER.warn("[HugeCPU] 提交失败: {} 缺料 {} 拒收 {}",
                    result.failure(), result.missing(), result.rejected());
            cir.setReturnValue(null);
            return;
        }
        this.ae2e$recovery = result.recovery();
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
        HugeCpuExecutionService.tick(this, huge);
    }

    /**
     * Huge 作业不填充原生 {@code waitingFor}，介质产物回灌会先经过
     * {@code CraftingGridCache.canAccept}；只对本作业已登记的待回收产物放行，
     * 其余情况保持原生 waitingFor 语义。SIMULATE 与 MODULATE 共用本判定。
     */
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
    private void ae2e$tickRecovery() {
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
            IAEItemStack template = appeng.util.item.AEItemStack.fromItemStack(entry.getKey().toItemStack());
            if (template == null) {
                rejected.put(entry.getKey(), entry.getValue());
                continue;
            }
            HugeCount left = source.injectStock(template, entry.getValue(), this.machineSrc);
            HugeCount accepted = entry.getValue().subtract(left);
            if (!accepted.isZero()) {
                recovery.extractStock(template, accepted, Actionable.MODULATE, this.machineSrc);
                acceptedAny = true;
            }
            if (!left.isZero()) {
                rejected.put(entry.getKey(), left);
            }
        }
        } finally {
            if (activeJob != null) {
                activeJob.endRootDelivery();
            }
        }
        if (rejected.isEmpty()) {
            this.ae2e$recovery = null;
            this.ae2e$recoveryRefused = null;
            markDirty();
            return;
        }
        Map<ResourceKey, HugeCount> previous = this.ae2e$recoveryRefused;
        boolean stateChanged = !rejected.equals(previous);
        if (stateChanged) {
            this.ae2e$recoveryRefused = new TreeMap<>(rejected);
            AE2Enhanced.LOGGER.error("[HugeCPU] 恢复退款仍被拒收（每 {} tick 重试，拒绝状态变化时记录）: {}",
                    RECOVERY_RETRY_TICKS, rejected);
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
        if (ae2e$huge() != null) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "writeToNBT", at = @At("RETURN"), order = 1050)
    private void ae2e$writeHugeState(NBTTagCompound data, CallbackInfo ci) {
        HugeCpuJob job = ae2e$huge();
        if (job != null) {
            data.setTag(HugeCpuJobCodec.KEY, HugeCpuJobCodec.write(job));
        } else if (this.ae2e$pendingHugeResume != null) {
            data.setTag(HugeCpuJobCodec.KEY, this.ae2e$pendingHugeResume.copy());
        }
        if (this.ae2e$recovery != null) {
            data.setTag("ae2eHugeRecovery", this.ae2e$recovery.writeNbt());
        }
    }

    @Inject(method = "readFromNBT", at = @At("RETURN"), order = 1050)
    private void ae2e$readHugeState(NBTTagCompound data, CallbackInfo ci) {
        if (HugeCpuJobCodec.present(data.getCompoundTag(HugeCpuJobCodec.KEY))) {
            this.ae2e$pendingHugeResume = data.getCompoundTag(HugeCpuJobCodec.KEY).copy();
            this.ae2e$resumeAttempts = 0;
            this.isComplete = true;
            this.finalOutput = null;
            this.requestingPlayerUUID = null;
            AE2Enhanced.LOGGER.info("[HugeCPU] 检测到中断的 Huge 作业，等待网络样板重新绑定");
        }
        // pending 作业与 recovery 队列可以同时存在，不能因前者提前返回而丢后者。
        if (data.hasKey("ae2eHugeRecovery")) {
            try {
                HugeCpuInventory recovery = new HugeCpuInventory();
                recovery.readNbt(data.getCompoundTag("ae2eHugeRecovery"));
                this.ae2e$recovery = recovery;
            } catch (RuntimeException exception) {
                AE2Enhanced.LOGGER.error("[HugeCPU] 无法读取 Huge 退款队列，保留原始 NBT 待人工处理", exception);
            }
        }
    }

    @Unique
    private void ae2e$tryResume(IGrid grid) {
        if (grid == null || ae2e$huge() != null) {
            return;
        }
        NBTTagCompound pending = this.ae2e$pendingHugeResume;
        HugeCpuInventory inventory = HugeCpuJobCodec.readInventory(pending);
        if (inventory == null) {
            if (!this.ae2e$resumeErrorLogged) {
                this.ae2e$resumeErrorLogged = true;
                AE2Enhanced.LOGGER.error("[HugeCPU] 中断作业的整单库存无法读取，保留原始 NBT 等待人工处理");
            }
            return;
        }
        ICraftingGrid crafting = grid.getCache(ICraftingGrid.class);
        HugeCpuPlan plan = crafting instanceof CraftingGridAccess
                ? HugeCpuPlanCodec.read(pending, (CraftingGridAccess) crafting) : null;
        if (plan != null) {
            try {
                ae2e$hugeContext().hugeJob(HugeCpuJob.begin(plan, inventory,
                        HugeCpuJobCodec.readDeliveredRoot(pending)));
                this.finalOutput = plan.rootOutput();
                this.isComplete = false;
                this.ae2e$pendingHugeResume = null;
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
        } else if (++this.ae2e$resumeAttempts < RESUME_RETRY_TICKS) {
            // 网络样板缓存可能尚未重建；等待重试而不是立即退款。
            return;
        }
        this.ae2e$pendingHugeResume = null;
        this.ae2e$resumeAttempts = 0;
        this.ae2e$resumeErrorLogged = false;
        if (this.ae2e$recovery == null) {
            this.ae2e$recovery = inventory;
        } else {
            this.ae2e$recovery.mergeFrom(inventory);
        }
        if (this.myLastLink != null) {
            this.myLastLink.cancel();
            this.myLastLink = null;
        }
        this.isComplete = true;
        this.finalOutput = null;
        this.requestingPlayerUUID = null;
        AE2Enhanced.LOGGER.warn("[HugeCPU] 无法重建中断作业，库存转入退款队列");
    }
}

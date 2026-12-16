package com.github.aeddddd.ae2enhanced.mixin.late.ae2;

import appeng.api.config.Actionable;
import appeng.api.networking.crafting.ICraftingJob;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.container.AEBaseContainer;
import appeng.container.guisync.GuiSync;
import appeng.container.implementations.ContainerCraftConfirm;
import appeng.core.sync.GuiBridge;
import appeng.crafting.CraftingJob;
import appeng.helpers.WirelessTerminalGuiObject;
import appeng.util.Platform;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.client.gui.planview.PlanStatsAccess;
import com.github.aeddddd.ae2enhanced.guiapi.GuiCatalog;
import com.github.aeddddd.ae2enhanced.item.ItemOmniWirelessTerminalBase;
import com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanDisplayHook;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanExactInfo;
import com.github.aeddddd.ae2enhanced.network.packet.PacketCraftPlanTotals;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanInfo;
import com.github.aeddddd.ae2enhanced.specialcrafting.packet.PacketSpecialPlanExact;
import com.github.aeddddd.ae2enhanced.specialcrafting.packet.SpecialPlanExactCodec;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import javax.annotation.Nullable;
import java.util.List;
import java.util.concurrent.Future;

/** 把计划涉及的不同样板数与合成目标同步到计划统计面板。 */
@Mixin(value = ContainerCraftConfirm.class, remap = false)
public abstract class MixinContainerCraftConfirm implements PlanStatsAccess {

    @Shadow
    private ICraftingJob result;

    @Unique
    @GuiSync(93)
    public int ae2e$patternCount = -1;

    @Unique
    @GuiSync(94)
    public String ae2e$targetName = "";

    @Unique
    @GuiSync(96)
    public int ae2e$unresolvedUnits;

    @Unique
    @Nullable
    private ICraftingJob ae2e$exactSentResult;
    @Unique
    private long ae2e$confirmStart;
    @Unique
    private long ae2e$extractionTime;
    @Unique
    private long ae2e$exactTime;
    @Unique
    private int ae2e$extractions;

    // AE2-UEL 0.56.7 第四次写入是模拟提取后的缺料数，前三次是库存、合成及空提取。
    @WrapOperation(method = "func_75142_b", at = @At(value = "INVOKE", ordinal = 3,
            target = "Lappeng/api/storage/data/IAEItemStack;setStackSize(J)Lappeng/api/storage/data/IAEStack;"))
    private IAEStack<IAEItemStack> ae2e$projectShortage(IAEItemStack key, long missing,
            Operation<IAEStack<IAEItemStack>> original) {
        long projected = result instanceof ImCraftingJob
                ? ((ImCraftingJob) result).displayShortage(key, missing) : missing;
        return original.call(key, projected);
    }

    /**
     * 在原生 result 首次从 Future 取出时发送一次精确附加包。
     *
     * <p>不读取 {@code player.openContainer}，也不依赖 result 字段在下个 tick 仍存在；
     * windowId 直接来自本容器。同一容器对同一 result 只发送一次。</p>
     */
    @WrapOperation(method = "func_75142_b", at = @At(value = "INVOKE",
            target = "Ljava/util/concurrent/Future;get()Ljava/lang/Object;"))
    private Object ae2e$captureResultForExact(Future<?> future, Operation<Object> original) {
        Object value = original.call(future);
        if (value instanceof ICraftingJob) {
            if (value instanceof ImCraftingJob && Boolean.getBoolean("ae2e.imDebug")) {
                ae2e$confirmStart = System.nanoTime();
                ae2e$extractions = 0;
                ae2e$extractionTime = 0L;
            }
            ae2e$sendExactPlanOnce((ICraftingJob) value);
            if (ae2e$confirmStart != 0L) ae2e$exactTime = System.nanoTime() - ae2e$confirmStart;
        }
        return value;
    }

    @WrapOperation(method = "func_75142_b", at = @At(value = "INVOKE",
            target = "Lappeng/api/storage/IMEMonitor;extractItems(Lappeng/api/storage/data/IAEStack;Lappeng/api/config/Actionable;Lappeng/api/networking/security/IActionSource;)Lappeng/api/storage/data/IAEStack;"))
    private IAEStack<?> ae2e$measureExtraction(IMEMonitor<?> monitor, IAEStack<?> input, Actionable mode,
            IActionSource source, Operation<IAEStack<?>> original) {
        long start = ae2e$confirmStart == 0L ? 0L : System.nanoTime();
        try {
            return original.call(monitor, input, mode, source);
        } finally {
            if (start != 0L) {
                ae2e$extractions++;
                ae2e$extractionTime += System.nanoTime() - start;
            }
        }
    }

    @Inject(method = "func_75142_b", at = @At("RETURN"))
    private void ae2e$finishProfile(CallbackInfo ci) {
        if (ae2e$confirmStart != 0L) {
            long elapsed = System.nanoTime() - ae2e$confirmStart;
            ae2e$confirmStart = 0L;
            AE2Enhanced.LOGGER.info("[IM profile] {} ms: confirm={} exactSync={} extract={} calls={}",
                    ae2e$exactSentResult.getOutput(), elapsed / 1000000L, ae2e$exactTime / 1000000L,
                    ae2e$extractionTime / 1000000L, ae2e$extractions);
        }
    }

    @Unique
    private void ae2e$sendExactPlanOnce(ICraftingJob job) {
        if (job == null || job == this.ae2e$exactSentResult) {
            return;
        }
        this.ae2e$exactSentResult = job;
        if (!(job instanceof CraftingJob)) {
            return;
        }
        try {
            AEBaseContainer self = (AEBaseContainer) (Object) this;
            EntityPlayer player = self.getPlayerInv().player;
            if (!(player instanceof EntityPlayerMP)) {
                return;
            }
            long planId = SpecialPlanDisplayHook.nextPlanId();
            if (job instanceof ImCraftingJob) {
                ImCraftingJob im = (ImCraftingJob) job;
                if (im.resolvedPlan() != null) {
                    try {
                        AE2Enhanced.network.sendTo(new PacketCraftPlanTotals(self.windowId, planId, im.requested(),
                                im.resolvedPlan().byteTotal()), (EntityPlayerMP) player);
                    } catch (RuntimeException failure) {
                        AE2Enhanced.LOGGER.warn("[AE2E] 无法同步 IM 订单与字节统计", failure);
                    }
                }
            }
            SpecialPlanExactInfo exact = SpecialPlanExactInfo.compute((CraftingJob) job);
            byte[] payload = SpecialPlanExactCodec.encode(exact);
            List<PacketSpecialPlanExact> packets = PacketSpecialPlanExact.split(self.windowId, planId, payload);
            for (PacketSpecialPlanExact packet : packets) {
                AE2Enhanced.network.sendTo(packet, (EntityPlayerMP) player);
            }
        } catch (Throwable t) {
            AE2Enhanced.LOGGER.debug("[AE2E] 精确计划附加包发送失败: {}", t.toString());
        }
    }

    @Inject(method = "func_75142_b", at = @At("HEAD"))
    private void ae2e$syncPlanStats(CallbackInfo ci) {
        if (this.result == null) {
            this.ae2e$unresolvedUnits = 0;
            return;
        }
        try {
            this.ae2e$unresolvedUnits = this.result instanceof ImCraftingJob
                    ? ((ImCraftingJob) this.result).unresolvedUnits() : 0;
            IAEItemStack output = this.result.getOutput();
            if (output != null) {
                ItemStack display = output.asItemStackRepresentation();
                this.ae2e$targetName = display == null || display.isEmpty()
                        ? "" : display.getDisplayName();
            }
            if (this.result instanceof CraftingJob) {
                this.ae2e$patternCount = SpecialPlanInfo.patternTypeCount(
                        (CraftingJob) this.result);
            }
        } catch (Throwable ignored) {
            // 统计同步失败不能影响计划界面。
        }
    }

    /**
     * 下单成功后 AE2 直接用终端的 {@code GuiBridge} 重开界面；全能终端没有自己的桥，
     * 会退回普通无线终端。这里按真实槽位把它改回拼接终端。
     */
    @Redirect(method = "startJob", at = @At(value = "INVOKE",
            target = "Lappeng/util/Platform;openGUI(Lnet/minecraft/entity/player/EntityPlayer;ILappeng/core/sync/GuiBridge;Z)V"))
    private void ae2e$reopenOmniTerminal(EntityPlayer player, int slot, GuiBridge gui, boolean isBauble) {
        if (gui == GuiBridge.GUI_WIRELESS_TERM && ae2e$isOmniTerminal()) {
            player.openGui(AE2Enhanced.instance, GuiCatalog.GUI_SPLICED_TERMINAL, player.world,
                    slot, isBauble ? 1 : 0, 0);
            return;
        }
        Platform.openGUI(player, slot, gui, isBauble);
    }

    @Unique
    private boolean ae2e$isOmniTerminal() {
        Object target = ((AEBaseContainer) (Object) this).getTarget();
        return target instanceof WirelessTerminalGuiObject
                && ((WirelessTerminalGuiObject) target).getItemStack().getItem()
                instanceof ItemOmniWirelessTerminalBase;
    }

    @Override
    public int ae2e$patternCountValue() {
        return this.ae2e$patternCount;
    }

    @Override
    public String ae2e$targetNameValue() {
        return this.ae2e$targetName;
    }

    @Override
    public int ae2e$unresolvedUnitsValue() {
        return this.ae2e$unresolvedUnits;
    }

    @Override
    public IAEItemStack ae2e$targetStackValue() {
        return this.result == null ? null : this.result.getOutput();
    }

}

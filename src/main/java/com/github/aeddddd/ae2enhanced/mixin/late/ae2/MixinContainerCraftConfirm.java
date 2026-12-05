package com.github.aeddddd.ae2enhanced.mixin.late.ae2;

import appeng.api.networking.crafting.ICraftingJob;
import appeng.api.storage.data.IAEItemStack;
import appeng.container.AEBaseContainer;
import appeng.crafting.CraftingJob;
import appeng.container.guisync.GuiSync;
import appeng.container.implementations.ContainerCraftConfirm;
import appeng.core.sync.GuiBridge;
import appeng.helpers.WirelessTerminalGuiObject;
import appeng.util.Platform;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.client.gui.planview.PlanStatsAccess;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCraftingJob;
import com.github.aeddddd.ae2enhanced.specialcrafting.ImCraftingJob;
import com.github.aeddddd.ae2enhanced.guiapi.GuiCatalog;
import com.github.aeddddd.ae2enhanced.item.ItemOmniWirelessTerminalBase;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanInfo;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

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
    @GuiSync(95)
    public boolean ae2e$hugeSubmission;

    @Unique
    @GuiSync(96)
    public int ae2e$unresolvedUnits;

    @Inject(method = "func_75142_b", at = @At("HEAD"))
    private void ae2e$syncPlanStats(CallbackInfo ci) {
        if (this.result == null) {
            this.ae2e$hugeSubmission = false;
            this.ae2e$unresolvedUnits = 0;
            return;
        }
        try {
            this.ae2e$hugeSubmission = this.result instanceof HugeCraftingJob
                    && ((HugeCraftingJob) this.result).isHugeSubmission();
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

    @WrapOperation(method = "startJob", at = @At(value = "INVOKE",
            target = "Lappeng/container/implementations/ContainerCraftConfirm;isSimulation()Z"))
    private boolean ae2e$allowHugeStart(ContainerCraftConfirm self, Operation<Boolean> original) {
        return this.ae2e$hugeSubmission ? false : original.call(self);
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
    public boolean ae2e$hugeSubmissionValue() {
        return this.ae2e$hugeSubmission;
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
}

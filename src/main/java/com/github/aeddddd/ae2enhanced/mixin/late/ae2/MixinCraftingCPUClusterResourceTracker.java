package com.github.aeddddd.ae2enhanced.mixin.late.ae2;

import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingJob;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.networking.security.IActionSource;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import com.github.aeddddd.ae2enhanced.crafting.CraftingCpuAdapter;
import com.github.aeddddd.ae2enhanced.crafting.CraftingResourceStatusService;
import net.minecraft.nbt.NBTTagCompound;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = CraftingCPUCluster.class, remap = false)
public abstract class MixinCraftingCPUClusterResourceTracker {
    @Inject(method = "submitJob", at = @At("RETURN"))
    private void ae2e$capturePlan(IGrid grid, ICraftingJob job, IActionSource source,
            ICraftingRequester requester, CallbackInfoReturnable<ICraftingLink> cir) {
        CraftingResourceStatusService.submitted((CraftingCPUCluster) (Object) this, cir.getReturnValue());
    }

    @Inject(method = {"completeJob", "cancel"}, at = @At("HEAD"), order = 1100)
    private void ae2e$clearPlan(CallbackInfo ci) {
        CraftingResourceStatusService.finished(CraftingCpuAdapter.of(this).context());
    }

    @Inject(method = "readFromNBT", at = @At("RETURN"), order = 1100)
    private void ae2e$clearVolatilePlan(NBTTagCompound data, CallbackInfo ci) {
        CraftingResourceStatusService.finished(CraftingCpuAdapter.of(this).context());
    }
}

package com.github.aeddddd.ae2enhanced.mixin.late.ae2;

import appeng.api.networking.IGrid;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.me.cache.CraftingGridCache;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import com.github.aeddddd.ae2enhanced.crafting.CpuExecutionSemantics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 原生 CPU 容量与执行配额配置桥接。 */
@Mixin(value = CraftingCPUCluster.class, remap = false)
public abstract class MixinCraftingCPUClusterSemantics {
    @Shadow
    private int remainingOperations;
    @Shadow
    private int[] usedOps;
    @Unique
    private int ae2e$tickStart;
    @Unique
    private int ae2e$previousUsed0;
    @Unique
    private int ae2e$previousUsed1;

    @Redirect(method = "submitJob", at = @At(value = "FIELD",
            target = "Lappeng/me/cluster/implementations/CraftingCPUCluster;availableStorage:J",
            opcode = org.objectweb.asm.Opcodes.GETFIELD))
    private long ae2e$submissionCapacity(CraftingCPUCluster cluster) {
        return CpuExecutionSemantics.submissionCapacity(cluster.getAvailableStorage());
    }

    @Inject(method = "updateCraftingLogic", at = @At(value = "FIELD",
            target = "Lappeng/me/cluster/implementations/CraftingCPUCluster;remainingOperations:I",
            opcode = org.objectweb.asm.Opcodes.PUTFIELD, ordinal = 0, shift = At.Shift.AFTER))
    private void ae2e$applySpeedMode(IGrid grid, IEnergyGrid energy, CraftingGridCache cache, CallbackInfo ci) {
        ae2e$tickStart = remainingOperations;
        ae2e$previousUsed0 = usedOps[0];
        ae2e$previousUsed1 = usedOps[1];
        remainingOperations = CpuExecutionSemantics.operationsForTick(remainingOperations);
    }

    @Inject(method = "updateCraftingLogic", at = @At("RETURN"))
    private void ae2e$restoreOperationBookkeeping(IGrid grid, IEnergyGrid energy, CraftingGridCache cache,
            CallbackInfo ci) {
        remainingOperations = CpuExecutionSemantics.finishTick(ae2e$tickStart, remainingOperations,
                ae2e$previousUsed0, ae2e$previousUsed1, usedOps);
    }
}

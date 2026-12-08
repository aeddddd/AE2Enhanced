package com.github.aeddddd.ae2enhanced.mixin.late.ae2;

import appeng.api.networking.IGridNode;
import appeng.api.networking.security.IActionHost;
import appeng.container.AEBaseContainer;
import appeng.container.implementations.ContainerCraftConfirm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 合成确认界面挂机保护：目标节点缺失时跳过同步。
 */
@Mixin(value = ContainerCraftConfirm.class, remap = false)
public abstract class MixinContainerCraftConfirmGuard {

    @Inject(method = "func_75142_b", at = @At("HEAD"), cancellable = true)
    private void ae2e$skipSyncWhenTargetNodeMissing(CallbackInfo ci) {
        Object target = ((AEBaseContainer) (Object) this).getTarget();
        if (target == null) {
            ci.cancel();
            return;
        }
        if (target instanceof IActionHost) {
            IGridNode node = ((IActionHost) target).getActionableNode();
            if (node == null || node.getGrid() == null) {
                ci.cancel();
            }
        }
    }
}

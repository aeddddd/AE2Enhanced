package com.github.aeddddd.ae2enhanced.mixin.late.ae2;

import appeng.api.networking.IGridNode;
import appeng.api.networking.security.IActionHost;
import appeng.container.AEBaseContainer;
import appeng.container.implementations.ContainerInterfaceTerminal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 接口终端挂机保护：无线终端离开区块/失去可用节点后，跳过同步而不是让
 * {@code getActionableNode()} 的空值继续传到后续处理器里解引用。
 *
 * <p>原生方法本身对 {@code IActionHost} 做了空判断，但该目标同时被多个第三方
 * Mixin 织入；只要某个处理器在节点失效后仍读取节点就会在玩家 tick 里崩溃。
 * 高优先级 HEAD 取消可以保证整条注入链都不再执行。</p>
 */
@Mixin(value = ContainerInterfaceTerminal.class, remap = false, priority = 2000)
public abstract class MixinContainerInterfaceTerminalGuard {

    @Inject(method = "func_75142_b", at = @At("HEAD"), cancellable = true)
    private void ae2e$skipSyncWhenActionNodeMissing(CallbackInfo ci) {
        Object target = ((AEBaseContainer) (Object) this).getTarget();
        if (!(target instanceof IActionHost)) {
            ci.cancel();
            return;
        }
        IGridNode node = ((IActionHost) target).getActionableNode();
        if (node == null) {
            ci.cancel();
        }
    }
}

package com.github.aeddddd.ae2enhanced.mixin.late.ae2;

import appeng.util.item.AEStack;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 非负库存采用饱和加减；AE2 显式写入的负基数是有符号差量，保留原生运算。 */
@Mixin(value = AEStack.class, remap = false)
public abstract class MixinAEStackSaturation {

    @Inject(method = "reset", at = @At("HEAD"))
    private void ae2e$clearOnReset(CallbackInfoReturnable<?> cir) {
        // reset 后聚合只剩下裸 long，不能把被截断的和伪装成精确载体。
        setCarrier(null);
    }

    @Inject(method = "setStackSize", at = @At("HEAD"))
    private void ae2e$clearOnSet(long size, CallbackInfoReturnable<?> cir) {
        HugeCount current = carrier();
        if (current != null) {
            setCarrier(size < 0L ? null : HugeCount.of(size));
        }
    }

    @Inject(method = "incStackSize", at = @At("HEAD"), cancellable = true)
    private void ae2e$saturateIncrement(long amount, CallbackInfo ci) {
        AEStack<?> self = (AEStack<?>) (Object) this;
        // FluidHandlerAdapter.InventoryCache 先把旧值取负，再加新值求净变化。
        if (self.getStackSize() < 0L) return;
        HugeCount carrier = carrier();
        self.setStackSize(HugeCount.saturatingAdd(self.getStackSize(), amount));
        if (carrier != null) {
            setCarrier(HugeCount.applyDelta(carrier, amount));
        }
        ci.cancel();
    }

    @Inject(method = "decStackSize", at = @At("HEAD"), cancellable = true)
    private void ae2e$saturateDecrement(long amount, CallbackInfo ci) {
        AEStack<?> self = (AEStack<?>) (Object) this;
        if (self.getStackSize() < 0L) return;
        HugeCount carrier = carrier();
        self.setStackSize(HugeCount.saturatingSubtract(self.getStackSize(), amount));
        if (carrier != null) {
            setCarrier(HugeCount.applySubtract(carrier, amount));
        }
        ci.cancel();
    }

    private HugeCount carrier() {
        return this instanceof HugeStackView ? ((HugeStackView) this).ae2e$hugeCount() : null;
    }

    private void setCarrier(HugeCount count) {
        if (this instanceof HugeStackView) {
            ((HugeStackView) this).ae2e$setHugeCount(count);
        }
    }
}

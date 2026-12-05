package com.github.aeddddd.ae2enhanced.mixin.late.ae2;

import appeng.util.item.AEStack;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** AE2 聚合的裸 long 加减改为饱和：多来源求和不得回绕成负数，扣减不得低于 0。 */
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

package com.github.aeddddd.ae2enhanced.mixin.late.ae2;

import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 给 AEItemStack 附加内存级精确数量；不改 NBT/数据包布局。 */
@Mixin(value = AEItemStack.class, remap = false)
public abstract class MixinAEItemStack implements HugeStackView {

    @Unique
    private HugeCount ae2e$hugeCount;
    @Unique
    private HugeCount ae2e$addBase;

    @Override
    public HugeCount ae2e$hugeCount() {
        return this.ae2e$hugeCount;
    }

    @Override
    public void ae2e$setHugeCount(HugeCount count) {
        this.ae2e$hugeCount = count;
    }

    @Inject(method = "copy", at = @At("RETURN"))
    private void ae2e$copyHugeCount(CallbackInfoReturnable<IAEItemStack> cir) {
        IAEItemStack copy = cir.getReturnValue();
        if (copy instanceof HugeStackView) {
            ((HugeStackView) copy).ae2e$setHugeCount(this.ae2e$hugeCount);
        }
    }

    @Inject(method = "add", at = @At("HEAD"))
    private void ae2e$captureAddBase(IAEItemStack other, CallbackInfo ci) {
        this.ae2e$addBase = this.ae2e$hugeCount != null
                ? this.ae2e$hugeCount
                : HugeCount.of(((AEItemStack) (Object) this).getStackSize());
    }

    @Inject(method = "add", at = @At("RETURN"))
    private void ae2e$mergeHugeCount(IAEItemStack other, CallbackInfo ci) {
        HugeCount base = this.ae2e$addBase;
        this.ae2e$addBase = null;
        if (other == null) {
            return;
        }
        HugeCount addition = other instanceof HugeStackView
                ? ((HugeStackView) other).ae2e$hugeCount()
                : HugeCount.of(other.getStackSize());
        if (base == null && addition == null) {
            return;
        }
        this.ae2e$hugeCount = (base == null ? HugeCount.ZERO : base)
                .add(addition == null ? HugeCount.ZERO : addition);
    }
}

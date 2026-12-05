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
    /** add 执行前的裸 long 数量；只在自身没有精确载体时用于判断 long 加法是否溢出。 */
    @Unique
    private long ae2e$addBaseLong;
    @Unique
    private HugeCount ae2e$addBaseHuge;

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
        // 已有载体时精确值以载体为准；只有没有载体时才需要裸 long 判断是否溢出。
        this.ae2e$addBaseLong = this.ae2e$hugeCount == null
                ? ((AEItemStack) (Object) this).getStackSize()
                : 0L;
        this.ae2e$addBaseHuge = this.ae2e$hugeCount;
    }

    @Inject(method = "add", at = @At("RETURN"))
    private void ae2e$mergeHugeCount(IAEItemStack other, CallbackInfo ci) {
        long baseLong = this.ae2e$addBaseLong;
        this.ae2e$addBaseLong = 0L;
        if (other == null) {
            return;
        }
        HugeCount base = this.ae2e$addBaseHuge;
        this.ae2e$addBaseHuge = null;
        HugeCount addition = other instanceof HugeStackView
                ? ((HugeStackView) other).ae2e$hugeCount()
                : null;
        if (base != null) {
            if (addition != null) {
                this.ae2e$hugeCount = base.add(addition);
            } else {
                long delta = other.getStackSize();
                this.ae2e$hugeCount = delta < 0L ? HugeCount.applyDelta(base, delta) : base.add(delta);
            }
            return;
        }
        if (addition == null) {
            long additionLong = other.getStackSize();
            // 负增量/负基数走 AE2 原生 long 语义（diff、扣减式 add 会传负数），不能转 HugeCount。
            if (baseLong < 0L || additionLong < 0L) {
                return;
            }
            // 双方都无载体且 long 加法不溢出时，AE2 的裸 long 即精确值，保持不变、不分配。
            if (baseLong <= Long.MAX_VALUE - additionLong) {
                return;
            }
            // 只有真正溢出才记录精确和。
            this.ae2e$hugeCount = HugeCount.of(baseLong).add(additionLong);
            return;
        }
        if (baseLong < 0L) {
            this.ae2e$hugeCount = null;
        } else {
            this.ae2e$hugeCount = addition.add(baseLong);
        }
    }
}

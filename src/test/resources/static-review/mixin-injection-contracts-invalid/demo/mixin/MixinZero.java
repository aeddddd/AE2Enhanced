
package demo.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

@Mixin(targets = "demo.Zero", remap = false)
public abstract class MixinZero {
    @Inject(method = "tick", at = @At("HEAD"))
    private void zeroHandler(Object ci) {
    }
}

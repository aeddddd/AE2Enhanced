
package demo.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(targets = "demo.Target", remap = false)
public abstract class MixinGood {
    // @Inject(method = "ghost", at = @At("HEAD"))
    @Inject(method = "run", at = @At("HEAD"), require = 0)
    private void goodInject(Object ci) {
    }

    @Redirect(method = "run", at = @At(value = "INVOKE", target = "Ldemo/Call;x()V"), require = 0)
    private void goodRedirect(Object call) {
    }
}

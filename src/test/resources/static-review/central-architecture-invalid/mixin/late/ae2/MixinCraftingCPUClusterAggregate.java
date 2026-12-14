package demo.mixin.late.ae2;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

@Mixin(targets = "demo.Unrelated", remap = false, priority = Priorities.UNKNOWN)
public abstract class MixinCraftingCPUClusterAggregate {
    @Inject(method = "executeCrafting", at = @At("HEAD"))
    private void handler(Object ci) {
    }
}

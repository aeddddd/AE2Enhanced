
package demo.mixin.late.ae2;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

@Mixin(targets = "appeng.me.cluster.implementations.CraftingCPUCluster", remap = false)
public abstract class MixinCraftingCPUClusterBatch {
    // @Inject(method = "executeCrafting", at = @At("HEAD"))
    @Inject(method = "executeCrafting", at = @At(value = "HEAD", shift = At.Shift.AFTER))
    private void handler(Object ci) {
    }
}

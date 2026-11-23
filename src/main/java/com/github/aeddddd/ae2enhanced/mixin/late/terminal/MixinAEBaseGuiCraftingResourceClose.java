package com.github.aeddddd.ae2enhanced.mixin.late.terminal;

import appeng.client.gui.AEBaseGui;
import appeng.client.gui.implementations.GuiCraftingCPU;
import com.github.aeddddd.ae2enhanced.client.crafting.CraftingResourceClientCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = AEBaseGui.class, remap = false)
public abstract class MixinAEBaseGuiCraftingResourceClose {
    @Inject(method = "func_146281_b", at = @At("HEAD"))
    private void ae2e$closeResourceSnapshot(CallbackInfo ci) {
        if ((Object) this instanceof GuiCraftingCPU) {
            CraftingResourceClientCache.open();
        }
    }
}

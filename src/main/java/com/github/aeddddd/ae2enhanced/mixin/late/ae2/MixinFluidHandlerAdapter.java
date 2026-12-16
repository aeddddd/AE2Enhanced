package com.github.aeddddd.ae2enhanced.mixin.late.ae2;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.data.IAEFluidStack;
import appeng.fluids.parts.FluidHandlerAdapter;
import com.github.aeddddd.ae2enhanced.storage.FluidBusInsertion;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = FluidHandlerAdapter.class, remap = false)
public abstract class MixinFluidHandlerAdapter {
    @WrapMethod(method = "injectItems(Lappeng/api/storage/data/IAEFluidStack;Lappeng/api/config/Actionable;Lappeng/api/networking/security/IActionSource;)Lappeng/api/storage/data/IAEFluidStack;")
    private IAEFluidStack ae2e$limitForgeOffer(IAEFluidStack input, Actionable mode, IActionSource source,
            Operation<IAEFluidStack> original) {
        return FluidBusInsertion.insert(input, chunk -> original.call(chunk, mode, source));
    }
}

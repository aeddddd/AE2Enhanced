package com.github.aeddddd.ae2enhanced.mixin.late.ae2;

import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IItemList;
import appeng.me.cache.SecurityCache;
import appeng.me.storage.NetworkInventoryHandler;
import com.github.aeddddd.ae2enhanced.crafting.CreativeSourceService;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(value = NetworkInventoryHandler.class, remap = false)
@SuppressWarnings({"rawtypes", "unchecked"})
public abstract class MixinNetworkInventoryHandlerCreativeSource<T extends IAEStack<T>> {
    @Shadow
    private SecurityCache security;

    @WrapMethod(method = "getAvailableItems")
    private IItemList<T> ae2e$captureCreativeSources(IItemList<T> out, Operation<IItemList<T>> original) {
        CreativeSourceService.begin();
        try {
            return original.call(out);
        } finally {
            CreativeSourceService.finish(security.getGrid());
        }
    }
}

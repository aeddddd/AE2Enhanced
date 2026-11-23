package com.github.aeddddd.ae2enhanced.mixin.late.accessor;

import net.minecraft.inventory.Container;
import net.minecraft.inventory.IContainerListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

@Mixin(value = Container.class, remap = true)
public interface IContainerListenersAccessor {
    @Accessor("listeners")
    List<IContainerListener> ae2e$listeners();
}

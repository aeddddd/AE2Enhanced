package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.storage.data.IAEFluidStack;
import java.util.function.Function;

/** Forge 一次只能接收 int mB。未提交给 Forge 的尾量必须原样返回给网络。 */
public final class FluidBusInsertion {
    private FluidBusInsertion() {}

    public static IAEFluidStack insert(IAEFluidStack input, Function<IAEFluidStack, IAEFluidStack> offer) {
        if (input.getStackSize() <= Integer.MAX_VALUE) return offer.apply(input);
        IAEFluidStack chunk = input.copy();
        chunk.setStackSize(Integer.MAX_VALUE);
        IAEFluidStack rejected = offer.apply(chunk);
        long accepted = Integer.MAX_VALUE - (rejected == null ? 0L : rejected.getStackSize());
        IAEFluidStack remainder = input.copy();
        remainder.setStackSize(input.getStackSize() - accepted);
        return remainder;
    }
}

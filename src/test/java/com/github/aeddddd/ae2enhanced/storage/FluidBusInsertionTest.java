package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.storage.data.IAEFluidStack;
import appeng.fluids.util.AEFluidStack;
import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FluidBusInsertionTest {
    @Test
    void partialFullAndRejectedOffersConserveTheLongTail() {
        AE2TestBootstrap.boot();
        IAEFluidStack input = AEFluidStack.fromFluidStack(new FluidStack(FluidRegistry.WATER, 1));
        input.setStackSize(Long.MAX_VALUE);
        for (int accepted : new int[]{0, 1000, Integer.MAX_VALUE}) {
            IAEFluidStack result = FluidBusInsertion.insert(input, chunk -> {
                assertThat(chunk.getStackSize()).isEqualTo(Integer.MAX_VALUE);
                chunk.decStackSize(accepted);
                return chunk;
            });
            assertThat(result.getStackSize()).isEqualTo(Long.MAX_VALUE - accepted);
            assertThat(input.getStackSize()).isEqualTo(Long.MAX_VALUE);
        }
        assertThat(FluidBusInsertion.insert(input, chunk -> null).getStackSize())
                .isEqualTo(Long.MAX_VALUE - Integer.MAX_VALUE);
        input.setStackSize(1000);
        assertThat(FluidBusInsertion.insert(input, chunk -> null)).isNull();
    }
}

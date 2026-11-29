package com.github.aeddddd.ae2enhanced.storage.energy;

import com.github.aeddddd.ae2enhanced.storage.SimpleResourceStorageChannel;
import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.NBTTagCompound;

import java.io.IOException;

/**
 * RF 能量存储通道的实现.
 * 1 stackSize = 1 RF,transferFactor = 1.
 */
public final class EnergyStorageChannel extends SimpleResourceStorageChannel<IAEEnergyStack>
        implements IEnergyStorageChannel {

    @Override
    protected IAEEnergyStack createEmptyStack() {
        return AEEnergyStack.createEmpty();
    }

    @Override
    protected IAEEnergyStack createStackOf(long amount) {
        return AEEnergyStack.create(amount);
    }

    @Override
    protected IAEEnergyStack createFromPacket(ByteBuf buf) throws IOException {
        return AEEnergyStack.fromPacket(buf);
    }

    @Override
    protected IAEEnergyStack createFromNBTInternal(NBTTagCompound nbt) {
        return AEEnergyStack.fromNBT(nbt);
    }

    @Override
    protected boolean acceptsStack(Object input) {
        return input instanceof IAEEnergyStack;
    }
}

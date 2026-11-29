package com.github.aeddddd.ae2enhanced.storage.starlight;

import com.github.aeddddd.ae2enhanced.storage.SimpleResourceStorageChannel;
import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.NBTTagCompound;

import java.io.IOException;

/**
 * Astral Sorcery Starlight 存储通道的实现.
 * 1 stackSize = 1 Starlight unit, transferFactor = 1.
 */
public final class StarlightStorageChannel extends SimpleResourceStorageChannel<IAEStarlightStack>
        implements IStarlightStorageChannel {

    @Override
    protected IAEStarlightStack createEmptyStack() {
        return AEStarlightStack.createEmpty();
    }

    @Override
    protected IAEStarlightStack createStackOf(long amount) {
        return AEStarlightStack.create(amount);
    }

    @Override
    protected IAEStarlightStack createFromPacket(ByteBuf buf) throws IOException {
        return AEStarlightStack.fromPacket(buf);
    }

    @Override
    protected IAEStarlightStack createFromNBTInternal(NBTTagCompound nbt) {
        return AEStarlightStack.fromNBT(nbt);
    }

    @Override
    protected boolean acceptsStack(Object input) {
        return input instanceof IAEStarlightStack;
    }
}

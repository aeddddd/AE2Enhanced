package com.github.aeddddd.ae2enhanced.storage.mana;

import com.github.aeddddd.ae2enhanced.storage.SimpleResourceStorageChannel;
import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.NBTTagCompound;

import java.io.IOException;

/**
 * Botania Mana 存储通道的实现.
 * 1 stackSize = 1 Mana, transferFactor = 1.
 */
public final class ManaStorageChannel extends SimpleResourceStorageChannel<IAEManaStack>
        implements IManaStorageChannel {

    @Override
    protected IAEManaStack createEmptyStack() {
        return AEManaStack.createEmpty();
    }

    @Override
    protected IAEManaStack createStackOf(long amount) {
        return AEManaStack.create(amount);
    }

    @Override
    protected IAEManaStack createFromPacket(ByteBuf buf) throws IOException {
        return AEManaStack.fromPacket(buf);
    }

    @Override
    protected IAEManaStack createFromNBTInternal(NBTTagCompound nbt) {
        return AEManaStack.fromNBT(nbt);
    }

    @Override
    protected boolean acceptsStack(Object input) {
        return input instanceof IAEManaStack;
    }
}

package com.github.aeddddd.ae2enhanced.storage.energy;

import appeng.api.storage.IStorageChannel;
import com.github.aeddddd.ae2enhanced.storage.SimpleResourceStack;
import io.netty.buffer.ByteBuf;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.io.IOException;

/**
 * AE2 能量堆叠的具体实现.
 * 每个实例代表一定数量的 RF(Redstone Flux).
 */
public final class AEEnergyStack extends SimpleResourceStack<IAEEnergyStack> implements IAEEnergyStack {

    private static final EnergyStorageChannel CHANNEL = new EnergyStorageChannel();

    public AEEnergyStack() {
    }

    public static IAEEnergyStack create(long amount) {
        if (amount <= 0) {
            return createEmpty();
        }
        AEEnergyStack stack = new AEEnergyStack();
        stack.setStackSize(amount);
        return stack;
    }

    public static IAEEnergyStack createEmpty() {
        return new AEEnergyStack();
    }

    public static IAEEnergyStack fromNBT(NBTTagCompound nbt) {
        AEEnergyStack stack = new AEEnergyStack();
        stack.readFromNBT(nbt);
        return stack;
    }

    public static IAEEnergyStack fromPacket(ByteBuf buf) throws IOException {
        AEEnergyStack stack = new AEEnergyStack();
        stack.readFromPacket(buf);
        return stack;
    }

    @Override
    public IAEEnergyStack empty() {
        return new AEEnergyStack();
    }

    @Override
    public IStorageChannel<IAEEnergyStack> getChannel() {
        return CHANNEL;
    }

    @Override
    public ItemStack asItemStackRepresentation() {
        return com.github.aeddddd.ae2enhanced.item.ItemEnergyDrop.createStack();
    }

    @Override
    public IAEEnergyStack copy() {
        return copyState(new AEEnergyStack());
    }
}

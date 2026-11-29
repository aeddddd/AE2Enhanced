package com.github.aeddddd.ae2enhanced.storage.mana;

import appeng.api.storage.IStorageChannel;
import com.github.aeddddd.ae2enhanced.storage.SimpleResourceStack;
import io.netty.buffer.ByteBuf;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.io.IOException;

/**
 * AE2 Mana 堆叠的具体实现.
 * 每个实例代表一定数量的 Botania Mana.
 */
public final class AEManaStack extends SimpleResourceStack<IAEManaStack> implements IAEManaStack {

    private static final ManaStorageChannel CHANNEL = new ManaStorageChannel();

    public AEManaStack() {
    }

    public static IAEManaStack create(long amount) {
        if (amount <= 0) {
            return createEmpty();
        }
        AEManaStack stack = new AEManaStack();
        stack.setStackSize(amount);
        return stack;
    }

    public static IAEManaStack createEmpty() {
        return new AEManaStack();
    }

    public static IAEManaStack fromNBT(NBTTagCompound nbt) {
        AEManaStack stack = new AEManaStack();
        stack.readFromNBT(nbt);
        return stack;
    }

    public static IAEManaStack fromPacket(ByteBuf buf) throws IOException {
        AEManaStack stack = new AEManaStack();
        stack.readFromPacket(buf);
        return stack;
    }

    @Override
    public IAEManaStack empty() {
        return new AEManaStack();
    }

    @Override
    public IStorageChannel<IAEManaStack> getChannel() {
        return CHANNEL;
    }

    @Override
    public ItemStack asItemStackRepresentation() {
        return com.github.aeddddd.ae2enhanced.item.ItemManaDrop.createStack();
    }

    @Override
    public IAEManaStack copy() {
        return copyState(new AEManaStack());
    }
}

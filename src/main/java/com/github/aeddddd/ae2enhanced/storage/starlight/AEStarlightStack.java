package com.github.aeddddd.ae2enhanced.storage.starlight;

import appeng.api.storage.IStorageChannel;
import com.github.aeddddd.ae2enhanced.storage.SimpleResourceStack;
import io.netty.buffer.ByteBuf;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import java.io.IOException;

/**
 * AE2 Starlight 堆叠的具体实现.
 * 每个实例代表一定数量的 Astral Sorcery Starlight.
 */
public final class AEStarlightStack extends SimpleResourceStack<IAEStarlightStack> implements IAEStarlightStack {

    private static final StarlightStorageChannel CHANNEL = new StarlightStorageChannel();

    public AEStarlightStack() {
    }

    public static IAEStarlightStack create(long amount) {
        if (amount <= 0) {
            return createEmpty();
        }
        AEStarlightStack stack = new AEStarlightStack();
        stack.setStackSize(amount);
        return stack;
    }

    public static IAEStarlightStack createEmpty() {
        return new AEStarlightStack();
    }

    public static IAEStarlightStack fromNBT(NBTTagCompound nbt) {
        AEStarlightStack stack = new AEStarlightStack();
        stack.readFromNBT(nbt);
        return stack;
    }

    public static IAEStarlightStack fromPacket(ByteBuf buf) throws IOException {
        AEStarlightStack stack = new AEStarlightStack();
        stack.readFromPacket(buf);
        return stack;
    }

    @Override
    public IAEStarlightStack empty() {
        return new AEStarlightStack();
    }

    @Override
    public IStorageChannel<IAEStarlightStack> getChannel() {
        return CHANNEL;
    }

    @Override
    public ItemStack asItemStackRepresentation() {
        return com.github.aeddddd.ae2enhanced.item.ItemStarlightDrop.createStack();
    }

    @Override
    public IAEStarlightStack copy() {
        return copyState(new AEStarlightStack());
    }
}

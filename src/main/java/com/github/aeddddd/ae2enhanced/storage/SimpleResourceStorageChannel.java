package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.storage.IStorageChannel;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IItemList;
import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.NBTTagCompound;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;

/**
 * 单一资源类型（1 stackSize = 1 单位）的存储通道骨架.
 *
 * <p>统一 transferFactor / unitsPerByte、单堆叠列表与 Number→堆叠的创建规则；
 * 子类只需提供具体堆叠的创建、反序列化和类型判定.</p>
 */
public abstract class SimpleResourceStorageChannel<T extends IAEStack<T>> implements IStorageChannel<T> {

    @Override
    public int transferFactor() {
        return 1;
    }

    @Override
    public int getUnitsPerByte() {
        return 8;
    }

    @Override
    public IItemList<T> createList() {
        return new SingleResourceList<>(createEmptyStack());
    }

    @Override
    @Nullable
    @SuppressWarnings("unchecked")
    public T createStack(@Nonnull Object input) {
        if (input instanceof Number) {
            return createStackOf(((Number) input).longValue());
        }
        if (acceptsStack(input)) {
            return ((T) input).copy();
        }
        return null;
    }

    @Override
    @Nullable
    public T readFromPacket(@Nonnull ByteBuf buf) throws IOException {
        return createFromPacket(buf);
    }

    @Override
    @Nullable
    public T createFromNBT(@Nonnull NBTTagCompound nbt) {
        return createFromNBTInternal(nbt);
    }

    protected abstract T createEmptyStack();

    protected abstract T createStackOf(long amount);

    protected abstract T createFromPacket(ByteBuf buf) throws IOException;

    protected abstract T createFromNBTInternal(NBTTagCompound nbt);

    protected abstract boolean acceptsStack(Object input);
}

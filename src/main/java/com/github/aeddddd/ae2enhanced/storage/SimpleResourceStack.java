package com.github.aeddddd.ae2enhanced.storage;

import appeng.api.config.FuzzyMode;
import appeng.api.storage.data.IAEStack;
import appeng.util.item.AEStack;
import io.netty.buffer.ByteBuf;
import net.minecraft.nbt.NBTTagCompound;

import java.io.IOException;

/**
 * 单一资源类型（无子类型）的 AE2 堆叠骨架.
 *
 * <p>统一实现数量、请求量与可合成标记的 NBT/包序列化；具体通道与物品表示由子类提供.</p>
 */
public abstract class SimpleResourceStack<T extends IAEStack<T>> extends AEStack<T> {

    @Override
    public final void add(T other) {
        if (other != null) {
            this.incStackSize(other.getStackSize());
            this.incCountRequestable(other.getCountRequestable());
        }
    }

    @Override
    public final void writeToNBT(NBTTagCompound nbt) {
        nbt.setLong("Count", this.getStackSize());
        nbt.setLong("Req", this.getCountRequestable());
        nbt.setBoolean("Craft", this.isCraftable());
    }

    @Override
    public final void writeToPacket(ByteBuf buf) throws IOException {
        buf.writeLong(this.getStackSize());
        buf.writeLong(this.getCountRequestable());
        buf.writeBoolean(this.isCraftable());
    }

    protected final void readFromNBT(NBTTagCompound nbt) {
        this.setStackSize(nbt.getLong("Count"));
        this.setCountRequestable(nbt.getLong("Req"));
        this.setCraftable(nbt.getBoolean("Craft"));
    }

    protected final void readFromPacket(ByteBuf buf) throws IOException {
        this.setStackSize(buf.readLong());
        this.setCountRequestable(buf.readLong());
        this.setCraftable(buf.readBoolean());
    }

    /** 将当前堆叠状态复制到目标实例并返回，供子类实现 {@link #copy()} */
    protected final T copyState(T target) {
        target.setStackSize(this.getStackSize());
        target.setCountRequestable(this.getCountRequestable());
        target.setCraftable(this.isCraftable());
        return target;
    }

    @Override
    public boolean fuzzyComparison(T other, FuzzyMode mode) {
        return other != null;
    }

    @Override
    public final boolean isItem() {
        return false;
    }

    @Override
    public final boolean isFluid() {
        return false;
    }

    @Override
    protected final boolean hasTagCompound() {
        return false;
    }
}

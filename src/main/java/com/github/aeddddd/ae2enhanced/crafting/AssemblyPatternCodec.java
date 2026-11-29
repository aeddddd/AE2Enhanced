package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTSizeTracker;
import net.minecraft.nbt.NBTTagCompound;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 样板语义记录与 ItemStack 的二进制编解码.
 *
 * <p>记录数组只在保存/首次 details 物化时编码或解码；持久化主路径不经过
 * {@code PatternHelper} 与配方匹配。ItemStack 的 NBT 只作为单个描述符或
 * 样板模板的字节块，不嵌套在 TileEntity NBT 中。</p>
 */
public final class AssemblyPatternCodec {

    private static final int VERSION = 1;
    private static final long MAX_NBT_BYTES = 8L * 1024L * 1024L;

    private AssemblyPatternCodec() {
    }

    @Nonnull
    public static byte[] encodeArrays(IAEItemStack[] inputs, IAEItemStack[] outputs,
                                      IAEItemStack[] condensedInputs, IAEItemStack[] condensedOutputs,
                                      List<IAEItemStack>[] substitutes) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(256);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(VERSION);
            writeStacks(out, inputs);
            writeStacks(out, outputs);
            writeStacks(out, condensedInputs);
            writeStacks(out, condensedOutputs);
            if (substitutes == null) {
                out.writeInt(0);
            } else {
                out.writeInt(substitutes.length);
                for (List<IAEItemStack> list : substitutes) {
                    if (list == null) {
                        out.writeInt(0);
                    } else {
                        out.writeInt(list.size());
                        for (IAEItemStack stack : list) {
                            writeStack(out, stack);
                        }
                    }
                }
            }
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to encode assembly pattern arrays", e);
        }
    }

    @Nonnull
    public static ArraysData decodeArrays(@Nonnull byte[] bytes) {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
            int version = in.readInt();
            if (version != VERSION) {
                throw new IOException("Unsupported assembly pattern array version " + version);
            }
            IAEItemStack[] inputs = readStacks(in);
            IAEItemStack[] outputs = readStacks(in);
            IAEItemStack[] condensedInputs = readStacks(in);
            IAEItemStack[] condensedOutputs = readStacks(in);
            int substituteLength = in.readInt();
            if (substituteLength < 0 || substituteLength > 4096) {
                throw new IOException("Invalid substitute length " + substituteLength);
            }
            @SuppressWarnings("unchecked")
            List<IAEItemStack>[] substitutes = new List[substituteLength];
            for (int i = 0; i < substituteLength; i++) {
                int size = in.readInt();
                if (size < 0 || size > 4096) {
                    throw new IOException("Invalid substitute list size " + size);
                }
                if (size == 0) {
                    substitutes[i] = Collections.emptyList();
                } else {
                    List<IAEItemStack> list = new ArrayList<>(size);
                    for (int j = 0; j < size; j++) {
                        IAEItemStack stack = readStack(in);
                        if (stack != null) {
                            list.add(stack);
                        }
                    }
                    substitutes[i] = list;
                }
            }
            return new ArraysData(inputs, outputs, condensedInputs, condensedOutputs, substitutes);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to decode assembly pattern arrays", e);
        }
    }

    @Nonnull
    public static byte[] encodePattern(@Nullable ItemStack pattern) {
        if (pattern == null || pattern.isEmpty()) {
            return new byte[0];
        }
        try {
            NBTTagCompound tag = pattern.writeToNBT(new NBTTagCompound());
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(128);
            CompressedStreamTools.write(tag, new DataOutputStream(bytes));
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Failed to encode assembly pattern", e);
        }
    }

    @Nonnull
    public static ItemStack decodePattern(@Nullable byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return ItemStack.EMPTY;
        }
        try {
            NBTTagCompound tag = CompressedStreamTools.read(new DataInputStream(
                    new ByteArrayInputStream(bytes)), new NBTSizeTracker(MAX_NBT_BYTES));
            return tag == null ? ItemStack.EMPTY : new ItemStack(tag);
        } catch (IOException e) {
            return ItemStack.EMPTY;
        }
    }

    private static void writeStacks(DataOutputStream out, IAEItemStack[] stacks) throws IOException {
        if (stacks == null) {
            out.writeInt(0);
            return;
        }
        out.writeInt(stacks.length);
        for (IAEItemStack stack : stacks) {
            writeStack(out, stack);
        }
    }

    private static void writeStack(DataOutputStream out, IAEItemStack stack) throws IOException {
        if (stack == null) {
            out.writeByte(0);
            return;
        }
        ItemStack definition = stack.getDefinition();
        if (definition == null || definition.isEmpty()) {
            out.writeByte(0);
            return;
        }
        out.writeByte(1);
        byte[] nbt = encodePattern(definition);
        out.writeInt(nbt.length);
        out.write(nbt);
        out.writeLong(stack.getStackSize());
    }

    private static IAEItemStack[] readStacks(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > 4096) {
            throw new IOException("Invalid stack array length " + length);
        }
        IAEItemStack[] stacks = new IAEItemStack[length];
        for (int i = 0; i < length; i++) {
            stacks[i] = readStack(in);
        }
        return stacks;
    }

    @Nullable
    private static IAEItemStack readStack(DataInputStream in) throws IOException {
        byte marker = in.readByte();
        if (marker == 0) {
            return null;
        }
        int length = in.readInt();
        if (length < 0 || length > MAX_NBT_BYTES) {
            throw new IOException("Invalid item NBT length " + length);
        }
        byte[] nbt = new byte[length];
        in.readFully(nbt);
        long stackSize = in.readLong();
        if (length == 0) {
            return null;
        }
        try {
            NBTTagCompound tag = CompressedStreamTools.read(new DataInputStream(
                    new ByteArrayInputStream(nbt)), new NBTSizeTracker(MAX_NBT_BYTES));
            ItemStack stack = tag == null ? ItemStack.EMPTY : new ItemStack(tag);
            if (stack.isEmpty()) {
                return null;
            }
            IAEItemStack result = AEItemStack.fromItemStack(stack);
            if (result != null) {
                result.setStackSize(stackSize);
            }
            return result;
        } catch (IOException e) {
            throw new IOException("Failed to decode item descriptor", e);
        }
    }

    public static final class ArraysData {
        public final IAEItemStack[] inputs;
        public final IAEItemStack[] outputs;
        public final IAEItemStack[] condensedInputs;
        public final IAEItemStack[] condensedOutputs;
        public final List<IAEItemStack>[] substitutes;

        ArraysData(IAEItemStack[] inputs, IAEItemStack[] outputs,
                   IAEItemStack[] condensedInputs, IAEItemStack[] condensedOutputs,
                   List<IAEItemStack>[] substitutes) {
            this.inputs = inputs;
            this.outputs = outputs;
            this.condensedInputs = condensedInputs;
            this.condensedOutputs = condensedOutputs;
            this.substitutes = substitutes;
        }
    }
}

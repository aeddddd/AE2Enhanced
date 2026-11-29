package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.storage.data.IAEItemStack;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.*;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nonnull;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;

/**
 * 装配枢纽样板的 128-bit 语义键.
 *
 * <p>键只包含样板语义：craftable、替代标记、输入、输出、替代输入；不包含显示名、
 * 优先级或样板 ItemStack 的外层 NBT 编码。NBT compound 按 key 排序后参与哈希，
 * 因此语义相同、NBT 插入顺序不同的样板得到同一键。</p>
 *
 * <p>键用于去重和索引；碰撞时由 {@link AssemblyPatternRecord#sameContent} 再比较
 * 样板 ItemStack 语义。持久化时直接保存两个 long，不在加载路径重新计算。</p>
 */
public final class AssemblyPatternKey {

    private final long high;
    private final long low;

    private AssemblyPatternKey(long high, long low) {
        this.high = high;
        this.low = low;
    }

    @Nonnull
    public static AssemblyPatternKey fromRaw(long high, long low) {
        return new AssemblyPatternKey(high, low);
    }

    @Nonnull
    public static AssemblyPatternKey of(boolean craftable, boolean substitute,
                                        IAEItemStack[] inputs, IAEItemStack[] outputs,
                                        List<IAEItemStack>[] substitutes) {
        HashingOutput sink = new HashingOutput();
        try (DataOutputStream out = new DataOutputStream(sink)) {
            out.writeBoolean(craftable);
            out.writeBoolean(substitute);
            writeStacks(out, inputs);
            writeStacks(out, outputs);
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
        } catch (IOException e) {
            throw new IllegalStateException("Failed to hash assembly pattern", e);
        }
        return new AssemblyPatternKey(sink.high, sink.low);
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
        out.writeByte(1);
        ItemStack definition = stack.getDefinition();
        if (definition == null || definition.isEmpty()) {
            out.writeUTF("minecraft:air");
            out.writeInt(0);
            out.writeLong(stack.getStackSize());
            writeNbt(out, null);
            return;
        }
        ResourceLocation id = definition.getItem().getRegistryName();
        out.writeUTF(id != null ? id.toString() : definition.getItem().getClass().getName());
        out.writeInt(definition.getMetadata());
        out.writeLong(stack.getStackSize());
        writeNbt(out, definition.getTagCompound());
    }

    private static void writeNbt(DataOutputStream out, NBTTagCompound tag) throws IOException {
        if (tag == null) {
            out.writeByte(0);
            return;
        }
        out.writeByte(1);
        writeTag(out, tag);
    }

    private static void writeTag(DataOutputStream out, NBTBase tag) throws IOException {
        if (tag == null) {
            out.writeByte(0);
            return;
        }
        out.writeByte(1);
        byte id = tag.getId();
        out.writeByte(id);
        switch (id) {
            case 1:
                out.writeByte(((NBTTagByte) tag).getByte());
                break;
            case 2:
                out.writeShort(((NBTTagShort) tag).getShort());
                break;
            case 3:
                out.writeInt(((NBTTagInt) tag).getInt());
                break;
            case 4:
                out.writeLong(((NBTTagLong) tag).getLong());
                break;
            case 5:
                out.writeFloat(((NBTTagFloat) tag).getFloat());
                break;
            case 6:
                out.writeDouble(((NBTTagDouble) tag).getDouble());
                break;
            case 7:
                byte[] bytes = ((NBTTagByteArray) tag).getByteArray();
                out.writeInt(bytes.length);
                out.write(bytes);
                break;
            case 8:
                out.writeUTF(((NBTTagString) tag).getString());
                break;
            case 9:
                NBTTagList list = (NBTTagList) tag;
                out.writeByte(list.getTagType());
                out.writeInt(list.tagCount());
                for (int i = 0; i < list.tagCount(); i++) {
                    writeTag(out, list.get(i));
                }
                break;
            case 10:
                NBTTagCompound compound = (NBTTagCompound) tag;
                TreeSet<String> keys = new TreeSet<>(compound.getKeySet());
                out.writeInt(keys.size());
                for (String key : keys) {
                    out.writeUTF(key);
                    writeTag(out, compound.getTag(key));
                }
                break;
            case 11:
                int[] ints = ((NBTTagIntArray) tag).getIntArray();
                out.writeInt(ints.length);
                for (int value : ints) {
                    out.writeInt(value);
                }
                break;
            case 12:
                // 1.12 的 NBTTagLongArray 没有公开 getter；toString 对该类型稳定。
                out.writeUTF(tag.toString());
                break;
            default:
                out.writeUTF(tag.toString());
                break;
        }
    }

    public long high() {
        return high;
    }

    public long low() {
        return low;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AssemblyPatternKey)) return false;
        AssemblyPatternKey other = (AssemblyPatternKey) o;
        return high == other.high && low == other.low;
    }

    @Override
    public int hashCode() {
        return Objects.hash(high, low);
    }

    private static final class HashingOutput extends OutputStream {
        private long high = 0xcbf29ce484222325L;
        private long low = 0x9e3779b97f4a7c15L;

        @Override
        public void write(int value) {
            int b = value & 0xFF;
            high = (high ^ b) * 0x100000001b3L;
            low = (low ^ (b + 0x9e)) * 0x100000001b3L;
            low = Long.rotateLeft(low, 13);
        }

        @Override
        public void write(@Nonnull byte[] bytes, int off, int len) {
            for (int i = 0; i < len; i++) {
                write(bytes[off + i]);
            }
        }
    }
}

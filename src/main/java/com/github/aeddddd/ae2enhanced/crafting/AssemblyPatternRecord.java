package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.implementations.ICraftingPatternItem;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 一个样板的权威语义记录.
 *
 * <p>索引和去重只依赖本记录；{@link ItemStack} 只作为 GUI/取出的物化视图。
 * 从持久化加载时记录只持有二进制的 pattern/arrays 字节，直到第一次需要
 * details/ItemStack 才解码，因此加载路径不解析样板 NBT，也不匹配配方。</p>
 */
public final class AssemblyPatternRecord {

    private final long keyHigh;
    private final long keyLow;
    private final boolean craftable;
    private final boolean substitute;
    private final boolean virtual;
    private final boolean fluid;
    int refCount;
    private IAEItemStack[] inputs;
    private IAEItemStack[] outputs;
    private IAEItemStack[] condensedInputs;
    private IAEItemStack[] condensedOutputs;
    private List<IAEItemStack>[] substitutes;
    @Nullable
    private ItemStack pattern;
    @Nullable
    private byte[] patternBytes;
    @Nullable
    private byte[] arraysBytes;
    @Nullable
    private ICraftingPatternDetails sourceDetails;
    @Nullable
    private World world;
    private boolean decoded;
    @Nullable
    private volatile CompactPatternDetails compactDetails;
    private int priority;

    private AssemblyPatternRecord(long keyHigh, long keyLow,
                                  boolean craftable, boolean substitute, boolean virtual, boolean fluid,
                                  IAEItemStack[] inputs, IAEItemStack[] outputs,
                                  IAEItemStack[] condensedInputs, IAEItemStack[] condensedOutputs,
                                  List<IAEItemStack>[] substitutes,
                                  ItemStack pattern, ICraftingPatternDetails sourceDetails) {
        this.keyHigh = keyHigh;
        this.keyLow = keyLow;
        this.craftable = craftable;
        this.substitute = substitute;
        this.virtual = virtual;
        this.fluid = fluid;
        this.inputs = inputs;
        this.outputs = outputs;
        this.condensedInputs = condensedInputs;
        this.condensedOutputs = condensedOutputs;
        this.substitutes = substitutes;
        this.pattern = pattern;
        this.sourceDetails = sourceDetails;
        this.decoded = true;
    }

    private AssemblyPatternRecord(long keyHigh, long keyLow,
                                  boolean craftable, boolean substitute, boolean virtual, boolean fluid,
                                  @Nonnull byte[] patternBytes, @Nonnull byte[] arraysBytes) {
        this.keyHigh = keyHigh;
        this.keyLow = keyLow;
        this.craftable = craftable;
        this.substitute = substitute;
        this.virtual = virtual;
        this.fluid = fluid;
        this.patternBytes = patternBytes;
        this.arraysBytes = arraysBytes;
        this.decoded = false;
    }

    @Nonnull
    public static AssemblyPatternRecord create(@Nonnull ItemStack pattern,
                                               @Nonnull ICraftingPatternDetails details,
                                               boolean virtual, boolean fluid) {
        IAEItemStack[] inputs = copyStacks(details.getInputs());
        IAEItemStack[] outputs = copyStacks(details.getOutputs());
        IAEItemStack[] condensedInputs = copyStacks(details.getCondensedInputs());
        IAEItemStack[] condensedOutputs = copyStacks(details.getCondensedOutputs());
        List<IAEItemStack>[] substitutes = substituteLists(details, inputs.length);
        AssemblyPatternKey key = AssemblyPatternKey.of(
                details.isCraftable(), details.canSubstitute(), inputs, outputs, substitutes);
        return new AssemblyPatternRecord(key.high(), key.low(),
                details.isCraftable(), details.canSubstitute(), virtual, fluid,
                inputs, outputs, condensedInputs, condensedOutputs, substitutes,
                pattern.copy(), details);
    }

    @Nonnull
    public static AssemblyPatternRecord createStored(long keyHigh, long keyLow,
                                                     boolean craftable, boolean substitute,
                                                     boolean virtual, boolean fluid,
                                                     @Nonnull byte[] patternBytes,
                                                     @Nonnull byte[] arraysBytes) {
        return new AssemblyPatternRecord(keyHigh, keyLow, craftable, substitute, virtual, fluid,
                patternBytes, arraysBytes);
    }

    @SuppressWarnings("unchecked")
    private static List<IAEItemStack>[] substituteLists(ICraftingPatternDetails details, int length) {
        List<IAEItemStack>[] result = new List[length];
        if (!details.canSubstitute()) {
            for (int i = 0; i < length; i++) {
                result[i] = Collections.emptyList();
            }
            return result;
        }
        for (int i = 0; i < length; i++) {
            List<IAEItemStack> source = details.getSubstituteInputs(i);
            if (source == null || source.isEmpty()) {
                result[i] = Collections.emptyList();
            } else {
                List<IAEItemStack> copy = new ArrayList<>(source.size());
                for (IAEItemStack stack : source) {
                    if (stack != null) {
                        copy.add(stack.copy());
                    }
                }
                result[i] = copy;
            }
        }
        return result;
    }

    private static IAEItemStack[] copyStacks(IAEItemStack[] source) {
        if (source == null) {
            return new IAEItemStack[0];
        }
        IAEItemStack[] copy = new IAEItemStack[source.length];
        for (int i = 0; i < source.length; i++) {
            copy[i] = source[i] == null ? null : source[i].copy();
        }
        return copy;
    }

    @SuppressWarnings("unchecked")
    private static List<IAEItemStack>[] emptySubstitutes(int length) {
        List<IAEItemStack>[] result = new List[length];
        for (int i = 0; i < length; i++) {
            result[i] = Collections.emptyList();
        }
        return result;
    }

    public long keyHigh() {
        return keyHigh;
    }

    public long keyLow() {
        return keyLow;
    }

    public boolean isCraftable() {
        return craftable;
    }

    public boolean canSubstitute() {
        return substitute;
    }

    public boolean isVirtual() {
        return virtual;
    }

    public boolean isFluid() {
        return fluid;
    }

    @Nonnull
    public IAEItemStack[] inputs() {
        ensureDecoded();
        return inputs == null ? new IAEItemStack[0] : inputs;
    }

    @Nonnull
    public IAEItemStack[] outputs() {
        ensureDecoded();
        return outputs == null ? new IAEItemStack[0] : outputs;
    }

    @Nonnull
    public IAEItemStack[] condensedInputs() {
        ensureDecoded();
        return condensedInputs == null ? new IAEItemStack[0] : condensedInputs;
    }

    @Nonnull
    public IAEItemStack[] condensedOutputs() {
        ensureDecoded();
        return condensedOutputs == null ? new IAEItemStack[0] : condensedOutputs;
    }

    @Nonnull
    public List<IAEItemStack> substitutes(int slot) {
        ensureDecoded();
        if (substitutes == null || slot < 0 || slot >= substitutes.length) {
            return Collections.emptyList();
        }
        List<IAEItemStack> list = substitutes[slot];
        return list == null ? Collections.emptyList() : list;
    }

    @Nonnull
    public ItemStack patternCopy() {
        ItemStack current = pattern;
        if (current == null) {
            current = AssemblyPatternCodec.decodePattern(patternBytes);
            pattern = current;
        }
        return current.copy();
    }

    /** 由宿主在加载样板库后注入；用于按需重建 sourceDetails，避免启动期全量解码。 */
    public void bindWorld(@Nullable World world) {
        this.world = world;
    }

    @Nullable
    public ICraftingPatternDetails sourceDetails() {
        if (sourceDetails == null && world != null) {
            ItemStack stack = patternCopy();
            if (!stack.isEmpty() && stack.getItem() instanceof ICraftingPatternItem) {
                try {
                    sourceDetails = ((ICraftingPatternItem) stack.getItem()).getPatternForItem(stack, world);
                } catch (RuntimeException exception) {
                    sourceDetails = null;
                }
            }
        }
        return sourceDetails;
    }

    public int priority() {
        return priority;
    }

    public void setPriority(int priority) {
        this.priority = priority;
    }

    @Nonnull
    public CompactPatternDetails details() {
        CompactPatternDetails cached = compactDetails;
        if (cached == null) {
            cached = new CompactPatternDetails(this);
            compactDetails = cached;
        }
        return cached;
    }

    /** 精确内容比较：key 已保证语义相同，这里只区分同语义但不同 NBT 的样板物品。 */
    public boolean sameContent(AssemblyPatternRecord other) {
        if (other == null || keyHigh != other.keyHigh || keyLow != other.keyLow) {
            return false;
        }
        if (craftable != other.craftable || substitute != other.substitute
                || virtual != other.virtual || fluid != other.fluid) {
            return false;
        }
        if (pattern != null && other.pattern != null) {
            return ItemStack.areItemStacksEqual(pattern, other.pattern);
        }
        return Arrays.equals(patternBytes(), other.patternBytes());
    }

    @Nonnull
    byte[] patternBytes() {
        byte[] current = patternBytes;
        if (current == null) {
            current = AssemblyPatternCodec.encodePattern(pattern);
            patternBytes = current;
        }
        return current;
    }

    @Nonnull
    byte[] arraysBytes() {
        byte[] current = arraysBytes;
        if (current == null) {
            ensureDecoded();
            current = AssemblyPatternCodec.encodeArrays(inputs, outputs,
                    condensedInputs, condensedOutputs, substitutes);
            arraysBytes = current;
        }
        return current;
    }

    private void ensureDecoded() {
        if (decoded) {
            return;
        }
        if (arraysBytes == null) {
            inputs = new IAEItemStack[0];
            outputs = new IAEItemStack[0];
            condensedInputs = new IAEItemStack[0];
            condensedOutputs = new IAEItemStack[0];
            substitutes = emptySubstitutes(0);
            decoded = true;
            return;
        }
        AssemblyPatternCodec.ArraysData data = AssemblyPatternCodec.decodeArrays(arraysBytes);
        inputs = data.inputs;
        outputs = data.outputs;
        condensedInputs = data.condensedInputs;
        condensedOutputs = data.condensedOutputs;
        substitutes = data.substitutes;
        decoded = true;
    }

    @Override
    public String toString() {
        return "AssemblyPatternRecord{" + Long.toHexString(keyHigh) + ':'
                + Long.toHexString(keyLow) + ", virtual=" + virtual + ", refs=" + refCount + '}';
    }
}

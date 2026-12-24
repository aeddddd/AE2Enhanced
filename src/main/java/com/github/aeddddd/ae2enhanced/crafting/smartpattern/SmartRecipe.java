package com.github.aeddddd.ae2enhanced.crafting.smartpattern;

import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 单个配方的数据结构,可被序列化为 NBT.
 * 用于智能样板接口的配方聚合与虚拟展开.
 */
public class SmartRecipe {

    private IAEItemStack[] inputs;
    private IAEItemStack[] outputs;
    private final boolean isCrafting;
    private Map<IAEItemStack, Long> returns;

    public SmartRecipe(@Nonnull IAEItemStack[] inputs, @Nonnull IAEItemStack[] outputs, boolean isCrafting) {
        this(inputs, outputs, isCrafting, Collections.emptyMap());
    }

    public SmartRecipe(@Nonnull IAEItemStack[] inputs, @Nonnull IAEItemStack[] outputs, boolean isCrafting,
            @Nonnull Map<IAEItemStack, Long> returns) {
        this.inputs = inputs != null ? inputs.clone() : new IAEItemStack[0];
        this.outputs = outputs != null ? outputs.clone() : new IAEItemStack[0];
        this.isCrafting = isCrafting;
        Map<IAEItemStack, Long> copy = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, Long> entry : returns.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null && entry.getValue() > 0L) {
                copy.put(entry.getKey().copy(), entry.getValue());
            }
        }
        this.returns = Collections.unmodifiableMap(copy);
    }

    @Nonnull
    public Map<IAEItemStack, Long> getReturns() {
        return this.returns;
    }

    @Nonnull
    public IAEItemStack[] getInputs() {
        return inputs;
    }

    @Nonnull
    public IAEItemStack[] getOutputs() {
        return outputs;
    }

    public boolean isCrafting() {
        return isCrafting;
    }

    /**
     * 获取主要输出(第一个非空输出).
     */
    @Nullable
    public IAEItemStack getPrimaryOutput() {
        for (IAEItemStack output : outputs) {
            if (output != null && output.getStackSize() > 0) {
                return output;
            }
        }
        return null;
    }

    public void setInput(int index, @Nullable IAEItemStack stack) {
        if (index < 0) return;
        if (index >= inputs.length) {
            inputs = java.util.Arrays.copyOf(inputs, index + 1);
        }
        inputs[index] = stack;
    }

    /**
     * 整体替换输入数组(JEI 一键转移用).
     */
    public void setInputs(@Nonnull IAEItemStack[] inputs) {
        this.inputs = inputs;
    }

    /**
     * 整体替换输出数组(JEI 一键转移用).
     */
    public void setOutputs(@Nonnull IAEItemStack[] outputs) {
        this.outputs = outputs;
    }

    public void setOutput(int index, @Nullable IAEItemStack stack) {
        if (index < 0) return;
        if (index >= outputs.length) {
            outputs = java.util.Arrays.copyOf(outputs, index + 1);
        }
        outputs[index] = stack;
    }

    /**
     * 只保留主输出,清空其他输出.
     */
    public void keepPrimary() {
        IAEItemStack primary = getPrimaryOutput();
        for (int i = 0; i < outputs.length; i++) {
            outputs[i] = null;
        }
        if (primary != null && outputs.length > 0) {
            outputs[0] = primary.copy();
            outputs[0].setStackSize(primary.getStackSize());
        }
    }

    // ---- 数量操作 ----

    public boolean multiplyAmounts(int multiplier) {
        return scaleAmounts(multiplier, 1);
    }

    public boolean divideAmounts(int divisor) {
        return scaleAmounts(1, divisor);
    }

    // 整张配方按相同比例修改，不能只截断某一槽或遗留旧的每次返还量。
    private boolean scaleAmounts(int factor, int divisor) {
        if (factor <= 0 || divisor <= 0) return false;
        Map<IAEItemStack, Long> scaled = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, Long> entry : returns.entrySet()) {
            long amount = entry.getValue();
            if (amount % divisor != 0 || amount / divisor > Long.MAX_VALUE / factor) return false;
            scaled.put(entry.getKey(), amount / divisor * factor);
        }
        IAEItemStack[] in = scaleSlots(inputs, factor, divisor);
        IAEItemStack[] out = scaleSlots(outputs, factor, divisor);
        if (in == null || out == null) return false;
        inputs = in;
        outputs = out;
        returns = Collections.unmodifiableMap(scaled);
        return true;
    }

    private static IAEItemStack[] scaleSlots(IAEItemStack[] slots, int factor, int divisor) {
        IAEItemStack[] result = new IAEItemStack[slots.length];
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] == null) continue;
            long amount = slots[i].getStackSize();
            if (amount <= 0 || amount % divisor != 0 || amount / divisor > Integer.MAX_VALUE / factor) return null;
            result[i] = slots[i].copy();
            result[i].setStackSize(amount / divisor * factor);
        }
        return result;
    }

    public void addToAmounts(int delta) {
        for (int i = 0; i < inputs.length; i++) {
            if (inputs[i] != null) {
                long newSize = inputs[i].getStackSize() + delta;
                inputs[i].setStackSize(Math.max(1, Math.min(newSize, Integer.MAX_VALUE)));
            }
        }
        for (int i = 0; i < outputs.length; i++) {
            if (outputs[i] != null) {
                long newSize = outputs[i].getStackSize() + delta;
                outputs[i].setStackSize(Math.max(1, Math.min(newSize, Integer.MAX_VALUE)));
            }
        }
    }

    // ---- 轮换 ----

    public void rotateInputs() {
        if (inputs.length <= 1) return;
        IAEItemStack first = inputs[0];
        System.arraycopy(inputs, 1, inputs, 0, inputs.length - 1);
        inputs[inputs.length - 1] = first;
    }

    public void rotateOutputs() {
        if (outputs.length <= 1) return;
        IAEItemStack first = outputs[0];
        System.arraycopy(outputs, 1, outputs, 0, outputs.length - 1);
        outputs[outputs.length - 1] = first;
    }

    // ---- 清除 ----

    public void clearInputs() {
        for (int i = 0; i < inputs.length; i++) {
            inputs[i] = null;
        }
    }

    public void clearOutputs() {
        for (int i = 0; i < outputs.length; i++) {
            outputs[i] = null;
        }
    }

    // ---- 堆叠 / 展开 ----

    /**
     * 将多个槽位中的同类输入合并到前面的槽位.
     */
    public void stackInputs() {
        Map<IAEItemStack, Long> merged = new HashMap<>();
        for (IAEItemStack input : inputs) {
            if (input != null) {
                IAEItemStack key = input.copy();
                key.setStackSize(0);
                merged.merge(key, input.getStackSize(), Long::sum);
            }
        }
        int slot = 0;
        for (Map.Entry<IAEItemStack, Long> entry : merged.entrySet()) {
            if (slot < inputs.length) {
                IAEItemStack stack = entry.getKey().copy();
                stack.setStackSize(Math.min(entry.getValue(), Integer.MAX_VALUE));
                inputs[slot++] = stack;
            }
        }
        for (int i = slot; i < inputs.length; i++) {
            inputs[i] = null;
        }
    }

    /**
     * 将大堆叠的输入拆分到空槽位中(尽可能平均分配).
     */
    public void unstackInputs() {
        List<Integer> nonEmpty = new ArrayList<>();
        List<Integer> empty = new ArrayList<>();
        for (int i = 0; i < inputs.length; i++) {
            if (inputs[i] != null) nonEmpty.add(i);
            else empty.add(i);
        }
        if (nonEmpty.isEmpty() || empty.isEmpty()) return;

        // 对每个非空槽位,如果有空槽位,将数量平均分配
        for (int srcIdx : nonEmpty) {
            if (empty.isEmpty()) break;
            IAEItemStack src = inputs[srcIdx];
            if (src == null || src.getStackSize() <= 1) continue;

            long perSlot = src.getStackSize() / (empty.size() + 1);
            if (perSlot < 1) continue;

            long remainder = src.getStackSize() % (empty.size() + 1);
            src.setStackSize(perSlot + (remainder > 0 ? 1 : 0));
            if (remainder > 0) remainder--;

            for (int j = 0; j < empty.size() && j < empty.size(); ) {
                int destIdx = empty.get(j);
                IAEItemStack copy = src.copy();
                copy.setStackSize(perSlot + (remainder > 0 ? 1 : 0));
                inputs[destIdx] = copy;
                if (remainder > 0) remainder--;
                empty.remove(j);
            }
        }
    }

    // ---- NBT ----

    public NBTTagCompound toNBT() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setTag("inputs", writeStackArray(inputs));
        tag.setTag("outputs", writeStackArray(outputs));
        tag.setBoolean("crafting", isCrafting);
        if (!returns.isEmpty()) {
            NBTTagList list = new NBTTagList();
            for (Map.Entry<IAEItemStack, Long> entry : returns.entrySet()) {
                NBTTagCompound item = new NBTTagCompound();
                NBTTagCompound stackTag = new NBTTagCompound();
                ((AEItemStack) entry.getKey()).writeToNBT(stackTag);
                item.setTag("S", stackTag);
                item.setLong("N", entry.getValue());
                list.appendTag(item);
            }
            tag.setTag("returns", list);
        }
        return tag;
    }

    public static SmartRecipe fromNBT(NBTTagCompound tag) {
        IAEItemStack[] inputs = readStackArray(tag.getTagList("inputs", 10));
        IAEItemStack[] outputs = readStackArray(tag.getTagList("outputs", 10));
        Map<IAEItemStack, Long> returns = new LinkedHashMap<>();
        NBTTagList returnList = tag.getTagList("returns", 10);
        for (int i = 0; i < returnList.tagCount(); i++) {
            NBTTagCompound item = returnList.getCompoundTagAt(i);
            IAEItemStack stack = item.hasKey("S", 10) ? AEItemStack.fromNBT(item.getCompoundTag("S")) : null;
            long amount = item.getLong("N");
            if (stack != null && amount > 0L) {
                returns.merge(stack, amount, Long::sum);
            }
        }
        // 智能样板统一作为 processing 配方，忽略旧 NBT 中的 crafting 标记
        return new SmartRecipe(inputs, outputs, false, returns);
    }

    private static NBTTagList writeStackArray(IAEItemStack[] stacks) {
        NBTTagList list = new NBTTagList();
        for (IAEItemStack stack : stacks) {
            if (stack != null) {
                NBTTagCompound itemTag = new NBTTagCompound();
                ((AEItemStack) stack).writeToNBT(itemTag);
                list.appendTag(itemTag);
            } else {
                list.appendTag(new NBTTagCompound());
            }
        }
        return list;
    }

    private static IAEItemStack[] readStackArray(NBTTagList list) {
        IAEItemStack[] stacks = new IAEItemStack[list.tagCount()];
        for (int i = 0; i < list.tagCount(); i++) {
            NBTTagCompound itemTag = list.getCompoundTagAt(i);
            if (itemTag.getKeySet().isEmpty()) {
                stacks[i] = null;
            } else {
                stacks[i] = AEItemStack.fromNBT(itemTag);
            }
        }
        return stacks;
    }
}

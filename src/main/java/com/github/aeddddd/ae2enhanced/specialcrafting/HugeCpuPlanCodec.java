package com.github.aeddddd.ae2enhanced.specialcrafting;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuAmountCodec;
import com.github.aeddddd.ae2enhanced.craftingapi.CraftingGridAccess;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuPlan;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuPlanBuilder;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.Constants;

import java.math.BigInteger;
import java.util.*;

/** 把持久化的 Huge 作业步重新绑定到当前网络样板。 */
public final class HugeCpuPlanCodec {

    private HugeCpuPlanCodec() {
    }

    public static HugeCpuPlan read(NBTTagCompound data, CraftingGridAccess access) {
        if (data == null || access == null || data.getInteger("V") != 1
                || !data.hasKey("Root", 10) || !data.hasKey("Steps", 9)
                || !data.hasKey("Initial") || !data.hasKey("Emissions")) {
            return null;
        }
        NBTTagCompound rootTag = data.getCompoundTag("Root");
        IAEItemStack root = AEItemStack.fromNBT(rootTag);
        byte[] rootAmount = rootTag.getByteArray("HugeAmount");
        if (root == null || root.getDefinition().isEmpty()
                || rootAmount.length == 0 || rootAmount.length > 256) {
            return null;
        }
        try {
            HugeCount amount = HugeCount.fromByteArray(rootAmount);
            if (amount.isZero()) {
                return null;
            }
            if (root instanceof HugeStackView) {
                ((HugeStackView) root).ae2e$setHugeCount(amount);
            } else {
                if (amount.exceedsLong()) {
                    return null;
                }
                root.setStackSize(amount.toLongSaturated());
            }
        } catch (RuntimeException exception) {
            return null;
        }

        Map<ResourceKey, HugeCount> initial = HugeCpuAmountCodec.read(data, "Initial");
        Map<ResourceKey, HugeCount> emissions = HugeCpuAmountCodec.read(data, "Emissions");
        if (initial == null || emissions == null) {
            return null;
        }
        List<ICraftingPatternDetails> pool = patterns(access);
        NBTTagList stepTags = data.getTagList("Steps", Constants.NBT.TAG_COMPOUND);
        List<HugeCpuPlan.Step> steps = new ArrayList<>();
        for (int i = 0; i < stepTags.tagCount(); i++) {
            HugeCpuPlan.Step step = readStep(stepTags.getCompoundTagAt(i), pool);
            if (step == null) {
                return null;
            }
            steps.add(step);
        }
        if (!steps.isEmpty() && pool.isEmpty()) {
            return null;
        }
        Map<IAEItemStack, BigInteger> initialStacks = toStacks(initial);
        Map<IAEItemStack, BigInteger> emissionStacks = toStacks(emissions);
        if (initialStacks == null || emissionStacks == null) {
            return null;
        }
        return HugeCpuPlanBuilder.of(root, initialStacks, steps, false, Collections.emptyMap(), emissionStacks);
    }

    private static Map<IAEItemStack, BigInteger> toStacks(Map<ResourceKey, HugeCount> source) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (Map.Entry<ResourceKey, HugeCount> entry : source.entrySet()) {
            IAEItemStack stack = AEItemStack.fromItemStack(entry.getKey().toItemStack());
            if (stack == null) {
                return null;
            }
            stack.setStackSize(1L);
            result.put(stack, entry.getValue().toBigInteger());
        }
        return result;
    }

    private static HugeCpuPlan.Step readStep(NBTTagCompound tag, List<ICraftingPatternDetails> pool) {
        if (!tag.hasKey("P", 10) || !tag.hasKey("C", 7)
                || !tag.hasKey("I", 9) || !tag.hasKey("L", 9)) {
            return null;
        }
        HugeCount count;
        byte[] countBytes = tag.getByteArray("C");
        if (countBytes.length == 0 || countBytes.length > 256) {
            return null;
        }
        try {
            count = HugeCount.fromByteArray(countBytes);
        } catch (RuntimeException exception) {
            return null;
        }
        if (count.isZero()) {
            return null;
        }

        Map<IAEItemStack, Long> perCraft = new LinkedHashMap<>();
        Map<ResourceKey, Long> perCraftKeys = new TreeMap<>();
        NBTTagList inputs = tag.getTagList("I", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < inputs.tagCount(); i++) {
            NBTTagCompound entry = inputs.getCompoundTagAt(i);
            IAEItemStack key = AEItemStack.fromNBT(entry);
            long amount = entry.getLong("N");
            ResourceKey resource = ResourceKey.from(key);
            if (key == null || resource == null || amount <= 0L || perCraftKeys.containsKey(resource)) {
                return null;
            }
            perCraft.put(RecursiveCraftingHelper.canon(key), amount);
            perCraftKeys.put(resource, amount);
        }

        NBTTagList slotTags = tag.getTagList("L", Constants.NBT.TAG_COMPOUND);
        List<IAEItemStack> slots = new ArrayList<>(slotTags.tagCount());
        Map<ResourceKey, Long> slotKeys = new TreeMap<>();
        for (int i = 0; i < slotTags.tagCount(); i++) {
            NBTTagCompound slot = slotTags.getCompoundTagAt(i);
            if (!slot.hasKey("id")) {
                slots.add(null);
                continue;
            }
            IAEItemStack stack = AEItemStack.fromNBT(slot);
            ResourceKey resource = ResourceKey.from(stack);
            if (stack == null || resource == null || stack.getStackSize() <= 0L) {
                return null;
            }
            try {
                slotKeys.merge(resource, stack.getStackSize(), Math::addExact);
            } catch (ArithmeticException overflow) {
                return null;
            }
            slots.add(stack);
        }
        if (!perCraftKeys.equals(slotKeys)) {
            return null;
        }

        List<IAEItemStack> outputs = readOutputs(tag);
        if (outputs == null) {
            return null;
        }
        ICraftingPatternDetails pattern = match(pool, new ItemStack(tag.getCompoundTag("P")), slots, outputs);
        if (pattern == null || slots.size() != pattern.getInputs().length) {
            return null;
        }
        Map<IAEItemStack, Long> returns = readReturns(tag);
        if (returns == null) {
            return null;
        }
        return HugeCpuPlanBuilder.step(pattern, count.toBigInteger(), perCraft, slots, returns);
    }

    private static Map<IAEItemStack, Long> readReturns(NBTTagCompound tag) {
        Map<IAEItemStack, Long> returns = new LinkedHashMap<>();
        if (!tag.hasKey("R", Constants.NBT.TAG_LIST)) {
            return returns;
        }
        NBTTagList list = tag.getTagList("R", Constants.NBT.TAG_COMPOUND);
        Map<ResourceKey, Long> seen = new TreeMap<>();
        for (int i = 0; i < list.tagCount(); i++) {
            NBTTagCompound entry = list.getCompoundTagAt(i);
            IAEItemStack key = AEItemStack.fromNBT(entry);
            long amount = entry.getLong("N");
            ResourceKey resource = ResourceKey.from(key);
            if (key == null || resource == null || amount <= 0L || seen.containsKey(resource)) {
                return null;
            }
            seen.put(resource, amount);
            returns.merge(RecursiveCraftingHelper.canon(key), amount, Long::sum);
        }
        return returns;
    }

    private static List<IAEItemStack> readOutputs(NBTTagCompound tag) {
        if (!tag.hasKey("O")) {
            return null;
        }
        if (!tag.hasKey("O", 9)) {
            return null;
        }
        List<IAEItemStack> outputs = new ArrayList<>();
        NBTTagList list = tag.getTagList("O", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < list.tagCount(); i++) {
            IAEItemStack stack = AEItemStack.fromNBT(list.getCompoundTagAt(i));
            if (stack == null || stack.getStackSize() <= 0L) {
                return null;
            }
            outputs.add(stack);
        }
        return outputs;
    }

    private static List<ICraftingPatternDetails> patterns(CraftingGridAccess access) {
        Map<IAEItemStack, List<ICraftingPatternDetails>> snapshot = access.ae2enhanced$craftableSnapshot();
        if (snapshot == null || snapshot.isEmpty()) {
            return Collections.emptyList();
        }
        Set<ICraftingPatternDetails> unique = Collections.newSetFromMap(new IdentityHashMap<>());
        List<ICraftingPatternDetails> result = new ArrayList<>();
        for (List<ICraftingPatternDetails> list : snapshot.values()) {
            if (list == null) {
                continue;
            }
            for (ICraftingPatternDetails pattern : list) {
                if (pattern != null && unique.add(pattern)) {
                    result.add(pattern);
                }
            }
        }
        return result;
    }

    private static ICraftingPatternDetails match(List<ICraftingPatternDetails> pool, ItemStack target,
            List<IAEItemStack> slots, List<IAEItemStack> outputs) {
        if (target.isEmpty()) {
            return null;
        }
        ICraftingPatternDetails matched = null;
        for (ICraftingPatternDetails pattern : pool) {
            ItemStack stored = pattern.getPattern();
            if (stored == null || stored.isEmpty()) {
                continue;
            }
            ItemStack comparable = target.copy();
            comparable.setCount(stored.getCount());
            if (!ItemStack.areItemStacksEqual(stored, comparable)
                    || !slotsCompatible(pattern.getInputs(), slots)
                    || !outputsCompatible(pattern.getCondensedOutputs(), outputs)) {
                continue;
            }
            if (matched != null) {
                return null;
            }
            matched = pattern;
        }
        return matched;
    }

    private static boolean slotsCompatible(IAEItemStack[] patternInputs, List<IAEItemStack> slots) {
        if (patternInputs.length != slots.size()) {
            return false;
        }
        for (int i = 0; i < patternInputs.length; i++) {
            IAEItemStack pattern = patternInputs[i];
            IAEItemStack selected = slots.get(i);
            if ((pattern == null || pattern.getStackSize() <= 0L) != (selected == null)) {
                return false;
            }
        }
        return true;
    }

    private static boolean outputsCompatible(IAEItemStack[] patternOutputs, List<IAEItemStack> saved) {
        Map<ResourceKey, Long> expected = new TreeMap<>();
        for (IAEItemStack output : patternOutputs) {
            if (output != null && output.getStackSize() > 0L) {
                ResourceKey key = ResourceKey.from(output);
                if (key == null) {
                    return false;
                }
                try {
                    expected.merge(key, output.getStackSize(), Math::addExact);
                } catch (ArithmeticException overflow) {
                    return false;
                }
            }
        }
        Map<ResourceKey, Long> actual = new TreeMap<>();
        for (IAEItemStack output : saved) {
            ResourceKey key = ResourceKey.from(output);
            if (key == null) {
                return false;
            }
            try {
                actual.merge(key, output.getStackSize(), Math::addExact);
            } catch (ArithmeticException overflow) {
                return false;
            }
        }
        return expected.equals(actual);
    }
}

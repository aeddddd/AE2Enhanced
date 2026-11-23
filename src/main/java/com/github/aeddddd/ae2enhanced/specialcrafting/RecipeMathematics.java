package com.github.aeddddd.ae2enhanced.specialcrafting;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;

/** 配方输入、替代和返还的唯一快照口径；不执行求解或库存修复。 */
public final class RecipeMathematics {
    public static final int MAX_VARIANTS_PER_SLOT = 4;
    public static final int MAX_VARIANTS_PER_PATTERN = 64;

    private RecipeMathematics() {
    }

    public static Map<IAEItemStack, Long> condensedInputs(ICraftingPatternDetails pattern,
            Map<IAEItemStack, Long> variantOverride) {
        Map<IAEItemStack, Long> merged = new LinkedHashMap<>();
        if (variantOverride.isEmpty()) {
            for (IAEItemStack input : pattern.getCondensedInputs()) {
                if (input != null && input.getStackSize() > 0) {
                    merged.merge(RecursiveCraftingHelper.canon(input), input.getStackSize(), Long::sum);
                }
            }
            return merged;
        }
        for (IAEItemStack input : pattern.getInputs()) {
            if (input != null && input.getStackSize() > 0) {
                merged.merge(RecursiveCraftingHelper.canon(input), input.getStackSize(), Long::sum);
            }
        }
        for (Map.Entry<IAEItemStack, Long> entry : variantOverride.entrySet()) {
            merged.merge(entry.getKey(), entry.getValue(), Long::sum);
        }
        for (long value : merged.values()) {
            if (value < 0) {
                throw new ArithmeticException("替代变体产生负的净输入数量");
            }
        }
        merged.values().removeIf(value -> value == 0);
        return merged;
    }

    public static List<Map<IAEItemStack, Long>> expandVariants(ICraftingPatternDetails pattern) {
        List<Map<IAEItemStack, Long>> variants = new ArrayList<>();
        variants.add(Collections.emptyMap());
        if (!pattern.isCraftable() || !pattern.canSubstitute()) {
            return variants;
        }
        IAEItemStack[] slots = pattern.getInputs();
        List<Integer> expandableSlots = new ArrayList<>();
        List<List<IAEItemStack>> candidates = new ArrayList<>();
        for (int slot = 0; slot < slots.length; slot++) {
            IAEItemStack input = slots[slot];
            if (input == null || input.getStackSize() <= 0) {
                continue;
            }
            IAEItemStack encoded = RecursiveCraftingHelper.canon(input);
            List<IAEItemStack> slotCandidates = new ArrayList<>();
            slotCandidates.add(encoded);
            Set<IAEItemStack> seen = new HashSet<>();
            seen.add(encoded);
            List<IAEItemStack> substitutes = pattern.getSubstituteInputs(slot);
            if (substitutes != null) {
                for (IAEItemStack substitute : substitutes) {
                    if (substitute == null) {
                        continue;
                    }
                    IAEItemStack canon = RecursiveCraftingHelper.canon(substitute);
                    if (seen.add(canon)) {
                        slotCandidates.add(canon);
                    }
                }
            }
            if (slotCandidates.size() > MAX_VARIANTS_PER_SLOT) {
                throw new ArithmeticException("替代槽候选超过当前模型预算: " + slotCandidates.size());
            }
            if (slotCandidates.size() >= 2) {
                expandableSlots.add(slot);
                candidates.add(slotCandidates);
            }
        }
        if (expandableSlots.isEmpty()) {
            return variants;
        }
        int combinations = 1;
        for (List<IAEItemStack> slotCandidates : candidates) {
            if (slotCandidates.size() > MAX_VARIANTS_PER_PATTERN / combinations) {
                throw new ArithmeticException("替代变体组合超过当前模型预算: " + MAX_VARIANTS_PER_PATTERN);
            }
            combinations *= slotCandidates.size();
        }
        for (int combination = 1; combination < combinations; combination++) {
            int remaining = combination;
            Map<IAEItemStack, Long> override = new LinkedHashMap<>();
            for (int index = expandableSlots.size() - 1; index >= 0; index--) {
                int pick = remaining % candidates.get(index).size();
                remaining /= candidates.get(index).size();
                IAEItemStack encoded = candidates.get(index).get(0);
                IAEItemStack chosen = candidates.get(index).get(pick);
                if (!chosen.equals(encoded)) {
                    int slot = expandableSlots.get(index);
                    override.merge(encoded, -slots[slot].getStackSize(), Long::sum);
                    override.merge(chosen, slots[slot].getStackSize(), Long::sum);
                }
            }
            if (!override.isEmpty()) {
                variants.add(override);
            }
        }
        return variants;
    }

    public static Map<IAEItemStack, Long> returnsPerCraft(ICraftingPatternDetails pattern) {
        if (pattern instanceof ReturnsProvider) {
            Map<IAEItemStack, Long> result = new LinkedHashMap<>();
            for (Map.Entry<IAEItemStack, Long> entry : ((ReturnsProvider) pattern).returnsPerCraft().entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null && entry.getValue() > 0) {
                    result.merge(RecursiveCraftingHelper.canon(entry.getKey()), entry.getValue(), Long::sum);
                }
            }
            return result;
        }
        Map<IAEItemStack, Long> remaining = RecipeRemainingResolver.remainingPerCraft(pattern);
        if (remaining != null) {
            Map<IAEItemStack, Long> result = new LinkedHashMap<>();
            for (Map.Entry<IAEItemStack, Long> entry : remaining.entrySet()) {
                if (entry.getValue() > 0) {
                    result.put(entry.getKey(), entry.getValue());
                }
            }
            return result;
        }
        Map<IAEItemStack, Long> result = new LinkedHashMap<>();
        for (IAEItemStack input : pattern.getCondensedInputs()) {
            if (input == null) {
                continue;
            }
            Item item = input.getItem();
            ItemStack definition = input.getDefinition();
            if (item == null || !item.hasContainerItem(definition)) {
                continue;
            }
            ItemStack container = item.getContainerItem(definition);
            if (container.isEmpty()) {
                continue;
            }
            IAEItemStack stack = AEItemStack.fromItemStack(container);
            if (stack != null) {
                result.merge(RecursiveCraftingHelper.canon(stack), input.getStackSize(), Long::sum);
            }
        }
        return result;
    }

    public static boolean containsInput(ICraftingPatternDetails pattern, IAEItemStack containerKey) {
        for (IAEItemStack input : pattern.getCondensedInputs()) {
            if (input != null && containerKey.equals(input)) {
                return true;
            }
        }
        return false;
    }

    /** 快照等无原生配方对象的数据源直接提供每次合成的返还表。 */
    public interface ReturnsProvider {
        Map<IAEItemStack, Long> returnsPerCraft();
    }
}

package com.github.aeddddd.ae2enhanced.specialcrafting;

import com.github.aeddddd.ae2enhanced.im.StableOrder;
import com.github.aeddddd.ae2enhanced.im.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.im.RecipeMathematics;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import java.util.*;

/**
 * 把净输入分配回样板槽位；原生物化与 Huge CPU 执行共用同一份选择规则。
 *
 * <p>选择顺序固定：先编码物品，再按 {@link StableOrder} 排序后续候选；不得因调用方不同
 * 而改变替代变体的落位。</p>
 */
public final class PatternSlotFiller {

    private PatternSlotFiller() {
    }

    /** 返回与 {@code pattern.getInputs()} 等长的槽位选择；无法分配时返回 {@code null}。 */
    public static IAEItemStack[] fillSlots(ICraftingPatternDetails pattern,
            Map<IAEItemStack, Long> variantInputs) {
        IAEItemStack[] slots = pattern.getInputs();
        IAEItemStack[] selected = new IAEItemStack[slots.length];
        Map<IAEItemStack, Long> remaining = new LinkedHashMap<>(
                RecipeMathematics.condensedInputs(pattern, variantInputs));
        return select(pattern, slots, selected, remaining, 0) ? selected : null;
    }

    private static boolean select(ICraftingPatternDetails pattern, IAEItemStack[] slots,
            IAEItemStack[] selected, Map<IAEItemStack, Long> remaining, int slot) {
        if (slot == slots.length) {
            return true;
        }
        IAEItemStack encodedStack = slots[slot];
        if (encodedStack == null || encodedStack.getStackSize() <= 0) {
            return select(pattern, slots, selected, remaining, slot + 1);
        }
        IAEItemStack encoded = RecursiveCraftingHelper.canon(encodedStack);
        Set<IAEItemStack> candidateSet = new HashSet<>();
        List<IAEItemStack> substitutes = pattern.getSubstituteInputs(slot);
        if (substitutes != null) {
            for (IAEItemStack substitute : substitutes) {
                if (substitute != null) {
                    candidateSet.add(RecursiveCraftingHelper.canon(substitute));
                }
            }
        }
        List<IAEItemStack> candidates = new ArrayList<>();
        candidates.add(encoded);
        for (IAEItemStack candidate : StableOrder.sortedKeys(candidateSet)) {
            if (!candidate.equals(encoded)) {
                candidates.add(candidate);
            }
        }
        long amount = encodedStack.getStackSize();
        for (IAEItemStack candidate : candidates) {
            long available = remaining.getOrDefault(candidate, 0L);
            if (available < amount) {
                continue;
            }
            remaining.put(candidate, available - amount);
            selected[slot] = candidate;
            if (select(pattern, slots, selected, remaining, slot + 1)) {
                return true;
            }
            remaining.put(candidate, available);
            selected[slot] = null;
        }
        return false;
    }
}

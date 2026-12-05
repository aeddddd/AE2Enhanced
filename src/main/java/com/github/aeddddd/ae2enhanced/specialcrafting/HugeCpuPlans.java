package com.github.aeddddd.ae2enhanced.specialcrafting;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuPlan;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuPlanBuilder;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把 {@link ResolvedPlan} 适配为 crafting 侧的 {@link HugeCpuPlan}：
 * 见证顺序、净输入与替代槽位选择都在本包完成，执行侧不重复推断。
 */
public final class HugeCpuPlans {

    private HugeCpuPlans() {
    }

    public static HugeCpuPlan of(ResolvedPlan plan) {
        List<HugeCpuPlan.Step> steps = new ArrayList<>();
        for (ResolvedPlan.ScheduleStep scheduleStep : plan.schedule()) {
            steps.add(step(scheduleStep.execution(), scheduleStep.count()));
        }
        Map<IAEItemStack, BigInteger> initialExtractions = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, HugeCount> entry : plan.initialExtractionsHuge().entrySet()) {
            initialExtractions.put(entry.getKey(), entry.getValue().toBigInteger());
        }
        Map<IAEItemStack, BigInteger> missing = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, HugeCount> entry : plan.missingHuge().entrySet()) {
            missing.put(entry.getKey(), entry.getValue().toBigInteger());
        }
        Map<IAEItemStack, BigInteger> emissions = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, HugeCount> entry : plan.emissionObligationsHuge().entrySet()) {
            emissions.put(entry.getKey(), entry.getValue().toBigInteger());
        }
        return HugeCpuPlanBuilder.of(plan.rootDemand(), initialExtractions, steps,
                plan.materializable(), missing, emissions);
    }

    /** 单个执行记录的中性步视图；替代变体选择在此完成。 */
    public static HugeCpuPlan.Step step(ResolvedPlan.ExecutionRecord execution, HugeCount count) {
        return step(execution.pattern(), execution.variantInputsView(), count);
    }

    static HugeCpuPlan.Step step(ICraftingPatternDetails pattern, Map<IAEItemStack, Long> variantInputs,
            HugeCount count) {
        Map<IAEItemStack, Long> perCraft = RecipeMathematics.condensedInputs(pattern, variantInputs);
        IAEItemStack[] patternSlots = pattern.getInputs();
        IAEItemStack[] selected = PatternSlotFiller.fillSlots(pattern, variantInputs);
        List<IAEItemStack> slots = null;
        if (selected != null) {
            slots = new ArrayList<>(selected.length);
            for (int i = 0; i < selected.length; i++) {
                if (selected[i] == null || patternSlots[i] == null || patternSlots[i].getStackSize() <= 0L) {
                    slots.add(null);
                    continue;
                }
                IAEItemStack placed = selected[i].copy();
                placed.setStackSize(patternSlots[i].getStackSize());
                slots.add(placed);
            }
        }
        return HugeCpuPlanBuilder.step(pattern, count.toBigInteger(), perCraft, slots,
                RecipeMathematics.returnsPerCraft(pattern));
    }
}

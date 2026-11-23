package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;

/** 有界批次序列；每一步的原子输入均已由前缀库存证明可满足。 */
public final class ScheduleWitness {
    public final List<Step> steps;
    public final Map<IAEItemStack, BigInteger> initialStock;
    public final Map<IAEItemStack, BigInteger> finalStock;
    ScheduleWitness(List<Step> steps, Map<IAEItemStack, BigInteger> initialStock,
            Map<IAEItemStack, BigInteger> finalStock) {
        this.steps = Collections.unmodifiableList(new ArrayList<>(steps));
        this.initialStock = immutable(initialStock);
        this.finalStock = immutable(finalStock);
    }

    private static Map<IAEItemStack, BigInteger> immutable(Map<IAEItemStack, BigInteger> source) {
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : source.entrySet()) {
            result.put(RecursiveCraftingHelper.canon(entry.getKey()), entry.getValue());
        }
        return Collections.unmodifiableMap(result);
    }

    public static final class Step {
        public final IntegerPlan.Execution execution;
        public final BigInteger count;

        Step(IntegerPlan.Execution execution, BigInteger count) {
            this.execution = execution;
            this.count = count;
        }
    }
}

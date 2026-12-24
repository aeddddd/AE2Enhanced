package com.github.aeddddd.ae2enhanced.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import appeng.api.storage.data.IAEItemStack;


/** 有界批次序列；每一步的原子输入均已由前缀库存证明可满足。 */
public final class ScheduleWitness {
    public final List<Step> steps;
    public final Map<IAEItemStack, BigInteger> initialStock;
    public final Map<IAEItemStack, BigInteger> finalStock;
    ScheduleWitness(List<Step> steps, Map<IAEItemStack, BigInteger> initialStock,
            Map<IAEItemStack, BigInteger> finalStock) {
        this.steps = Collections.unmodifiableList(new ArrayList<>(steps));
        this.initialStock = immutable(initialStock);
        // 调度结束后移交独占的规范键库存表，不再次复制全网物品。
        this.finalStock = Collections.unmodifiableMap(finalStock);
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
        /** 从此步起 roundSize 步依次执行，共 repetitions 轮。普通步为 1/1。 */
        public final int roundSize;
        public final BigInteger repetitions;

        Step(IntegerPlan.Execution execution, BigInteger count) {
            this(execution, count, 1, BigInteger.ONE);
        }

        Step(IntegerPlan.Execution execution, BigInteger count, int roundSize, BigInteger repetitions) {
            this.execution = execution;
            this.count = count;
            this.roundSize = roundSize;
            this.repetitions = repetitions;
        }
    }
}

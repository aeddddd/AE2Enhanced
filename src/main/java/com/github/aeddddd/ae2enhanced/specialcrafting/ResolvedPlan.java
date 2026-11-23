package com.github.aeddddd.ae2enhanced.specialcrafting;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.im.IntegerPlan;

/** 已解决 IM 的不可变物化契约；超 long 投影必须显式失败。 */
public final class ResolvedPlan {
    private final IAEItemStack rootDemand;
    private final List<ExecutionRecord> executions;
    private final Map<IAEItemStack, Long> initialExtractions;
    private final long initialExtractedBytes;
    private final Map<IAEItemStack, Long> emissionObligations;
    private final Map<IAEItemStack, Long> missing;
    private final int unresolvedUnits;
    private final boolean cycleBoundary;

    private ResolvedPlan(IAEItemStack rootDemand, List<ExecutionRecord> executions,
            Map<IAEItemStack, Long> initialExtractions, long initialExtractedBytes,
            Map<IAEItemStack, Long> emissionObligations, Map<IAEItemStack, Long> missing, int unresolvedUnits,
            boolean cycleBoundary) {
        this.rootDemand = rootDemand.copy();
        this.executions = Collections.unmodifiableList(new ArrayList<>(executions));
        this.initialExtractions = immutableAmounts(initialExtractions);
        this.initialExtractedBytes = initialExtractedBytes;
        this.emissionObligations = immutableAmounts(emissionObligations);
        this.missing = immutableAmounts(missing);
        this.unresolvedUnits = unresolvedUnits;
        this.cycleBoundary = cycleBoundary;
    }

    static ResolvedPlan of(IAEItemStack rootDemand, IntegerPlan plan, NetworkPatternIndex index) {
        if (plan.status == IntegerPlan.Status.UNRESOLVED
                || (plan.status == IntegerPlan.Status.FEASIBLE || plan.status == IntegerPlan.Status.OPTIMAL)
                        && !plan.materializable()) {
            throw new IllegalArgumentException("无完整见证或无缺料保证的 IM 结果不能生成 ResolvedPlan");
        }
        List<ExecutionRecord> executions = new ArrayList<>();
        boolean cycleBoundary = false;
        for (IntegerPlan.Execution execution : plan.executions) {
            executions.add(new ExecutionRecord(execution.pattern, execution.variantInputs,
                    execution.count.longValueExact()));
            cycleBoundary |= index.isCycleStep(execution.pattern);
        }
        boolean shortagePrefix = plan.status == IntegerPlan.Status.INFEASIBLE && plan.witness == null;
        Map<IAEItemStack, BigInteger> extractionSource = shortagePrefix
                ? plan.simulatedExtractions
                : plan.initialExtractions;
        Map<IAEItemStack, BigInteger> emissionSource = shortagePrefix
                ? plan.simulatedEmissions
                : plan.emissions;
        Map<IAEItemStack, Long> extracted = exactLongAmounts(extractionSource);
        long bytes = 0L;
        for (long amount : extracted.values()) {
            bytes = SaturatedMath.add(bytes, amount);
        }
        return new ResolvedPlan(rootDemand, executions, extracted, bytes, exactLongAmounts(emissionSource),
                exactLongAmounts(plan.missing), 0, cycleBoundary);
    }

    private static Map<IAEItemStack, Long> exactLongAmounts(Map<IAEItemStack, BigInteger> source) {
        Map<IAEItemStack, Long> result = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, BigInteger> entry : source.entrySet()) {
            result.put(RecursiveCraftingHelper.canon(entry.getKey()), entry.getValue().longValueExact());
        }
        return result;
    }

    private static Map<IAEItemStack, Long> immutableAmounts(Map<IAEItemStack, Long> source) {
        return Collections.unmodifiableMap(copyAmounts(source));
    }

    private static Map<IAEItemStack, Long> copyAmounts(Map<IAEItemStack, Long> source) {
        Map<IAEItemStack, Long> copy = new LinkedHashMap<>();
        for (Map.Entry<IAEItemStack, Long> entry : source.entrySet()) {
            IAEItemStack key = RecursiveCraftingHelper.canon(entry.getKey()).copy();
            key.setStackSize(1L);
            copy.put(key, entry.getValue());
        }
        return copy;
    }

    public IAEItemStack rootDemand() {
        return this.rootDemand.copy();
    }

    public List<ExecutionRecord> executions() {
        return this.executions;
    }

    public Map<IAEItemStack, Long> initialExtractions() {
        return Collections.unmodifiableMap(copyAmounts(this.initialExtractions));
    }

    public long initialExtractedBytes() {
        return this.initialExtractedBytes;
    }

    public Map<IAEItemStack, Long> emissionObligations() {
        return Collections.unmodifiableMap(copyAmounts(this.emissionObligations));
    }

    public Map<IAEItemStack, Long> missing() {
        return Collections.unmodifiableMap(copyAmounts(this.missing));
    }

    public int unresolvedUnits() {
        return this.unresolvedUnits;
    }

    public boolean hasCycleBoundary() {
        return this.cycleBoundary;
    }

    Map<IAEItemStack, Long> initialExtractionsView() {
        return this.initialExtractions;
    }

    Map<IAEItemStack, Long> emissionObligationsView() {
        return this.emissionObligations;
    }

    Map<IAEItemStack, Long> missingView() {
        return this.missing;
    }

    public static final class ExecutionRecord {
        private final ICraftingPatternDetails pattern;
        private final Map<IAEItemStack, Long> variantInputs;
        private final long count;

        private ExecutionRecord(ICraftingPatternDetails pattern, Map<IAEItemStack, Long> variantInputs, long count) {
            this.pattern = pattern;
            this.variantInputs = immutableAmounts(variantInputs);
            this.count = count;
        }

        public ICraftingPatternDetails pattern() {
            return this.pattern;
        }

        public Map<IAEItemStack, Long> variantInputs() {
            return Collections.unmodifiableMap(copyAmounts(this.variantInputs));
        }

        public long count() {
            return this.count;
        }

        Map<IAEItemStack, Long> variantInputsView() {
            return this.variantInputs;
        }
    }
}

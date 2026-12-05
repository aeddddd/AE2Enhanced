package com.github.aeddddd.ae2enhanced.craftingapi;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import java.math.BigInteger;
import java.util.*;

/** {@link HugeCpuPlan} 的不可变实现工厂；specialcrafting 与恢复解码共用。 */
public final class HugeCpuPlanBuilder {

    private HugeCpuPlanBuilder() {
    }

    public static HugeCpuPlan of(IAEItemStack rootOutput, Map<IAEItemStack, BigInteger> initialExtractions,
            List<HugeCpuPlan.Step> steps) {
        return of(rootOutput, initialExtractions, steps, true, Collections.emptyMap(), Collections.emptyMap());
    }

    public static HugeCpuPlan of(IAEItemStack rootOutput, Map<IAEItemStack, BigInteger> initialExtractions,
            List<HugeCpuPlan.Step> steps, boolean materializable,
            Map<IAEItemStack, BigInteger> missing) {
        return of(rootOutput, initialExtractions, steps, materializable, missing, Collections.emptyMap());
    }

    public static HugeCpuPlan of(IAEItemStack rootOutput, Map<IAEItemStack, BigInteger> initialExtractions,
            List<HugeCpuPlan.Step> steps, boolean materializable,
            Map<IAEItemStack, BigInteger> missing, Map<IAEItemStack, BigInteger> emissionObligations) {
        return new Plan(rootOutput, initialExtractions, steps, materializable, missing, emissionObligations);
    }

    public static HugeCpuPlan.Step step(ICraftingPatternDetails pattern, BigInteger count,
            Map<IAEItemStack, Long> perCraftInputs, List<IAEItemStack> inputSlots) {
        return new Step(pattern, count, perCraftInputs, inputSlots, Collections.emptyMap());
    }

    public static HugeCpuPlan.Step step(ICraftingPatternDetails pattern, BigInteger count,
            Map<IAEItemStack, Long> perCraftInputs, List<IAEItemStack> inputSlots,
            Map<IAEItemStack, Long> perCraftReturns) {
        return new Step(pattern, count, perCraftInputs, inputSlots, perCraftReturns);
    }

    private static final class Plan implements HugeCpuPlan {
        private final IAEItemStack rootOutput;
        private final Map<IAEItemStack, BigInteger> initialExtractions;
        private final List<Step> steps;
        private final boolean materializable;
        private final Map<IAEItemStack, BigInteger> missing;
        private final Map<IAEItemStack, BigInteger> emissionObligations;

        private Plan(IAEItemStack rootOutput, Map<IAEItemStack, BigInteger> initialExtractions,
                List<HugeCpuPlan.Step> steps, boolean materializable,
                Map<IAEItemStack, BigInteger> missing, Map<IAEItemStack, BigInteger> emissionObligations) {
            this.rootOutput = rootOutput.copy();
            Map<IAEItemStack, BigInteger> initial = new LinkedHashMap<>();
            for (Map.Entry<IAEItemStack, BigInteger> entry : initialExtractions.entrySet()) {
                IAEItemStack key = entry.getKey().copy();
                key.setStackSize(1L);
                initial.put(key, entry.getValue());
            }
            this.initialExtractions = Collections.unmodifiableMap(initial);
            List<Step> copy = new ArrayList<>(steps.size());
            for (HugeCpuPlan.Step step : steps) {
                copy.add((Step) step);
            }
            this.steps = Collections.unmodifiableList(copy);
            this.materializable = materializable;
            Map<IAEItemStack, BigInteger> missingCopy = new LinkedHashMap<>();
            if (missing != null) {
                for (Map.Entry<IAEItemStack, BigInteger> entry : missing.entrySet()) {
                    IAEItemStack key = entry.getKey().copy();
                    key.setStackSize(1L);
                    missingCopy.put(key, entry.getValue());
                }
            }
            this.missing = Collections.unmodifiableMap(missingCopy);
            Map<IAEItemStack, BigInteger> emissionCopy = new LinkedHashMap<>();
            for (Map.Entry<IAEItemStack, BigInteger> entry : emissionObligations.entrySet()) {
                IAEItemStack key = entry.getKey().copy();
                key.setStackSize(1L);
                emissionCopy.put(key, entry.getValue());
            }
            this.emissionObligations = Collections.unmodifiableMap(emissionCopy);
        }

        @Override
        public IAEItemStack rootOutput() {
            return this.rootOutput.copy();
        }

        @Override
        public Map<IAEItemStack, BigInteger> initialExtractions() {
            Map<IAEItemStack, BigInteger> copy = new LinkedHashMap<>();
            for (Map.Entry<IAEItemStack, BigInteger> entry : this.initialExtractions.entrySet()) {
                IAEItemStack key = entry.getKey().copy();
                key.setStackSize(1L);
                copy.put(key, entry.getValue());
            }
            return Collections.unmodifiableMap(copy);
        }

        @Override
        public Map<IAEItemStack, BigInteger> emissionObligations() {
            Map<IAEItemStack, BigInteger> copy = new LinkedHashMap<>();
            for (Map.Entry<IAEItemStack, BigInteger> entry : this.emissionObligations.entrySet()) {
                IAEItemStack key = entry.getKey().copy();
                key.setStackSize(1L);
                copy.put(key, entry.getValue());
            }
            return Collections.unmodifiableMap(copy);
        }

        @Override
        public List<Step> steps() {
            return this.steps;
        }

        @Override
        public boolean materializable() {
            return this.materializable;
        }

        @Override
        public Map<IAEItemStack, BigInteger> missing() {
            Map<IAEItemStack, BigInteger> copy = new LinkedHashMap<>();
            for (Map.Entry<IAEItemStack, BigInteger> entry : this.missing.entrySet()) {
                IAEItemStack key = entry.getKey().copy();
                key.setStackSize(1L);
                copy.put(key, entry.getValue());
            }
            return Collections.unmodifiableMap(copy);
        }
    }

    private static final class Step implements HugeCpuPlan.Step {
        private final ICraftingPatternDetails pattern;
        private final BigInteger count;
        private final Map<IAEItemStack, Long> perCraftInputs;
        private final List<IAEItemStack> inputSlots;
        private final Map<IAEItemStack, Long> perCraftReturns;

        private Step(ICraftingPatternDetails pattern, BigInteger count, Map<IAEItemStack, Long> perCraftInputs,
                List<IAEItemStack> inputSlots, Map<IAEItemStack, Long> perCraftReturns) {
            this.pattern = pattern;
            this.count = count;
            Map<IAEItemStack, Long> inputs = new LinkedHashMap<>();
            for (Map.Entry<IAEItemStack, Long> entry : perCraftInputs.entrySet()) {
                IAEItemStack key = entry.getKey().copy();
                key.setStackSize(1L);
                inputs.put(key, entry.getValue());
            }
            this.perCraftInputs = Collections.unmodifiableMap(inputs);
            this.inputSlots = inputSlots == null ? null : Collections.unmodifiableList(new ArrayList<>(inputSlots));
            Map<IAEItemStack, Long> returns = new LinkedHashMap<>();
            if (perCraftReturns != null) {
                for (Map.Entry<IAEItemStack, Long> entry : perCraftReturns.entrySet()) {
                    IAEItemStack key = entry.getKey().copy();
                    key.setStackSize(1L);
                    returns.put(key, entry.getValue());
                }
            }
            this.perCraftReturns = Collections.unmodifiableMap(returns);
        }

        @Override
        public ICraftingPatternDetails pattern() {
            return this.pattern;
        }

        @Override
        public BigInteger count() {
            return this.count;
        }

        @Override
        public Map<IAEItemStack, Long> perCraftInputs() {
            return this.perCraftInputs;
        }

        @Override
        public List<IAEItemStack> inputSlots() {
            return this.inputSlots;
        }

        @Override
        public Map<IAEItemStack, Long> perCraftReturns() {
            return this.perCraftReturns;
        }
    }
}

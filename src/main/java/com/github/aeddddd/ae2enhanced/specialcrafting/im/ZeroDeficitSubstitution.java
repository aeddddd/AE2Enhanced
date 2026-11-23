package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import appeng.api.storage.data.IAEItemStack;

/** 零缺料下可证明的等比例单链代入；其它结果必须回到原模型，不得沿用缩减证明。 */
final class ZeroDeficitSubstitution {
    private ZeroDeficitSubstitution() {
    }

    static Transformation apply(IntegerModel model, SearchBudget budget) throws InterruptedException {
        IntegerModel current = model;
        int[] original = identity(model.variables.size());
        Map<Integer, Integer> aliases = new TreeMap<>();
        Map<Integer, BigInteger> offsets = new TreeMap<>();
        Map<Integer, BigInteger> ratios = new TreeMap<>();
        BigInteger constantCost = BigInteger.ZERO;
        int eliminated = 0;
        while (true) {
            budget.check();
            List<int[]> pairs = findPairs(current, budget);
            if (pairs.isEmpty()) {
                break;
            }
            int[] nextOriginal = new int[current.variables.size() - pairs.size()];
            boolean[] removed = new boolean[current.variables.size()];
            for (int[] pair : pairs) {
                int producer = pair[0];
                int consumer = pair[1];
                int originalProducer = original[producer];
                int originalConsumer = original[consumer];
                BigInteger offset = offset(current, pair);
                BigInteger ratio = ratio(current, pair);
                constantCost = constantCost.add(current.cost()[producer].multiply(offset));
                for (Map.Entry<Integer, Integer> alias : aliases.entrySet()) {
                    if (alias.getValue() == originalProducer) {
                        BigInteger oldRatio = ratios.getOrDefault(alias.getKey(), BigInteger.ONE);
                        alias.setValue(originalConsumer);
                        offsets.merge(alias.getKey(), oldRatio.multiply(offset), BigInteger::add);
                        ratios.merge(alias.getKey(), ratio, BigInteger::multiply);
                    }
                }
                aliases.put(originalProducer, originalConsumer);
                offsets.merge(originalProducer, offset, BigInteger::add);
                ratios.merge(originalProducer, ratio, BigInteger::multiply);
                removed[producer] = true;
                eliminated++;
            }
            current = eliminate(current, pairs);
            int retained = 0;
            for (int col = 0; col < original.length; col++) {
                if (!removed[col]) {
                    nextOriginal[retained++] = original[col];
                }
            }
            original = nextOriginal;
        }
        if (eliminated == 0) {
            return null;
        }
        int[] targets = new int[model.variables.size()];
        Arrays.fill(targets, -1);
        BigInteger[] restoredOffsets = new BigInteger[model.variables.size()];
        BigInteger[] restoredRatios = new BigInteger[model.variables.size()];
        Arrays.fill(restoredOffsets, BigInteger.ZERO);
        Arrays.fill(restoredRatios, BigInteger.ONE);
        for (Map.Entry<Integer, Integer> alias : aliases.entrySet()) {
            targets[alias.getKey()] = alias.getValue();
            restoredOffsets[alias.getKey()] = offsets.getOrDefault(alias.getKey(), BigInteger.ZERO);
            restoredRatios[alias.getKey()] = ratios.getOrDefault(alias.getKey(), BigInteger.ONE);
        }
        return new Transformation(current, original, targets, restoredOffsets, restoredRatios, constantCost, eliminated);
    }

    private static List<int[]> findPairs(IntegerModel model, SearchBudget budget) throws InterruptedException {
        boolean[] infinite = model.infiniteSupply();
        int[] sources = model.sourceCol();
        boolean[] used = new boolean[model.variables.size()];
        List<int[]> result = new ArrayList<>();
        for (int row = 0; row < model.keys.size(); row++) {
            if ((row & 63) == 0) {
                budget.check();
            }
            if (infinite[row] || sources[row] >= 0 || model.rhs(row).signum() < 0) {
                continue;
            }
            int producer = -1;
            int consumer = -1;
            BigInteger amount = null;
            boolean valid = true;
            for (int col = 0; col < model.structuralColumns; col++) {
                BigInteger coefficient = model.columns.get(col).get(row);
                if (coefficient == null) {
                    continue;
                }
                if (coefficient.signum() > 0) {
                    if (producer >= 0) {
                        valid = false;
                        break;
                    }
                    producer = col;
                    amount = coefficient;
                } else {
                    if (consumer >= 0) {
                        valid = false;
                        break;
                    }
                    consumer = col;
                }
            }
            if (!valid || producer < 0 || consumer < 0 || producer >= model.variables.size()
                    || consumer >= model.variables.size() || producer == consumer || used[producer] || used[consumer]
                    || model.columns.get(consumer).get(row).negate().mod(amount).signum() != 0
                    || !eligibleProducer(model, producer) || !eligibleConsumer(model, producer, consumer)) {
                continue;
            }
            BigInteger producerUpper = model.variables.get(producer).upper;
            if (producerUpper != null && producerUpper.compareTo(offset(model, new int[] { producer, consumer, row })) < 0) {
                continue;
            }
            used[producer] = true;
            used[consumer] = true;
            result.add(new int[] { producer, consumer, row });
        }
        return result;
    }

    private static BigInteger offset(IntegerModel model, int[] pair) {
        BigInteger amount = model.columns.get(pair[0]).get(pair[2]);
        BigInteger[] qr = model.rhs(pair[2]).divideAndRemainder(amount);
        return qr[1].signum() == 0 ? qr[0] : qr[0].add(BigInteger.ONE);
    }

    private static BigInteger ratio(IntegerModel model, int[] pair) {
        return model.columns.get(pair[1]).get(pair[2]).negate()
                .divide(model.columns.get(pair[0]).get(pair[2]));
    }

    private static boolean eligibleProducer(IntegerModel model, int producer) {
        int positive = 0;
        for (BigInteger coefficient : model.columns.get(producer).values()) {
            if (coefficient.signum() > 0) {
                positive++;
            }
        }
        if (positive != 1) {
            return false;
        }
        for (IntegerModel.ActivityLink link : model.activityLinks) {
            if (link.executionColumn == producer) {
                return false;
            }
        }
        for (IntegerModel.CoverRow row : model.auxiliaryRows) {
            if (row.coefficients.containsKey(producer) || row.reverseCoefficients.containsKey(producer)) {
                return false;
            }
        }
        for (IntegerModel.SeedActivation seed : model.seedActivations) {
            if (seed.executionColumn == producer) {
                return false;
            }
        }
        return true;
    }

    private static boolean eligibleConsumer(IntegerModel model, int producer, int consumer) {
        IntegerModel.Variable left = model.variables.get(producer);
        IntegerModel.Variable right = model.variables.get(consumer);
        if (!left.variantInputs.isEmpty() || !right.variantInputs.isEmpty()
                || !left.activationInputs.isEmpty() || !right.activationInputs.isEmpty()) {
            return false;
        }
        return (long) left.rank + right.rank <= Integer.MAX_VALUE;
    }

    private static IntegerModel eliminate(IntegerModel model, List<int[]> pairs) {
        int[] mapping = new int[model.structuralColumns];
        int[] mergedProducer = new int[model.structuralColumns];
        boolean[] removed = new boolean[model.structuralColumns];
        BigInteger[] shifts = new BigInteger[model.structuralColumns];
        BigInteger[] ratios = new BigInteger[model.structuralColumns];
        BigInteger[] rhs = model.b();
        Arrays.fill(mapping, -1);
        Arrays.fill(mergedProducer, -1);
        Arrays.fill(shifts, BigInteger.ZERO);
        Arrays.fill(ratios, BigInteger.ONE);
        for (int[] pair : pairs) {
            mergedProducer[pair[1]] = pair[0];
            removed[pair[0]] = true;
            shifts[pair[0]] = offset(model, pair);
            ratios[pair[0]] = ratio(model, pair);
            for (Map.Entry<Integer, BigInteger> entry : model.columns.get(pair[0]).entrySet()) {
                rhs[entry.getKey()] = rhs[entry.getKey()].subtract(entry.getValue().multiply(shifts[pair[0]]));
            }
        }
        List<IntegerModel.Variable> variables = new ArrayList<>();
        List<IntegerModel.ActivityKind> kinds = new ArrayList<>();
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        List<BigInteger> lower = new ArrayList<>();
        List<BigInteger> upper = new ArrayList<>();
        List<BigInteger> cost = new ArrayList<>();
        BigInteger[] oldLower = model.lower();
        BigInteger[] oldUpper = model.upper();
        BigInteger[] oldCost = model.cost();
        for (int col = 0; col < model.structuralColumns; col++) {
            if (removed[col]) {
                continue;
            }
            int producer = mergedProducer[col];
            BigInteger shift = producer >= 0 ? shifts[producer] : BigInteger.ZERO;
            BigInteger ratio = producer >= 0 ? ratios[producer] : BigInteger.ONE;
            mapping[col] = columns.size();
            if (col < model.variables.size()) {
                variables.add(producer >= 0 ? mergedVariable(model, producer, col, ratio, shift)
                        : model.variables.get(col));
            }
            kinds.add(model.kind(col));
            columns.add(producer >= 0 ? mergedColumn(model, producer, col, ratio) : model.columns.get(col));
            lower.add(producer >= 0 ? oldLower[col].max(lowerAfter(oldLower[producer], shift, ratio)) : oldLower[col]);
            upper.add(producer >= 0 ? min(oldUpper[col], upperAfter(oldUpper[producer], shift, ratio)) : oldUpper[col]);
            cost.add(producer >= 0 ? oldCost[col].add(oldCost[producer].multiply(ratio)) : oldCost[col]);
        }
        int structural = columns.size();
        List<IntegerModel.ActivityLink> links = new ArrayList<>();
        for (IntegerModel.ActivityLink link : model.activityLinks) {
            links.add(new IntegerModel.ActivityLink(mapping[link.executionColumn], mapping[link.outputColumn]));
        }
        List<IntegerModel.SeedActivation> seeds = new ArrayList<>();
        for (IntegerModel.SeedActivation seed : model.seedActivations) {
            seeds.add(new IntegerModel.SeedActivation(mapping[seed.executionColumn], mapping[seed.activationColumn],
                    seed.resourceRow, seed.amount));
        }
        List<IntegerModel.CoverRow> auxiliary = new ArrayList<>();
        for (IntegerModel.CoverRow row : model.auxiliaryRows) {
            auxiliary.add(new IntegerModel.CoverRow(remap(row.coefficients, mapping), row.rhs,
                    remap(row.reverseCoefficients, mapping)));
        }
        int[] oldDeficits = model.deficitCol();
        int[] deficits = new int[model.keys.size()];
        int[] sources = new int[model.keys.size()];
        int[] oldSources = model.sourceCol();
        for (int row = 0; row < model.keys.size(); row++) {
            sources[row] = oldSources[row] < 0 ? -1 : mapping[oldSources[row]];
            deficits[row] = columns.size();
            columns.add(model.columns.get(oldDeficits[row]));
            lower.add(BigInteger.ZERO);
            upper.add(model.infiniteSupply()[row] ? BigInteger.ZERO : null);
            cost.add(oldCost[oldDeficits[row]]);
        }
        return new IntegerModel(model.resources, model.keys, variables, structural,
                kinds.toArray(new IntegerModel.ActivityKind[0]), columns, links, seeds, auxiliary, rhs,
                cost.toArray(new BigInteger[0]), lower.toArray(new BigInteger[0]), upper.toArray(new BigInteger[0]),
                deficits, sources, model.infiniteSupply(), model.rawRows);
    }

    private static IntegerModel.Variable mergedVariable(IntegerModel model, int producer, int consumer, BigInteger ratio,
            BigInteger shift) {
        IntegerModel.Variable left = model.variables.get(producer);
        IntegerModel.Variable right = model.variables.get(consumer);
        Map<IAEItemStack, BigInteger> external = new LinkedHashMap<>();
        external.putAll(right.externalInputs);
        for (Map.Entry<IAEItemStack, BigInteger> entry : left.externalInputs.entrySet()) {
            external.merge(entry.getKey(), entry.getValue(), BigInteger::add);
        }
        return new IntegerModel.Variable(right.pattern, right.variantInputs,
                min(right.upper, upperAfter(left.upper, shift, ratio)), external,
                left.rank + right.rank, right.activationInputs);
    }

    private static Map<Integer, BigInteger> mergedColumn(IntegerModel model, int producer, int consumer,
            BigInteger ratio) {
        Map<Integer, BigInteger> result = new TreeMap<>(model.columns.get(consumer));
        for (Map.Entry<Integer, BigInteger> entry : model.columns.get(producer).entrySet()) {
            result.merge(entry.getKey(), entry.getValue().multiply(ratio), BigInteger::add);
        }
        result.values().removeIf(value -> value.signum() == 0);
        return result;
    }

    private static Map<Integer, BigInteger> remap(Map<Integer, BigInteger> source, int[] mapping) {
        Map<Integer, BigInteger> result = new TreeMap<>();
        for (Map.Entry<Integer, BigInteger> entry : source.entrySet()) {
            int mapped = mapping[entry.getKey()];
            if (mapped < 0) {
                throw new IllegalArgumentException("链代入遗漏辅助约束: " + entry.getKey());
            }
            result.put(mapped, entry.getValue());
        }
        return result;
    }

    private static BigInteger lowerAfter(BigInteger lower, BigInteger shift, BigInteger ratio) {
        BigInteger[] qr = lower.subtract(shift).divideAndRemainder(ratio);
        return qr[1].signum() > 0 ? qr[0].add(BigInteger.ONE) : qr[0];
    }

    private static BigInteger upperAfter(BigInteger upper, BigInteger shift, BigInteger ratio) {
        return upper == null ? null : upper.subtract(shift).divide(ratio);
    }

    private static BigInteger min(BigInteger left, BigInteger right) {
        return left == null ? right : right == null ? left : left.min(right);
    }

    private static int[] identity(int size) {
        int[] result = new int[size];
        for (int index = 0; index < size; index++) {
            result[index] = index;
        }
        return result;
    }

    static final class Transformation {
        final IntegerModel model;
        final int eliminated;
        private final int[] original;
        private final int[] aliases;
        private final BigInteger[] offsets;
        private final BigInteger[] ratios;
        final BigInteger constantCost;

        Transformation(IntegerModel model, int[] original, int[] aliases, BigInteger[] offsets, BigInteger[] ratios,
                BigInteger constantCost, int eliminated) {
            this.model = model;
            this.original = original;
            this.aliases = aliases;
            this.offsets = offsets;
            this.ratios = ratios;
            this.constantCost = constantCost;
            this.eliminated = eliminated;
        }

        BigInteger[] restore(BigInteger[] executions) {
            if (executions.length != this.original.length) {
                throw new IllegalArgumentException("链代入恢复维度不一致");
            }
            BigInteger[] restored = new BigInteger[this.aliases.length];
            Arrays.fill(restored, BigInteger.ZERO);
            for (int col = 0; col < executions.length; col++) {
                restored[this.original[col]] = executions[col];
            }
            for (int col = 0; col < restored.length; col++) {
                int target = this.aliases[col];
                if (target >= 0) {
                    if (target == col || this.aliases[target] >= 0) {
                        throw new ArithmeticException("链代入恢复目标未落到保留活动");
                    }
                    restored[col] = restored[target].multiply(this.ratios[col]).add(this.offsets[col]);
                }
            }
            return restored;
        }
    }
}

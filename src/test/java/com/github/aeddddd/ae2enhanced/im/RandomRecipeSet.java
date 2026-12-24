package com.github.aeddddd.ae2enhanced.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

/** 物品 0 为订单目标。只依赖种子、版本与配方数，不依赖 AE2、库存或求解结果。 */
final class RandomRecipeSet {
    static final int EMPTY = -1;
    static final int FILLED = -2;
    static final class Recipe {
        final int output;
        final int count;
        final Map<Integer, Integer> inputs;

        boolean returnsContainer() {
            return inputs.containsKey(EMPTY) || inputs.containsKey(FILLED);
        }

        Recipe(int output, int count, Map<Integer, Integer> inputs) {
            this.output = output;
            this.count = count;
            this.inputs = Collections.unmodifiableMap(inputs);
        }

        @Override
        public String toString() {
            return output + "\t" + count + "\t" + inputs;
        }
    }

    final List<Recipe> recipes;
    final int items;

    RandomRecipeSet(long seed, int size) {
        this(seed, size, false);
    }

    RandomRecipeSet(long seed, int size, boolean cycles) {
        if (size < 1) throw new IllegalArgumentException("size must be positive");
        Random random = new Random(seed);
        Random extra = new Random(seed ^ 0x73e91b42L);
        Map<Integer, Integer> parent = new LinkedHashMap<>();
        Set<Integer> produced = new HashSet<>();
        List<Recipe> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        int known = 1;
        while (result.size() < size) {
            int output = random.nextInt(known);
            int slots = 1 + random.nextInt(3);
            Map<Integer, Integer> inputs = new TreeMap<>();
            for (int i = 0; i < slots; i++) {
                // 只引用更大编号，保证无环。重复抽到同一输入时合并数量。
                int available = known - output - 1;
                int input = available == 0 || random.nextBoolean()
                        ? known++ : output + 1 + random.nextInt(available);
                inputs.merge(input, 1 + random.nextInt(8), Integer::sum);
            }
            int count = 1 + random.nextInt(8);
            // 扩展只追加编号 <= output 的输入，过滤掉这些键就能唯一还原基础配方。
            if (!seen.add(output + "\t" + count + "\t" + inputs)) continue;
            if (cycles) {
                for (int id : inputs.keySet()) parent.putIfAbsent(id, output);
                if (!produced.add(output)) {
                    int mode = extra.nextInt(3);
                    if (mode == 1 && output != 0) inputs.put(parent.get(output), 1 + extra.nextInt(8));
                    if (mode == 2) inputs.put(output, 1 + extra.nextInt(8));
                }
                if (extra.nextInt(4) == 0) inputs.put(extra.nextBoolean() ? EMPTY : FILLED, 1);
            }
            result.add(new Recipe(output, count, inputs));
        }
        recipes = Collections.unmodifiableList(result);
        items = known;
    }

    /** 只按每种物品的第一条配方逐层展开，给出一份肯定够用的原料，不声称最省。 */
    Map<Integer, BigInteger> stockFor(BigInteger amount) {
        if (amount.signum() <= 0) throw new IllegalArgumentException("amount must be positive");
        Recipe[] first = new Recipe[items];
        for (Recipe recipe : recipes) {
            if (first[recipe.output] == null) first[recipe.output] = recipe;
        }
        Map<Integer, BigInteger> need = new LinkedHashMap<>();
        need.put(0, amount);
        for (int i = 0; i < items; i++) {
            Recipe recipe = first[i];
            if (recipe == null || !need.containsKey(i)) continue;
            BigInteger batch = BigInteger.valueOf(recipe.count);
            BigInteger times = need.remove(i).add(batch).subtract(BigInteger.ONE).divide(batch);
            recipe.inputs.forEach((id, count) -> {
                if (id == EMPTY) need.put(EMPTY, BigInteger.ONE);
                else need.merge(id, times.multiply(BigInteger.valueOf(count)), BigInteger::add);
            });
        }
        return need;
    }
}

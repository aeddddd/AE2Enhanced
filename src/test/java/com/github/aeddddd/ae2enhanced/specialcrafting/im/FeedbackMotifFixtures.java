package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.mockito.Mockito;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import com.github.aeddddd.ae2enhanced.test.support.ImTestSupport;

final class FeedbackMotifFixtures {
    final IntegerModel model;
    final List<Integer> demandRows;
    final String description;

    private FeedbackMotifFixtures(IntegerModel model, List<Integer> demandRows, String description) {
        this.model = model;
        this.demandRows = demandRows;
        this.description = description;
    }

    static FeedbackMotifFixtures create(int motifs, int chainLength, int jointInputs, long stockPerInput,
            BigInteger rootDemand, BigInteger upper) {
        if (motifs < 1 || chainLength < 1 || jointInputs < 0 || stockPerInput < 0) {
            throw new IllegalArgumentException("非法反馈 motif 参数");
        }
        List<IAEItemStack> keys = new ArrayList<>();
        keys.add(key(0));
        int[][] hubs = new int[motifs][];
        for (int motif = 0; motif < motifs; motif++) {
            hubs[motif] = new int[2 + chainLength + jointInputs];
            for (int index = 0; index < hubs[motif].length; index++) {
                hubs[motif][index] = keys.size();
                keys.add(key(keys.size()));
            }
        }
        List<IntegerModel.Variable> variables = new ArrayList<>();
        List<Map<Integer, BigInteger>> columns = new ArrayList<>();
        List<IntegerModel.ActivityKind> kinds = new ArrayList<>();
        List<BigInteger> lower = new ArrayList<>();
        List<BigInteger> uppers = new ArrayList<>();
        for (int motif = 0; motif < motifs; motif++) {
            int hub = hubs[motif][0];
            int firstChain = hub + 1;
            int terminalChain = firstChain + chainLength - 1;
            Map<Integer, BigInteger> hubInputs = new TreeMap<>();
            hubInputs.put(terminalChain, BigInteger.ONE);
            for (int input = 0; input < jointInputs; input++) {
                hubInputs.put(firstChain + chainLength + input, BigInteger.ONE);
            }
            addExecution(variables, columns, kinds, lower, uppers, hub, BigInteger.valueOf(2 + motif % 3),
                    hubInputs, upper);
            addExecution(variables, columns, kinds, lower, uppers, firstChain, BigInteger.valueOf(2),
                    Collections.singletonMap(hub, BigInteger.ONE), upper);
            for (int chain = 1; chain < chainLength; chain++) {
                addExecution(variables, columns, kinds, lower, uppers, firstChain + chain,
                        BigInteger.valueOf(chain + 2), Collections.singletonMap(firstChain + chain - 1, BigInteger.ONE),
                        upper);
            }
        }
        Map<Integer, BigInteger> rootInputs = new TreeMap<>();
        for (int[] hub : hubs) {
            rootInputs.put(hub[0], BigInteger.ONE);
        }
        addExecution(variables, columns, kinds, lower, uppers, 0, BigInteger.ONE, rootInputs, upper);
        int[] sources = new int[keys.size()];
        Arrays.fill(sources, -1);
        for (int[] hub : hubs) {
            for (int input = 0; input < jointInputs; input++) {
                int row = hub[1 + chainLength + input];
                sources[row] = columns.size();
                columns.add(Collections.singletonMap(row, BigInteger.ONE));
                kinds.add(IntegerModel.ActivityKind.INVENTORY_SOURCE);
                lower.add(BigInteger.ZERO);
                uppers.add(BigInteger.valueOf(stockPerInput));
            }
        }
        int structural = columns.size();
        int[] deficitColumns = new int[keys.size()];
        BigInteger[] cost = new BigInteger[structural + keys.size()];
        Arrays.fill(cost, BigInteger.ZERO);
        for (int row = 0; row < keys.size(); row++) {
            deficitColumns[row] = columns.size();
            columns.add(Collections.singletonMap(row, BigInteger.ONE));
            cost[columns.size() - 1] = BigInteger.ONE;
        }
        BigInteger[] rhs = new BigInteger[keys.size()];
        Arrays.fill(rhs, BigInteger.ZERO);
        rhs[0] = rootDemand;
        IntegerModel.ActivityKind[] kindArray = kinds.toArray(new IntegerModel.ActivityKind[0]);
        while (lower.size() < columns.size()) {
            lower.add(BigInteger.ZERO);
            uppers.add(null);
        }
        IntegerModel model = new IntegerModel(IntegerModel.resourceSnapshots(keys), keys, variables, structural,
                kindArray, columns, Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), rhs, cost,
                lower.toArray(new BigInteger[0]), uppers.toArray(new BigInteger[0]), deficitColumns, sources,
                new boolean[keys.size()], 0);
        String description = "motifs=" + motifs + ",chain=" + chainLength + ",joint=" + jointInputs + ",stock="
                + stockPerInput + ",root=" + rootDemand + ",upper=" + upper;
        return new FeedbackMotifFixtures(model, Collections.singletonList(0), description);
    }

    private static IAEItemStack key(int index) {
        return RecursiveCraftingHelper.canon(ImTestSupport.key(index));
    }

    private static void addExecution(List<IntegerModel.Variable> variables, List<Map<Integer, BigInteger>> columns,
            List<IntegerModel.ActivityKind> kinds, List<BigInteger> lower, List<BigInteger> uppers, int output,
            BigInteger outputCoefficient, Map<Integer, BigInteger> inputs, BigInteger upper) {
        int col = columns.size();
        Map<Integer, BigInteger> column = new TreeMap<>();
        column.put(output, outputCoefficient);
        for (Map.Entry<Integer, BigInteger> entry : inputs.entrySet()) {
            column.merge(entry.getKey(), entry.getValue().negate(), BigInteger::add);
        }
        columns.add(column);
        variables.add(new IntegerModel.Variable(Mockito.mock(ICraftingPatternDetails.class), Collections.emptyMap(),
                upper, Collections.emptyMap(), col));
        kinds.add(IntegerModel.ActivityKind.EXECUTION);
        lower.add(BigInteger.ZERO);
        uppers.add(upper);
    }
}

package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.Arrays;

/** 单生产者 DAG 的精确反向需求代入；闭式入口仍只接受全模型零缺料。 */
final class LeontiefDag {
    private LeontiefDag() {
    }

    static BigInteger[] solve(IntegerModel model, SearchBudget budget) throws InterruptedException {
        boolean[] fixed = new boolean[model.variables.size()];
        BigInteger[] fixedValues = new BigInteger[model.variables.size()];
        Arrays.fill(fixedValues, BigInteger.ZERO);
        return solveTorn(model, fixed, fixedValues, budget);
    }

    static BigInteger[] solveTorn(IntegerModel model, boolean[] fixed, BigInteger[] fixedValues,
            SearchBudget budget) throws InterruptedException {
        TornDagEvaluator.Result evaluated = TornDagEvaluator.evaluate(model, fixed, fixedValues, budget);
        if (!evaluated.accepted()) {
            return null;
        }
        for (int deficit : model.deficitCol()) {
            if (evaluated.vector[deficit].signum() > 0) {
                return null;
            }
        }
        return evaluated.vector;
    }
}

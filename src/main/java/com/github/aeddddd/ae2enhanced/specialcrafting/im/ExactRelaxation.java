package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.util.Arrays;

/** 精确 LP 松弛：min c·x，coverA·x≥rhs，x≥0。 */
final class ExactRelaxation {
    private ExactRelaxation() {
    }

    static Result minimize(Rational[][] coverA, Rational[] rhs, Rational[] cost, int structural,
            SearchBudget budget, ImProfile.Phase profile) throws InterruptedException {
        return solve(coverA, rhs, cost, structural, null, budget, profile, null);
    }

    /** 行内弹性版本：{@code elasticCosts[row]} 为 null 的行只由 surplus 松弛，不分配缺料列。 */
    static Result minimize(Rational[][] coverA, Rational[] rhs, Rational[] cost, int structural,
            Rational[] elasticCosts, SearchBudget budget, ImProfile.Phase profile) throws InterruptedException {
        return solve(coverA, rhs, cost, structural, elasticCosts, budget, profile, null);
    }

    static Result reoptimize(RevisedDual.ReoptimizationState seed, Rational[][] appendedCover,
            Rational[] appendedRhs, SearchBudget budget, ImProfile.Phase profile) throws InterruptedException {
        if (seed == null) {
            throw new IllegalArgumentException("LP 父基快照缺失");
        }
        if (appendedCover.length != appendedRhs.length) {
            throw new IllegalArgumentException("LP 追加行维度不一致");
        }
        Rational[][] coverA = Arrays.copyOf(seed.coverA, seed.m + appendedCover.length);
        Rational[] rhs = Arrays.copyOf(seed.rhs, seed.m + appendedCover.length);
        for (int index = 0; index < appendedCover.length; index++) {
            if (appendedCover[index].length != seed.n) {
                throw new IllegalArgumentException("LP 追加行维度不一致");
            }
            coverA[seed.m + index] = appendedCover[index];
            rhs[seed.m + index] = appendedRhs[index];
        }
        return solve(coverA, rhs, seed.cost, seed.structural, null, budget, profile, seed);
    }

    private static Result solve(Rational[][] coverA, Rational[] rhs, Rational[] cost, int structural,
            Rational[] elasticCosts, SearchBudget budget, ImProfile.Phase profile,
            RevisedDual.ReoptimizationState seed) throws InterruptedException {
        int n = cost.length;
        int m = coverA.length;
        if (structural < 0 || structural > n) {
            throw new IllegalArgumentException("LP 结构列数越界");
        }
        if (rhs.length != m) {
            throw new IllegalArgumentException("LP 右端维度不一致");
        }
        for (Rational[] row : coverA) {
            if (row.length != n) {
                throw new IllegalArgumentException("LP 行维度不一致");
            }
        }
        budget.checkTableau(m + 2, n + 2);
        RevisedDual solver = null;
        try {
            solver = new RevisedDual(coverA, rhs, cost, structural, elasticCosts, budget, profile, seed);
            Result result = solver.solve();
            if (result.status == Status.OPTIMAL || result.status == Status.INFEASIBLE) {
                long started = profile == null ? 0L : System.nanoTime();
                try {
                    if (result.status == Status.OPTIMAL) {
                        certify(coverA, rhs, cost, result, solver);
                        result.reoptimization = solver.captureState();
                        if (profile != null) {
                            int support = 0;
                            for (Rational value : result.dual) {
                                if (value.signum() != 0) {
                                    support++;
                                }
                            }
                            profile.lastDualNonzero = support;
                            profile.maxDualNonzero = Math.max(profile.maxDualNonzero, support);
                        }
                    } else {
                        certifyInfeasible(coverA, rhs, result, solver);
                    }
                } finally {
                    if (profile != null) {
                        profile.certificateNanos += System.nanoTime() - started;
                    }
                }
            }
            return result;
        } catch (ArithmeticException e) {
            return new Result(Status.UNRESOLVED, null, null, e.getMessage());
        } finally {
            if (solver != null) {
                solver.inspect(profile);
            }
        }
    }

    private static void certify(Rational[][] coverA, Rational[] rhs, Rational[] cost, Result result,
            RevisedDual solver) {
        int m = coverA.length;
        int n = cost.length;
        if (result.vector == null || result.vector.length != n || result.dual == null || result.dual.length != m
                || result.basic == null || result.basic.length != m) {
            throw new ArithmeticException("LP 证书维度不完整");
        }
        Rational[] dual = result.dual;
        int slots = solver.columnSlots();
        boolean[] seen = new boolean[slots];
        boolean[] basicVariables = new boolean[n];
        for (int row = 0; row < m; row++) {
            int variable = result.basic[row];
            if (variable < 0 || variable >= slots || seen[variable]) {
                throw new ArithmeticException("LP 证书基本变量无效: " + variable);
            }
            seen[variable] = true;
            if (variable < n) {
                basicVariables[variable] = true;
            }
        }
        Rational[] activities = solver.primalActivities(result.vector);
        GcdTrace.region("certificate-dual-objective");
        Rational.Accumulator dualObjective = new Rational.Accumulator(Rational.ZERO);
        Rational.Accumulator implicit = new Rational.Accumulator(Rational.ZERO);
        for (int row = 0; row < m; row++) {
            GcdTrace.locate(row, -1);
            if (dual[row].signum() < 0) {
                throw new ArithmeticException("LP 证书对偶变量为负");
            }
            dualObjective.addProduct(rhs[row], dual[row]);
            Rational elastic = solver.elasticCost(row);
            Rational deficit = rhs[row].subtract(activities[row]);
            if (elastic == null) {
                if (deficit.signum() > 0) {
                    throw new ArithmeticException("LP 证书原始行不可行: " + row);
                }
                if (dual[row].signum() != 0 && deficit.signum() != 0) {
                    throw new ArithmeticException("LP 证书行互补松弛失败: " + row);
                }
                continue;
            }
            Rational reduced = elastic.subtract(dual[row]);
            if (reduced.signum() < 0) {
                throw new ArithmeticException("LP 证书缺料对偶列不可行: " + row);
            }
            if (deficit.signum() > 0) {
                implicit.addProduct(elastic, deficit);
                if (reduced.signum() != 0) {
                    throw new ArithmeticException("LP 证书缺料列互补松弛失败: " + row);
                }
            } else if (dual[row].signum() != 0 && deficit.signum() != 0) {
                throw new ArithmeticException("LP 证书行互补松弛失败: " + row);
            }
        }
        result.reducedCosts = new Rational[n];
        for (int col = 0; col < n; col++) {
            if (result.vector[col].signum() < 0) {
                throw new ArithmeticException("LP 证书原始变量为负: " + col);
            }
            Rational reduced = solver.reducedCost(col, dual);
            result.reducedCosts[col] = reduced;
            if (reduced.signum() < 0) {
                throw new ArithmeticException("LP 证书对偶列不可行: " + col);
            }
            if ((basicVariables[col] || result.vector[col].signum() != 0) && reduced.signum() != 0) {
                throw new ArithmeticException("LP 证书列互补松弛失败: " + col);
            }
        }
        GcdTrace.region("certificate-primal-objective");
        Rational.Accumulator primal = new Rational.Accumulator(Rational.ZERO);
        for (int col = 0; col < n; col++) {
            GcdTrace.locate(-1, col);
            primal.addProduct(cost[col], result.vector[col]);
        }
        Rational primalValue = primal.value().add(implicit.value());
        if (primalValue.compareTo(dualObjective.value()) != 0
                || result.objective.compareTo(primalValue) != 0) {
            throw new ArithmeticException("LP 证书强对偶不相等");
        }
    }

    private static void certifyInfeasible(Rational[][] coverA, Rational[] rhs, Result result,
            RevisedDual solver) {
        int m = coverA.length;
        int n = result.farkas == null ? 0 : coverA[0].length;
        if (result.farkas == null || result.farkas.length != m) {
            throw new ArithmeticException("LP 不可行证书缺少 Farkas 向量");
        }
        GcdTrace.region("certificate-farkas-objective");
        Rational.Accumulator objective = new Rational.Accumulator(Rational.ZERO);
        for (int row = 0; row < m; row++) {
            GcdTrace.locate(row, -1);
            if (result.farkas[row].signum() < 0) {
                throw new ArithmeticException("LP Farkas 变量为负: " + row);
            }
            objective.addProduct(rhs[row], result.farkas[row]);
        }
        for (int col = 0; col < n; col++) {
            if (solver.farkasActivity(col, result.farkas).signum() > 0) {
                throw new ArithmeticException("LP Farkas 列符号错误: " + col);
            }
        }
        if (solver.implicitDeficits()) {
            for (int row = 0; row < m; row++) {
                if (solver.elasticCost(row) == null) {
                    continue;
                }
                Rational surplus = result.farkas[row].negate();
                Rational deficit = result.farkas[row];
                if (surplus.signum() > 0 || deficit.signum() > 0) {
                    throw new ArithmeticException("LP Farkas 隐式列符号错误: " + row);
                }
            }
        }
        if (objective.value().signum() <= 0) {
            throw new ArithmeticException("LP Farkas 目标非正");
        }
    }

    enum Status { OPTIMAL, INFEASIBLE, UNBOUNDED, UNRESOLVED }

    static final class Result {
        final Status status;
        Rational[] vector;
        final Rational objective;
        final String reason;
        Rational[] dual;
        Rational[] farkas;
        int[] basic;
        Rational[] reducedCosts;
        RevisedDual.ReoptimizationState reoptimization;

        Result(Status status, Rational[] vector, Rational objective, String reason) {
            this.status = status;
            this.vector = vector;
            this.objective = objective;
            this.reason = reason;
        }
    }
}

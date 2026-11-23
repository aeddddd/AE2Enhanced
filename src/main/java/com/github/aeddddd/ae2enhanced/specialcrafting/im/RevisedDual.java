package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 精确 revised dual simplex。原始模型为 min c·x、A·x≥b、x≥0；
 * 全 surplus 单位基提供对偶可行起点，周期 LU 与 eta 链只负责基方程求解。
 *
 * <p>可选的行内弹性（隐式缺料）模式不分配显式缺料列：列 id 仍为显式 {@code [0,n)}、
 * surplus {@code n+row} 与缺料 {@code n+m+row}，缺料列由行号解析为 dense {@code -e_row}
 * 且只在 {@link #elasticCosts} 非空的行上存在。</p>
 */
final class RevisedDual {
    private static final int REFACTOR_INTERVAL = 32;

    private final int m;
    private final int n;
    private final int structural;
    private final Rational[] elasticCosts;
    private final int elasticBase;
    private final int columnSlots;
    private final Rational[][] coverA;
    private final boolean reoptimized;
    private final int depth;
    private final BorderRow[] borderRows;
    private final int[] columnStart;
    private final int[] rowIndex;
    private final Rational[] coefficients;
    private final Rational[] rhs;
    private final Rational[] cost;
    private final SearchBudget budget;
    private final ImProfile.Phase profile;
    private final int[] basicVar;
    private final boolean[] basic;
    private final Rational[] xb;
    private final List<Eta> etas = new ArrayList<>();
    private ReoptimizationState seedBasis;
    private boolean captured;
    private SparseLUFactor exactFactor;
    private MacroBasis macroBasis;
    private ModularLinearSolver.Basis modularBasis;
    private ExperimentalBasis experimentalBasis;
    private int lastLuNonzeros;
    private int maxLuNonzeros;
    private int maxNumeratorBits;
    private int maxDenominatorBits;
    private long luIndexVisits;
    private long luArithmeticTerms;
    private long luDiagonalDivisions;
    private final SparseLUFactor.Metrics metrics = new SparseLUFactor.Metrics() {
        @Override
        public void observe(Rational value) {
            RevisedDual.this.observe(value);
        }

        @Override
        public void indexVisit() {
            if (profile != null) {
                luIndexVisits++;
            }
        }

        @Override
        public void arithmeticTerm() {
            if (profile != null) {
                luArithmeticTerms++;
            }
        }

        @Override
        public void diagonalDivision() {
            luDiagonalDivisions++;
        }
    };
    RevisedDual(Rational[][] coverA, Rational[] rhs, Rational[] cost, int structural,
            SearchBudget budget, ImProfile.Phase profile) throws InterruptedException {
        this(coverA, rhs, cost, structural, null, budget, profile, (ReoptimizationState) null);
    }

    RevisedDual(Rational[][] coverA, Rational[] rhs, Rational[] cost, int structural,
            SearchBudget budget, ImProfile.Phase profile, ExperimentalBasis experimentalBasis)
            throws InterruptedException {
        this(coverA, rhs, cost, structural, null, budget, profile, null, experimentalBasis);
    }

    RevisedDual(Rational[][] coverA, Rational[] rhs, Rational[] cost, int structural,
            SearchBudget budget, ImProfile.Phase profile, ReoptimizationState seed) throws InterruptedException {
        this(coverA, rhs, cost, structural, null, budget, profile, seed, ExperimentalBasis.CERTIFIED);
    }

    /** 行内弹性版本：{@code elasticCosts[row]} 为 null 表示该行没有缺料列，只由 surplus 松弛。 */
    RevisedDual(Rational[][] coverA, Rational[] rhs, Rational[] cost, int structural, Rational[] elasticCosts,
            SearchBudget budget, ImProfile.Phase profile, ReoptimizationState seed) throws InterruptedException {
        this(coverA, rhs, cost, structural, elasticCosts, budget, profile, seed, ExperimentalBasis.CERTIFIED);
    }

    private RevisedDual(Rational[][] coverA, Rational[] rhs, Rational[] cost, int structural, Rational[] elasticCosts,
            SearchBudget budget, ImProfile.Phase profile, ReoptimizationState seed,
            ExperimentalBasis experimentalBasis) throws InterruptedException {
        this.experimentalBasis = experimentalBasis;
        if (seed != null && elasticCosts != null) {
            throw new IllegalArgumentException("父基扩展的缺料成本必须来自父基快照");
        }
        this.m = coverA.length;
        this.n = cost.length;
        this.structural = structural;
        this.elasticCosts = seed == null ? normalizedElasticCosts(elasticCosts, m)
                : seed.elasticCosts == null ? null : Arrays.copyOf(seed.elasticCosts, m);
        this.elasticBase = n + m;
        int lastElastic = -1;
        if (this.elasticCosts != null) {
            for (int row = 0; row < m; row++) {
                if (this.elasticCosts[row] != null) {
                    lastElastic = row;
                }
            }
        }
        this.columnSlots = n + m + lastElastic + 1;
        this.coverA = coverA;

        this.reoptimized = seed != null;
        this.depth = seed == null ? 0 : seed.depth + 1;
        this.seedBasis = seed;
        this.rhs = rhs;
        this.cost = cost;
        this.budget = budget;
        this.profile = profile;
        this.borderRows = buildBorderRows(coverA, seed == null ? m : seed.m);
        if (seed == null) {
            this.columnStart = new int[n + 1];
            for (int col = 0; col < n; col++) {
                for (int row = 0; row < m; row++) {
                    if (coverA[row][col].signum() != 0) {
                        columnStart[col + 1]++;
                    }
                }
            }
            for (int col = 0; col < n; col++) {
                columnStart[col + 1] += columnStart[col];
            }
            this.rowIndex = new int[columnStart[n]];
            this.coefficients = new Rational[columnStart[n]];
            int[] next = Arrays.copyOf(columnStart, n);
            for (int col = 0; col < n; col++) {
                if ((col & 31) == 0) {
                    budget.check();
                }
                for (int row = 0; row < m; row++) {
                    Rational value = coverA[row][col];
                    if (value.signum() != 0) {
                        int at = next[col]++;
                        rowIndex[at] = row;
                        coefficients[at] = value;
                        observe(value);
                    }
                }
                observe(cost[col]);
            }
        } else {
            int added = 0;
            for (BorderRow border : borderRows) {
                added += border.columns.length;
            }
            this.columnStart = seed.basis.columnStart.clone();
            this.rowIndex = Arrays.copyOf(seed.basis.rowIndex, seed.basis.rowIndex.length + added);
            this.coefficients = Arrays.copyOf(seed.basis.coefficients, seed.basis.coefficients.length + added);
            int size = seed.basis.rowIndex.length;
            for (BorderRow border : borderRows) {
                for (int index = 0; index < border.columns.length; index++) {
                    int col = border.columns[index];
                    int at = columnStart[col + 1];
                    System.arraycopy(rowIndex, at, rowIndex, at + 1, size - at);
                    System.arraycopy(coefficients, at, coefficients, at + 1, size - at);
                    rowIndex[at] = border.row;
                    coefficients[at] = border.values[index];
                    observe(border.values[index]);
                    for (int next = col + 1; next <= n; next++) {
                        columnStart[next]++;
                    }
                    size++;
                }
            }
            for (int col = 0; col < n; col++) {
                observe(cost[col]);
            }
        }
        this.basicVar = new int[m];
        this.basic = new boolean[columnSlots];
        this.xb = new Rational[m];
        this.lastLuNonzeros = m;
        this.maxLuNonzeros = m;
        if (seed == null) {
            for (int row = 0; row < m; row++) {
                basicVar[row] = n + row;
                basic[n + row] = true;
                xb[row] = rhs[row].negate();
            }
        } else {
            if (seed.n != n || seed.structural != structural || seed.m >= m
                    || seed.basicVar.length != seed.m || seed.xb.length != seed.m) {
                throw new IllegalArgumentException("LP 父基快照维度不一致");
            }
            int deficitShift = m - seed.m;
            for (int row = 0; row < seed.m; row++) {
                int variable = seed.basicVar[row];
                if (variable >= seed.n + seed.m) {
                    variable += deficitShift;
                }
                basicVar[row] = variable;
                basic[variable] = true;
                xb[row] = seed.xb[row];
            }
            GcdTrace.region("seed-init");
            for (BorderRow border : borderRows) {
                int row = border.row;
                basicVar[row] = n + row;
                basic[n + row] = true;
                Rational.Accumulator activity = new Rational.Accumulator(Rational.ZERO);
                for (int index = 0; index < border.columns.length; index++) {
                    int parentRow = seed.basicPosition[border.columns[index]];
                    GcdTrace.locate(row, border.columns[index]);
                    if (parentRow >= 0 && seed.xb[parentRow].signum() != 0) {
                        activity.addProduct(border.values[index], seed.xb[parentRow]);
                    }
                }
                xb[row] = activity.value().subtract(rhs[row]);
            }
        }
        for (int row = 0; row < m; row++) {
            observe(rhs[row]);
        }
    }

    private static Rational[] normalizedElasticCosts(Rational[] elasticCosts, int rows) {
        if (elasticCosts == null) {
            return null;
        }
        if (elasticCosts.length != rows) {
            throw new IllegalArgumentException("LP 行内弹性成本维度不一致");
        }
        for (int row = 0; row < rows; row++) {
            Rational value = elasticCosts[row];
            if (value != null && value.signum() < 0) {
                throw new IllegalArgumentException("LP 行内弹性成本为负: " + row);
            }
        }
        return elasticCosts.clone();
    }

    private static BorderRow[] buildBorderRows(Rational[][] coverA, int firstRow) {
        BorderRow[] result = new BorderRow[coverA.length - firstRow];
        for (int row = firstRow; row < coverA.length; row++) {
            int count = 0;
            for (int col = 0; col < coverA[row].length; col++) {
                if (coverA[row][col].signum() != 0) {
                    count++;
                }
            }
            int[] columns = new int[count];
            Rational[] values = new Rational[count];
            int at = 0;
            for (int col = 0; col < coverA[row].length; col++) {
                if (coverA[row][col].signum() != 0) {
                    columns[at] = col;
                    values[at] = coverA[row][col];
                    at++;
                }
            }
            result[row - firstRow] = new BorderRow(row, columns, values);
        }
        return result;
    }

    private static Rational subtractProduct(Rational initial, Rational left, Rational right) {
        Rational.Accumulator sum = new Rational.Accumulator(initial);
        sum.subtractProduct(left, right);
        return sum.value();
    }

    ExactRelaxation.Result solve() throws InterruptedException {
        if (captured) {
            throw new IllegalStateException("已捕获的 LP 求解器不可再次求解");
        }
        for (Rational value : cost) {
            if (value.signum() < 0) {
                return unresolved("成本为负，全 surplus 基非对偶可行");
            }
        }
        if (reoptimized && (depth & 31) == 0 && !refactorBasis()) {
            return unresolved("分层父基重构出现奇异基");
        }
        if (reoptimized && (!verifyBasisSolution() || !verifySeededBasisColumns())) {
            return unresolved("父基扩展后原约束或基逆不一致");
        }
        Rational[] pi = btran(costOfBasics());
        while (true) {
            budget.check();
            long pivotStarted = 0L;
            try {
                int leave = -1;
                for (int row = 0; row < m; row++) {
                    if (xb[row].signum() < 0 && (leave < 0 || basicVar[row] < basicVar[leave])) {
                        leave = row;
                    }
                }
                if (leave < 0) {
                    return finishOptimal(pi);
                }
                pivotStarted = profile == null ? 0L : System.nanoTime();
                budget.enterPivot();

                Rational[] unit = new Rational[m];
                Arrays.fill(unit, Rational.ZERO);
                unit[leave] = Rational.ONE;
                Rational[] w = btran(unit);
                Scan scan = scan(leave, pi, w);
                if (scan.failure != null) {
                    return unresolved(scan.failure);
                }
                if (scan.entering < 0) {
                    ExactRelaxation.Result result = new ExactRelaxation.Result(
                            ExactRelaxation.Status.INFEASIBLE, null, null, null);
                    result.farkas = w.clone();
                    result.basic = basicVar.clone();
                    return result;
                }

                Rational[] d = ftran(denseColumn(scan.entering));
                if (d[leave].compareTo(scan.alpha) != 0) {
                    return unresolved("FTRAN 主元与 BTRAN 出基行不一致");
                }
                long updateStarted = profile == null ? 0L : System.nanoTime();
                try {
                    updateBasis(leave, scan, d);
                    GcdTrace.region("dual-update");
                    for (int row = 0; row < m; row++) {
                        GcdTrace.locate(row, scan.entering);
                        pi[row] = subtractProduct(pi[row], scan.ratio, w[row]);
                        observe(pi[row]);
                    }
                } finally {
                    if (profile != null) {
                        profile.basisUpdateNanos += System.nanoTime() - updateStarted;
                    }
                }
                if (budget.pivots() % REFACTOR_INTERVAL == 0) {
                    if (!refactorBasis()) {
                        return unresolved("基重构出现奇异基");
                    }
                    Rational[] exactPi = btran(costOfBasics());
                    for (int row = 0; row < m; row++) {
                        if (pi[row].compareTo(exactPi[row]) != 0) {
                            return unresolved("对偶价格增量与完整 BTRAN 不一致 row=" + row);
                        }
                    }
                    pi = exactPi;
                }
            } finally {
                if (profile != null && pivotStarted != 0L) {
                    profile.pivotNanos += System.nanoTime() - pivotStarted;
                }
            }
        }
    }

    private Scan scan(int leave, Rational[] pi, Rational[] w) throws InterruptedException {
        long started = profile == null ? 0L : System.nanoTime();
        GcdTrace.region("pricing");
        try {
            int entering = -1;
            Rational bestRatio = null;
            Rational bestAlpha = null;
            for (int col = 0; col < n; col++) {
                GcdTrace.locate(-1, col);
                if ((col & 31) == 0) {
                    budget.check();
                }
                if (basic[col]) {
                    continue;
                }
                Rational.Accumulator reducedSum = new Rational.Accumulator(cost[col]);
                Rational.Accumulator alphaSum = new Rational.Accumulator(Rational.ZERO);
                for (int at = columnStart[col]; at < columnStart[col + 1]; at++) {
                    int row = rowIndex[at];
                    GcdTrace.locate(row, col);
                    Rational value = coefficients[at];
                    reducedSum.addProduct(pi[row], value);
                    alphaSum.subtractProduct(w[row], value);
                }
                Rational reduced = reducedSum.value();
                Rational alpha = alphaSum.value();
                observe(reduced);
                observe(alpha);
                if (reduced.signum() < 0) {
                    return Scan.failure("对偶可行性丢失 col=" + col);
                }
                if (alpha.signum() < 0) {
                    Rational ratio = reduced.divide(alpha.negate());
                    observe(ratio);
                    if (entering < 0 || ratio.compareTo(bestRatio) < 0) {
                        entering = col;
                        bestRatio = ratio;
                        bestAlpha = alpha;
                    }
                }
            }
            for (int row = 0; row < m; row++) {
                if ((row & 31) == 0) {
                    budget.check();
                }
                Rational elastic = elasticCosts == null ? null : elasticCosts[row];
                if (elastic == null) {
                    continue;
                }
                int variable = elasticBase + row;
                if (basic[variable]) {
                    continue;
                }
                Rational reduced = elastic.add(pi[row]);
                if (reduced.signum() < 0) {
                    return Scan.failure("对偶可行性丢失 deficit=" + variable);
                }
                Rational alpha = w[row].negate();
                if (alpha.signum() < 0) {
                    Rational ratio = reduced.divide(alpha.negate());
                    observe(ratio);
                    if (entering < 0 || ratio.compareTo(bestRatio) < 0) {
                        entering = variable;
                        bestRatio = ratio;
                        bestAlpha = alpha;
                    }
                }
            }
            for (int row = 0; row < m; row++) {
                if ((row & 31) == 0) {
                    budget.check();
                }
                int variable = n + row;
                if (basic[variable]) {
                    continue;
                }
                Rational reduced = pi[row].negate();
                if (reduced.signum() < 0) {
                    return Scan.failure("对偶可行性丢失 slack=" + variable);
                }
                Rational alpha = w[row];
                if (alpha.signum() < 0) {
                    Rational ratio = reduced.divide(alpha.negate());
                    observe(ratio);
                    if (entering < 0 || ratio.compareTo(bestRatio) < 0) {
                        entering = variable;
                        bestRatio = ratio;
                        bestAlpha = alpha;
                    }
                }
            }
            return new Scan(entering, bestRatio, bestAlpha, null);
        } finally {
            if (profile != null) {
                profile.pricingNanos += System.nanoTime() - started;
            }
        }
    }

    private void updateBasis(int leave, Scan scan, Rational[] d) {
        GcdTrace.region("basis-update");
        Rational pivot = d[leave];
        Rational factor = xb[leave].divide(pivot);
        observe(factor);
        for (int row = 0; row < m; row++) {
            GcdTrace.locate(row, scan.entering);
            if (row != leave && d[row].signum() != 0) {
                xb[row] = subtractProduct(xb[row], d[row], factor);
                observe(xb[row]);
            }
        }
        xb[leave] = factor;
        etas.add(new Eta(leave, d));
        int old = basicVar[leave];
        basic[old] = false;
        basicVar[leave] = scan.entering;
        basic[scan.entering] = true;
    }

    private Rational[] costOfBasics() {
        Rational[] result = new Rational[m];
        for (int row = 0; row < m; row++) {
            int variable = basicVar[row];
            if (variable < n) {
                result[row] = cost[variable];
            } else if (variable < elasticBase) {
                result[row] = Rational.ZERO;
            } else {
                result[row] = elasticCosts[variable - elasticBase];
            }
        }
        return result;
    }

    private Rational[] denseColumn(int variable) {
        Rational[] result = new Rational[m];
        Arrays.fill(result, Rational.ZERO);
        if (variable < n) {
            for (int at = columnStart[variable]; at < columnStart[variable + 1]; at++) {
                result[rowIndex[at]] = coefficients[at].negate();
            }
        } else if (variable < elasticBase) {
            result[variable - n] = Rational.ONE;
        } else {
            result[variable - elasticBase] = Rational.ONE.negate();
        }
        return result;
    }

    Rational[] primalActivities(Rational[] vector) {
        GcdTrace.region("certificate-primal");
        Rational.Accumulator[] sums = new Rational.Accumulator[m];
        for (int row = 0; row < m; row++) {
            sums[row] = new Rational.Accumulator(Rational.ZERO);
        }
        for (int col = 0; col < n; col++) {
            if (vector[col].signum() == 0) {
                continue;
            }
            for (int at = columnStart[col]; at < columnStart[col + 1]; at++) {
                int row = rowIndex[at];
                GcdTrace.locate(row, col);
                sums[row].addProduct(coefficients[at], vector[col]);
            }
        }
        Rational[] activity = new Rational[m];
        for (int row = 0; row < m; row++) {
            activity[row] = sums[row].value();
        }
        return activity;
    }

    Rational reducedCost(int col, Rational[] dual) {
        GcdTrace.region("certificate-dual");
        GcdTrace.locate(-1, col);
        Rational.Accumulator reduced = new Rational.Accumulator(cost[col]);
        for (int at = columnStart[col]; at < columnStart[col + 1]; at++) {
            int row = rowIndex[at];
            if (dual[row].signum() != 0) {
                reduced.subtractProduct(coefficients[at], dual[row]);
            }
        }
        return reduced.value();
    }

    Rational farkasActivity(int col, Rational[] farkas) {
        GcdTrace.region("certificate-farkas");
        GcdTrace.locate(-1, col);
        Rational.Accumulator activity = new Rational.Accumulator(Rational.ZERO);
        for (int at = columnStart[col]; at < columnStart[col + 1]; at++) {
            int row = rowIndex[at];
            if (farkas[row].signum() != 0) {
                activity.addProduct(coefficients[at], farkas[row]);
            }
        }
        return activity.value();
    }

    private Rational[] ftran(Rational[] input) throws InterruptedException {
        return ftran(input, budget, true);
    }

    private Rational[] ftran(Rational[] input, SearchBudget budget) throws InterruptedException {
        return ftran(input, budget, true);
    }

    private Rational[] ftran(Rational[] input, SearchBudget budget, boolean recordProfile)
            throws InterruptedException {
        long started = !recordProfile || profile == null ? 0L : System.nanoTime();
        try {
            Rational[] out;
            long luStarted = !recordProfile || profile == null ? 0L : System.nanoTime();
            try {
                out = applyInverse(input, false, budget);
            } finally {
                if (recordProfile && profile != null) {
                    profile.luFtranNanos += System.nanoTime() - luStarted;
                }
            }
            GcdTrace.region("eta-ftran");
            for (int k = 0; k < etas.size(); k++) {
                if ((k & 7) == 0) {
                    budget.check();
                }
                Eta eta = etas.get(k);
                GcdTrace.locate(eta.row, -1);
                Rational pivot = eta.pivot;
                Rational value = out[eta.row];
                if (value.signum() == 0) {
                    continue;
                }
                Rational factor = value.divide(pivot);
                observe(factor);
                for (int at = 0; at < eta.rows.length; at++) {
                    int row = eta.rows[at];
                    GcdTrace.locate(row, -1);
                    out[row] = subtractProduct(out[row], eta.values[at], factor);
                    observe(out[row]);
                }
                out[eta.row] = factor;
            }
            return out;
        } finally {
            if (recordProfile && profile != null) {
                profile.ftranNanos += System.nanoTime() - started;
            }
        }
    }

    private Rational[] btran(Rational[] input) throws InterruptedException {
        return btran(input, budget, true);
    }

    private Rational[] btran(Rational[] input, SearchBudget budget) throws InterruptedException {
        return btran(input, budget, true);
    }

    private Rational[] btran(Rational[] input, SearchBudget budget, boolean recordProfile)
            throws InterruptedException {
        long started = !recordProfile || profile == null ? 0L : System.nanoTime();
        try {
            Rational[] out = input.clone();
            GcdTrace.region("eta-btran");
            for (int k = etas.size() - 1; k >= 0; k--) {
                if ((k & 7) == 0) {
                    budget.check();
                }
                Eta eta = etas.get(k);
                GcdTrace.locate(eta.row, -1);
                Rational pivot = eta.pivot;
                Rational.Accumulator acc = new Rational.Accumulator(out[eta.row]);
                for (int at = 0; at < eta.rows.length; at++) {
                    int row = eta.rows[at];
                    if (out[row].signum() != 0) {
                        acc.subtractProduct(eta.values[at], out[row]);
                    }
                }
                out[eta.row] = acc.value().divide(pivot);
                observe(out[eta.row]);
            }
            long luStarted = !recordProfile || profile == null ? 0L : System.nanoTime();
            try {
                return applyInverse(out, true, budget);
            } finally {
                if (recordProfile && profile != null) {
                    profile.luBtranNanos += System.nanoTime() - luStarted;
                }
            }
        } finally {
            if (recordProfile && profile != null) {
                profile.btranNanos += System.nanoTime() - started;
            }
        }
    }

    private Rational[] applyInverse(Rational[] input, boolean transpose) throws InterruptedException {
        return applyInverse(input, transpose, budget);
    }

    private Rational[] applyInverse(Rational[] input, boolean transpose, SearchBudget budget)
            throws InterruptedException {
        while (true) {
            if (this.modularBasis != null) {
                long started = profile == null ? 0L : System.nanoTime();
                try {
                    Rational[] result = this.modularBasis.solve(input, transpose, budget);
                    if (profile != null) {
                        profile.modularSolves++;
                    }
                    return result;
                } catch (ArithmeticException e) {
                    if (profile != null) {
                        profile.modularFallbacks++;
                    }
                    this.modularBasis = null;
                    this.experimentalBasis = ExperimentalBasis.CERTIFIED;
                    if (!refactorBasis()) {
                        throw e;
                    }
                    continue;
                } finally {
                    if (profile != null) {
                        profile.modularNanos += System.nanoTime() - started;
                    }
                }
            }
            if (this.macroBasis != null) {
                long started = profile == null ? 0L : System.nanoTime();
                try {
                    Rational[] result = this.macroBasis.solve(input, transpose, budget);
                    if (profile != null) {
                        profile.macroSolves++;
                    }
                    return result;
                } catch (ArithmeticException e) {
                    if (profile != null) {
                        profile.macroFallbacks++;
                    }
                    this.macroBasis = null;
                    this.experimentalBasis = ExperimentalBasis.CERTIFIED;
                    if (!refactorBasis()) {
                        throw e;
                    }
                    continue;
                } finally {
                    if (profile != null) {
                        profile.macroNanos += System.nanoTime() - started;
                    }
                }
            }
            if (this.exactFactor != null) {
                return this.exactFactor.solve(input, transpose, budget);
            }
            if (reoptimized) {
                return applySeededInverse(input, transpose, budget);
            }
            return input.clone();
        }
    }

    private Rational[] applySeededInverse(Rational[] input, boolean transpose, SearchBudget activeBudget)
            throws InterruptedException {
        activeBudget.check();
        Rational[] result = new Rational[m];
        Arrays.fill(result, Rational.ZERO);
        if (!transpose) {
            Rational[] parentInput = Arrays.copyOf(input, seedBasis.m);
            Rational[] parentOut = seedBasis.applyInverse(parentInput, false, activeBudget);
            System.arraycopy(parentOut, 0, result, 0, seedBasis.m);
            GcdTrace.region("seeded-inverse");
            for (BorderRow border : borderRows) {
                int row = border.row;
                if ((row & 15) == 0) {
                    activeBudget.check();
                }
                Rational.Accumulator value = new Rational.Accumulator(input[row]);
                for (int index = 0; index < border.columns.length; index++) {
                    int parentRow = seedBasis.basicPosition[border.columns[index]];
                    GcdTrace.locate(row, border.columns[index]);
                    if (parentRow >= 0 && parentOut[parentRow].signum() != 0) {
                        value.addProduct(border.values[index], parentOut[parentRow]);
                    }
                }
                result[row] = value.value();
                observe(result[row]);
            }
        } else {
            Rational[] parentInput = Arrays.copyOf(input, seedBasis.m);
            Rational.Accumulator[] parentSums = new Rational.Accumulator[seedBasis.m];
            for (int row = 0; row < seedBasis.m; row++) {
                parentSums[row] = new Rational.Accumulator(parentInput[row]);
            }
            GcdTrace.region("seeded-inverse");
            for (BorderRow border : borderRows) {
                int row = border.row;
                if ((row & 15) == 0) {
                    activeBudget.check();
                }
                for (int index = 0; index < border.columns.length; index++) {
                    int parentRow = seedBasis.basicPosition[border.columns[index]];
                    GcdTrace.locate(row, border.columns[index]);
                    if (parentRow >= 0 && input[row].signum() != 0) {
                        parentSums[parentRow].addProduct(border.values[index], input[row]);
                    }
                }
            }
            for (int row = 0; row < seedBasis.m; row++) {
                parentInput[row] = parentSums[row].value();
            }
            Rational[] parentOut = seedBasis.applyInverse(parentInput, true, activeBudget);
            System.arraycopy(parentOut, 0, result, 0, seedBasis.m);
            for (int row = seedBasis.m; row < m; row++) {
                result[row] = input[row];
            }
        }
        return result;
    }

    private boolean refactorBasis() throws InterruptedException {
        long started = profile == null ? 0L : System.nanoTime();
        try {
            FactorRow[] left = new FactorRow[m];
            for (int row = 0; row < m; row++) {
                left[row] = new FactorRow();
            }
            for (int col = 0; col < m; col++) {
                int variable = basicVar[col];
                if (variable < n) {
                    for (int at = columnStart[variable]; at < columnStart[variable + 1]; at++) {
                        int row = rowIndex[at];
                        left[row].set(col, coefficients[at].negate());
                    }
                } else if (variable < elasticBase) {
                    left[variable - n].set(col, Rational.ONE);
                } else {
                    left[variable - elasticBase].set(col, Rational.ONE.negate());
                }
            }
            this.exactFactor = null;
            this.macroBasis = null;
            if (this.experimentalBasis == ExperimentalBasis.MODULAR && ModularLinearSolver.supports(left)) {
                try {
                    this.modularBasis = ModularLinearSolver.create(left);
                    etas.clear();
                    this.seedBasis = null;
                    return true;
                } catch (ArithmeticException e) {
                    this.experimentalBasis = ExperimentalBasis.CERTIFIED;
                }
            }
            this.modularBasis = null;
            if (this.experimentalBasis == ExperimentalBasis.MACRO) {
                try {
                    MacroBasis macro = MacroBasis.create(left, budget, metrics);
                    if (macro != null) {
                        this.macroBasis = macro;
                        this.lastLuNonzeros = macro.stats().factorNonzeros;
                        this.maxLuNonzeros = Math.max(this.maxLuNonzeros, this.lastLuNonzeros);
                        if (profile != null) {
                            profile.recordMacro(macro.stats());
                        }
                        etas.clear();
                        this.seedBasis = null;
                        return true;
                    }
                } catch (ArithmeticException e) {
                    this.experimentalBasis = ExperimentalBasis.CERTIFIED;
                    if (profile != null) {
                        profile.macroFallbacks++;
                    }
                }
            }
            this.exactFactor = SparseLUFactor.factor(left, budget, metrics);
            if (this.exactFactor == null) {
                return false;
            }
            this.lastLuNonzeros = this.exactFactor.nonzeros();
            this.maxLuNonzeros = Math.max(this.maxLuNonzeros, this.lastLuNonzeros);
            etas.clear();
            this.seedBasis = null;
            return true;
        } finally {
            if (profile != null) {
                profile.refactorNanos += System.nanoTime() - started;
                profile.refactorCount++;
            }
        }
    }

    private ExactRelaxation.Result finishOptimal(Rational[] pi) {
        Rational[] x = new Rational[n];
        Arrays.fill(x, Rational.ZERO);
        for (int row = 0; row < m; row++) {
            int variable = basicVar[row];
            if (variable < n) {
                x[variable] = xb[row];
            }
        }
        GcdTrace.region("objective");
        Rational.Accumulator objective = new Rational.Accumulator(Rational.ZERO);
        for (int col = 0; col < n; col++) {
            GcdTrace.locate(-1, col);
            if (cost[col].signum() != 0 && x[col].signum() != 0) {
                objective.addProduct(cost[col], x[col]);
            }
        }
        if (elasticCosts != null) {
            for (int row = 0; row < m; row++) {
                int variable = basicVar[row];
                if (variable < elasticBase || xb[row].signum() == 0) {
                    continue;
                }
                Rational elastic = elasticCosts[variable - elasticBase];
                GcdTrace.locate(row, -1);
                objective.addProduct(elastic, xb[row]);
            }
        }
        observe(objective.value());
        ExactRelaxation.Result result = new ExactRelaxation.Result(
                ExactRelaxation.Status.OPTIMAL, x, objective.value(), null);
        result.dual = new Rational[m];
        for (int row = 0; row < m; row++) {
            result.dual[row] = pi[row].negate();
        }
        result.basic = basicVar.clone();
        return result;
    }

    private ExactRelaxation.Result unresolved(String reason) {
        ExactRelaxation.Result result = new ExactRelaxation.Result(
                ExactRelaxation.Status.UNRESOLVED, null, null, reason);
        result.basic = basicVar.clone();
        return result;
    }

    ReoptimizationState captureState() {
        captured = true;
        return new ReoptimizationState(coverA, rhs, cost, structural, elasticCosts, basicVar, xb, this);
    }

    /** 隐式缺料模式：{@code elasticCosts} 非空，缺料列按行号解析而不落矩阵。 */
    boolean implicitDeficits() {
        return elasticCosts != null;
    }

    int columnSlots() {
        return columnSlots;
    }

    Rational elasticCost(int row) {
        return elasticCosts == null ? null : elasticCosts[row];
    }

    private boolean verifySeededBasisColumns() throws InterruptedException {
        for (int col = 0; col < m; col += Math.max(1, m - 1)) {
            Rational[] solved = ftran(denseColumn(basicVar[col]));
            for (int row = 0; row < m; row++) {
                if (row == col) {
                    if (solved[row].compareTo(Rational.ONE) != 0) {
                        return false;
                    }
                } else if (solved[row].signum() != 0) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean verifyBasisSolution() throws InterruptedException {
        GcdTrace.region("basis-verify");
        Rational.Accumulator[] sums = new Rational.Accumulator[m];
        for (int row = 0; row < m; row++) {
            sums[row] = new Rational.Accumulator(Rational.ZERO);
        }
        for (int basisRow = 0; basisRow < m; basisRow++) {
            int variable = basicVar[basisRow];
            Rational value = xb[basisRow];
            if (variable < n) {
                if (value.signum() == 0) {
                    continue;
                }
                for (int at = columnStart[variable]; at < columnStart[variable + 1]; at++) {
                    int row = rowIndex[at];
                    GcdTrace.locate(row, variable);
                    sums[row].subtractProduct(coefficients[at], value);
                }
            } else if (variable < elasticBase) {
                int row = variable - n;
                GcdTrace.locate(row, variable);
                sums[row].addProduct(Rational.ONE, value);
            } else {
                int row = variable - elasticBase;
                GcdTrace.locate(row, variable);
                sums[row].subtractProduct(Rational.ONE, value);
            }
        }
        Rational[] equations = new Rational[m];
        for (int row = 0; row < m; row++) {
            if ((row & 31) == 0) {
                budget.check();
            }
            equations[row] = sums[row].value();
            if (equations[row].compareTo(rhs[row].negate()) != 0) {
                return false;
            }
        }
        return true;
    }

    private void observe(Rational value) {
        if (profile == null || value == null) {
            return;
        }
        maxNumeratorBits = Math.max(maxNumeratorBits, value.numerator.bitLength());
        maxDenominatorBits = Math.max(maxDenominatorBits, value.denominator.bitLength());
    }

    void inspect(ImProfile.Phase target) {
        if (target == null) {
            return;
        }
        target.maxBasisRows = Math.max(target.maxBasisRows, m);
        target.maxBasisColumns = Math.max(target.maxBasisColumns, m);
        int basicStructural = 0;
        for (int variable : basicVar) {
            if (variable >= 0 && variable < structural) {
                basicStructural++;
            }
        }
        target.lastBasicStructural = basicStructural;
        target.maxBasicStructural = Math.max(target.maxBasicStructural, basicStructural);
        target.lastLuNonzeros = lastLuNonzeros;
        target.maxLuNonzeros = Math.max(target.maxLuNonzeros, maxLuNonzeros);
        target.lastMaxNumeratorBits = maxNumeratorBits;
        target.lastMaxDenominatorBits = maxDenominatorBits;
        target.maxNumeratorBits = Math.max(target.maxNumeratorBits, maxNumeratorBits);
        target.maxDenominatorBits = Math.max(target.maxDenominatorBits, maxDenominatorBits);
        target.luIndexVisits += luIndexVisits;
        target.luArithmeticTerms += luArithmeticTerms;
        target.luDiagonalDivisions += luDiagonalDivisions;
    }

    enum ExperimentalBasis { CERTIFIED, MODULAR, MACRO }

    static final class BorderRow {
        final int row;
        final int[] columns;
        final Rational[] values;

        BorderRow(int row, int[] columns, Rational[] values) {
            this.row = row;
            this.columns = columns;
            this.values = values;
        }
    }

    /** 仅由通过独立证书的 LP 结果捕获；矩阵与数值对象不可变。 */
    static final class ReoptimizationState {
        final Rational[][] coverA;
        final Rational[] rhs;
        final Rational[] cost;
        final Rational[] elasticCosts;
        final int structural;
        final int m;
        final int n;
        final int[] basicVar;
        final Rational[] xb;
        final RevisedDual basis;
        final int[] basicPosition;
        final int depth;

        private ReoptimizationState(Rational[][] coverA, Rational[] rhs, Rational[] cost, int structural,
                Rational[] elasticCosts, int[] basicVar, Rational[] xb, RevisedDual basis) {
            this.coverA = coverA.clone();
            this.rhs = rhs.clone();
            this.cost = cost.clone();
            this.elasticCosts = elasticCosts == null ? null : elasticCosts.clone();
            this.structural = structural;
            this.m = coverA.length;
            this.n = cost.length;
            this.basicVar = basicVar.clone();
            this.xb = xb.clone();
            this.basis = basis;
            this.depth = basis.depth;
            this.basicPosition = new int[this.n + this.m];
            Arrays.fill(this.basicPosition, -1);
            for (int row = 0; row < this.m; row++) {
                int variable = this.basicVar[row];
                if (variable < this.n) {
                    this.basicPosition[variable] = row;
                }
            }
        }

        Rational[] applyInverse(Rational[] input, boolean transpose, SearchBudget activeBudget)
                throws InterruptedException {
            return transpose ? basis.btran(input, activeBudget, false) : basis.ftran(input, activeBudget, false);
        }


    }

    private static final class Scan {
        final int entering;
        final Rational ratio;
        final Rational alpha;
        final String failure;

        Scan(int entering, Rational ratio, Rational alpha, String failure) {
            this.entering = entering;
            this.ratio = ratio;
            this.alpha = alpha;
            this.failure = failure;
        }

        static Scan failure(String reason) {
            return new Scan(-1, null, null, reason);
        }
    }

    private static final class Eta {
        final int row;
        final Rational pivot;
        final int[] rows;
        final Rational[] values;

        Eta(int row, Rational[] column) {
            this.row = row;
            this.pivot = column[row];
            int count = 0;
            for (int i = 0; i < column.length; i++) {
                if (i != row && column[i].signum() != 0) {
                    count++;
                }
            }
            this.rows = new int[count];
            this.values = new Rational[count];
            int at = 0;
            for (int i = 0; i < column.length; i++) {
                if (i != row && column[i].signum() != 0) {
                    this.rows[at] = i;
                    this.values[at] = column[i];
                    at++;
                }
            }
        }
    }

    static final class FactorRow {
        int[] columns = new int[4];
        Rational[] values = new Rational[4];
        int size;

        int find(int col) {
            int low = 0;
            int high = size - 1;
            while (low <= high) {
                int mid = (low + high) >>> 1;
                if (columns[mid] < col) {
                    low = mid + 1;
                } else {
                    high = mid - 1;
                }
            }
            return low;
        }

        Rational get(int col) {
            int at = find(col);
            return at < size && columns[at] == col ? values[at] : Rational.ZERO;
        }

        void set(int col, Rational value) {
            int at = find(col);
            if (at < size && columns[at] == col) {
                if (value.signum() == 0) {
                    System.arraycopy(columns, at + 1, columns, at, size - at - 1);
                    System.arraycopy(values, at + 1, values, at, size - at - 1);
                    size--;
                    columns[size] = 0;
                    values[size] = null;
                } else {
                    values[at] = value;
                }
                return;
            }
            if (value.signum() == 0) {
                return;
            }
            if (size == columns.length) {
                columns = Arrays.copyOf(columns, size * 2);
                values = Arrays.copyOf(values, size * 2);
            }
            System.arraycopy(columns, at, columns, at + 1, size - at);
            System.arraycopy(values, at, values, at + 1, size - at);
            columns[at] = col;
            values[at] = value;
            size++;
        }
    }

}

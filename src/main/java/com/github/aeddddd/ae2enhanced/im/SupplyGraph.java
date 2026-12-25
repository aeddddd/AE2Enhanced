package com.github.aeddddd.ae2enhanced.im;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import java.math.BigInteger;
import java.util.*;

import static java.math.BigInteger.ONE;
import static java.math.BigInteger.ZERO;

/** 按主需求闭包展开所有可选活动。首批可达性和精确松弛只能排除交付，不能证明调度成功。 */
final class SupplyGraph {
    enum Proof { NONE, NO_START, UNREACHABLE, LIMITED, INTEGER, BALANCE }

    final IntegerCraftingPlanner.Closure graph;
    final Map<IAEItemStack, BigInteger> stock;
    final BigInteger target;
    final SearchBudget budget;
    final List<Move> moves = new ArrayList<>();
    final Set<IAEItemStack> keys = new LinkedHashSet<>();
    final Set<IAEItemStack> primary = new LinkedHashSet<>();
    final Set<IAEItemStack> emit = new HashSet<>();
    BitSet reached;
    BigInteger[] maximum;

    static BigInteger get(Map<IAEItemStack, BigInteger> map, IAEItemStack key) {
        return map.getOrDefault(key, ZERO);
    }

    static final class Move {
        final ICraftingPatternDetails pattern;
        final Map<IAEItemStack, Long> variant;
        final IAEItemStack product;
        final Map<IAEItemStack, BigInteger> in = new LinkedHashMap<>(), net = new LinkedHashMap<>();
        Move(ICraftingPatternDetails pattern, Map<IAEItemStack, Long> variant) {
            this.pattern = pattern;
            this.variant = variant;
            product = RecursiveCraftingHelper.canon(pattern.getPrimaryOutput());
            RecipeMathematics.condensedInputs(pattern, variant).forEach((key, q) -> {
                if (q <= 0) throw new ArithmeticException("invalid input");
                in.put(key, BigInteger.valueOf(q));
                net.put(key, BigInteger.valueOf(q).negate());
            });
            RecipeMathematics.returnsPerCraft(pattern).forEach((key, q) -> {
                if (q <= 0) throw new ArithmeticException("invalid return");
                net.merge(key, BigInteger.valueOf(q), BigInteger::add);
            });
            for (IAEItemStack o : pattern.getCondensedOutputs()) {
                if (o == null) continue;
                if (o.getStackSize() <= 0) throw new ArithmeticException("invalid output");
                net.merge(RecursiveCraftingHelper.canon(o), BigInteger.valueOf(o.getStackSize()), BigInteger::add);
            }
        }
    }

    SupplyGraph(NetworkPatternIndex index, IAEItemStack root, BigInteger target, Map<IAEItemStack, BigInteger> stock,
            SearchBudget budget) throws InterruptedException {
        this.target = target;
        this.budget = budget;
        budget.enterNode();
        graph = index.requestClosure(RecursiveCraftingHelper.canon(root), budget);
        keys.add(graph.root);
        this.stock = new LinkedHashMap<>();
        stock.forEach((k, q) -> {
            if (q.signum() > 0 && this.stock.put(RecursiveCraftingHelper.canon(k), q) != null)
                throw new ArithmeticException("duplicate stock");
        });
        if (target.signum() <= 0 || graph.eligible.size() > 8192) throw new ArithmeticException("scope");
        for (ICraftingPatternDetails p : StableOrder.sortedPatterns(graph.eligible)) {
            budget.check();
            if (p.getPrimaryOutput() == null) throw new ArithmeticException("no primary output");
            for (Map<IAEItemStack, Long> v : RecipeMathematics.expandVariants(p)) {
                if (moves.size() >= 8192) throw new ArithmeticException("variant scope");
                Move m = new Move(p, v);
                moves.add(m);
                keys.addAll(m.net.keySet());
                primary.add(m.product);
            }
        }
        for (IAEItemStack k : keys)
            if (index.canEmit(k)) emit.add(k);
    }

    // 每轮先以首批可达性收紧可用活动，再用全部正净产出收紧执行次数上限。
    // 上限为 null 表示无穷。某次真实执行前可用的资源不超过此轮的乐观累计供应。
    Proof exclude() throws InterruptedException {
        Proof quick = reachable();
        return quick == Proof.NONE ? balance() : quick;
    }
    Proof reachable() throws InterruptedException {
        return reachable(false);
    }

    // 大闭包只在分单交付失败后才需要反复收紧数量上限。能启动不代表能交付。
    Proof reachable(boolean startupOnly) throws InterruptedException {
        if (emit.contains(graph.root)) return Proof.NONE;
        BigInteger[] limit = new BigInteger[moves.size()];
        int scans = 0;
        BitSet ready = new BitSet();
        for (int round = 0; round < 32; round++) {
            ready.clear();
            Map<IAEItemStack, BigInteger> supply = new HashMap<>(stock);
            Set<IAEItemStack> infinity = new HashSet<>(emit);
            boolean change;
            do {
                budget.enterNode();
                change = false;
                for (int j = 0; j < moves.size(); j++) {
                    if (++scans > 1000000) {
                        return Proof.NONE;
                    }
                    if ((j & 127) == 0) budget.check();
                    if (ready.get(j) || ZERO.equals(limit[j])) continue;
                    Move m = moves.get(j);
                    boolean enabled = true;
                    for (IAEItemStack i : m.in.keySet()) {
                        if (!infinity.contains(i) && get(supply, i).compareTo(m.in.get(i)) < 0) {
                            enabled = false;
                            break;
                        }
                    }
                    if (!enabled) continue;
                    if (startupOnly && get(m.net, graph.root).signum() > 0) return Proof.NONE;
                    ready.set(j);
                    change = true;
                    for (IAEItemStack i : m.net.keySet()) {
                        BigInteger d = m.net.get(i);
                        if (d.signum() <= 0) continue;
                        if (limit[j] == null)
                            infinity.add(i);
                        else
                            supply.merge(i, d.multiply(limit[j]), BigInteger::add);
                    }
                }
            } while (change);
            if (!infinity.contains(graph.root)
                    && get(supply, graph.root).subtract(get(stock, graph.root)).compareTo(target) < 0) {
                if (round != 0) return Proof.LIMITED;
                return ready.isEmpty() ? Proof.NO_START : Proof.UNREACHABLE;
            }
            for (int j = 0; j < moves.size(); j++) {
                if (!ready.get(j)) {
                    limit[j] = ZERO;
                    continue;
                }
                Move m = moves.get(j);
                for (IAEItemStack i : m.in.keySet()) {
                    BigInteger loss = m.net.get(i).negate();
                    if (infinity.contains(i) || loss.signum() <= 0) continue;
                    // 第 n 次执行前至少已净耗 (n-1)*loss，此次还须支付一批毛投入。
                    BigInteger cap = get(supply, i).subtract(m.in.get(i)).divide(loss).add(ONE);
                    if (limit[j] == null || cap.compareTo(limit[j]) < 0) {
                        limit[j] = cap;
                        change = true;
                    }
                }
            }
            if (!change) break;
        }
        // 只在小残图上求可行性松弛，不施加任何留种、列排序或特定计划的限制。
        reached = ready;
        maximum = limit;
        return Proof.NONE;
    }
    Proof balance() throws InterruptedException {
        if (reached == null) return Proof.NONE;
        BitSet ready = reached;
        int cols = ready.cardinality();
        if (cols == 0 || cols > 96 || keys.size() > 512 || !budget.canRefine(keys.size(), cols)) {
            return Proof.NONE;
        }
        List<Rational[]> rows = new ArrayList<>();
        List<Rational> rhs = new ArrayList<>();
        for (IAEItemStack k : keys) {
            if (emit.contains(k)) continue;
            budget.check();
            Rational[] row = new Rational[cols];
            int c = 0;
            for (int j = ready.nextSetBit(0); j >= 0; j = ready.nextSetBit(j + 1))
                row[c++] = Rational.of(get(moves.get(j).net, k));
            rows.add(row);
            rhs.add(Rational.of(k.equals(graph.root) ? target : get(stock, k).negate()));
        }
        Rational[] cost = new Rational[cols];
        Arrays.fill(cost, Rational.ZERO);
        ExactRelaxation.Result r = ExactRelaxation.minimize(
                rows.toArray(new Rational[0][]), rhs.toArray(new Rational[0]), cost, cols, budget);

        return r.status == ExactRelaxation.Status.INFEASIBLE ? Proof.BALANCE : Proof.NONE;
    }

    BigInteger price(IAEItemStack k) {
        return graph.weights.getOrDefault(ResourceKey.from(k), ONE);
    }
}

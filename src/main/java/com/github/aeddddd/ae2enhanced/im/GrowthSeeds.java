package com.github.aeddddd.ae2enhanced.im;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;

import java.math.BigInteger;
import java.util.*;

/** 只检查本次需求闭包。净变化用于筛选回路；启动和保留量始终用原配方毛投入核算。 */
final class GrowthSeeds {
    // 随索引上唯一的最近请求闭包一同释放。发布后只读，绝不缓存开单库存或保留量。
    private final Map<IAEItemStack, Boolean> emitters = new LinkedHashMap<>();
    private final Set<IAEItemStack> skipped = new HashSet<>();
    private final Map<IAEItemStack, Set<BigInteger>> direct = new LinkedHashMap<>();
    private final List<List<Move>> rounds = new ArrayList<>();
    private boolean stockDependent;

    private GrowthSeeds() {
    }

    static Map<IAEItemStack, BigInteger> reserves(NetworkPatternIndex index, IntegerCraftingPlanner.Closure closure,
            Map<IAEItemStack, BigInteger> stock, SearchBudget budget) throws InterruptedException {
        budget.check();
        if (stock.isEmpty()) return Collections.emptyMap();
        GrowthSeeds graph = closure.growth;
        if (graph == null || !graph.matches(index, stock, budget)) {
            graph = new GrowthSeeds();
            graph.collect(index, closure, stock, budget);
            closure.growth = graph;
        }
        Map<IAEItemStack, BigInteger> result = new LinkedHashMap<>();
        graph.direct.forEach((key, amounts) -> {
            for (BigInteger amount : amounts) {
                if (stock.getOrDefault(key, BigInteger.ZERO).compareTo(amount) >= 0) {
                    result.merge(key, amount, BigInteger::min);
                }
            }
        });
        Map<Set<IAEItemStack>, State> starters = new LinkedHashMap<>();
        for (List<Move> round : graph.rounds) {
            Set<IAEItemStack> inputs = new HashSet<>();
            for (Move move : round) inputs.addAll(move.inputs.keySet());
            if (round.size() >= 3 && noReturn(round, stock, budget)) continue;
            State starter = find(round, inputs, stock, closure.root, budget);
            // 同一批回流材料的不同加工路线只须保住一条。比较完整启动向量，不能逐键拼出虚构的低门槛。
            if (starter != null) starters.merge(inputs, starter, (a, b) -> a.compareTo(b) <= 0 ? a : b);
        }
        // A→B→2A 与 2A→C→3A 虽然经过不同中间物，实际启动都只从库存借 A。
        // 先按真实借用的键选完整方案，再合并独立回路。直接自增也参与同键比较。
        Map<Set<IAEItemStack>, State> byStock = new LinkedHashMap<>();
        for (State starter : starters.values()) {
            byStock.merge(starter.peak.keySet(), starter, (a, b) -> a.compareTo(b) <= 0 ? a : b);
        }
        for (State starter : byStock.values()) {
            if (starter.peak.size() == 1) starter.peak.forEach((k, v) -> result.merge(k, v, BigInteger::min));
        }
        for (State starter : byStock.values()) {
            if (starter.peak.size() > 1) starter.peak.forEach((k, v) -> result.merge(k, v, BigInteger::max));
        }
        result.remove(closure.root); // 根库存已全额补回。
        return result;
    }

    private boolean matches(NetworkPatternIndex index, Map<IAEItemStack, BigInteger> stock, SearchBudget budget)
            throws InterruptedException {
        if (stockDependent || !Collections.disjoint(skipped, stock.keySet())) return false;
        // 网格追加发射键时不一定重建索引。
        for (Map.Entry<IAEItemStack, Boolean> e : emitters.entrySet()) {
            budget.check();
            if (e.getValue() != index.canEmit(e.getKey())) return false;
        }
        return true;
    }

    private void collect(NetworkPatternIndex index, IntegerCraftingPlanner.Closure closure,
            Map<IAEItemStack, BigInteger> stock, SearchBudget budget) throws InterruptedException {
        for (IAEItemStack unit : closure.order) {
            List<ICraftingPatternDetails> patterns = closure.unitPatterns.get(unit);
            if (patterns.isEmpty()) continue;
            if (Collections.disjoint(closure.unitKeys.get(unit), stock.keySet())) {
                skipped.addAll(closure.unitKeys.get(unit));
                continue;
            }
            List<Move> moves = new ArrayList<>();
            Map<IAEItemStack, Set<IAEItemStack>> edges = new LinkedHashMap<>();
            for (ICraftingPatternDetails pattern : patterns) {
                budget.check();
                if (!index.isCycleStep(pattern)) continue;
                Map<IAEItemStack, BigInteger> outputs = new LinkedHashMap<>();
                for (IAEItemStack output : pattern.getCondensedOutputs()) {
                    if (output != null) outputs.merge(RecursiveCraftingHelper.canon(output),
                            BigInteger.valueOf(output.getStackSize()), BigInteger::add);
                }
                RecipeMathematics.returnsPerCraft(pattern).forEach((k, v) -> outputs.merge(k, BigInteger.valueOf(v), BigInteger::add));
                for (Map<IAEItemStack, Long> variant : RecipeMathematics.expandVariants(pattern)) {
                    Move move = new Move();
                    move.delta.putAll(outputs);
                    RecipeMathematics.condensedInputs(pattern, variant).forEach((k, v) -> {
                        move.inputs.put(k, BigInteger.valueOf(v));
                        move.delta.merge(k, BigInteger.valueOf(v).negate(), BigInteger::add);
                    });
                    move.delta.values().removeIf(n -> n.signum() == 0);
                    for (Map.Entry<IAEItemStack, BigInteger> e : move.delta.entrySet()) {
                        IAEItemStack key = e.getKey();
                        if (e.getValue().signum() <= 0 || emitters.computeIfAbsent(key, index::canEmit)) continue;
                        // 自增只要求自输入已存在。即使燃料也碰巧在大环里，缺燃料仍应报缺。
                        BigInteger needed = move.inputs.get(key);
                        if (needed != null) direct.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).add(needed);
                        for (Map.Entry<IAEItemStack, BigInteger> input : move.delta.entrySet()) {
                            if (input.getValue().signum() < 0) {
                                edges.computeIfAbsent(key, k -> new LinkedHashSet<>()).add(input.getKey());
                            }
                        }
                    }
                    moves.add(move);
                }
            }
            if (edges.isEmpty()) continue;
            Map<IAEItemStack, Integer> cycles = NetworkPatternIndex.cyclicComponents(edges);
            Map<Integer, List<Move>> groups = new LinkedHashMap<>();
            for (Move move : moves) {
                Set<Integer> ids = new LinkedHashSet<>();
                move.delta.forEach((k, v) -> { if (v.signum() > 0 && cycles.containsKey(k)) ids.add(cycles.get(k)); });
                for (int id : ids) {
                    Move local = new Move();
                    move.delta.forEach((k, v) -> { if (Objects.equals(cycles.get(k), id)) local.delta.put(k, v); });
                    // 普通供种样板没有环内净消耗，不能用它证明回流。
                    if (local.delta.values().stream().noneMatch(v -> v.signum() < 0)) continue;
                    move.inputs.forEach((k, v) -> { if (Objects.equals(cycles.get(k), id)) local.inputs.put(k, v); });
                    groups.computeIfAbsent(id, k -> new ArrayList<>()).add(local);
                }
            }
            for (List<Move> group : groups.values()) {
                if (group.stream().noneMatch(m -> m.inputs.keySet().stream().anyMatch(stock::containsKey))) {
                    for (Move move : group) skipped.addAll(move.inputs.keySet());
                    continue;
                }
                // 该排除结论依赖数量，即使键集不变也必须重新检查。
                if (group.size() >= 32 && noReturn(group, stock, budget)) {
                    stockDependent = true;
                    continue;
                }
                for (BitSet support : supports(group, budget)) {
                    List<Move> round = new ArrayList<>();
                    for (int i = support.nextSetBit(0); i >= 0; i = support.nextSetBit(i + 1)) round.add(group.get(i));
                    rounds.add(round);
                }
            }
        }
    }

    /**
     * 稀疏消元：每个资源的净产出须非负。保留生产列的富余分支，消耗列按最小整数比与生产列配对。
     * 已有投入回流且净增时停止扩张。仅记录原活动集合，不把净量当成启动证明。
     */
    private static Set<BitSet> supports(List<Move> moves, SearchBudget budget) throws InterruptedException {
        Map<IAEItemStack, Row> rows = new LinkedHashMap<>();
        Combinations combinations = new Combinations();
        for (int i = 0; i < moves.size(); i++) {
            Column column = new Column();
            column.support.set(i);
            column.delta.putAll(moves.get(i).delta);
            column.insert(rows, combinations, moves);
        }
        int pairs = 0;
        while (!rows.isEmpty()) {
            budget.check();
            IAEItemStack key = null;
            long fewest = Long.MAX_VALUE;
            for (Map.Entry<IAEItemStack, Row> entry : rows.entrySet()) {
                Row row = entry.getValue();
                // 先补齐仍有消耗的资源。提前消去只剩产出的行，会丢掉后续组合中的回流证据。
                if (row.negative.isEmpty()) continue;
                long size = (long) row.positive.size() * row.negative.size();
                if (size < fewest) {
                    key = entry.getKey();
                    fewest = size;
                    if (size == 0) break;
                }
            }
            if (key == null) break;
            Row row = rows.remove(key);
            for (Column c : row.positive) c.detach(rows);
            for (Column c : row.negative) c.detach(rows);
            for (Column producer : row.positive) {
                BigInteger gain = producer.delta.remove(key);
                for (Column consumer : row.negative) {
                    if ((++pairs & 255) == 0) budget.check();
                    if (pairs > 65536) throw new SearchBudget.BudgetException("IM 增殖回路消元超过工作预算");
                    BigInteger loss = consumer.delta.get(key).negate();
                    BigInteger gcd = gain.gcd(loss);
                    Column combined = new Column();
                    combined.add(producer, loss.divide(gcd));
                    combined.add(consumer, gain.divide(gcd));
                    combined.delta.remove(key);
                    combined.delta.values().removeIf(n -> n.signum() == 0);
                    combined.insert(rows, combinations, moves);
                }
                producer.surplus.add(key);
                producer.insert(rows, combinations, moves);
            }
        }
        return combinations.complete(moves, budget);
    }

    /** 消元可以先得到只有联产物盈余的组合，再得到消耗该联产物的另一个组合。 */
    private static final class Combinations {
        final Set<BitSet> rounds = new LinkedHashSet<>();
        final Set<BitSet> balanced = new LinkedHashSet<>();
        final Map<IAEItemStack, BitSet> sources = new LinkedHashMap<>();
        final List<Column> deferred = new ArrayList<>();

        Set<BitSet> complete(List<Move> moves, SearchBudget budget) throws InterruptedException {
            // 每个来源可整数倍重复，只判断能否补齐，毛投入与实际次数仍由 find 重放。
            int work = 0;
            boolean changed;
            do {
                changed = false;
                for (Iterator<Column> it = deferred.iterator(); it.hasNext();) {
                    if ((work++ & 255) == 0) budget.check();
                    if (work > 65536) throw new SearchBudget.BudgetException("IM 增殖联产回流超过工作预算");
                    Column column = it.next();
                    if (!sources.keySet().containsAll(column.delta.keySet())) continue;
                    it.remove();
                    BitSet combined = (BitSet) column.support.clone();
                    for (IAEItemStack key : column.delta.keySet()) combined.or(sources.get(key));
                    balanced.add(combined);
                    for (IAEItemStack key : column.surplus) {
                        if (sources.putIfAbsent(key, combined) == null) changed = true;
                    }
                }
            } while (changed);
            for (BitSet support : balanced) {
                budget.check();
                if (rounds.contains(support)) continue;
                for (int i = support.nextSetBit(0); i >= 0; i = support.nextSetBit(i + 1)) {
                    for (IAEItemStack input : moves.get(i).inputs.keySet()) {
                        BitSet origin = sources.get(input);
                        if (origin == null || !origin.intersects(support)) continue;
                        BitSet candidate = (BitSet) support.clone();
                        candidate.or(origin);
                        boolean covered = false;
                        for (BitSet round : rounds) {
                            if ((work++ & 255) == 0) budget.check();
                            if (work > 65536) throw new SearchBudget.BudgetException("IM 增殖联产回流超过工作预算");
                            if (includes(candidate, round)) {
                                covered = true;
                                break;
                            }
                        }
                        if (!covered && returnsToCycle(candidate, moves)) rounds.add(candidate);
                    }
                }
            }
            return rounds;
        }

        // 大分量中可能同时有空桶往返和消费联产品的下游。仅消费联产品、没有任何产出
        // 回流的加工不能把普通容器回收变成增殖。只看本组合的净变化，不借用分量中的其他路线。
        private static boolean returnsToCycle(BitSet candidate, List<Move> moves) {
            Map<IAEItemStack, Set<IAEItemStack>> edges = new LinkedHashMap<>();
            for (int i = candidate.nextSetBit(0); i >= 0; i = candidate.nextSetBit(i + 1)) {
                Move move = moves.get(i);
                move.delta.forEach((key, gain) -> {
                    if (gain.signum() <= 0) return;
                    Set<IAEItemStack> inputs = edges.computeIfAbsent(key, ignored -> new LinkedHashSet<>());
                    move.delta.forEach((k, v) -> { if (v.signum() < 0) inputs.add(k); });
                });
            }
            Map<IAEItemStack, Integer> components = NetworkPatternIndex.cyclicComponents(edges);
            Integer component = null;
            for (Set<IAEItemStack> inputs : edges.values()) {
                for (IAEItemStack input : inputs) {
                    Integer id = components.get(input);
                    if (id == null || component != null && !component.equals(id)) return false;
                    component = id;
                }
            }
            return component != null;
        }

        private static boolean includes(BitSet candidate, BitSet sub) {
            for (int i = sub.nextSetBit(0); i >= 0; i = sub.nextSetBit(i + 1)) {
                if (!candidate.get(i)) return false;
            }
            return true;
        }
    }

    // 只看当前投影。先忽略消耗，允许可达正净产出无限供应，得到真实可执行集合的超集。
    // 任何非负回流的全部净损失都必须在回流内部得到补偿，故可反复移除无补偿的活动。
    static boolean noReturn(List<Move> group, Map<IAEItemStack, BigInteger> stock, SearchBudget budget)
            throws InterruptedException {
        if (group.size() > 512) return false;
        Set<IAEItemStack> gain = new HashSet<>();
        List<Move> unseen = new ArrayList<>(group), usable = new ArrayList<>();
        boolean changed;
        do {
            changed = false;
            outer:
            for (Iterator<Move> it = unseen.iterator(); it.hasNext();) {
                Move move = it.next();
                budget.check();
                for (Map.Entry<IAEItemStack, BigInteger> e : move.inputs.entrySet())
                    if (!gain.contains(e.getKey())
                            && stock.getOrDefault(e.getKey(), BigInteger.ZERO).compareTo(e.getValue()) < 0)
                        continue outer;
                for (Map.Entry<IAEItemStack, BigInteger> e : move.delta.entrySet())
                    if (e.getValue().signum() > 0) gain.add(e.getKey());
                usable.add(move);
                it.remove();
                changed = true;
            }
        } while (changed && !unseen.isEmpty());
        do {
            gain.clear();
            for (Move move : usable) {
                budget.check();
                for (Map.Entry<IAEItemStack, BigInteger> e : move.delta.entrySet())
                    if (e.getValue().signum() > 0) gain.add(e.getKey());
            }
            changed = false;
            for (Iterator<Move> it = usable.iterator(); it.hasNext();) {
                Move move = it.next();
                budget.check();
                for (Map.Entry<IAEItemStack, BigInteger> e : move.delta.entrySet()) {
                    if (e.getValue().signum() < 0 && !gain.contains(e.getKey())) {
                        it.remove();
                        changed = true;
                        break;
                    }
                }
            }
        } while (changed);
        return usable.isEmpty();
    }

    private static final class Row {
        final Set<Column> positive = new LinkedHashSet<>();
        final Set<Column> negative = new LinkedHashSet<>();

        Set<Column> side(BigInteger amount) {
            return amount.signum() > 0 ? positive : negative;
        }
    }

    private static final class Column {
        final BitSet support = new BitSet();
        final Map<IAEItemStack, BigInteger> delta = new LinkedHashMap<>();
        final Set<IAEItemStack> surplus = new HashSet<>();

        void add(Column other, BigInteger times) {
            support.or(other.support);
            surplus.addAll(other.surplus);
            other.delta.forEach((k, v) -> {
                if (v.bitLength() + times.bitLength() > 8192) {
                    throw new SearchBudget.BudgetException("IM 增殖回路系数超过位数预算");
                }
                delta.merge(k, v.multiply(times), BigInteger::add);
            });
        }

        void insert(Map<IAEItemStack, Row> rows, Combinations combinations, List<Move> moves) {
            if (delta.values().stream().noneMatch(v -> v.signum() < 0)) {
                combinations.balanced.add(support);
                for (IAEItemStack key : surplus) combinations.sources.putIfAbsent(key, support);
                for (IAEItemStack key : delta.keySet()) combinations.sources.putIfAbsent(key, support);
                // 等量回收容器也可能联产其他物品。只有本组合实际使用的材料净增才值得重放。
                for (int i = support.nextSetBit(0); i >= 0; i = support.nextSetBit(i + 1)) {
                    for (IAEItemStack key : moves.get(i).inputs.keySet()) {
                        if (surplus.contains(key) || delta.containsKey(key)) {
                            combinations.rounds.add(support);
                            return;
                        }
                    }
                }
                // A→B、B→A+X 可先抵消为 +X。仍须让 X→A 完成回流；单独的 +X 不能证明 A 增殖。
                if (delta.isEmpty()) return;
            } else if (delta.values().stream().noneMatch(v -> v.signum() > 0)) {
                // 等待其他组合实际产生所需盈余，避免在大图中提前展开所有联产分支。
                boolean returnsInput = false;
                for (int i = support.nextSetBit(0); i >= 0; i = support.nextSetBit(i + 1)) {
                    if (!Collections.disjoint(moves.get(i).inputs.keySet(), surplus)) {
                        returnsInput = true;
                        break;
                    }
                }
                if (!returnsInput) {
                    // 净耗列也可补全回路：+3A 和 -A 共享活动时，合并后仍净增 2A。
                    combinations.deferred.add(this);
                    return;
                }
            }
            delta.forEach((k, v) -> rows.computeIfAbsent(k, ignored -> new Row()).side(v).add(this));
        }

        void detach(Map<IAEItemStack, Row> rows) {
            delta.forEach((k, v) -> {
                Row row = rows.get(k);
                if (row != null) row.side(v).remove(this);
            });
        }
    }

    /** 只重放候选活动。产出但从未投入的联产品不算种子（如空桶往返同时产出普通物品）。 */
    private static State find(List<Move> moves, Set<IAEItemStack> inputs, Map<IAEItemStack, BigInteger> stock,
            IAEItemStack root, SearchBudget budget) throws InterruptedException {
        PriorityQueue<State> queue = new PriorityQueue<>();
        Map<Map<IAEItemStack, BigInteger>, State> seen = new HashMap<>();
        State start = new State();
        queue.add(start);
        seen.put(start.delta, start);
        int probes = 0;
        boolean prioritizeClosure = false;
        while (!queue.isEmpty()) {
            budget.check();
            // 较大的组合先按毛投入轮换尝试，未闭合则继续原队列。
            if (!prioritizeClosure && seen.size() >= (moves.size() >= 4 ? 128 : 1024)) {
                prioritizeClosure = true;
                if (moves.size() >= 4) {
                    State alternate = starter(moves, inputs, stock, root, budget);
                    if (alternate != null) return alternate;
                }
                PriorityQueue<State> retry = new PriorityQueue<>((a, b) -> {
                    int cmp = a.priority(b);
                    if (cmp == 0) cmp = a.debt().compareTo(b.debt());
                    return cmp != 0 ? cmp : Integer.compare(a.order, b.order);
                });
                retry.addAll(queue);
                queue = retry;
            }
            State state = queue.remove();
            if (seen.get(state.delta) != state) continue;
            if (!state.delta.isEmpty() && state.delta.values().stream().allMatch(v -> v.signum() >= 0)) return state;
            List<Move> ready = new ArrayList<>();
            for (Move move : moves) {
                if (++probes > 65536 || seen.size() > 8192) {
                    // 仅复查当前活动集合和开单库存。未能证明排除时保留原预算失败。
                    if (moves.size() < 4) {
                        State alternate = starter(moves, inputs, stock, root, budget);
                        if (alternate != null) return alternate;
                    }
                    requireNoReturnAfterExhaustion(moves, inputs, stock, budget);
                    return null;
                }
                if (state.canStart(move, stock)) ready.add(move);
            }
            int order = probes - ready.size();
            for (Move move : ready) {
                BigInteger count = ready.size() == 1 ? state.untilChange(move, moves, stock) : BigInteger.ONE;
                State next = state.advance(move, stock, inputs, root, ++order, count);
                if (next == null) continue;
                State old = seen.get(next.delta);
                if (old == null || next.compareTo(old) < 0) {
                    seen.put(next.delta, next);
                    queue.add(next);
                }
            }
        }
        return null;
    }

    static void requireNoReturnAfterExhaustion(List<Move> moves, Set<IAEItemStack> inputs,
            Map<IAEItemStack, BigInteger> stock, SearchBudget budget) throws InterruptedException {
        budget.check();
        if (!noReturn(moves, stock, budget)) {
            throw new SearchBudget.BudgetException("IM 增殖回路启动检查超过工作预算: "
                    + moves.size() + " 活动, " + StableOrder.keyOf(StableOrder.sortedKeys(inputs).get(0)));
        }
    }

    // 原有优先搜索耗尽时，按真实毛投入另试轮换。仅用已重放的非负回流作保留候选。
    private static State starter(List<Move> moves, Set<IAEItemStack> inputs, Map<IAEItemStack, BigInteger> stock,
            IAEItemStack root, SearchBudget budget) throws InterruptedException {
        if (moves.size() > 32) return null;
        State best = null;
        for (int start = 0; start < moves.size(); start++)
            for (int stride : new int[] {1, -1}) {
                int first = start;
                State state = new State();
                for (int step = 0; step < 256; step++) {
                    if ((step & 15) == 0) budget.check();
                    State next = null;
                    for (int offset = 0; offset < moves.size(); offset++) {
                        int j = Math.floorMod(first + offset * stride, moves.size());
                        Move m = moves.get(j);
                        if (!state.canStart(m, stock)) continue;
                        next = state.advance(m, stock, inputs, root, step + 1, BigInteger.ONE);
                        first = Math.floorMod(j + stride, moves.size());
                        break;
                    }
                    if (next == null) break;
                    state = next;
                    if (!state.delta.isEmpty() && state.delta.values().stream().allMatch(v -> v.signum() >= 0)) {
                        if (best == null || state.compareTo(best) < 0) best = state;
                        break;
                    }
                }
            }
        return best;
    }

    static final class Move {
        final Map<IAEItemStack, BigInteger> inputs = new LinkedHashMap<>();
        final Map<IAEItemStack, BigInteger> delta = new LinkedHashMap<>();
    }

    private static final class State implements Comparable<State> {
        final Map<IAEItemStack, BigInteger> delta = new LinkedHashMap<>();
        final Map<IAEItemStack, BigInteger> peak = new LinkedHashMap<>();
        BigInteger batches;
        BigInteger cost = BigInteger.ZERO;
        int order;

        // 优先从富余库存启动，避免已有大量空桶时为保住混合启动组合而另造稀缺的满桶。
        @Override
        public int compareTo(State other) {
            int cmp = priority(other);
            return cmp != 0 ? cmp : Integer.compare(order, other.order);
        }
        private BigInteger cachedDebt;
        private BigInteger debt() {
            if (cachedDebt != null) return cachedDebt;
            BigInteger unpaid = BigInteger.ZERO;
            for (BigInteger v : delta.values())
                if (v.signum() < 0) unpaid = unpaid.subtract(v);
            cachedDebt = unpaid;
            return cachedDebt;
        }
        private int priority(State other) {
            if (batches == null && other.batches != null) return -1;
            if (batches != null && other.batches == null) return 1;
            int cmp = batches == null ? 0 : other.batches.compareTo(batches);
            if (cmp == 0) cmp = cost.compareTo(other.cost);
            return cmp;
        }

        boolean canStart(Move move, Map<IAEItemStack, BigInteger> stock) {
            for (Map.Entry<IAEItemStack, BigInteger> input : move.inputs.entrySet()) {
                IAEItemStack key = input.getKey();
                if (stock.getOrDefault(key, BigInteger.ZERO).add(delta.getOrDefault(key, BigInteger.ZERO))
                        .compareTo(input.getValue()) < 0) return false;
            }
            return true;
        }

        // 只有一个可启动活动时，最早的分叉或闭合必在某项投入达标或某个净亏空补齐之后。
        BigInteger untilChange(Move move, List<Move> moves, Map<IAEItemStack, BigInteger> stock) {
            BigInteger count = null;
            for (Map.Entry<IAEItemStack, BigInteger> term : move.delta.entrySet()) {
                if (term.getValue().signum() <= 0) continue;
                IAEItemStack key = term.getKey();
                BigInteger current = delta.getOrDefault(key, BigInteger.ZERO);
                BigInteger available = stock.getOrDefault(key, BigInteger.ZERO).add(current);
                BigInteger need = current.signum() < 0 ? current.negate() : null;
                for (Move other : moves) {
                    BigInteger input = other.inputs.get(key);
                    if (input == null || input.compareTo(available) <= 0) continue;
                    BigInteger gap = input.subtract(available);
                    need = need == null ? gap : need.min(gap);
                }
                if (need == null) continue;
                BigInteger n = need.subtract(BigInteger.ONE).divide(term.getValue()).add(BigInteger.ONE);
                count = count == null ? n : count.min(n);
            }
            return count == null ? BigInteger.ONE : count;
        }

        State advance(Move move, Map<IAEItemStack, BigInteger> stock, Set<IAEItemStack> inputs,
                IAEItemStack root, int order, BigInteger count) {
            State next = new State();
            next.order = order;
            next.batches = batches;
            next.cost = cost;
            next.peak.putAll(peak);
            for (Map.Entry<IAEItemStack, BigInteger> input : move.inputs.entrySet()) {
                IAEItemStack key = input.getKey();
                BigInteger loss = move.delta.getOrDefault(key, BigInteger.ZERO).negate().max(BigInteger.ZERO);
                BigInteger draw = input.getValue().add(loss.multiply(count.subtract(BigInteger.ONE)))
                        .subtract(delta.getOrDefault(key, BigInteger.ZERO));
                if (draw.compareTo(stock.getOrDefault(key, BigInteger.ZERO)) > 0) return null;
                BigInteger prior = peak.getOrDefault(key, BigInteger.ZERO);
                if (draw.compareTo(prior) > 0) {
                    next.peak.put(key, draw);
                    if (!root.equals(key)) {
                        BigInteger available = stock.get(key).divide(draw);
                        next.batches = next.batches == null ? available : next.batches.min(available);
                        next.cost = next.cost.add(draw.subtract(prior));
                    }
                }
            }
            next.delta.putAll(delta);
            move.delta.forEach((k, v) -> { if (inputs.contains(k)) next.delta.merge(k, v.multiply(count), BigInteger::add); });
            next.delta.values().removeIf(v -> v.signum() == 0);
            return next;
        }
    }
}

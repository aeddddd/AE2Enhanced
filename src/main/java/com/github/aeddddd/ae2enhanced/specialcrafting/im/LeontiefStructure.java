package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 只读 Leontief 超图分类；联合投入不冒充普通广义流弧。 */
final class LeontiefStructure {
    private LeontiefStructure() {
    }

    static Summary analyze(IntegerModel model) {
        int rows = model.keys.size();
        List<int[]> outgoing = adjacency(rows);
        List<int[]> incoming = adjacency(rows);
        boolean[] joint = new boolean[rows];
        List<Arc> arcs = new ArrayList<>();
        int jointActivities = 0;
        for (int col = 0; col < model.variables.size(); col++) {
            List<Integer> outputs = new ArrayList<>();
            int inputCount = 0;
            for (Map.Entry<Integer, BigInteger> entry : model.columns.get(col).entrySet()) {
                if (entry.getValue().signum() > 0) {
                    outputs.add(entry.getKey());
                } else if (entry.getValue().signum() < 0) {
                    inputCount++;
                }
            }
            if (outputs.isEmpty()) {
                continue;
            }
            if (inputCount > 1 || outputs.size() > 1) {
                for (int output : outputs) {
                    joint[output] = true;
                }
                jointActivities++;
            }
            for (int output : outputs) {
                for (Map.Entry<Integer, BigInteger> entry : model.columns.get(col).entrySet()) {
                    if (entry.getValue().signum() >= 0) {
                        continue;
                    }
                    int input = entry.getKey();
                    outgoing.set(output, append(outgoing.get(output), input));
                    incoming.set(input, append(incoming.get(input), output));
                    if (inputCount == 1 && outputs.size() == 1) {
                        BigInteger coefficient = model.columns.get(col).get(output);
                        arcs.add(new Arc(output, input, Rational.of(coefficient, entry.getValue().negate())));
                    }
                }
            }
        }
        int[] component = components(outgoing, incoming);
        int count = 0;
        for (int id : component) {
            count = Math.max(count, id + 1);
        }
        int[] sizes = new int[count];
        boolean[] self = new boolean[count];
        for (Arc arc : arcs) {
            if (arc.output == arc.input) {
                self[component[arc.output]] = true;
            }
        }
        Kind[] rowKinds = new Kind[rows];
        int gainfree = 0;
        int gaining = 0;
        int largest = 0;
        boolean acyclic = true;
        for (int row = 0; row < rows; row++) {
            sizes[component[row]]++;
            largest = Math.max(largest, sizes[component[row]]);
        }
        for (int id = 0; id < count; id++) {
            acyclic &= sizes[id] == 1 && !self[id];
            Kind kind;
            boolean hasJoint = false;
            for (int row = 0; row < rows; row++) {
                hasJoint |= component[row] == id && joint[row];
            }
            if (hasJoint) {
                kind = Kind.JOINT_INTEGER;
            } else if (sizes[id] == 1 && !self[id]) {
                kind = Kind.DAG;
            } else {
                kind = gainfree(component, id, arcs) ? Kind.GAINFREE : Kind.GAINING;
                if (kind == Kind.GAINFREE) {
                    gainfree++;
                } else {
                    gaining++;
                }
            }
            for (int row = 0; row < rows; row++) {
                if (component[row] == id) {
                    rowKinds[row] = kind;
                }
            }
        }
        return new Summary(rowKinds, count, largest, arcs.size(), jointActivities, gainfree, gaining, acyclic);
    }

    /** 精确最长路势函数：第 |V| 次仍增大当且仅当存在增益大于一的环。 */
    private static boolean gainfree(int[] component, int wanted, List<Arc> arcs) {
        int size = 0;
        Rational[] potential = new Rational[component.length];
        for (int row = 0; row < component.length; row++) {
            if (component[row] == wanted) {
                potential[row] = Rational.ONE;
                size++;
            }
        }
        for (int iteration = 0; iteration < size; iteration++) {
            boolean changed = false;
            for (Arc arc : arcs) {
                if (component[arc.output] != wanted) {
                    continue;
                }
                Rational candidate = potential[arc.output].multiply(arc.gain);
                if (candidate.compareTo(potential[arc.input]) > 0) {
                    potential[arc.input] = candidate;
                    changed = true;
                }
            }
            if (!changed) {
                return true;
            }
        }
        return false;
    }

    private static List<int[]> adjacency(int rows) {
        List<int[]> result = new ArrayList<>(rows);
        for (int row = 0; row < rows; row++) {
            result.add(new int[0]);
        }
        return result;
    }

    private static int[] append(int[] values, int value) {
        for (int existing : values) {
            if (existing == value) {
                return values;
            }
        }
        values = Arrays.copyOf(values, values.length + 1);
        values[values.length - 1] = value;
        return values;
    }

    /** 迭代 Kosaraju，避免深配方链的递归栈。 */
    private static int[] components(List<int[]> outgoing, List<int[]> incoming) {
        int rows = outgoing.size();
        int[] order = new int[rows];
        int orderSize = 0;
        boolean[] seen = new boolean[rows];
        for (int start = 0; start < rows; start++) {
            if (seen[start]) {
                continue;
            }
            ArrayDeque<int[]> work = new ArrayDeque<>();
            work.push(new int[] { start, 0 });
            seen[start] = true;
            while (!work.isEmpty()) {
                int[] frame = work.peek();
                int node = frame[0];
                if (frame[1] < outgoing.get(node).length) {
                    int next = outgoing.get(node)[frame[1]++];
                    if (!seen[next]) {
                        seen[next] = true;
                        work.push(new int[] { next, 0 });
                    }
                } else {
                    order[orderSize++] = node;
                    work.pop();
                }
            }
        }
        int[] component = new int[rows];
        Arrays.fill(component, -1);
        int id = 0;
        for (int index = rows - 1; index >= 0; index--) {
            int start = order[index];
            if (component[start] >= 0) {
                continue;
            }
            ArrayDeque<Integer> pending = new ArrayDeque<>();
            pending.push(start);
            component[start] = id;
            while (!pending.isEmpty()) {
                int node = pending.pop();
                for (int next : incoming.get(node)) {
                    if (component[next] < 0) {
                        component[next] = id;
                        pending.push(next);
                    }
                }
            }
            id++;
        }
        return component;
    }

    enum Kind { DAG, GAINFREE, GAINING, JOINT_INTEGER, MIXED }

    static final class Summary {
        final Kind[] rowKinds;
        final int components;
        final int largestComponent;
        final int pureConversions;
        final int jointActivities;
        final int gainfreeComponents;
        final int gainingComponents;
        final boolean acyclic;

        Summary(Kind[] rowKinds, int components, int largestComponent, int pureConversions, int jointActivities,
                int gainfreeComponents, int gainingComponents, boolean acyclic) {
            this.rowKinds = rowKinds;
            this.components = components;
            this.largestComponent = largestComponent;
            this.pureConversions = pureConversions;
            this.jointActivities = jointActivities;
            this.gainfreeComponents = gainfreeComponents;
            this.gainingComponents = gainingComponents;
            this.acyclic = acyclic;
        }

        boolean isDag() {
            return this.acyclic;
        }

        Kind overall() {
            Kind result = this.rowKinds.length == 0 ? Kind.DAG : this.rowKinds[0];
            for (Kind kind : this.rowKinds) {
                if (kind != result) {
                    return Kind.MIXED;
                }
            }
            return result;
        }
    }

    private static final class Arc {
        final int output;
        final int input;
        final Rational gain;

        Arc(int output, int input, Rational gain) {
            this.output = output;
            this.input = input;
            this.gain = gain;
        }
    }
}

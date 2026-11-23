package com.github.aeddddd.ae2enhanced.specialcrafting.im;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.github.aeddddd.ae2enhanced.specialcrafting.StableOrder;

/** 请求局部 gcd 追踪；全量计数，按固定间隔抽样操作数位宽。 */
final class GcdTrace {
    private static final int SAMPLE_STRIDE = 4096;
    private static final ThreadLocal<GcdTrace> CURRENT = new ThreadLocal<>();

    private final Map<String, Long> units = new LinkedHashMap<>();
    private final Map<String, Long> regions = new LinkedHashMap<>();
    private final List<String> samples = new ArrayList<>();
    private String unit = "";
    private IntegerModel model;
    private String region = "";
    private int row = -1;
    private int column = -1;
    private long seen;

    static Scope enter(GcdTrace trace) {
        GcdTrace previous = CURRENT.get();
        if (trace == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(trace);
        }
        return new Scope(previous);
    }

    static void unit(String key) {
        GcdTrace trace = CURRENT.get();
        if (trace != null) {
            trace.unit = key;
            trace.model = null;
            trace.row = -1;
            trace.column = -1;
        }
    }

    static void model(IntegerModel model) {
        GcdTrace trace = CURRENT.get();
        if (trace != null) {
            trace.model = model;
        }
    }

    static void region(String region) {
        GcdTrace trace = CURRENT.get();
        if (trace != null) {
            trace.region = region;
        }
    }

    static void locate(int row, int column) {
        GcdTrace trace = CURRENT.get();
        if (trace != null) {
            trace.row = row;
            trace.column = column;
        }
    }

    static void record(String site, BigInteger left, BigInteger right) {
        GcdTrace trace = CURRENT.get();
        if (trace == null) {
            return;
        }
        trace.units.merge(trace.unit, 1L, Long::sum);
        trace.regions.merge(trace.region + "/" + site, 1L, Long::sum);
        long sequence = ++trace.seen;
        if ((sequence & (SAMPLE_STRIDE - 1)) != 1) {
            return;
        }
        int commonBits = left.gcd(right).bitLength();
        trace.samples.add("unit=" + trace.unit + " region=" + trace.region + " site=" + site
                + " row=" + trace.resource(trace.row) + " column=" + trace.variable(trace.column)
                + " bits=" + left.bitLength() + '/' + right.bitLength() + '/' + commonBits);
    }

    String report() {
        StringBuilder out = new StringBuilder();
        out.append("[GCD-TRACE] calls=").append(this.seen).append(" samples=").append(this.samples.size()).append('\n');
        List<Map.Entry<String, Long>> units = new ArrayList<>(this.units.entrySet());
        units.sort(Comparator.comparingLong((Map.Entry<String, Long> entry) -> entry.getValue()).reversed()
                .thenComparing(Map.Entry::getKey));
        for (Map.Entry<String, Long> entry : units) {
            out.append("[GCD-UNIT] count=").append(entry.getValue()).append(" key=").append(entry.getKey()).append('\n');
        }
        List<Map.Entry<String, Long>> regions = new ArrayList<>(this.regions.entrySet());
        regions.sort(Comparator.comparingLong((Map.Entry<String, Long> entry) -> entry.getValue()).reversed()
                .thenComparing(Map.Entry::getKey));
        for (Map.Entry<String, Long> entry : regions) {
            out.append("[GCD-REGION] count=").append(entry.getValue()).append(" site=").append(entry.getKey()).append('\n');
        }
        for (String sample : this.samples) {
            out.append("[GCD-SAMPLE] ").append(sample).append('\n');
        }
        return out.toString();
    }

    private String resource(int row) {
        if (row < 0) {
            return "-";
        }
        if (this.model == null || row >= this.model.keys.size()) {
            return "aux:" + row;
        }
        return StableOrder.keyOf(this.model.keys.get(row)) + "@" + row;
    }

    private String variable(int column) {
        if (column < 0) {
            return "-";
        }
        if (this.model == null) {
            return "unknown:" + column;
        }
        int structural = this.model.structuralColumns;
        if (column < structural) {
            if (column < this.model.variables.size()) {
                IntegerModel.Variable variable = this.model.variables.get(column);
                appeng.api.networking.crafting.ICraftingPatternDetails pattern = variable.pattern;
                return (pattern.getPrimaryOutput() == null ? "none" : StableOrder.keyOf(pattern.getPrimaryOutput()))
                        + "#" + variable.rank + "@" + column;
            }
            return this.model.kind(column) + "@" + column;
        }
        int resource = column - structural;
        if (resource >= 0 && resource < this.model.keys.size()) {
            return "deficit:" + StableOrder.keyOf(this.model.keys.get(resource)) + "@" + column;
        }
        int surplus = column - this.model.columns.size();
        if (surplus >= 0 && surplus < this.model.keys.size()) {
            return "surplus:" + StableOrder.keyOf(this.model.keys.get(surplus)) + "@" + column;
        }
        return "aux:" + column;
    }

    static final class Scope implements AutoCloseable {
        private final GcdTrace previous;
        private boolean closed;

        private Scope(GcdTrace previous) {
            this.previous = previous;
        }

        @Override
        public void close() {
            if (!this.closed) {
                this.closed = true;
                if (this.previous == null) {
                    CURRENT.remove();
                } else {
                    CURRENT.set(this.previous);
                }
            }
        }
    }
}

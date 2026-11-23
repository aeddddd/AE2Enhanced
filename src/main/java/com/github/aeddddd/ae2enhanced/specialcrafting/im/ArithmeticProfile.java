package com.github.aeddddd.ae2enhanced.specialcrafting.im;

/** 请求局部、线程隔离的算术计数；默认关闭，不保留全局累计值。 */
public final class ArithmeticProfile {
    private static final ThreadLocal<ArithmeticProfile> CURRENT = new ThreadLocal<>();
    private final long[][] values = new long[Kind.values().length][Op.values().length];

    public static Scope enter(ArithmeticProfile profile) {
        ArithmeticProfile previous = CURRENT.get();
        if (profile == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(profile);
        }
        return new Scope(previous);
    }

    public static void record(Kind kind, Op op) {
        ArithmeticProfile profile = CURRENT.get();
        if (profile != null) {
            profile.values[kind.ordinal()][op.ordinal()]++;
        }
    }

    public long get(Kind kind, Op op) {
        return this.values[kind.ordinal()][op.ordinal()];
    }

    public String report() {
        StringBuilder out = new StringBuilder();
        for (Kind kind : Kind.values()) {
            for (Op op : Op.values()) {
                long count = get(kind, op);
                if (count != 0L) {
                    out.append("[ARITH] ").append(kind).append('.').append(op).append('=').append(count).append('\n');
                }
            }
        }
        return out.toString();
    }

    public enum Kind { RATIONAL, BIGINTEGER, LONG, INT, ARRAY }

    public enum Op {
        ADD, SUBTRACT, MULTIPLY, DIVIDE, DIVIDE_REMAINDER, REMAINDER, GCD,
        COMPARE, MIN_MAX, NEGATE, ABS, SIGNUM, IS_INTEGER, FLOOR_CEIL,
        CONVERT, SHIFT, BIT_LENGTH, LOOP, ALLOCATE, COPY, ACCESS, OTHER
    }

    public static final class Scope implements AutoCloseable {
        private final ArithmeticProfile previous;
        private boolean closed;

        private Scope(ArithmeticProfile previous) {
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

package example;

class Good {
    private int used() {
        return 1;
    }

    int call() {
        return used();
    }

    public static void main(String[] args) {
        new Good().call();
    }

    private static int accepting(int... args) { return args.length; }
    private static void target() {}
    static {
        accepting(1, 2);
        Runnable r = Good::target;
    }
}

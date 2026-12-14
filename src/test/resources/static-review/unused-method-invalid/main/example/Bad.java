package example;

class Bad {
    private int unused() {
        return 1;
    }

    public static void main(String[] args) {
    }

    private static void overloaded(int n) {}
    private static void overloaded() {}
    private static void reflectedField() {}
    public static void callback(int n) {}
    private static void callback(int a, int b) {}
    static int reflectedField;
    static {
        overloaded();
        callback(1, 2);
        try {
            Bad.class.getDeclaredField("reflectedField");
        } catch (NoSuchFieldException e) {
            throw new AssertionError(e);
        }
    }
}

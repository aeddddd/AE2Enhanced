package example;

public class BadProd {
    public static int onlyTests() {
        return 1;
    }

    public static void mixed() {}
    public static void mixed(int argument) {}
    static { mixed(); }
}

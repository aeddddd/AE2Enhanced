package example;

public class GoodProd {
    public static int used() {
        return 1;
    }

    public static int call() {
        return used();
    }

    public static void main(String[] args) {
        call();
    }
}

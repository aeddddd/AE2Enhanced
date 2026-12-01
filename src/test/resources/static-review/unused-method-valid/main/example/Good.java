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
}

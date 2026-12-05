package example;

class MutableMonitorValid {
    private static final Object LOCK = new Object();
    private static int count;

    static void first() {
        synchronized (LOCK) {
            count = 1;
        }
    }

    static void second() {
        synchronized (LOCK) {
            count = 2;
        }
    }
}

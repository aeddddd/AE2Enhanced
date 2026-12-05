package example;

class MutableMonitorInvalid {
    private static final Object LOCK = new Object();
    private static int count;

    static synchronized void first() {
        count = 1;
    }

    static void second() {
        synchronized (LOCK) {
            count = 2;
        }
    }
}

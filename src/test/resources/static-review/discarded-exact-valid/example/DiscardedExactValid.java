package example;

class DiscardedExactValid {
    int scale(int count, int multiple) {
        try {
            Math.multiplyExact(count, multiple);
        } catch (ArithmeticException overflow) {
            return 0;
        }
        return count * multiple;
    }
}

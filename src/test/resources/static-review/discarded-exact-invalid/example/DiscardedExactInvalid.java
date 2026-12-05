package example;

class DiscardedExactInvalid {
    int scale(int count, int multiple) {
        Math.multiplyExact(count, multiple);
        return count * multiple;
    }
}

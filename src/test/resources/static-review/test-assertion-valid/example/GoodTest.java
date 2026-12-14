package example;

import org.junit.jupiter.api.Test;

class GoodTest {
    @Test
    void checks() {
        org.junit.jupiter.api.Assertions.assertTrue(2 + 2 == 4);
    }

    @Test void viaHelper() { check(1); }
    void check(int n) { inner(n); }
    void inner(int n) { if (n != 1) throw new AssertionError(); }
}

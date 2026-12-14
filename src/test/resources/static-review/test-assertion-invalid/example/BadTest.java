package example;

import org.junit.jupiter.api.Test;

class BadTest {
    @Test
    void nothing() {
    }

    void helper(int n) {}
    void helper(String text) { org.junit.jupiter.api.Assertions.assertNotNull(text); }
    @Test void wrongOverload() { helper(3); }
    void empty() {}
    void recursive() { recursive(); }
    @Test void viaEmpty() { empty(); }
    @Test void viaLoop() { recursive(); }
    @Test void allocated() { new AssertionError(); }
}

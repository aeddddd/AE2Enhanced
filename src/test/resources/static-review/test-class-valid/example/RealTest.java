package example;

import org.junit.jupiter.api.Test;

class RealTest {
    @Test
    void checks() {
        org.junit.jupiter.api.Assertions.assertTrue(true);
    }
}

class FactoryTest {
    @org.junit.jupiter.api.TestFactory Object factories() { return null; }
}

package com.github.aeddddd.ae2enhanced.specialcrafting;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SaturatedMathTest {

    @Test
    void addSaturatesInsteadOfWrapping() {
        assertEquals(5L, SaturatedMath.add(2L, 3L));
        assertEquals(Long.MAX_VALUE, SaturatedMath.add(Long.MAX_VALUE, 1L));
        assertEquals(Long.MAX_VALUE, SaturatedMath.add(Long.MAX_VALUE, Long.MAX_VALUE));
    }

    @Test
    void addRejectsNegativeInputsInsteadOfReturningFalseOverflow() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> SaturatedMath.add(-1L, 1L));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> SaturatedMath.add(1L, -1L));
    }

    @Test
    void multiplySaturatesInsteadOfWrapping() {
        assertEquals(12L, SaturatedMath.multiply(3L, 4L));
        assertEquals(Long.MAX_VALUE, SaturatedMath.multiply(Long.MAX_VALUE, 2L));
        assertEquals(Long.MAX_VALUE, SaturatedMath.multiply(Long.MAX_VALUE / 2L + 1L, 2L));
    }

    @Test
    void nonPositiveMultiplicandsCollapseToZero() {
        assertEquals(0L, SaturatedMath.multiply(0L, Long.MAX_VALUE));
        assertEquals(0L, SaturatedMath.multiply(-2L, 3L));
        assertEquals(0L, SaturatedMath.multiply(3L, -2L));
    }
}

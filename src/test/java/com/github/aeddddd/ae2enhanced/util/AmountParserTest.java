package com.github.aeddddd.ae2enhanced.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AmountParserTest {

    @Test
    void expandsSuffixesAnywhereInAnExpression() {
        assertEquals("(2*1000)+(3*1000000)", AmountParser.expandSuffixes("2k+3M"));
        assertEquals("-(2*1000)", AmountParser.expandSuffixes("-2k"));
    }

    @Test
    void parseLongEvaluatesSuffixesWithMathPrecedence() {
        assertEquals(6500L, AmountParser.parseLong("2k*3+500", -1L));
        assertEquals(1_500_000L, AmountParser.parseLong("1.5M", -1L));
        assertEquals(3_000_000_000L, AmountParser.parseLong("3b", -1L));
        assertEquals(2_000_000_000L, AmountParser.parseLong("2G", -1L));
    }

    @Test
    void invalidOrNonFiniteExpressionsReturnFallback() {
        assertEquals(-7L, AmountParser.parseLong(null, -7L));
        assertEquals(-7L, AmountParser.parseLong("not-a-number", -7L));
        assertEquals(-7L, AmountParser.parseLong("1/0", -7L));
        assertTrue(Double.isNaN(AmountParser.parse(null)));
        assertFalse(Double.isNaN(AmountParser.parse("4k")));
    }
}

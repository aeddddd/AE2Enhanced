package com.github.aeddddd.ae2enhanced.storage;

import org.junit.jupiter.api.Test;

import java.math.BigInteger;

import static org.assertj.core.api.Assertions.assertThat;

class QuantityFormatterTest {

    @Test
    void parsesIntegerAndExistingSuffixesWithoutDouble() {
        assertThat(QuantityFormatter.parseExact("1500")).isEqualTo(HugeCount.of(1500L));
        assertThat(QuantityFormatter.parseExact("1.5k")).isEqualTo(HugeCount.of(1500L));
        assertThat(QuantityFormatter.parseExact("2M")).isEqualTo(HugeCount.of(2_000_000L));
        assertThat(QuantityFormatter.parseExact("3b")).isEqualTo(HugeCount.of(3_000_000_000L));
        assertThat(QuantityFormatter.parseExact("4G")).isEqualTo(HugeCount.of(4_000_000_000L));
        assertThat(QuantityFormatter.parseExact("1.5T")).isEqualTo(HugeCount.of(1_500_000_000_000L));
        assertThat(QuantityFormatter.parseExact("2P")).isEqualTo(HugeCount.of(2_000_000_000_000_000L));
        assertThat(QuantityFormatter.parseExact("3E")).isEqualTo(HugeCount.of(3_000_000_000_000_000_000L));
        assertThat(QuantityFormatter.parseExact("1.0001k")).isNull();
        assertThat(QuantityFormatter.parseExact("1.5")).isNull();
        assertThat(QuantityFormatter.parseExact("-1k")).isNull();
        assertThat(QuantityFormatter.parseExact("NaN")).isNull();
    }

    @Test
    void exactTextRoundTripsLongBoundariesAndHugeValues() {
        String[] values = {
                "9007199254740991", "9007199254740992", "9007199254740993",
                "9223372036854775806", "9223372036854775807", "9223372036854775808",
                "123456789012345678901234567890123456789"
        };
        for (String value : values) {
            HugeCount parsed = QuantityFormatter.parseExact(value);
            assertThat(parsed).isNotNull();
            assertThat(QuantityFormatter.format(parsed)).isEqualTo(value);
            assertThat(QuantityFormatter.format(parsed, false)).isEqualTo(value);
        }
    }

    @Test
    void infinityOnlyComesFromCreativeSourceMarker() {
        HugeCount finiteHuge = HugeCount.of(new BigInteger("123456789012345678901234567890"));
        assertThat(QuantityFormatter.format(finiteHuge, true)).isEqualTo("∞");
        assertThat(QuantityFormatter.format(finiteHuge, false))
                .isEqualTo("123456789012345678901234567890");
        assertThat(QuantityFormatter.format(HugeCount.of(Long.MAX_VALUE), false))
                .isEqualTo("9223372036854775807");
    }

    @Test
    void compactFormattingUsesIntegerArithmetic() {
        assertThat(QuantityFormatter.compact(HugeCount.of(999L))).isEqualTo("999");
        assertThat(QuantityFormatter.compact(HugeCount.of(1500L))).isEqualTo("1.5K");
        assertThat(QuantityFormatter.compact(HugeCount.of(2_000_000L))).isEqualTo("2M");
        assertThat(QuantityFormatter.compact(QuantityFormatter.parseExact("9007199254740993")))
                .isEqualTo("9P");
        assertThat(QuantityFormatter.compact(QuantityFormatter.parseExact("9223372036854775808")))
                .isEqualTo("9.2E");
        assertThat(QuantityFormatter.compact(QuantityFormatter.parseExact("1000000000000000000000")))
                .isEqualTo("1Z");
        assertThat(QuantityFormatter.compact(QuantityFormatter.parseExact("2500000000000000000000000000000")))
                .isEqualTo("2.5Q");
        assertThat(QuantityFormatter.parseExact("1Z")).isEqualTo(
                HugeCount.of(new BigInteger("1000000000000000000000")));
        assertThat(QuantityFormatter.parseExact("2.5Q")).isEqualTo(
                HugeCount.of(new BigInteger("2500000000000000000000000000000")));
    }

    @Test
    void compactKeepsTheExponentVisibleBeyondTheLastSuffix() {
        BigInteger threshold = BigInteger.TEN.pow(33);
        assertThat(QuantityFormatter.compact(HugeCount.of(threshold.subtract(BigInteger.ONE)))).isEqualTo("999Q");
        assertThat(QuantityFormatter.compact(HugeCount.of(threshold))).isEqualTo("1E33");
        assertThat(QuantityFormatter.compact(HugeCount.of(BigInteger.TEN.pow(100)))).isEqualTo("1E100");
        HugeCount pending = HugeCount.of(BigInteger.valueOf(50898).multiply(BigInteger.TEN.pow(108)));
        assertThat(QuantityFormatter.compact(pending)).isEqualTo("5.08E112");
        assertThat(QuantityFormatter.format(pending)).isEqualTo(pending.toBigInteger().toString());
        assertThat(QuantityFormatter.compact(HugeCount.of(BigInteger.TEN.pow(616).subtract(BigInteger.ONE))))
                .isEqualTo("9.99E615");
    }

    @Test
    void aggregateViewKeepsFullLongRange() {
        assertThat(HugeCount.of(Long.MAX_VALUE).toLongViewCapped()).isEqualTo(Long.MAX_VALUE);
        assertThat(HugeCount.of(Long.MAX_VALUE - 5).toLongViewCapped()).isEqualTo(Long.MAX_VALUE - 5);
        assertThat(HugeCount.of(Long.MAX_VALUE).add(1L).toLongViewCapped()).isEqualTo(Long.MAX_VALUE);
    }
}

package com.github.aeddddd.ae2enhanced.storage;

import javax.annotation.Nullable;
import java.math.BigInteger;

/** 精确数量文本与后缀解析；不经过 double，也不把有限大数当成无限。 */
public final class QuantityFormatter {
    public static final String INFINITY = "∞";
    private static final int MAX_TEXT_LENGTH = 256;
    private static final BigInteger THOUSAND = BigInteger.valueOf(1000L);
    private static final String[] SUFFIXES = {"K", "M", "G", "T", "P", "E", "Z", "Y", "R", "Q"};
    private static final BigInteger SCIENTIFIC_THRESHOLD = THOUSAND.pow(SUFFIXES.length + 1);

    private QuantityFormatter() {
    }
    public static String format(HugeCount value) {
        return value == null ? "0" : value.toString();
    }

    public static String format(HugeCount value, boolean creativeSource) {
        return creativeSource ? INFINITY : format(value);
    }

    public static String compact(HugeCount value) {
        if (value == null) return "0";
        BigInteger number = value.toBigInteger();
        if (number.compareTo(THOUSAND) < 0) return number.toString();
        // 1000Q 起保留前三位有效数字，延续后缀缩写向下截取的语义。
        if (number.compareTo(SCIENTIFIC_THRESHOLD) >= 0) {
            String digits = number.toString();
            int end = 3;
            while (end > 1 && digits.charAt(end - 1) == '0') end--;
            String fraction = end == 1 ? "" : "." + digits.substring(1, end);
            return digits.charAt(0) + fraction + "E" + (digits.length() - 1);
        }
        int suffix = -1;
        BigInteger divisor = BigInteger.ONE;
        while (suffix + 1 < SUFFIXES.length) {
            BigInteger next = divisor.multiply(THOUSAND);
            if (number.compareTo(next) < 0) break;
            divisor = next;
            suffix++;
        }
        BigInteger whole = number.divide(divisor);
        BigInteger remainder = number.remainder(divisor);
        if (whole.compareTo(BigInteger.valueOf(100L)) >= 0 || remainder.signum() == 0) {
            return whole + SUFFIXES[suffix];
        }
        BigInteger tenth = remainder.multiply(BigInteger.TEN).divide(divisor);
        return tenth.signum() == 0 ? whole + SUFFIXES[suffix]
                : whole + "." + tenth + SUFFIXES[suffix];
    }

    private static int exponentOf(char suffix) {
        switch (suffix) {
            case 'k': return 3;
            case 'm': return 6;
            case 'b':
            case 'g': return 9;
            case 't': return 12;
            case 'p': return 15;
            case 'e': return 18;
            case 'z': return 21;
            case 'y': return 24;
            case 'r': return 27;
            case 'q': return 30;
            default: return -1;
        }
    }


    @Nullable
    public static HugeCount parseExact(@Nullable String text) {
        if (text == null) return null;
        String value = text.trim();
        if (value.isEmpty() || value.length() > MAX_TEXT_LENGTH) return null;
        char suffix = Character.toLowerCase(value.charAt(value.length() - 1));
        int exponent = exponentOf(suffix);
        if (exponent >= 0) {
            value = value.substring(0, value.length() - 1);
        } else {
            exponent = 0;
        }
        if (value.isEmpty()) return null;

        int dot = value.indexOf('.');
        if (dot >= 0) {
            if (dot != value.lastIndexOf('.') || dot == 0 || dot == value.length() - 1) return null;
        }
        String digits = value.replace(".", "");
        if (!digits.chars().allMatch(Character::isDigit)) return null;

        try {
            BigInteger numerator = new BigInteger(digits);
            int fractionDigits = dot >= 0 ? value.length() - dot - 1 : 0;
            BigInteger divisor = BigInteger.TEN.pow(fractionDigits);
            BigInteger multiplier = BigInteger.TEN.pow(exponent);
            if (multiplier.remainder(divisor).signum() != 0) return null;
            return HugeCount.of(numerator.multiply(multiplier.divide(divisor)));
        } catch (NumberFormatException | ArithmeticException exception) {
            return null;
        }
    }
}

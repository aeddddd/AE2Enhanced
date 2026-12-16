package com.github.aeddddd.ae2enhanced.util;

import appeng.client.gui.MathExpressionParser;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.QuantityFormatter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 数量输入解析器：在 AE2 MathExpressionParser 基础上支持数量级后缀。
 * 支持 k/K(千)、m/M(百万)、b/B 或 g/G(十亿)，可出现在表达式任意位置（如 2k*3+500）。
 */
public final class AmountParser {

    private static final Pattern SUFFIX_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)?)([kKmMbBgG])");

    private AmountParser() {
    }

    /** 合成四则表达式沿用 UEL 的除法与最终舍入规则，整数不经过 double。 */
    public static HugeCount parseCraft(String text) {
        if (text == null || text.length() > 256) return HugeCount.ZERO;
        HugeCount literal = QuantityFormatter.parseExact(text);
        if (literal != null) return literal;
        try {
            Expression expression = new Expression(text);
            BigDecimal result = expression.sum();
            expression.peek();
            if (expression.pos != text.length() || result.signum() <= 0 || result.precision() - result.scale() > 256) {
                return HugeCount.ZERO;
            }
            return HugeCount.of(result.setScale(0, RoundingMode.HALF_UP).toBigIntegerExact());
        } catch (ArithmeticException | NumberFormatException invalid) {
            return HugeCount.ZERO;
        }
    }

    private static final class Expression {
        private final String text;
        private int pos;

        Expression(String text) {
            this.text = text;
        }

        char peek() {
            while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) pos++;
            return pos == text.length() ? 0 : text.charAt(pos);
        }

        BigDecimal sum() {
            BigDecimal value = product();
            while (peek() == '+' || peek() == '-') {
                char op = text.charAt(pos++);
                value = op == '+' ? value.add(product()) : value.subtract(product());
            }
            return value;
        }

        BigDecimal product() {
            BigDecimal value = factor();
            while (peek() == '*' || peek() == '/') {
                char op = text.charAt(pos++);
                value = op == '*' ? value.multiply(factor()) : value.divide(factor(), 16, RoundingMode.HALF_UP);
            }
            return value;
        }

        BigDecimal factor() {
            char first = peek();
            if (first == '-' || first == '+') {
                pos++;
                return first == '-' ? factor().negate() : factor();
            }
            if (first == '(') {
                pos++;
                BigDecimal value = sum();
                if (peek() != ')') throw new NumberFormatException();
                pos++;
                return value;
            }
            int start = pos;
            while (pos < text.length() && (Character.isDigit(text.charAt(pos)) || text.charAt(pos) == '.')) pos++;
            BigDecimal value = new BigDecimal(text.substring(start, pos));
            // 1E 是数量后缀，1E3、1e-3 则沿用科学计数法。先限制指数再扩展数值。
            if (pos + 1 < text.length() && Character.toLowerCase(text.charAt(pos)) == 'e') {
                int exponent = pos + 1;
                int digits = exponent;
                if (text.charAt(digits) == '+' || text.charAt(digits) == '-') digits++;
                if (digits < text.length() && Character.isDigit(text.charAt(digits))) {
                    pos = digits;
                    while (pos < text.length() && Character.isDigit(text.charAt(pos))) pos++;
                    int power = Integer.parseInt(text.substring(exponent, pos));
                    if (power < -256 || power > 256) throw new NumberFormatException();
                    return value.scaleByPowerOfTen(power);
                }
            }
            if (pos < text.length() && Character.isLetter(text.charAt(pos))) {
                HugeCount scale = QuantityFormatter.parseExact("1" + text.charAt(pos++));
                if (scale == null) throw new NumberFormatException();
                value = value.multiply(new BigDecimal(scale.toBigInteger()));
            }
            return value;
        }
    }

    /**
     * 先将后缀展开为乘法表达式，再委托给 MathExpressionParser 计算。
     */
    public static double parse(String expression) {
        if (expression == null) {
            return Double.NaN;
        }
        return MathExpressionParser.parse(expandSuffixes(expression));
    }

    /**
     * 解析并四舍五入为 long；无法解析或非有限值时返回 fallback.
     */
    public static long parseLong(String expression, long fallback) {
        double result = parse(expression);
        if (Double.isNaN(result) || Double.isInfinite(result)) {
            return fallback;
        }
        return (long) MathExpressionParser.round(result, 0);
    }

    static String expandSuffixes(String expression) {
        Matcher matcher = SUFFIX_PATTERN.matcher(expression);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            String replacement = "(" + matcher.group(1) + "*" + multiplierFor(matcher.group(2).charAt(0)) + ")";
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static long multiplierFor(char suffix) {
        switch (Character.toLowerCase(suffix)) {
            case 'k':
                return 1_000L;
            case 'm':
                return 1_000_000L;
            case 'b':
            case 'g':
                return 1_000_000_000L;
            default:
                return 1L;
        }
    }
}

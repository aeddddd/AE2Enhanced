package ae2e.staticreview;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 最小 JSON 解析器（只依赖 JDK）。返回 LinkedHashMap / ArrayList / String / Long / Double / Boolean / null，
 * 与旧实现使用的 JsonSlurper 在模型/blockstate/配方/mixin 配置上的结果类型一致。
 */
public final class Json {

    private final String text;
    private int index;

    private Json(String text) {
        this.text = text;
    }

    public static Object parse(String text) {
        String value = text;
        if (!value.isEmpty() && value.charAt(0) == '\uFEFF') {
            value = value.substring(1);
        }
        Json parser = new Json(value);
        Object result = parser.readValue();
        parser.skipWhitespace();
        if (parser.index != value.length()) {
            throw parser.error("多余内容");
        }
        return result;
    }

    private Object readValue() {
        skipWhitespace();
        if (index >= text.length()) {
            throw error("意外结束");
        }
        char current = text.charAt(index);
        switch (current) {
            case '{':
                return readObject();
            case '[':
                return readArray();
            case '"':
                return readString();
            case 't':
                expect("true");
                return Boolean.TRUE;
            case 'f':
                expect("false");
                return Boolean.FALSE;
            case 'n':
                expect("null");
                return null;
            default:
                return readNumber();
        }
    }

    private Map<String, Object> readObject() {
        Map<String, Object> result = new LinkedHashMap<>();
        index++;
        skipWhitespace();
        if (peek() == '}') {
            index++;
            return result;
        }
        while (true) {
            skipWhitespace();
            if (peek() != '"') {
                throw error("对象键必须是字符串");
            }
            String key = readString();
            skipWhitespace();
            if (peek() != ':') {
                throw error("缺少 ':'");
            }
            index++;
            result.put(key, readValue());
            skipWhitespace();
            char next = peek();
            if (next == ',') {
                index++;
                continue;
            }
            if (next == '}') {
                index++;
                return result;
            }
            throw error("对象缺少 ',' 或 '}'");
        }
    }

    private List<Object> readArray() {
        List<Object> result = new ArrayList<>();
        index++;
        skipWhitespace();
        if (peek() == ']') {
            index++;
            return result;
        }
        while (true) {
            result.add(readValue());
            skipWhitespace();
            char next = peek();
            if (next == ',') {
                index++;
                continue;
            }
            if (next == ']') {
                index++;
                return result;
            }
            throw error("数组缺少 ',' 或 ']'");
        }
    }

    private String readString() {
        index++;
        StringBuilder builder = new StringBuilder();
        while (index < text.length()) {
            char current = text.charAt(index++);
            if (current == '"') {
                return builder.toString();
            }
            if (current == '\\') {
                if (index >= text.length()) {
                    throw error("转义未结束");
                }
                char escaped = text.charAt(index++);
                switch (escaped) {
                    case '"':
                    case '\\':
                    case '/':
                        builder.append(escaped);
                        break;
                    case 'b':
                        builder.append('\b');
                        break;
                    case 'f':
                        builder.append('\f');
                        break;
                    case 'n':
                        builder.append('\n');
                        break;
                    case 'r':
                        builder.append('\r');
                        break;
                    case 't':
                        builder.append('\t');
                        break;
                    case 'u':
                        if (index + 4 > text.length()) {
                            throw error("非法 unicode 转义");
                        }
                        builder.append((char) Integer.parseInt(text.substring(index, index + 4), 16));
                        index += 4;
                        break;
                    default:
                        throw error("非法转义 \\" + escaped);
                }
            } else {
                builder.append(current);
            }
        }
        throw error("字符串未结束");
    }

    private Object readNumber() {
        int start = index;
        if (peek() == '-') {
            index++;
        }
        while (index < text.length() && Character.isDigit(text.charAt(index))) {
            index++;
        }
        boolean decimal = false;
        if (index < text.length() && text.charAt(index) == '.') {
            decimal = true;
            index++;
            while (index < text.length() && Character.isDigit(text.charAt(index))) {
                index++;
            }
        }
        if (index < text.length() && (text.charAt(index) == 'e' || text.charAt(index) == 'E')) {
            decimal = true;
            index++;
            if (index < text.length() && (text.charAt(index) == '+' || text.charAt(index) == '-')) {
                index++;
            }
            while (index < text.length() && Character.isDigit(text.charAt(index))) {
                index++;
            }
        }
        String token = text.substring(start, index);
        if (token.isEmpty() || token.equals("-")) {
            throw error("非法数字");
        }
        if (decimal) {
            return Double.parseDouble(token);
        }
        return Long.parseLong(token);
    }

    private void expect(String token) {
        if (!text.startsWith(token, index)) {
            throw error("期望 " + token);
        }
        index += token.length();
    }

    private char peek() {
        if (index >= text.length()) {
            throw error("意外结束");
        }
        return text.charAt(index);
    }

    private void skipWhitespace() {
        while (index < text.length()) {
            char current = text.charAt(index);
            if (current == ' ' || current == '\t' || current == '\n' || current == '\r') {
                index++;
            } else {
                return;
            }
        }
    }

    private IllegalArgumentException error(String message) {
        return new IllegalArgumentException(message + " (offset " + index + ")");
    }
}

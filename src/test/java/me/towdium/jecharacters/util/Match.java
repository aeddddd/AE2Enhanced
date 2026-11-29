package me.towdium.jecharacters.util;

/**
 * 测试用 JECh API 替身：只记录是否被调用并返回预设结果。
 * 真实拼音匹配由 JECh 提供，本替身不实现任何拼音算法。
 */
public final class Match {

    public static boolean result;
    public static int calls;

    private Match() {
    }

    public static boolean contains(CharSequence text, CharSequence filter, boolean ignoreCase) {
        calls++;
        return result;
    }

    public static void reset() {
        result = false;
        calls = 0;
    }
}

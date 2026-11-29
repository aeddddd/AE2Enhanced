package com.github.aeddddd.ae2enhanced.util;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.config.AE2EnhancedConfig;

import java.lang.reflect.Method;
import java.util.Locale;

/**
 * 名称搜索的拼音支持。
 *
 * <p>匹配顺序：先做大小写不敏感的原文子串（中文/英文都走这一条），再委托 JECh 的
 * {@code me.towdium.jecharacters.util.Match}。JECh 与 JEI 搜索使用同一套 PinIn 匹配与配置，
 * 因此这里不再维护汉字表或自建全拼/首字母算法。{@code integrations.pinyinSearch = false}
 * 时只保留原文子串语义。JECh 未安装（含服务端环境）时拼音查询自然不命中。</p>
 */
public final class PinyinSearch {

    private static volatile boolean matchChecked;
    private static volatile Method matchContains;

    private PinyinSearch() {
    }

    public static boolean contains(String haystack, String needle) {
        if (needle == null || needle.isEmpty()) {
            return true;
        }
        if (haystack == null || haystack.isEmpty()) {
            return false;
        }
        if (haystack.toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT))) {
            return true;
        }
        return enabled() && jeChContains(haystack, needle);
    }

    /** 搜索联动开关（Forge config 的 integrations.pinyinSearch）。 */
    public static boolean enabled() {
        try {
            return AE2EnhancedConfig.server == null || AE2EnhancedConfig.server.terminal == null
                    || AE2EnhancedConfig.server.terminal.pinyinSearch;
        } catch (RuntimeException exception) {
            return true;
        }
    }

    /**
     * JECh 的 {@code Match.contains(CharSequence, CharSequence, boolean)}。
     * 类不存在（未安装）或调用失败时返回 false，后续调用直接跳过，不再反复反射。
     */
    private static boolean jeChContains(String haystack, String needle) {
        if (!matchChecked) {
            synchronized (PinyinSearch.class) {
                if (!matchChecked) {
                    try {
                        Class<?> match = Class.forName("me.towdium.jecharacters.util.Match");
                        matchContains = match.getMethod("contains",
                                CharSequence.class, CharSequence.class, boolean.class);
                    } catch (Throwable throwable) {
                        matchContains = null;
                        AE2Enhanced.LOGGER.debug("[AE2E] JECh pinyin API not available", throwable);
                    }
                    matchChecked = true;
                }
            }
        }
        Method method = matchContains;
        if (method == null) {
            return false;
        }
        try {
            Object result = method.invoke(null, haystack, needle, true);
            return result instanceof Boolean && (Boolean) result;
        } catch (Throwable throwable) {
            AE2Enhanced.LOGGER.debug("[AE2E] JECh pinyin match failed", throwable);
            return false;
        }
    }
}

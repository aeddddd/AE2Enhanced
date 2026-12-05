/*
 * Ported from MEST (ME Spliced Terminal)
 * https://github.com/lhy512103/MEST
 * Copyright (c) 2026 lhy512103
 * Licensed under the MIT License. See licenses/MEST-LICENSE.txt.
 */
package com.github.aeddddd.ae2enhanced.dock.model;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** Utilities for stable layout identifiers and shared Java 8 collection/string helpers. */
public final class NodeIds {
    private static final Pattern VALID_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}");

    private NodeIds() {
    }

    public static String random() {
        return UUID.randomUUID().toString();
    }

    public static String deterministic(String namespace, String source) {
        requireValid(namespace, "namespace");
        if (source == null || isBlank(source)) {
            throw new IllegalArgumentException("source must not be blank");
        }
        return namespace + ":" + UUID.nameUUIDFromBytes(source.getBytes(StandardCharsets.UTF_8));
    }

    public static String requireValid(String id, String label) {
        if (id == null || !VALID_ID.matcher(id).matches()) {
            throw new IllegalArgumentException(label + " must match " + VALID_ID.pattern());
        }
        return id;
    }

    /** Java 8 等价实现：{@code List.copyOf}，返回拒绝 null 元素的不可变副本。 */
    public static <T> List<T> copyOfList(List<T> source) {
        List<T> copy = new ArrayList<T>(source.size());
        for (T element : source) {
            // JDK 的 List.copyOf 对 null 元素抛出无消息的 NullPointerException
            copy.add(Objects.requireNonNull(element));
        }
        return Collections.unmodifiableList(copy);
    }

    /** Java 8 等价实现：{@code Map.copyOf}，保持插入顺序并拒绝 null 键与 null 值。 */
    public static <K, V> Map<K, V> copyOfMap(Map<K, V> source) {
        Map<K, V> copy = new LinkedHashMap<K, V>(Math.max(1, source.size()));
        for (Map.Entry<K, V> entry : source.entrySet()) {
            // JDK 的 Map.copyOf 对 null 键/值抛出无消息的 NullPointerException
            K key = Objects.requireNonNull(entry.getKey());
            V value = Objects.requireNonNull(entry.getValue());
            copy.put(key, value);
        }
        return Collections.unmodifiableMap(copy);
    }

    /** Java 8 等价实现：{@code String.isBlank()} 按 Unicode 码点判定空白。 */
    public static boolean isBlank(String value) {
        for (int i = 0; i < value.length(); ) {
            int codePoint = value.codePointAt(i);
            if (!Character.isWhitespace(codePoint)) {
                return false;
            }
            i += Character.charCount(codePoint);
        }
        return true;
    }
}

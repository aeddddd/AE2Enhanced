package com.github.aeddddd.ae2enhanced.dock.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class NodeIdsTest {

    @Test
    void copyOfListPreservesOrderAndRejectsNullElements() {
        List<String> copy = NodeIds.copyOfList(Arrays.asList("b", "a"));

        assertEquals(Arrays.asList("b", "a"), copy);
        assertThrows(UnsupportedOperationException.class, () -> copy.add("c"));
        assertThrows(NullPointerException.class, () -> NodeIds.copyOfList(Arrays.asList("a", null)));
    }

    @Test
    void copyOfMapPreservesInsertionOrderAndRejectsNullKeysOrValues() {
        Map<String, Integer> source = new LinkedHashMap<String, Integer>();
        source.put("b", 2);
        source.put("a", 1);

        Map<String, Integer> copy = NodeIds.copyOfMap(source);
        Iterator<String> keys = copy.keySet().iterator();
        assertEquals("b", keys.next());
        assertEquals("a", keys.next());
        assertThrows(UnsupportedOperationException.class, () -> copy.put("c", 3));

        Map<String, Integer> withNullKey = new LinkedHashMap<String, Integer>();
        withNullKey.put(null, 1);
        assertThrows(NullPointerException.class, () -> NodeIds.copyOfMap(withNullKey));

        Map<String, Integer> withNullValue = new LinkedHashMap<String, Integer>();
        withNullValue.put("a", null);
        assertThrows(NullPointerException.class, () -> NodeIds.copyOfMap(withNullValue));
    }

    @Test
    void isBlankTreatsUnicodeWhitespaceAsBlank() {
        assertTrue(NodeIds.isBlank(""));
        assertTrue(NodeIds.isBlank(" \t\n\u3000"));
        assertFalse(NodeIds.isBlank(" a "));
    }
}

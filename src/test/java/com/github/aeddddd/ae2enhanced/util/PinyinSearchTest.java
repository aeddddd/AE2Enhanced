package com.github.aeddddd.ae2enhanced.util;

import me.towdium.jecharacters.util.Match;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PinyinSearchTest {

    @BeforeEach
    void resetJeCh() {
        Match.reset();
    }

    @Test
    void matchesChineseAndEnglishSubstrings() {
        assertTrue(PinyinSearch.contains("水桶", "水"));
        assertTrue(PinyinSearch.contains("水桶", "水桶"));
        assertTrue(PinyinSearch.contains("Iron Ingot", "iro"));
        assertTrue(PinyinSearch.contains("Iron Ingot", "INGOT"));
        assertEquals(0, Match.calls);
        assertFalse(PinyinSearch.contains("Iron Ingot", "shui"));
        assertEquals(1, Match.calls);
    }

    @Test
    void delegatesPinyinQueriesToJeCh() {
        Match.result = true;
        assertTrue(PinyinSearch.contains("水桶", "shui"));
        assertTrue(Match.calls > 0);
    }

    @Test
    void keepsJeChNegativeResult() {
        Match.result = false;
        assertFalse(PinyinSearch.contains("水桶", "shui"));
        assertTrue(Match.calls > 0);
    }
}

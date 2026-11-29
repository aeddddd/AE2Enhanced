package com.github.aeddddd.ae2enhanced.client.gui.panel;

import me.towdium.jecharacters.util.Match;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 接口终端搜索必须复用项目既有拼音能力，而不是只做 ascii 子串。 */
class InterfaceSearchTextTest {

    @BeforeEach
    void resetJeCh() {
        Match.reset();
    }

    @AfterEach
    void clearJeCh() {
        Match.reset();
    }

    @Test
    void chineseNamesMatchFullPinyinAndInitials() {
        Match.result = true;
        assertTrue(InterfaceTerminalPanel.matchesSearchText("铁锭", "tieding"));
        assertTrue(InterfaceTerminalPanel.matchesSearchText("铁锭", "td"));
        assertTrue(InterfaceTerminalPanel.matchesSearchText("合成样板", "hecheng"));
    }

    @Test
    void englishNamesAndNegativeSearchStillUseLiteralMatching() {
        assertTrue(InterfaceTerminalPanel.matchesSearchText("ME Interface", "interface"));
        assertFalse(InterfaceTerminalPanel.matchesSearchText("ME Interface", "tieding"));
    }
}

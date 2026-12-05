
package demo;

class SplicedTermWidgetLayer {
    void layoutWorkspaceCraft(Panel panel, Tab tab, boolean selected) {
        // tab.x = panel.x + 8 + PatternEncodingPanel.MODE_TAB_X;
        // tab.y = panel.y + 15 + PatternEncodingPanel.MODE_TAB_Y;
        tab.x = panel.x + panel.width - 24;
        tab.y = panel.y - 16;
    }
}

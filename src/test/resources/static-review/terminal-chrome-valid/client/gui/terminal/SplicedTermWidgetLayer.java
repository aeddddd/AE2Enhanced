
package demo;

class SplicedTermWidgetLayer {
    void layoutWorkspaceCraft(Panel panel, Tab tab, boolean selected) {
        // old layout: tab.y = panel.y - 16; tab.x = panel.x + panel.width - 24;
        tab.x = panel.x + 8 + PatternEncodingPanel.MODE_TAB_X;
        tab.y = panel.y + 15 + PatternEncodingPanel.MODE_TAB_Y;
    }
}

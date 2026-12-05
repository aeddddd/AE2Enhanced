
package demo;

class GuiSplicedTerm {
    // TerminalTooltipBridge.onRenderHoveredToolTip is intentionally not called here
    void draw(int mx, int my) {
        if (settingsOpen && settingsRect().contains(mx, my)) {
            open = true;
        }
    }
}

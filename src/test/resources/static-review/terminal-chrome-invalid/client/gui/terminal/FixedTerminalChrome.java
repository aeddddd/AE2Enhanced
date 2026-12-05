
package demo;

class FixedTerminalChrome {
    void paint(Object texture, int sourceY, int height, Object root, int footerTop, int zLevel) {
        // stripFixed(texture, sourceY, height, root.x(), footerTop, 195, zLevel)
        stripFixed(texture, sourceY, height, 0, footerTop, width(), zLevel);
    }

    void drawFooterExtension() {
    }

    int width() {
        return 0;
    }

    private static void stripFixed(Object texture, int sourceY, int height, int x, int y, int w, int z) {
    }
}

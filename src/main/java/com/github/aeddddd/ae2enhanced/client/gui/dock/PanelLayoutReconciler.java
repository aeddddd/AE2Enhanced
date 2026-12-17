package com.github.aeddddd.ae2enhanced.client.gui.dock;

import java.util.List;

import com.github.aeddddd.ae2enhanced.dock.model.LayoutProjection;

final class PanelLayoutReconciler {
    private LayoutProjection committed;

    void reconcile(LayoutProjection projection, List<ModulePanel> panels) {
        if (projection == null || projection == committed) {
            return;
        }
        for (ModulePanel panel : panels) {
            panel.layoutSlots();
        }
        committed = projection;
    }
}

/*
 * Ported from MEST (ME Spliced Terminal)
 * https://github.com/lhy512103/MEST
 * Copyright (c) 2026 lhy512103
 * Licensed under the MIT License. See licenses/MEST-LICENSE.txt.
 */
package com.github.aeddddd.ae2enhanced.dock.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

class DockWorkspaceEditorTest {
    private static DockWorkspace joinedWorkspace() {
        SplitNode pair = new SplitNode("split-ab", DockAxis.HORIZONTAL, 0.5,
                new LeafNode("leaf-a", "a", true), new LeafNode("leaf-b", "b", true));
        return new DockWorkspace(Arrays.asList(
                new FloatingRoot("root-a", new DockRect(10, 20, 294, 80), pair)));
    }

    @Test
    void hidingLeafPreservesStructureButChangesEffectiveVisibility() {
        ModuleCatalog catalog = ModelTestFixtures.catalog("a", "b");
        DockWorkspaceEditor editor = new DockWorkspaceEditor(catalog);
        DockWorkspace joined = joinedWorkspace();

        DockWorkspace hidden = editor.setLeafVisible(
                joined, "leaf-a", false, joined.roots().get(0).bounds(), null, null);
        SplitNode split = assertInstanceOf(SplitNode.class, hidden.roots().get(0).content());
        assertEquals("split-ab", split.nodeId(), "visibility must not rewrite the tree");
        assertTrue(((LeafNode) split.first()).visible(), "tree visibility is normalized structural data");
        assertFalse(hidden.policyFor("a").visible());

        LayoutProjection projection = new LayoutEngine(
                catalog,
                new LayoutStyle(DockInsets.NONE, 4)).project(hidden);
        assertFalse(projection.isEffectivelyVisible("leaf-a"));
        assertEquals(
                hidden.roots().get(0).bounds(),
                projection.visibleLeaf("leaf-b").get().bounds());
    }

    @Test
    void hidingASplicedLeafShrinksTheHostAndShowingRestoresStandaloneSize() {
        ModuleCatalog catalog = ModelTestFixtures.catalog("a", "b");
        DockWorkspaceEditor editor = new DockWorkspaceEditor(catalog);
        DockWorkspace joined = joinedWorkspace();

        DockWorkspace hidden = editor.setLeafVisible(
                joined, "leaf-b", false, new DockRect(214, 20, 90, 80), null, null);
        assertEquals(1, hidden.roots().size());
        assertEquals(new DockRect(10, 20, 204, 80), hidden.roots().get(0).bounds());
        assertEquals(new DockSize(90, 80), hidden.restoreSizes().get("leaf-b"));
        assertFalse(hidden.policyFor("b").visible());

        DockWorkspace shown = editor.setLeafVisible(
                hidden, "leaf-b", true, null, "root-b2", new DockRect(214, 20, 80, 80));
        assertEquals(2, shown.roots().size());
        assertEquals(new DockRect(10, 20, 204, 80), shown.roots().get(0).bounds());
        assertEquals(new DockRect(214, 20, 90, 80), shown.roots().get(shown.roots().size() - 1).bounds());
        assertTrue(shown.policyFor("b").visible());
        assertEquals("leaf-b", shown.roots().get(shown.roots().size() - 1).content().nodeId());
    }

    @Test
    void invalidEditsDoNotChangeTheOriginalWorkspace() {
        DockWorkspaceEditor editor = new DockWorkspaceEditor(ModelTestFixtures.catalog("a", "b"));
        DockWorkspace original = joinedWorkspace();
        assertThrows(IllegalArgumentException.class, () -> editor.setLeafVisible(original, "split-ab", false));
        assertThrows(IllegalArgumentException.class, () -> editor.setRootBounds(original, "missing",
                new DockRect(0, 0, 100, 80)));
        assertTrue(original.policyFor("a").visible());
        assertTrue(original.policyFor("b").visible());
    }
}

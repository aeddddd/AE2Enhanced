/*
 * Ported from MEST (ME Spliced Terminal)
 * https://github.com/lhy512103/MEST
 * Copyright (c) 2026 lhy512103
 * Licensed under the MIT License. See licenses/MEST-LICENSE.txt.
 */
package com.github.aeddddd.ae2enhanced.dock.model;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WorkspaceValidatorTest {
    @Test
    void rejectsDuplicateNodeIdentifiers() {
        ModuleCatalog catalog = ModelTestFixtures.catalog("a", "b");
        LayoutNode split = new SplitNode(
                "split-main",
                DockAxis.HORIZONTAL,
                0.5,
                new LeafNode("leaf-duplicate", "a", true),
                new LeafNode("leaf-duplicate", "b", true));
        DockWorkspace workspace = new DockWorkspace(Arrays.asList(
                new FloatingRoot("root-main", new DockRect(0, 0, 100, 80), split)));

        assertThrows(
                WorkspaceValidationException.class,
                () -> WorkspaceValidator.validateStrict(workspace, catalog));
    }

    @Test
    void rejectsDuplicateAndMissingModules() {
        ModuleCatalog catalog = ModelTestFixtures.catalog("a", "b");
        LayoutNode split = new SplitNode(
                "split-main",
                DockAxis.HORIZONTAL,
                0.5,
                new LeafNode("leaf-a1", "a", true),
                new LeafNode("leaf-a2", "a", true));
        DockWorkspace workspace = new DockWorkspace(Arrays.asList(
                new FloatingRoot("root-main", new DockRect(0, 0, 100, 80), split)));

        assertThrows(
                WorkspaceValidationException.class,
                () -> WorkspaceValidator.validateStrict(workspace, catalog));
    }

    @Test
    void rejectsWorkspaceThatOmitsRegisteredModule() {
        ModuleCatalog catalog = ModelTestFixtures.catalog("a", "b");
        DockWorkspace workspace = new DockWorkspace(Arrays.asList(
                ModelTestFixtures.root("root-a", "leaf-a", "a", 0)));

        assertThrows(
                WorkspaceValidationException.class,
                () -> WorkspaceValidator.validateStrict(workspace, catalog));
    }

    @Test
    void acceptsLayoutAtMaximumDepth() {
        DockWorkspace workspace = workspaceWithDepth(WorkspaceValidator.MAX_DEPTH);

        assertDoesNotThrow(() -> WorkspaceValidator.validateStructure(workspace));
    }

    @Test
    void rejectsLayoutOneLevelPastMaximumDepth() {
        DockWorkspace workspace = workspaceWithDepth(WorkspaceValidator.MAX_DEPTH + 1);

        assertThrows(
                WorkspaceValidationException.class,
                () -> WorkspaceValidator.validateStructure(workspace));
    }

    @Test
    void acceptsLayoutAtMaximumNodeCount() {
        DockWorkspace workspace = workspaceWithNodes(WorkspaceValidator.MAX_NODES);

        assertDoesNotThrow(() -> WorkspaceValidator.validateStructure(workspace));
    }

    @Test
    void rejectsLayoutOneNodePastMaximumNodeCount() {
        DockWorkspace workspace = workspaceWithNodes(WorkspaceValidator.MAX_NODES + 1);

        assertThrows(
                WorkspaceValidationException.class,
                () -> WorkspaceValidator.validateStructure(workspace));
    }

    private static DockWorkspace workspaceWithDepth(int targetDepth) {
        LayoutNode spine = new LeafNode("spine-leaf", "spine-module", true);
        for (int depth = targetDepth - 1; depth >= 1; depth--) {
            spine = new SplitNode(
                    "split-" + depth,
                    DockAxis.HORIZONTAL,
                    0.5,
                    spine,
                    new LeafNode("side-leaf-" + depth, "side-module-" + depth, true));
        }
        return new DockWorkspace(Arrays.asList(
                new FloatingRoot("root-depth", new DockRect(0, 0, 100, 80), spine)));
    }

    private static DockWorkspace workspaceWithNodes(int totalNodes) {
        int[] ids = {0};
        List<FloatingRoot> roots = new ArrayList<FloatingRoot>();
        if (totalNodes == WorkspaceValidator.MAX_NODES) {
            // A full binary tree has 2*leaves-1 nodes; combine two roots to hit an even total.
            roots.add(new FloatingRoot(
                    "root-a", new DockRect(0, 0, 100, 80), balancedTree(512, ids)));
            roots.add(new FloatingRoot(
                    "root-b", new DockRect(0, 0, 100, 80), balancedTree(1, ids)));
        } else {
            roots.add(new FloatingRoot(
                    "root-a", new DockRect(0, 0, 100, 80), balancedTree(513, ids)));
        }
        return new DockWorkspace(roots);
    }

    private static LayoutNode balancedTree(int leaves, int[] ids) {
        if (leaves == 1) {
            int id = ids[0]++;
            return new LeafNode("leaf-" + id, "module-" + id, true);
        }
        int leftLeaves = leaves / 2;
        LayoutNode first = balancedTree(leftLeaves, ids);
        LayoutNode second = balancedTree(leaves - leftLeaves, ids);
        return new SplitNode(
                "split-" + ids[0]++,
                DockAxis.HORIZONTAL,
                (double) leftLeaves / leaves,
                first,
                second);
    }
}

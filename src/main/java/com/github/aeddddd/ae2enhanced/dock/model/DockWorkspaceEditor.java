/*
 * Ported from MEST (ME Spliced Terminal)
 * https://github.com/lhy512103/MEST
 * Copyright (c) 2026 lhy512103
 * Licensed under the MIT License. See licenses/MEST-LICENSE.txt.
 */
package com.github.aeddddd.ae2enhanced.dock.model;

import java.util.*;

/** 固定终端布局的可见性、旧窗口恢复和视口边界调整。 */
public final class DockWorkspaceEditor {
    private final ModuleCatalog catalog;

    public DockWorkspaceEditor(ModuleCatalog catalog) {
        if (catalog == null) {
            throw new NullPointerException("catalog");
        }
        this.catalog = catalog;
    }

    private static DockWorkspace rememberHiddenLeaf(
            DockWorkspace workspace,
            String hiddenNodeId,
            DockRect hiddenBounds) {
        int rootIndex = rootIndexContaining(new ArrayList<FloatingRoot>(workspace.roots()), hiddenNodeId);
        FloatingRoot host = workspace.roots().get(rootIndex);
        Map<String, DockSize> restoreSizes =
                new java.util.LinkedHashMap<String, DockSize>(workspace.restoreSizes());
        if (hiddenBounds != null && hiddenBounds.width() > 0 && hiddenBounds.height() > 0) {
            restoreSizes.put(hiddenNodeId, hiddenBounds.size());
        }
        if (host.content().nodeId().equals(hiddenNodeId)) {
            return workspace.withRestoreSizes(restoreSizes);
        }
        LayoutNode remaining = remainingVisibleContent(host.content(), hiddenNodeId, workspace);
        DockRect remainingBounds = remaining == null
                ? host.bounds()
                : remainingBoundsAfterHide(host.bounds(), hiddenBounds);
        if (remaining != null && remainingBounds.width() > 0 && remainingBounds.height() > 0) {
            restoreSizes.put(remaining.nodeId(), remainingBounds.size());
        } else {
            remainingBounds = host.bounds();
        }
        ArrayList<FloatingRoot> roots = new ArrayList<FloatingRoot>(workspace.roots());
        roots.set(rootIndex, host.withBounds(remainingBounds));
        return workspace.rebuilt(roots, restoreSizes);
    }

    private static String uniqueRootId(DockWorkspace workspace, String leafNodeId) {
        String preferred = "root:" + leafNodeId;
        if (!identifierExists(workspace, preferred)) {
            return preferred;
        }
        int suffix = 1;
        String candidate;
        do {
            candidate = preferred + ":" + suffix++;
        } while (identifierExists(workspace, candidate));
        return candidate;
    }

    private static LayoutNode remainingVisibleContent(
            LayoutNode node,
            String hiddenNodeId,
            DockWorkspace workspace) {
        if (node.nodeId().equals(hiddenNodeId)) {
            return null;
        }
        if (node instanceof LeafNode) {
            LeafNode leaf = (LeafNode) node;
            return workspace.policyFor(leaf.moduleId()).visible() ? leaf : null;
        }
        SplitNode split = (SplitNode) node;
        LayoutNode first = remainingVisibleContent(split.first(), hiddenNodeId, workspace);
        LayoutNode second = remainingVisibleContent(split.second(), hiddenNodeId, workspace);
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        return split.withChildren(first, second);
    }

    private static DockRect remainingBoundsAfterHide(DockRect host, DockRect hidden) {
        if (host == null) {
            return null;
        }
        if (hidden == null || hidden.width() <= 0 || hidden.height() <= 0) {
            return host;
        }
        boolean spansHeight = hidden.y() <= host.y() && hidden.bottom() >= host.bottom();
        boolean spansWidth = hidden.x() <= host.x() && hidden.right() >= host.right();
        if (spansHeight && hidden.width() < host.width()) {
            if (hidden.x() <= host.x()) {
                int width = host.right() - hidden.right();
                if (width > 0) {
                    return new DockRect(hidden.right(), host.y(), width, host.height());
                }
            } else if (hidden.right() >= host.right()) {
                int width = hidden.x() - host.x();
                if (width > 0) {
                    return new DockRect(host.x(), host.y(), width, host.height());
                }
            }
        }
        if (spansWidth && hidden.height() < host.height()) {
            if (hidden.y() <= host.y()) {
                int height = host.bottom() - hidden.bottom();
                if (height > 0) {
                    return new DockRect(host.x(), hidden.bottom(), host.width(), height);
                }
            } else if (hidden.bottom() >= host.bottom()) {
                int height = hidden.y() - host.y();
                if (height > 0) {
                    return new DockRect(host.x(), host.y(), host.width(), height);
                }
            }
        }
        return host;
    }

    private static LayoutNode findRequired(DockWorkspace workspace, String nodeId) {
        for (FloatingRoot root : workspace.roots()) {
            java.util.Optional<LayoutNode> found = LayoutTrees.find(root.content(), nodeId);
            if (found.isPresent()) {
                return found.get();
            }
        }
        throw new IllegalArgumentException("unknown node: " + nodeId);
    }

    private static int rootIndexContaining(ArrayList<FloatingRoot> roots, String nodeId) {
        for (int i = 0; i < roots.size(); i++) {
            if (LayoutTrees.contains(roots.get(i).content(), nodeId)) {
                return i;
            }
        }
        throw new IllegalArgumentException("unknown node: " + nodeId);
    }

    private static boolean identifierExists(DockWorkspace workspace, String identifier) {
        for (FloatingRoot root : workspace.roots()) {
            if (root.rootId().equals(identifier) || LayoutTrees.contains(root.content(), identifier)) {
                return true;
            }
        }
        return false;
    }

    private static Removal remove(LayoutNode node, String nodeId) {
        if (node.nodeId().equals(nodeId)) {
            return new Removal(null, node);
        }
        if (!(node instanceof SplitNode)) {
            return new Removal(node, null);
        }
        SplitNode split = (SplitNode) node;

        Removal firstRemoval = remove(split.first(), nodeId);
        if (firstRemoval.removed() != null) {
            LayoutNode remaining = firstRemoval.remaining() == null
                    ? split.second()
                    : split.withChildren(firstRemoval.remaining(), split.second());
            return new Removal(remaining, firstRemoval.removed());
        }

        Removal secondRemoval = remove(split.second(), nodeId);
        if (secondRemoval.removed() != null) {
            LayoutNode remaining = secondRemoval.remaining() == null
                    ? split.first()
                    : split.withChildren(split.first(), secondRemoval.remaining());
            return new Removal(remaining, secondRemoval.removed());
        }
        return new Removal(node, null);
    }

    public DockWorkspace setLeafVisible(DockWorkspace workspace, String leafNodeId, boolean visible) {
        return setLeafVisible(workspace, leafNodeId, visible, null, null, null);
    }

    /**
     * Toggles a leaf's policy visibility and, when it lives in a split, restores geometry.
     *
     * <p>Hiding a spliced leaf shrinks the host to the remaining visible branch and remembers
     * the hidden leaf's last projected size. Showing it again reopens a standalone window at
     * that size instead of filling the combined host.
     */
    public DockWorkspace setLeafVisible(
            DockWorkspace workspace,
            String leafNodeId,
            boolean visible,
            DockRect hiddenBounds,
            String revealedRootId,
            DockRect revealedFallback) {
        validate(workspace);
        LayoutNode node = findRequired(workspace, leafNodeId);
        if (!(node instanceof LeafNode)) {
            throw new IllegalArgumentException("node is not a leaf: " + leafNodeId);
        }
        LeafNode leaf = (LeafNode) node;
        Map<String, ModuleLayoutPolicy> policies =
                new java.util.LinkedHashMap<String, ModuleLayoutPolicy>(workspace.policies());
        ModuleLayoutPolicy current = workspace.policyFor(leaf.moduleId());
        policies.put(
                leaf.moduleId(),
                new ModuleLayoutPolicy(
                        visible,
                        current.movable(),
                        current.resizable(),
                        current.floating(),
                        current.pinned(),
                        current.showTerminalButton()));
        DockWorkspace next = workspace.withPolicies(policies);
        if (current.visible() == visible) {
            return validated(next);
        }
        if (!visible) {
            return validated(rememberHiddenLeaf(next, leafNodeId, hiddenBounds));
        }
        FloatingRoot host = workspace.roots().get(
                rootIndexContaining(new ArrayList<FloatingRoot>(workspace.roots()), leafNodeId));
        if (host.content().nodeId().equals(leafNodeId)) {
            return validated(next);
        }
        return validated(revealHiddenLeaf(next, leafNodeId, revealedRootId, revealedFallback));
    }

    public DockWorkspace setRootMode(DockWorkspace workspace, String rootId, boolean floating, boolean pinned) {
        return updateRoot(workspace, rootId, root -> root.withMode(floating, pinned));
    }
    private DockWorkspace updateRoot(DockWorkspace workspace, String rootId,
            java.util.function.UnaryOperator<FloatingRoot> change) {
        validate(workspace);
        ArrayList<FloatingRoot> roots = new ArrayList<FloatingRoot>(workspace.roots());
        for (int i = 0; i < roots.size(); i++) {
            if (roots.get(i).rootId().equals(rootId)) {
                roots.set(i, change.apply(roots.get(i)));
                return copyWithRoots(workspace, roots);
            }
        }
        throw new IllegalArgumentException("unknown root: " + rootId);
    }

    public DockWorkspace setRootBounds(DockWorkspace workspace, String rootId, DockRect bounds) {
        validate(workspace);
        ArrayList<FloatingRoot> roots = new ArrayList<FloatingRoot>(workspace.roots());
        for (int i = 0; i < roots.size(); i++) {
            if (roots.get(i).rootId().equals(rootId)) {
                roots.set(i, roots.get(i).withBounds(bounds));
                return copyWithRoots(workspace, roots);
            }
        }
        throw new IllegalArgumentException("unknown root: " + rootId);
    }
    private void validate(DockWorkspace workspace) {
        WorkspaceValidator.validateStrict(workspace, catalog);
    }

    private DockWorkspace validated(DockWorkspace workspace) {
        validate(workspace);
        return workspace;
    }

    private DockWorkspace revealHiddenLeaf(
            DockWorkspace workspace,
            String leafNodeId,
            String revealedRootId,
            DockRect revealedFallback) {
        int rootIndex = rootIndexContaining(new ArrayList<FloatingRoot>(workspace.roots()), leafNodeId);
        FloatingRoot host = workspace.roots().get(rootIndex);
        if (host.content().nodeId().equals(leafNodeId)) {
            return workspace;
        }
        if (revealedRootId == null || identifierExists(workspace, revealedRootId)) {
            revealedRootId = uniqueRootId(workspace, leafNodeId);
        }
        DockRect fallback = revealedFallback != null && revealedFallback.width() > 0 && revealedFallback.height() > 0
                ? revealedFallback
                : catalogDefaultBounds(workspace, leafNodeId, host.bounds());
        DockRect revealedBounds = workspace.restoredBounds(leafNodeId, fallback);
        Removal removal = remove(host.content(), leafNodeId);
        if (removal.removed() == null || removal.remaining() == null) {
            throw new IllegalStateException("failed to reveal node " + leafNodeId);
        }
        ArrayList<FloatingRoot> roots = new ArrayList<FloatingRoot>(workspace.roots());
        roots.set(rootIndex, host.withContent(removal.remaining()));
        ModuleLayoutPolicy preferred =
                workspace.policyFor(((LeafNode) findRequired(workspace, leafNodeId)).moduleId());
        roots.add(new FloatingRoot(revealedRootId, revealedBounds, removal.removed(),
                preferred.floating(), preferred.pinned()));
        return copyWithRoots(workspace, roots);
    }

    private DockRect catalogDefaultBounds(DockWorkspace workspace, String leafNodeId, DockRect hostBounds) {
        LayoutNode node = findRequired(workspace, leafNodeId);
        if (!(node instanceof LeafNode)) {
            return hostBounds;
        }
        LeafNode leaf = (LeafNode) node;
        DockSize size = catalog.metrics(leaf.moduleId()).defaultSize();
        int x = hostBounds == null ? 0 : hostBounds.right() + 4;
        int y = hostBounds == null ? 0 : hostBounds.y();
        return new DockRect(x, y, Math.max(1, size.width()), Math.max(1, size.height()));
    }

    private DockWorkspace copyWithRoots(DockWorkspace workspace, ArrayList<FloatingRoot> roots) {
        return validated(workspace.rebuilt(
                roots, DockWorkspace.retainRestoreSizes(workspace.restoreSizes(), roots)));
    }

    /** 原为私有 record，仅在本类内部按值传递。 */
    private static final class Removal {
        private final LayoutNode remaining;
        private final LayoutNode removed;

        private Removal(LayoutNode remaining, LayoutNode removed) {
            this.remaining = remaining;
            this.removed = removed;
        }

        private LayoutNode remaining() {
            return remaining;
        }

        private LayoutNode removed() {
            return removed;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (o == null || getClass() != o.getClass()) {
                return false;
            }
            Removal other = (Removal) o;
            return java.util.Objects.equals(remaining, other.remaining)
                    && java.util.Objects.equals(removed, other.removed);
        }

        @Override
        public int hashCode() {
            // record 语义：hashCode 从 0 起累加（31 * result + componentHash）
            int result = 0;
            result = 31 * result + java.util.Objects.hashCode(remaining);
            result = 31 * result + java.util.Objects.hashCode(removed);
            return result;
        }

        @Override
        public String toString() {
            return "Removal[remaining=" + remaining + ", removed=" + removed + "]";
        }
    }

}

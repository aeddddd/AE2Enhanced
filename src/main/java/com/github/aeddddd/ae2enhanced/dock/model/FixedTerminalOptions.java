package com.github.aeddddd.ae2enhanced.dock.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** 五区固定终端的不可变配置；不包含任何窗口拖拽或 split 编辑状态。 */
public final class FixedTerminalOptions {
    private final ListMode listMode;
    private final WorkspaceMode workspace;
    private final int repoRows;
    private final int interfaceRows;
    private final int extraColumns;
    private final boolean upgrades;
    private final boolean viewCells;
    private final boolean status;
    private final boolean storage;
    private final boolean toolbox;
    private final Map<String, AttachmentOffset> attachmentOffsets;
    private final boolean mergeSameOutputs;
    public FixedTerminalOptions(ListMode listMode, WorkspaceMode workspace, int repoRows, int interfaceRows,
            int extraColumns, boolean upgrades, boolean viewCells, boolean status, boolean storage, boolean toolbox) {
        this(listMode, workspace, repoRows, interfaceRows, extraColumns, upgrades, viewCells, status,
                storage, toolbox, Collections.<String, AttachmentOffset>emptyMap(), false);
    }
    public FixedTerminalOptions(ListMode listMode, WorkspaceMode workspace, int repoRows, int interfaceRows,
            int extraColumns, boolean upgrades, boolean viewCells, boolean status, boolean storage,
            boolean toolbox, Map<String, AttachmentOffset> attachmentOffsets, boolean mergeSameOutputs) {
        this.listMode = Objects.requireNonNull(listMode, "listMode");
        this.workspace = Objects.requireNonNull(workspace, "workspace");
        this.repoRows = clampRows(repoRows);
        this.interfaceRows = clampRows(interfaceRows);
        this.extraColumns = Math.max(0, Math.min(6, extraColumns));
        this.upgrades = upgrades;
        this.viewCells = viewCells;
        this.status = status;
        this.storage = storage;
        this.toolbox = toolbox;
        this.attachmentOffsets = clampOffsets(attachmentOffsets);
        this.mergeSameOutputs = mergeSameOutputs;
    }

    private static Map<String, AttachmentOffset> clampOffsets(Map<String, AttachmentOffset> source) {
        Map<String, AttachmentOffset> result = new LinkedHashMap<String, AttachmentOffset>();
        if (source != null) {
            for (Map.Entry<String, AttachmentOffset> entry : source.entrySet()) {
                AttachmentOffset offset = entry.getValue();
                if (offset != null && !offset.isZero()) {
                    result.put(entry.getKey(), new AttachmentOffset(
                            Math.max(-400, Math.min(400, offset.x())),
                            Math.max(-400, Math.min(400, offset.y()))));
                }
            }
        }
        return Collections.unmodifiableMap(result);
    }

    public static FixedTerminalOptions defaults() {
        return new FixedTerminalOptions(ListMode.REPO, WorkspaceMode.CRAFTING, 5, 12,
                0, true, false, true, true, true);
    }

    private static int clampRows(int rows) {
        return Math.max(2, Math.min(20, rows));
    }

    public int rows() {
        return listMode == ListMode.REPO ? repoRows : interfaceRows;
    }

    public int mainWidth() {
        return 195 + extraColumns * 18;
    }

    public FixedTerminalOptions withListMode(ListMode next) {
        return new FixedTerminalOptions(next, workspace, repoRows, interfaceRows, extraColumns,
                upgrades, viewCells, status, storage, toolbox, attachmentOffsets, mergeSameOutputs);
    }

    public FixedTerminalOptions withWorkspace(WorkspaceMode next) {
        return new FixedTerminalOptions(listMode, next, repoRows, interfaceRows, extraColumns,
                upgrades, viewCells, status, storage, toolbox, attachmentOffsets, mergeSameOutputs);
    }

    public FixedTerminalOptions withRows(int next) {
        return new FixedTerminalOptions(listMode, workspace,
                listMode == ListMode.REPO ? next : repoRows,
                listMode == ListMode.INTERFACE ? next : interfaceRows,
                extraColumns, upgrades, viewCells, status, storage, toolbox, attachmentOffsets, mergeSameOutputs);
    }

    public FixedTerminalOptions withExtraColumns(int next) {
        return new FixedTerminalOptions(listMode, workspace, repoRows, interfaceRows, next,
                upgrades, viewCells, status, storage, toolbox, attachmentOffsets, mergeSameOutputs);
    }

    private static final String[] MODULE_IDS = {
            "upgrade", "viewcell", "crafting_management", "storage", "network_toolkit"};

    private static int moduleIndex(String id) {
        for (int i = 0; i < MODULE_IDS.length; i++) {
            if (MODULE_IDS[i].equals(id)) {
                return i;
            }
        }
        return -1;
    }

    private boolean[] moduleFlags() {
        return new boolean[] {upgrades, viewCells, status, storage, toolbox};
    }

    private FixedTerminalOptions withModuleFlags(boolean[] flags) {
        return new FixedTerminalOptions(listMode, workspace, repoRows, interfaceRows, extraColumns,
                flags[0], flags[1], flags[2], flags[3], flags[4], attachmentOffsets, mergeSameOutputs);
    }

    public FixedTerminalOptions withModule(String id, boolean visible) {
        boolean[] flags = moduleFlags();
        int index = moduleIndex(id);
        if (index >= 0) {
            flags[index] = visible;
        }
        return withModuleFlags(flags);
    }

    public boolean moduleVisible(String id) {
        int index = moduleIndex(id);
        return index < 0 || moduleFlags()[index];
    }

    public ListMode listMode() { return listMode; }

    public WorkspaceMode workspace() { return workspace; }

    public int repoRows() { return repoRows; }

    public int interfaceRows() { return interfaceRows; }

    public int extraColumns() { return extraColumns; }

    public boolean upgrades() { return upgrades; }

    public boolean viewCells() { return viewCells; }

    public boolean status() { return status; }

    public boolean storage() { return storage; }

    public boolean toolbox() { return toolbox; }

    public AttachmentOffset offset(String moduleId) {
        AttachmentOffset offset = attachmentOffsets.get(moduleId);
        return offset == null ? AttachmentOffset.ZERO : offset;
    }

    public Map<String, AttachmentOffset> attachmentOffsets() {
        return attachmentOffsets;
    }

    public boolean mergeSameOutputs() { return mergeSameOutputs; }

    public FixedTerminalOptions withMergeSameOutputs(boolean merge) {
        return new FixedTerminalOptions(listMode, workspace, repoRows, interfaceRows, extraColumns,
                upgrades, viewCells, status, storage, toolbox, attachmentOffsets, merge);
    }

    /** 单个附件拖动偏移；主面/footer 不受影响。 */
    public FixedTerminalOptions withAttachmentOffset(String moduleId, int x, int y) {
        Map<String, AttachmentOffset> next = new LinkedHashMap<String, AttachmentOffset>(attachmentOffsets);
        if (x == 0 && y == 0) {
            next.remove(moduleId);
        } else {
            next.put(moduleId, new AttachmentOffset(x, y));
        }
        return new FixedTerminalOptions(listMode, workspace, repoRows, interfaceRows, extraColumns,
                upgrades, viewCells, status, storage, toolbox, next, mergeSameOutputs);
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof FixedTerminalOptions)) return false;
        FixedTerminalOptions that = (FixedTerminalOptions) other;
        return listMode == that.listMode && workspace == that.workspace && repoRows == that.repoRows
                && interfaceRows == that.interfaceRows && extraColumns == that.extraColumns
                && upgrades == that.upgrades && viewCells == that.viewCells && status == that.status
                && storage == that.storage && toolbox == that.toolbox
                && attachmentOffsets.equals(that.attachmentOffsets)
                && mergeSameOutputs == that.mergeSameOutputs;
    }

    @Override
    public int hashCode() {
        return Objects.hash(listMode, workspace, repoRows, interfaceRows, extraColumns,
                upgrades, viewCells, status, storage, toolbox, attachmentOffsets, mergeSameOutputs);
    }

    public enum ListMode { REPO, INTERFACE }

    public enum WorkspaceMode { NONE, CRAFTING, PATTERN_CRAFTING, PATTERN_PROCESSING }
}

package com.github.aeddddd.ae2enhanced.im;

/** 整单共享的确定性工作预算；墙钟截止只由调用方显式指定。 */
public final class SearchBudget {
    private final int maxNodes;
    private final int maxPivots;
    private final long maxTableauCells;
    private final long deadlineNanos;
    private int nodes;
    private int pivots;
    private long closureNanos;
    private long modelNanos;
    private long solveNanos;
    private long scheduleNanos;

    public SearchBudget(int maxNodes, int maxPivots, long maxTableauCells, long deadlineNanos) {
        this.maxNodes = Math.max(0, maxNodes);
        this.maxPivots = Math.max(0, maxPivots);
        this.maxTableauCells = Math.max(1L, maxTableauCells);
        this.deadlineNanos = deadlineNanos;
    }

    // 为正常搜索留出预算。可选分支无论成败，都把实际消耗计回父预算。
    SearchBudget probe(long width) throws InterruptedException {
        check();
        int remainingNodes = maxNodes - nodes;
        int remainingPivots = maxPivots - pivots;
        if (width <= 0 || width > remainingNodes / 2 || width > remainingPivots / 16) return null;
        return new SearchBudget((int) width, (int) Math.min(64L * width, remainingPivots / 2),
                maxTableauCells, deadlineNanos);
    }

    void charge(SearchBudget child) throws InterruptedException {
        nodes += child.nodes;
        pivots += child.pivots;
        check();
    }

    public void check() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("IM 计算被取消");
        }
        if (this.deadlineNanos != Long.MAX_VALUE && System.nanoTime() >= this.deadlineNanos) {
            throw new BudgetException("IM 超过墙钟上限");
        }
    }
    void enterNode() throws InterruptedException {
        check();
        if (++this.nodes > this.maxNodes) {
            throw new BudgetException("IM 分支节点预算耗尽");
        }
    }

    void enterPivot() throws InterruptedException {
        if (++this.pivots > this.maxPivots) {
            throw new BudgetException("IM 主元预算耗尽");
        }
        if ((this.pivots & 63) == 0) {
            check();
        }
    }

    void checkTableau(int rows, int cols) {
        long cells = (long) rows * cols;
        if (cells > this.maxTableauCells) {
            throw new BudgetException("IM 精确表格超过工作预算: " + cells + " (" + rows + "x" + cols + ")");
        }
    }

    // 单张表可容纳并不代表深度优先搜索可以同时保留任意多个待回溯分支。
    void checkPendingCells(long cells) throws InterruptedException {
        check();
        if (cells > maxTableauCells) {
            throw new BudgetException("IM 待回溯分支数组超过工作预算: " + cells);
        }
    }

    boolean canEnterNode() {
        return this.nodes < this.maxNodes;
    }

    boolean canRefine(IntegerModel model) {
        return canRefine(model.keys.size(), model.columns.size());
    }

    boolean canRefine(int rows, int columns) {
        return canEnterNode() && this.pivots < this.maxPivots
                && (rows + 2L) * (columns + 2L) <= this.maxTableauCells;
    }

    void recordClosure(long start) {
        closureNanos += System.nanoTime() - start;
    }

    void recordUnit(long start, long built) {
        modelNanos += built - start;
        solveNanos += System.nanoTime() - built;
    }

    void recordSchedule(long start) {
        scheduleNanos += System.nanoTime() - start;
    }

    public String phaseMillis() {
        return "closure=" + closureNanos / 1000000L + " model=" + modelNanos / 1000000L
                + " solve=" + solveNanos / 1000000L + " schedule=" + scheduleNanos / 1000000L;
    }

    public int nodes() {
        return this.nodes;
    }

    public int pivots() {
        return this.pivots;
    }

    public static final class BudgetException extends RuntimeException {
        BudgetException(String message) {
            super(message, null, false, false);
        }
    }


    public boolean hasWallDeadlineForTest() {
        return this.deadlineNanos != Long.MAX_VALUE;
    }
}

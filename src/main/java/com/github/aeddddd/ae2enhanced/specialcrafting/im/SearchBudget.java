package com.github.aeddddd.ae2enhanced.specialcrafting.im;

/** 整单共享的确定性工作预算；墙钟截止只由调用方显式指定。 */
public final class SearchBudget {
    private final int maxNodes;
    private final int maxPivots;
    private final long maxTableauCells;
    private final long deadlineNanos;
    private int nodes;
    private int pivots;

    public SearchBudget(int maxNodes, int maxPivots, long maxTableauCells, long deadlineNanos) {
        this.maxNodes = Math.max(0, maxNodes);
        this.maxPivots = Math.max(0, maxPivots);
        this.maxTableauCells = Math.max(1L, maxTableauCells);
        this.deadlineNanos = deadlineNanos;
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

    boolean canEnterNode() {
        return this.nodes < this.maxNodes;
    }

    public int nodes() {
        return this.nodes;
    }

    public int pivots() {
        return this.pivots;
    }

    static final class BudgetException extends RuntimeException {
        BudgetException(String message) {
            super(message, null, false, false);
        }
    }


    public boolean hasWallDeadlineForTest() {
        return this.deadlineNanos != Long.MAX_VALUE;
    }
}

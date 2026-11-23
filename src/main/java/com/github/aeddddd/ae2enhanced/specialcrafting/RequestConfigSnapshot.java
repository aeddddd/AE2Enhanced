package com.github.aeddddd.ae2enhanced.specialcrafting;

import com.github.aeddddd.ae2enhanced.config.ServerConfig;
import com.github.aeddddd.ae2enhanced.specialcrafting.im.SearchBudget;

/** 单个 IM 请求的不可变配置快照。 */
public final class RequestConfigSnapshot {
    public final long serverConfigVersion;
    public final String solverMode;
    public final boolean specialCrafting;
    public final int nativeCalcBudgetMs;
    public final int imNodeBudget;
    public final int imPivotBudget;
    public final long imTableauCellBudget;
    public final long imFuseMs;
    public final boolean imDebug;

    public RequestConfigSnapshot(long serverConfigVersion, String solverMode, boolean specialCrafting,
            int nativeCalcBudgetMs, int imNodeBudget, int imPivotBudget, long imTableauCellBudget, long imFuseMs,
            boolean imDebug) {
        this.serverConfigVersion = serverConfigVersion;
        this.solverMode = canonicalSolverMode(solverMode);
        this.specialCrafting = specialCrafting;
        this.nativeCalcBudgetMs = nativeCalcBudgetMs;
        this.imNodeBudget = imNodeBudget;
        this.imPivotBudget = imPivotBudget;
        this.imTableauCellBudget = imTableauCellBudget;
        this.imFuseMs = Math.max(0L, imFuseMs);
        this.imDebug = imDebug;
    }

    public static RequestConfigSnapshot capture() {
        return capture(ServerConfig.current());
    }

    public static RequestConfigSnapshot capture(ServerConfig serverConfig) {
        return new RequestConfigSnapshot(serverConfig.version, System.getProperty("ae2e.lpSolver", "current"),
                serverConfig.crafting.specialCrafting, serverConfig.crafting.nativeCalcBudgetMs,
                Integer.getInteger("ae2e.imNodeBudget", 20000), Integer.getInteger("ae2e.imPivotBudget", 100000),
                Long.getLong("ae2e.imTableauCellBudget", 1000000L), Long.getLong("ae2e.imFuseMs", 0L),
                Boolean.getBoolean("ae2e.imDebug"));
    }

    public static String canonicalSolverMode(String raw) {
        String mode = raw == null ? "current" : raw.trim().toLowerCase(java.util.Locale.ROOT);
        switch (mode) {
            case "current":
            case "auto":
            case "dual":
            case "exact":
                return "current";
            case "legacy":
                throw new IllegalArgumentException("旧求解后端已移除");
            default:
                throw new IllegalArgumentException("未知求解后端: " + raw);
        }
    }

    public SearchBudget newSearchBudget() {
        long deadline = Long.MAX_VALUE;
        if (this.imFuseMs > 0) {
            try {
                deadline = Math.addExact(System.nanoTime(), Math.multiplyExact(this.imFuseMs, 1000000L));
            } catch (ArithmeticException e) {
                deadline = Long.MAX_VALUE;
            }
        }
        return new SearchBudget(this.imNodeBudget, this.imPivotBudget, this.imTableauCellBudget, deadline);
    }
}

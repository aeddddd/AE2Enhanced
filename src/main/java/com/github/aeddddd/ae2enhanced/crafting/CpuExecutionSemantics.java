package com.github.aeddddd.ae2enhanced.crafting;

import com.github.aeddddd.ae2enhanced.config.ServerConfig;

/** 原生 CPU 的少量语义配置；不涉及 LP 求解与 ComputationCore 结构配额。 */
public final class CpuExecutionSemantics {
    private CpuExecutionSemantics() {
    }

    public static long submissionCapacity(long vanillaBytes) {
        return ServerConfig.current().cpu.unlimitedCapacity() ? Long.MAX_VALUE : vanillaBytes;
    }

    public static int operationsForTick(int vanillaOperations) {
        return ServerConfig.current().cpu.speedUnlimited() ? Integer.MAX_VALUE : vanillaOperations;
    }

    public static int finishTick(int tickStart, int remaining, int previous0, int previous1, int[] usedOps) {
        if (!ServerConfig.current().cpu.speedUnlimited()) return remaining;
        int consumed = (int) Math.min(Integer.MAX_VALUE,
                Math.max(0L, (long) Integer.MAX_VALUE - remaining));
        usedOps[2] = previous1;
        usedOps[1] = previous0;
        usedOps[0] = consumed;
        return tickStart - consumed;
    }

    public static boolean batchedDispatch() {
        return ServerConfig.current().cpu.batchedDispatch();
    }
}

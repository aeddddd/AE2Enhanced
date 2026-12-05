package com.github.aeddddd.ae2enhanced.crafting;

/**
 * 装配枢纽一键导入的每控制器每服务端 tick 写入预算。
 *
 * <p>上限是内部硬约束，不读配置，因此不需要配置热更新。预算按
 * {@code world.getTotalWorldTime()} 归零：同一 tick 内重复点击只会拿到剩余额度，
 * 不会把 64 条上限叠加成 128 条。控制器实例持有同一个预算对象，跨 tick 会话续传也复用它。</p>
 */
public final class AssemblyImportBudget {

    /** 每控制器每服务端 tick 最多成功写入的样板条数。 */
    public static final int PER_TICK_LIMIT = 64;

    private long tick = Long.MIN_VALUE;
    private int used;

    /**
     * 申请本 tick 的写入额度。
     *
     * @return 实际批准数量；0 表示本 tick 预算已耗尽或请求非正
     */
    public int claim(long serverTick, int requested) {
        if (serverTick != tick) {
            tick = serverTick;
            used = 0;
        }
        int allowed = Math.min(Math.max(requested, 0), PER_TICK_LIMIT - used);
        if (allowed > 0) {
            used += allowed;
        }
        return allowed;
    }
}

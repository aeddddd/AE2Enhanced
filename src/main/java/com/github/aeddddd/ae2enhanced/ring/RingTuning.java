package com.github.aeddddd.ae2enhanced.ring;

/**
 * 指环内部调参常量。
 *
 * <p>原 {@code NetworkLinkRing} 配置段已移除，这里保留当时的默认值以维持行为不变；
 * 指环功能整体移除时本类应一并删除。</p>
 */
public final class RingTuning {

    public static final double TIER_1_COST_MULTIPLIER = 3.0D;
    public static final double TIER_2_COST_MULTIPLIER = 2.0D;
    public static final double TIER_3_COST_MULTIPLIER = 1.5D;
    public static final double ASCENDED_COST_MULTIPLIER = 1.0D;
    public static final int DEATH_BLOCK_COOLDOWN_TICKS = 1200;
    public static final int INTERNAL_BUFFER_SIZE = 2100000000;
    public static final int NETWORK_RECHARGE_PER_TICK = 100000;
    public static final int FLIGHT_COST_PER_TICK = 500;
    public static final int FORCE_FLIGHT_COST_PER_TICK = 2000;
    public static final int WALL_PHASE_COST_PER_TICK = 1000;
    public static final int SATURATION_COST_PER_TICK = 50;
    public static final int HEAL_COST_PER_POINT = 10000;
    public static final int HEAL_MAX_PER_TICK = 10;
    public static final int POTION_REMOVE_COST = 5000;
    public static final int BLOCK_COST_PER_OVERFLOW_POINT = 1000;
    public static final int ASCENDED_BLOCK_COST_PER_POINT = 100;
    public static final int STRONG_KILL_BLOCK_COST = 1000000;
    public static final int HEAL_MAX_RF_PER_SECOND = Integer.MAX_VALUE;
    public static final int BLOCK_MAX_RF_PER_SECOND = Integer.MAX_VALUE;
    public static final double MAX_REACH_DISTANCE = 32.0D;
    public static final int MAX_SPEED_PERCENT = 800;
    public static final int MAX_JUMP_PERCENT = 500;
    private RingTuning() {
    }
}

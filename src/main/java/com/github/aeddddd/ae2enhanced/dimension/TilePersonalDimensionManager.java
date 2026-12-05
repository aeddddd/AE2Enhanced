package com.github.aeddddd.ae2enhanced.dimension;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.AxisAlignedBB;

/**
 * 个人维度管理器的渲染承载：方块上方悬浮终端的朝向与平滑状态。
 *
 * <p>管理器方块本身仍然无状态；这里不持久化任何数据，服务端也不会读取
 * {@link #renderYaw} 等字段。终端每帧由 TESR 更新，公共代码不引用客户端类。</p>
 */
public class TilePersonalDimensionManager extends TileEntity {

    /** 面板朝向玩家的最大俯仰角（度），避免面板翻转。 */
    private static final float MAX_PITCH = 80.0F;

    /** 客户端平滑旋转角度；仅渲染使用，不写入 NBT。 */
    public float renderYaw;
    public float renderPitch;
    public float renderRoll;

    @Override
    public AxisAlignedBB getRenderBoundingBox() {
        return new AxisAlignedBB(getPos()).grow(0.5D, 1.5D, 0.5D);
    }

    /** 面板法线指向玩家时的水平旋转角（度）。 */
    public static float yawToward(double dx, double dz) {
        return (float) Math.toDegrees(Math.atan2(dx, dz));
    }

    /** 面板法线指向玩家时的俯仰角（度），限制在 [-80, 80]。 */
    public static float pitchToward(double dy, double horizontalDistance) {
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontalDistance));
        if (pitch > MAX_PITCH) {
            return MAX_PITCH;
        }
        if (pitch < -MAX_PITCH) {
            return -MAX_PITCH;
        }
        return pitch;
    }

    /** 角度线性插值，走最短弧（350° -> 10° 不会绕一整圈）。 */
    public static float lerpAngle(float from, float to, float factor) {
        float delta = (to - from) % 360.0F;
        if (delta > 180.0F) {
            delta -= 360.0F;
        } else if (delta < -180.0F) {
            delta += 360.0F;
        }
        float result = (from + delta * factor) % 360.0F;
        if (result > 180.0F) {
            result -= 360.0F;
        } else if (result <= -180.0F) {
            result += 360.0F;
        }
        return result;
    }

    /** 无人时的水平自转；先取模再窄化，避免长存档时间丢失小数精度。 */
    public static float idleYaw(long time, float partialTicks) {
        return (float) (((time % 240L) + partialTicks) * 1.5D);
    }

    /** 普通线性插值，用于俯仰与侧倾。 */
    public static float lerpLinear(float from, float to, float factor) {
        return from + (to - from) * factor;
    }
}

package com.github.aeddddd.ae2enhanced.dimension;

import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 管理器悬浮终端的朝向数学与渲染包围盒回归。 */
class PersonalDimensionManagerTerminalTest {

    private static final float EPS = 1.0E-4F;

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    @Test
    void yawFacesPanelNormalTowardPlayer() {
        assertEquals(0.0F, TilePersonalDimensionManager.yawToward(0.0D, 1.0D), EPS, "+Z");
        assertEquals(180.0F, Math.abs(TilePersonalDimensionManager.yawToward(0.0D, -1.0D)), EPS, "-Z");
        assertEquals(90.0F, TilePersonalDimensionManager.yawToward(1.0D, 0.0D), EPS, "+X");
        assertEquals(-90.0F, TilePersonalDimensionManager.yawToward(-1.0D, 0.0D), EPS, "-X");
        assertEquals(45.0F, TilePersonalDimensionManager.yawToward(1.0D, 1.0D), EPS, "+X+Z");
    }

    @Test
    void pitchLooksAtPlayerAndClampsAtBothExtremes() {
        assertEquals(0.0F, TilePersonalDimensionManager.pitchToward(0.0D, 1.0D), EPS, "同一水平面");
        assertEquals(-45.0F, TilePersonalDimensionManager.pitchToward(1.0D, 1.0D), EPS, "玩家在上方");
        assertEquals(45.0F, TilePersonalDimensionManager.pitchToward(-1.0D, 1.0D), EPS, "玩家在下方");
        assertEquals(-80.0F, TilePersonalDimensionManager.pitchToward(100.0D, 0.0D), EPS, "上方钳制");
        assertEquals(80.0F, TilePersonalDimensionManager.pitchToward(-100.0D, 0.0D), EPS, "下方钳制");
    }

    @Test
    void angleLerpTakesShortestArc() {
        assertEquals(0.0F, TilePersonalDimensionManager.lerpAngle(350.0F, 10.0F, 0.5F), EPS);
        assertEquals(0.0F, TilePersonalDimensionManager.lerpAngle(10.0F, 350.0F, 0.5F), EPS);
        assertEquals(90.0F, TilePersonalDimensionManager.lerpAngle(0.0F, 180.0F, 0.5F), EPS);
        assertEquals(10.0F, TilePersonalDimensionManager.lerpAngle(10.0F, 20.0F, 0.0F), EPS);
        assertEquals(20.0F, TilePersonalDimensionManager.lerpAngle(10.0F, 20.0F, 1.0F), EPS);
    }

    @Test
    void idleYawWrapsBeforeNarrowingLongWorldTime() {
        assertEquals(0.0F, TilePersonalDimensionManager.idleYaw(240L, 0.0F), EPS);
        assertEquals(1.5F, TilePersonalDimensionManager.idleYaw(241L, 0.0F), EPS);
        assertEquals(TilePersonalDimensionManager.idleYaw(41L, 0.5F),
                TilePersonalDimensionManager.idleYaw(240_000_041L, 0.5F), EPS);
    }

    @Test
    void renderBoundsCoverFloatingTerminalAboveBlock() {
        TilePersonalDimensionManager tile = new TilePersonalDimensionManager();
        tile.setPos(new BlockPos(4, 64, -3));
        AxisAlignedBB box = tile.getRenderBoundingBox();

        assertTrue(box.maxY >= 64.0D + 1.75D, "terminal top must stay inside the render bounds");
        assertTrue(box.minX <= 4.0D && box.maxX >= 5.0D, "block column must be covered");
        assertTrue(box.minZ <= -3.0D && box.maxZ >= -2.0D, "block column must be covered");
    }
}

package com.github.aeddddd.ae2enhanced.client.render;

import com.github.aeddddd.ae2enhanced.dimension.TilePersonalDimensionManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import org.lwjgl.opengl.GL11;

/**
 * 个人维度管理器的悬浮终端 TESR。
 *
 * <p>在管理器方块上方渲染一块带边框的薄终端，面板同时计算 yaw/pitch 朝向最近玩家；
 * 无人时绕三轴缓慢自转。绑定入口放在本类，避免代理类直接依赖 dimension 包。</p>
 */
public class RenderPersonalDimensionManager
        extends TileEntitySpecialRenderer<TilePersonalDimensionManager> {

    /** 终端中心相对方块底面的高度（格）。 */
    private static final double TERMINAL_CENTER_Y = 1.45D;
    private static final float HALF_WIDTH = 0.375F;
    private static final float HALF_HEIGHT = 0.34375F;
    private static final float HALF_DEPTH = 0.0625F;
    private static final float SCREEN_HALF_WIDTH = 0.3125F;
    private static final float SCREEN_HALF_HEIGHT = 0.28125F;
    private static final float SCREEN_Z = HALF_DEPTH + 0.001F;

    private static final double BOB_AMPLITUDE = 0.018D;
    private static final double FOLLOW_RANGE = 20.0D;
    private static final float TURN_LERP = 0.18F;

    private static final ResourceLocation SCREEN_SPRITE =
            new ResourceLocation("ae2enhanced", "blocks/personal_dimension_manager");
    private static final ResourceLocation CASING_SPRITE =
            new ResourceLocation("ae2enhanced", "blocks/display_frame_dark");

    /** 客户端 TESR 绑定入口；由 ClientProxy 在 init 阶段调用。 */
    public static void register() {
        ClientRegistry.bindTileEntitySpecialRenderer(TilePersonalDimensionManager.class,
                new RenderPersonalDimensionManager());
    }

    @Override
    public void render(TilePersonalDimensionManager te, double x, double y, double z,
                       float partialTicks, int destroyStage, float alpha) {
        if (te == null || te.getWorld() == null) {
            return;
        }

        TextureMap textureMap = Minecraft.getMinecraft().getTextureMapBlocks();
        if (textureMap == null) {
            return;
        }
        TextureAtlasSprite screen = textureMap.getAtlasSprite(SCREEN_SPRITE.toString());
        TextureAtlasSprite casing = textureMap.getAtlasSprite(CASING_SPRITE.toString());
        TextureAtlasSprite missing = textureMap.getMissingSprite();
        if (screen == null || casing == null || screen == missing || casing == missing) {
            return;
        }

        double centerX = te.getPos().getX() + 0.5D;
        double centerY = te.getPos().getY() + TERMINAL_CENTER_Y;
        double centerZ = te.getPos().getZ() + 0.5D;
        long time = te.getWorld().getTotalWorldTime();
        double bob = Math.sin((time + partialTicks) * 0.06D) * BOB_AMPLITUDE;

        float targetYaw;
        float targetPitch;
        float targetRoll;
        EntityPlayer nearest = te.getWorld().getClosestPlayer(
                centerX, centerY, centerZ, FOLLOW_RANGE, false);
        if (nearest != null) {
            double dx = nearest.posX - centerX;
            double dy = nearest.posY + nearest.getEyeHeight() - centerY;
            double dz = nearest.posZ - centerZ;
            double horizontal = Math.sqrt(dx * dx + dz * dz);
            targetYaw = TilePersonalDimensionManager.yawToward(dx, dz);
            targetPitch = TilePersonalDimensionManager.pitchToward(dy, horizontal);
            targetRoll = (float) Math.sin((time + partialTicks) * 0.05D) * 2.5F;
        } else {
            targetYaw = TilePersonalDimensionManager.idleYaw(time, partialTicks);
            targetPitch = (float) Math.sin((time + partialTicks) * 0.04D) * 25.0F;
            targetRoll = (float) Math.cos((time + partialTicks) * 0.03D) * 15.0F;
        }
        te.renderYaw = TilePersonalDimensionManager.lerpAngle(te.renderYaw, targetYaw, TURN_LERP);
        te.renderPitch = TilePersonalDimensionManager.lerpLinear(te.renderPitch, targetPitch, TURN_LERP);
        te.renderRoll = TilePersonalDimensionManager.lerpLinear(te.renderRoll, targetRoll, TURN_LERP);

        boolean cullWas = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean lightingWas = GL11.glIsEnabled(GL11.GL_LIGHTING);
        boolean texture2DWas = GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
        GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        boolean lightmapTexWas = GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
        if (lightmapTexWas) {
            GlStateManager.disableTexture2D();
        }
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);

        GlStateManager.pushMatrix();
        try {
            GlStateManager.translate(x + 0.5D, y + TERMINAL_CENTER_Y + bob, z + 0.5D);
            GlStateManager.rotate(te.renderYaw, 0.0F, 1.0F, 0.0F);
            GlStateManager.rotate(te.renderPitch, 1.0F, 0.0F, 0.0F);
            GlStateManager.rotate(te.renderRoll, 0.0F, 0.0F, 1.0F);

            GL11.glDisable(GL11.GL_LIGHTING);
            GlStateManager.disableLighting();
            GL11.glDisable(GL11.GL_CULL_FACE);
            GlStateManager.disableCull();
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GlStateManager.enableTexture2D();
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            Minecraft.getMinecraft().getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);

            float brightness = brightness(te.getWorld().getCombinedLight(te.getPos().up(), 0));
            Tessellator tessellator = Tessellator.getInstance();
            BufferBuilder buffer = tessellator.getBuffer();
            buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_COLOR);
            appendCasing(buffer, casing, brightness);
            appendScreen(buffer, screen);
            tessellator.draw();
        } finally {
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            if (texture2DWas) {
                GL11.glEnable(GL11.GL_TEXTURE_2D);
                GlStateManager.enableTexture2D();
            } else {
                GL11.glDisable(GL11.GL_TEXTURE_2D);
                GlStateManager.disableTexture2D();
            }
            if (lightingWas) {
                GL11.glEnable(GL11.GL_LIGHTING);
                GlStateManager.enableLighting();
            } else {
                GL11.glDisable(GL11.GL_LIGHTING);
                GlStateManager.disableLighting();
            }
            if (cullWas) {
                GL11.glEnable(GL11.GL_CULL_FACE);
                GlStateManager.enableCull();
            } else {
                GL11.glDisable(GL11.GL_CULL_FACE);
                GlStateManager.disableCull();
            }
            if (lightmapTexWas) {
                GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
                GlStateManager.enableTexture2D();
            }
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            GlStateManager.popMatrix();
        }
    }

    private static float brightness(int packedLight) {
        int blockLight = (packedLight & 0xFFFF) >> 4;
        int skyLight = ((packedLight >> 16) & 0xFFFF) >> 4;
        return 0.35F + 0.65F * (Math.max(blockLight, skyLight) / 15.0F);
    }

    private static void appendCasing(BufferBuilder buffer, TextureAtlasSprite sprite, float brightness) {
        float minU = sprite.getMinU();
        float maxU = sprite.getMaxU();
        float minV = sprite.getMinV();
        float maxV = sprite.getMaxV();

        // 前面 (+Z)
        vertex(buffer, -HALF_WIDTH, -HALF_HEIGHT, HALF_DEPTH, minU, maxV, brightness);
        vertex(buffer, HALF_WIDTH, -HALF_HEIGHT, HALF_DEPTH, maxU, maxV, brightness);
        vertex(buffer, HALF_WIDTH, HALF_HEIGHT, HALF_DEPTH, maxU, minV, brightness);
        vertex(buffer, -HALF_WIDTH, HALF_HEIGHT, HALF_DEPTH, minU, minV, brightness);
        // 后面 (-Z)
        vertex(buffer, HALF_WIDTH, -HALF_HEIGHT, -HALF_DEPTH, minU, maxV, brightness);
        vertex(buffer, -HALF_WIDTH, -HALF_HEIGHT, -HALF_DEPTH, maxU, maxV, brightness);
        vertex(buffer, -HALF_WIDTH, HALF_HEIGHT, -HALF_DEPTH, maxU, minV, brightness);
        vertex(buffer, HALF_WIDTH, HALF_HEIGHT, -HALF_DEPTH, minU, minV, brightness);
        // 左面 (-X)
        vertex(buffer, -HALF_WIDTH, -HALF_HEIGHT, -HALF_DEPTH, minU, maxV, brightness);
        vertex(buffer, -HALF_WIDTH, -HALF_HEIGHT, HALF_DEPTH, maxU, maxV, brightness);
        vertex(buffer, -HALF_WIDTH, HALF_HEIGHT, HALF_DEPTH, maxU, minV, brightness);
        vertex(buffer, -HALF_WIDTH, HALF_HEIGHT, -HALF_DEPTH, minU, minV, brightness);
        // 右面 (+X)
        vertex(buffer, HALF_WIDTH, -HALF_HEIGHT, HALF_DEPTH, minU, maxV, brightness);
        vertex(buffer, HALF_WIDTH, -HALF_HEIGHT, -HALF_DEPTH, maxU, maxV, brightness);
        vertex(buffer, HALF_WIDTH, HALF_HEIGHT, -HALF_DEPTH, maxU, minV, brightness);
        vertex(buffer, HALF_WIDTH, HALF_HEIGHT, HALF_DEPTH, minU, minV, brightness);
        // 顶面 (+Y)
        vertex(buffer, -HALF_WIDTH, HALF_HEIGHT, HALF_DEPTH, minU, maxV, brightness);
        vertex(buffer, HALF_WIDTH, HALF_HEIGHT, HALF_DEPTH, maxU, maxV, brightness);
        vertex(buffer, HALF_WIDTH, HALF_HEIGHT, -HALF_DEPTH, maxU, minV, brightness);
        vertex(buffer, -HALF_WIDTH, HALF_HEIGHT, -HALF_DEPTH, minU, minV, brightness);
        // 底面 (-Y)
        vertex(buffer, -HALF_WIDTH, -HALF_HEIGHT, -HALF_DEPTH, minU, maxV, brightness);
        vertex(buffer, HALF_WIDTH, -HALF_HEIGHT, -HALF_DEPTH, maxU, maxV, brightness);
        vertex(buffer, HALF_WIDTH, -HALF_HEIGHT, HALF_DEPTH, maxU, minV, brightness);
        vertex(buffer, -HALF_WIDTH, -HALF_HEIGHT, HALF_DEPTH, minU, minV, brightness);
    }

    private static void appendScreen(BufferBuilder buffer, TextureAtlasSprite sprite) {
        float minU = sprite.getMinU();
        float maxU = sprite.getMaxU();
        float minV = sprite.getMinV();
        float maxV = sprite.getMaxV();

        // 自发光屏幕贴在前面；亮度固定为 1，避免暗处看不清
        vertex(buffer, -SCREEN_HALF_WIDTH, -SCREEN_HALF_HEIGHT, SCREEN_Z, minU, maxV, 1.0F);
        vertex(buffer, SCREEN_HALF_WIDTH, -SCREEN_HALF_HEIGHT, SCREEN_Z, maxU, maxV, 1.0F);
        vertex(buffer, SCREEN_HALF_WIDTH, SCREEN_HALF_HEIGHT, SCREEN_Z, maxU, minV, 1.0F);
        vertex(buffer, -SCREEN_HALF_WIDTH, SCREEN_HALF_HEIGHT, SCREEN_Z, minU, minV, 1.0F);
    }

    private static void vertex(BufferBuilder buffer, float x, float y, float z,
                               float u, float v, float brightness) {
        buffer.pos(x, y, z).tex(u, v).color(brightness, brightness, brightness, 1.0F).endVertex();
    }
}

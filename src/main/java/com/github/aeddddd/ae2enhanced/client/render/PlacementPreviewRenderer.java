package com.github.aeddddd.ae2enhanced.client.render;

import com.github.aeddddd.ae2enhanced.omnitool.ItemAdvancedMEOmniTool;
import com.github.aeddddd.ae2enhanced.omnitool.ItemMEPlacementTool;
import com.github.aeddddd.ae2enhanced.omnitool.OmniToolUpgrades;
import com.github.aeddddd.ae2enhanced.omnitool.placement.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.world.World;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

import java.util.Collections;
import java.util.List;

/**
 * 放置工具预览渲染器: 批量放置位置预览 + 线缆路径预览 + 线缆起点高亮.
 *
 * 本类每帧执行,但配置解析与位置计算按客户端 tick 缓存:
 * 同一 tick 内的重复帧复用同一份 {@link PlacementConfig} 与批量 BFS 结果,
 * 避免每帧重建 NBT 配置、重复反序列化预设物品和重跑 512 格搜索.
 */
@SideOnly(Side.CLIENT)
public class PlacementPreviewRenderer {

    private static final float R = 0.0f;
    private static final float G = 0.75f;
    private static final float B = 1.0f;
    private static final float A = 0.6f;

    /** 配置缓存: 手持栈、NBT 根标签、维度或玩家 tick 变化时失效. */
    private PlacementConfig cachedConfig;
    private ItemStack cachedConfigStack;
    private NBTTagCompound cachedConfigTag;
    private World cachedConfigWorld;
    private int cachedConfigTick = -1;

    /** 批量预览缓存: (世界, tick, 点击位置, 面, 方向锁) 对应一次目标判定与一次 BFS. */
    private World bulkWorld;
    private int bulkTick = -1;
    private long bulkClickedKey;
    private EnumFacing bulkSide;
    private PlacementRestriction bulkRestriction;
    private boolean bulkTargetVisible;
    private List<BlockPos> bulkPositions = Collections.emptyList();

    /** 线缆路径缓存: {@link CablePlacementHelper#calculatePath} 是纯函数, 键为起点/终点. */
    private long cablePathStartKey;
    private long cablePathEndKey;
    private List<BlockPos> cablePath = Collections.emptyList();

    @SubscribeEvent
    public void onRenderWorldLast(RenderWorldLastEvent event) {
        EntityPlayer player = Minecraft.getMinecraft().player;
        if (player == null) return;

        ItemStack stack = player.getHeldItemMainhand();
        boolean isPlacementTool = stack.getItem() instanceof ItemMEPlacementTool;
        boolean isOmniPlacement = stack.getItem() instanceof ItemAdvancedMEOmniTool
                && ItemAdvancedMEOmniTool.getMode(stack) == ItemAdvancedMEOmniTool.MODE_PLACEMENT;
        if (!isPlacementTool && !isOmniPlacement) return;

        World world = player.world;
        PlacementConfig config = configFor(stack, world, player.ticksExisted);

        double px = player.lastTickPosX + (player.posX - player.lastTickPosX) * event.getPartialTicks();
        double py = player.lastTickPosY + (player.posY - player.lastTickPosY) * event.getPartialTicks();
        double pz = player.lastTickPosZ + (player.posZ - player.lastTickPosZ) * event.getPartialTicks();

        // Omni Tool 放置模式用配置的触及距离, ME 放置工具用当前方块交互距离
        Minecraft mc = Minecraft.getMinecraft();
        double reach = isOmniPlacement ? config.getReachDistance()
                : (mc.playerController != null ? mc.playerController.getBlockReachDistance() : 5.0);
        RayTraceResult ray = player.rayTrace(reach, event.getPartialTicks());
        if (ray == null || ray.typeOfHit != RayTraceResult.Type.BLOCK) return;

        GlStateManager.pushMatrix();
        GlStateManager.translate(-px, -py, -pz);
        GlStateManager.disableTexture2D();
        GlStateManager.disableDepth();
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ZERO);
        GlStateManager.glLineWidth(2.0f);

        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.getBuffer();
        buffer.begin(1, DefaultVertexFormats.POSITION_COLOR);

        // 线缆起点高亮
        BlockPos cableStart = config.getCableStart();
        if (cableStart != null) {
            drawBlockBox(buffer, cableStart, 0.005, 1.0f, 0.5f, 0.0f, 0.8f);
            BlockPos end = ray.getBlockPos().offset(ray.sideHit);
            for (BlockPos pos : cablePath(cableStart, end)) {
                // 起点已用橙色高亮, 跳过避免重复绘制
                if (!pos.equals(cableStart)) {
                    drawBlockBox(buffer, pos, 0.002, R, G, B, 0.4f);
                }
            }
        }

        // 批量放置预览
        if (config.getPlacementMode() == PlacementMode.BULK) {
            PlacementRestriction restriction = config.getPlacementRestriction();
            // 参数开关：禁用方向锁时按无锁预览
            if (isOmniPlacement && !OmniToolUpgrades.isParamEnabled(
                    stack, OmniToolUpgrades.PARAM_PLACEMENT_RESTRICTION)) {
                restriction = PlacementRestriction.NO_LOCK;
            }
            if (bulkPreviewVisible(player, world, ray.getBlockPos(), ray.sideHit, restriction)) {
                for (BlockPos pos : bulkPositions) {
                    drawBlockBox(buffer, pos, 0.002, R, G, B, A);
                }
            }
        }

        tessellator.draw();

        GlStateManager.glLineWidth(1.0f);
        GlStateManager.enableDepth();
        GlStateManager.enableTexture2D();
        GlStateManager.disableBlend();
        GlStateManager.popMatrix();
    }

    /**
     * 取当前手持栈的配置对象. 同一 tick 内只构造一次; 手持栈或 NBT 根标签被替换时立即重建.
     */
    private PlacementConfig configFor(ItemStack stack, World world, int tick) {
        NBTTagCompound tag = stack.getTagCompound();
        if (cachedConfig == null || tick != cachedConfigTick || world != cachedConfigWorld
                || stack != cachedConfigStack || tag != cachedConfigTag) {
            cachedConfig = new PlacementConfig(stack);
            cachedConfigStack = stack;
            cachedConfigTag = tag;
            cachedConfigWorld = world;
            cachedConfigTick = tick;
        }
        return cachedConfig;
    }

    /**
     * 批量预览是否可见; 结果按 (世界, tick, 点击位置, 面, 方向锁) 缓存, 每 tick 最多做一次目标判定与 BFS.
     */
    private boolean bulkPreviewVisible(EntityPlayer player, World world, BlockPos clicked, EnumFacing side,
                                       PlacementRestriction restriction) {
        long clickedKey = clicked.toLong();
        if (world == bulkWorld && player.ticksExisted == bulkTick && clickedKey == bulkClickedKey
                && side == bulkSide && restriction == bulkRestriction) {
            return bulkTargetVisible;
        }
        bulkWorld = world;
        bulkTick = player.ticksExisted;
        bulkClickedKey = clickedKey;
        bulkSide = side;
        bulkRestriction = restriction;
        if (PlacementTargetResolver.resolveBulk(player, world, clicked).isEmpty()) {
            bulkTargetVisible = false;
            bulkPositions = Collections.emptyList();
        } else {
            bulkTargetVisible = true;
            bulkPositions = ConstructionWandHelper.calculatePositions(world, clicked, side, restriction);
        }
        return bulkTargetVisible;
    }

    /**
     * 线缆路径; 起点/终点未变化时复用上一次计算结果.
     */
    private List<BlockPos> cablePath(BlockPos start, BlockPos end) {
        long startKey = start.toLong();
        long endKey = end.toLong();
        if (!cablePath.isEmpty() && startKey == cablePathStartKey && endKey == cablePathEndKey) {
            return cablePath;
        }
        cablePathStartKey = startKey;
        cablePathEndKey = endKey;
        cablePath = CablePlacementHelper.calculatePath(start, end);
        return cablePath;
    }

    /** 绘制一个整方块线框, 外扩量与 {@code new AxisAlignedBB(pos).grow(grow)} 等价. */
    private static void drawBlockBox(BufferBuilder buffer, BlockPos pos, double grow,
                                     float r, float g, float b, float a) {
        drawBoxEdges(buffer,
                pos.getX() - grow, pos.getY() - grow, pos.getZ() - grow,
                pos.getX() + 1 + grow, pos.getY() + 1 + grow, pos.getZ() + 1 + grow,
                r, g, b, a);
    }

    private static void drawBoxEdges(BufferBuilder buffer,
                                     double minX, double minY, double minZ,
                                     double maxX, double maxY, double maxZ,
                                     float r, float g, float b, float a) {
        // 底面
        buffer.pos(minX, minY, minZ).color(r, g, b, a).endVertex();
        buffer.pos(maxX, minY, minZ).color(r, g, b, a).endVertex();
        buffer.pos(maxX, minY, minZ).color(r, g, b, a).endVertex();
        buffer.pos(maxX, minY, maxZ).color(r, g, b, a).endVertex();
        buffer.pos(maxX, minY, maxZ).color(r, g, b, a).endVertex();
        buffer.pos(minX, minY, maxZ).color(r, g, b, a).endVertex();
        buffer.pos(minX, minY, maxZ).color(r, g, b, a).endVertex();
        buffer.pos(minX, minY, minZ).color(r, g, b, a).endVertex();

        // 顶面
        buffer.pos(minX, maxY, minZ).color(r, g, b, a).endVertex();
        buffer.pos(maxX, maxY, minZ).color(r, g, b, a).endVertex();
        buffer.pos(maxX, maxY, minZ).color(r, g, b, a).endVertex();
        buffer.pos(maxX, maxY, maxZ).color(r, g, b, a).endVertex();
        buffer.pos(maxX, maxY, maxZ).color(r, g, b, a).endVertex();
        buffer.pos(minX, maxY, maxZ).color(r, g, b, a).endVertex();
        buffer.pos(minX, maxY, maxZ).color(r, g, b, a).endVertex();
        buffer.pos(minX, maxY, minZ).color(r, g, b, a).endVertex();

        // 竖线
        buffer.pos(minX, minY, minZ).color(r, g, b, a).endVertex();
        buffer.pos(minX, maxY, minZ).color(r, g, b, a).endVertex();

        buffer.pos(maxX, minY, minZ).color(r, g, b, a).endVertex();
        buffer.pos(maxX, maxY, minZ).color(r, g, b, a).endVertex();

        buffer.pos(maxX, minY, maxZ).color(r, g, b, a).endVertex();
        buffer.pos(maxX, maxY, maxZ).color(r, g, b, a).endVertex();

        buffer.pos(minX, minY, maxZ).color(r, g, b, a).endVertex();
        buffer.pos(minX, maxY, maxZ).color(r, g, b, a).endVertex();
    }
}

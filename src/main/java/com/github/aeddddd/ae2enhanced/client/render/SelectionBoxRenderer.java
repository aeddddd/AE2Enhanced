package com.github.aeddddd.ae2enhanced.client.render;

import com.github.aeddddd.ae2enhanced.item.ItemUniversalMemoryCard;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

import java.util.List;

/**
 * 通用内存卡选取方块的客户端边框高亮渲染.
 */
@SideOnly(Side.CLIENT)
public class SelectionBoxRenderer {

    private static final float R = 0x3A / 255.0f;
    private static final float G = 0x8E / 255.0f;
    private static final float B = 0xBF / 255.0f;
    private static final float A = 0.8f;
    private static final double MAX_DISTANCE_SQ = 32.0 * 32.0;

    @SubscribeEvent
    public void onRenderWorldLast(RenderWorldLastEvent event) {
        EntityPlayer player = Minecraft.getMinecraft().player;
        if (player == null) return;

        ItemStack stack = player.getHeldItemMainhand();
        if (!(stack.getItem() instanceof ItemUniversalMemoryCard)) return;

        List<ItemUniversalMemoryCard.SelectionEntry> selections = ItemUniversalMemoryCard.getSelections(stack);
        if (selections.isEmpty()) return;

        World world = player.world;
        int dim = world.provider.getDimension();

        double[] camera = RenderHelper.cameraPosition(player, event.getPartialTicks());
        double px = camera[0];
        double py = camera[1];
        double pz = camera[2];

        RenderHelper.beginWireframe(px, py, pz, 2.0f);

        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.getBuffer();
        buffer.begin(1, DefaultVertexFormats.POSITION_COLOR);

        for (ItemUniversalMemoryCard.SelectionEntry entry : selections) {
            if (entry.dim != dim) continue;
            if (!world.isBlockLoaded(entry.pos)) continue;

            double dx = entry.pos.getX() + 0.5 - px;
            double dy = entry.pos.getY() + 0.5 - py;
            double dz = entry.pos.getZ() + 0.5 - pz;
            if (dx * dx + dy * dy + dz * dz > MAX_DISTANCE_SQ) continue;

            AxisAlignedBB bb = new AxisAlignedBB(entry.pos).grow(0.002);
            RenderHelper.drawBoxEdges(buffer, bb, R, G, B, A);
        }

        tessellator.draw();
        RenderHelper.endWireframe();
    }
}

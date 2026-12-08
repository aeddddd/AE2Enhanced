package com.github.aeddddd.ae2enhanced.gui;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.network.IGuiHandler;
import net.minecraftforge.fml.relauncher.Side;

/** 旧 FML GUI 入口；ID 与编码规则统一以 GuiCatalog 为准。 */
public final class GuiHandler implements IGuiHandler {

    @Override
    public Object getServerGuiElement(int id, EntityPlayer player, World world, int x, int y, int z) {
        IGuiHandler endpoint = GuiEndpointRegistry.endpoint(Side.SERVER);
        return endpoint == null ? null : endpoint.getServerGuiElement(id, player, world, x, y, z);
    }

    @Override
    public Object getClientGuiElement(int id, EntityPlayer player, World world, int x, int y, int z) {
        IGuiHandler endpoint = GuiEndpointRegistry.endpoint(Side.CLIENT);
        return endpoint == null ? null : endpoint.getClientGuiElement(id, player, world, x, y, z);
    }
}

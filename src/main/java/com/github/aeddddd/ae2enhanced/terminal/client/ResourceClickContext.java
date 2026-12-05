package com.github.aeddddd.ae2enhanced.terminal.client;

import appeng.client.gui.AEBaseGui;
import appeng.client.me.SlotME;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.ClickType;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/**
 * 资源终端点击上下文.
 */
@SideOnly(Side.CLIENT)
public class ResourceClickContext {

    public final SlotME slot;
    public final int mouseButton;
    public final ClickType clickType;
    public final EntityPlayer player;

    public ResourceClickContext(AEBaseGui gui, SlotME slot, int slotId, int mouseButton, ClickType clickType) {
        this.slot = slot;
        this.mouseButton = mouseButton;
        this.clickType = clickType;
        this.player = gui.mc.player;
    }
}

package com.github.aeddddd.ae2enhanced.terminal.client;

import appeng.api.storage.data.IAEItemStack;
import appeng.client.gui.AEBaseGui;
import appeng.client.me.SlotME;
import com.github.aeddddd.ae2enhanced.terminal.ResourceTerminalHandlerRegistry;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

import java.util.List;

/**
 * 非物品资源终端交互的统一桥接入口.
 * <p>
 * 无 TII 时，所有 RF/Mana/Starlight 的终端点击、tooltip、容器交互都通过本类分发到
 * 对应的 {@link IResourceTerminalHandler}。本类只允许在客户端加载；服务端发包走
 * {@code terminal.ResourceTerminalActions}.
 * </p>
 */
@SideOnly(Side.CLIENT)
public final class UnifiedResourceTerminalBridge {

    private UnifiedResourceTerminalBridge() {}

    /**
     * 客户端点击入口.
     *
     * @return true 表示已处理
     */
    public static boolean onHandleMouseClick(AEBaseGui gui, Slot slot,
                                             int slotId, int mouseButton,
                                             ClickType clickType) {
        if (!(slot instanceof SlotME)) {
            return false;
        }
        SlotME s = (SlotME) slot;
        ResourceClickContext ctx = new ResourceClickContext(gui, s, slotId, mouseButton, clickType);

        // 优先让槽位资源处理器处理（空手持资源槽点击、手持数据包物品等）
        IAEItemStack aeStack = s.getAEStack();
        if (aeStack != null) {
            IResourceTerminalHandler handler = ResourceTerminalHandlerRegistry.findForStack(aeStack);
            if (handler != null && handler.handleClick(ctx)) {
                return true;
            }
        }

        // 其次按手持物品处理（容器填充/排空、数据包物品存入）
        ItemStack held = gui.mc.player.inventory.getItemStack();
        if (!held.isEmpty()) {
            IResourceTerminalHandler handler = ResourceTerminalHandlerRegistry.findForHeldItem(held);
            if (handler != null && handler.handleClick(ctx)) {
                return true;
            }
        }

        return false;
    }

    /**
     * 客户端 tooltip 入口.
     *
     * @return true 表示已处理
     */
    public static boolean onRenderHoveredToolTip(GuiContainer gui, Slot slot, int mouseX, int mouseY) {
        if (!(slot instanceof SlotME)) {
            return false;
        }
        SlotME s = (SlotME) slot;

        ItemStack held = gui.mc.player.inventory.getItemStack();
        if (!held.isEmpty()) {
            IResourceTerminalHandler handler = ResourceTerminalHandlerRegistry.findForHeldItem(held);
            if (handler != null) {
                List<String> tooltip = handler.getContainerTooltip(held);
                if (tooltip != null && !tooltip.isEmpty()) {
                    gui.drawHoveringText(tooltip, mouseX, mouseY);
                    return true;
                }
            }
        }

        IAEItemStack aeStack = s.getAEStack();
        if (aeStack != null) {
            IResourceTerminalHandler handler = ResourceTerminalHandlerRegistry.findForStack(aeStack);
            if (handler != null) {
                List<String> tooltip = handler.getTooltip(aeStack);
                if (tooltip != null && !tooltip.isEmpty()) {
                    gui.drawHoveringText(tooltip, mouseX, mouseY);
                    return true;
                }
            }
        }

        return false;
    }
}

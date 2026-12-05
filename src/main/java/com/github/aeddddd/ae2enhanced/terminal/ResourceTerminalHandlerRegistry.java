package com.github.aeddddd.ae2enhanced.terminal;

import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.terminal.client.EnergyTerminalHandler;
import com.github.aeddddd.ae2enhanced.terminal.client.IResourceTerminalHandler;
import com.github.aeddddd.ae2enhanced.terminal.client.ManaTerminalHandler;
import com.github.aeddddd.ae2enhanced.terminal.client.StarlightTerminalHandler;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 资源终端处理器注册表.
 *
 * <p>入口只被客户端点击/tooltip 桥调用，专用服不会加载；服务端动作处理见
 * {@link ResourceTerminalActions} 与 {@link UnifiedResourceTerminalServer}.</p>
 */
@SideOnly(Side.CLIENT)
public final class ResourceTerminalHandlerRegistry {

    private static final List<IResourceTerminalHandler> HANDLERS = new ArrayList<>();

    static {
        com.github.aeddddd.ae2enhanced.config.BootConfig boot =
                com.github.aeddddd.ae2enhanced.config.BootConfig.current();
        if (boot.channelEnabled("energy")) {
            register(new EnergyTerminalHandler());
        }
        if (boot.channelEnabled("mana") && boot.integrationEnabled("botania")) {
            register(new ManaTerminalHandler());
        }
        if (boot.channelEnabled("starlight")) {
            register(new StarlightTerminalHandler());
        }
    }

    private ResourceTerminalHandlerRegistry() {}

    public static void register(IResourceTerminalHandler handler) {
        if (handler != null) {
            HANDLERS.add(handler);
        }
    }

    public static List<IResourceTerminalHandler> getHandlers() {
        return Collections.unmodifiableList(HANDLERS);
    }

    /**
     * 查找能处理该 AE 堆叠的处理器.
     */
    public static IResourceTerminalHandler findForStack(IAEItemStack aeStack) {
        if (aeStack == null) return null;
        for (IResourceTerminalHandler handler : HANDLERS) {
            if (handler.isResourceStack(aeStack)) {
                return handler;
            }
        }
        return null;
    }

    /**
     * 查找能处理该手持物品的处理器（数据包物品或容器）.
     */
    public static IResourceTerminalHandler findForHeldItem(ItemStack held) {
        if (held == null || held.isEmpty()) return null;
        for (IResourceTerminalHandler handler : HANDLERS) {
            if (handler.isPacketItem(held) || handler.isContainer(held)) {
                return handler;
            }
        }
        return null;
    }
}

package com.github.aeddddd.ae2enhanced.client.gui;

import appeng.container.implementations.ContainerMEMonitorable;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.network.packet.PacketTerminalHugeRequest;
import com.github.aeddddd.ae2enhanced.storage.HugeTerminalAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.inventory.Container;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/** 终端打开期间低频请求精确数量；非 ME 容器不发包。 */
public final class TerminalHugeRequester {

    private static final int REFRESH_TICKS = 40;
    private static int windowId = Integer.MIN_VALUE;
    private static int cooldown;
    private static int requestId;

    private TerminalHugeRequester() {
    }

    @SideOnly(Side.CLIENT)
    public static final class TickHandler {
        @SubscribeEvent
        public void onClientTick(TickEvent.ClientTickEvent event) {
            if (event.phase == TickEvent.Phase.END) {
                TerminalHugeRequester.tick();
            }
        }
    }

    public static void tick() {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (minecraft.player == null) {
            return;
        }
        Container open = minecraft.player.openContainer;
        if (!(open instanceof ContainerMEMonitorable) && !(open instanceof HugeTerminalAccess)) {
            reset();
            return;
        }
        int current = open.windowId;
        if (current != windowId) {
            windowId = current;
            HugeStackLabels.clearSession();
            cooldown = 0;
        }
        if (cooldown-- > 0) {
            return;
        }
        cooldown = REFRESH_TICKS;
        AE2Enhanced.network.sendToServer(new PacketTerminalHugeRequest(current, ++requestId));
    }

    private static void reset() {
        if (windowId != Integer.MIN_VALUE) {
            windowId = Integer.MIN_VALUE;
            HugeStackLabels.clearSession();
        }
    }
}

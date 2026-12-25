package com.github.aeddddd.ae2enhanced.tile.network;

import com.github.aeddddd.ae2enhanced.config.ServerConfig;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/**
 * 无线频道连接的定时验证任务.
 *
 * <p>每 {@link ServerConfig.WirelessChannel#reconnectIntervalTicks} tick
 * 校验现有连接，再重试仍持有绑定卡的已加载接收端，包括首次建连失败的设备。</p>
 */
public class WirelessChannelTickHandler {

    private int tickCounter = 0;

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        int interval = ServerConfig.current().wirelessChannel.reconnectIntervalTicks;
        if (interval <= 0) return;

        tickCounter++;
        if (tickCounter >= interval) {
            tickCounter = 0;
            WirelessChannelConnectionHelper.validateAllConnections();
        }
    }
}

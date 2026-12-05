package com.github.aeddddd.ae2enhanced.dimension;

import net.minecraft.entity.player.EntityPlayerMP;

import java.util.function.BiConsumer;

/** 维度侧团队快照出站端口，避免维度业务直接依赖网络包实现。 */
public final class PrivateDimensionTeamInfoSender {
    private static volatile BiConsumer<PrivateDimensionTeamInfo, EntityPlayerMP> sender =
            (info, player) -> {
                throw new IllegalStateException("Private dimension team info sender is not registered");
            };

    private PrivateDimensionTeamInfoSender() {
    }

    public static void register(BiConsumer<PrivateDimensionTeamInfo, EntityPlayerMP> newSender) {
        if (newSender == null) {
            throw new NullPointerException("newSender");
        }
        sender = newSender;
    }

    public static void sendTo(PrivateDimensionTeamInfo info, EntityPlayerMP player) {
        sender.accept(info, player);
    }
}

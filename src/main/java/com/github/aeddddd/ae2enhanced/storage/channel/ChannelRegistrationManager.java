package com.github.aeddddd.ae2enhanced.storage.channel;

import appeng.api.AEApi;
import appeng.api.storage.IStorageChannel;
import com.github.aeddddd.ae2enhanced.storage.ExternalStorageChannels;
import com.github.aeddddd.ae2enhanced.storage.energy.EnergyStorageChannel;
import com.github.aeddddd.ae2enhanced.storage.energy.IEnergyStorageChannel;
import com.github.aeddddd.ae2enhanced.storage.mana.IManaStorageChannel;
import com.github.aeddddd.ae2enhanced.storage.mana.ManaStorageChannel;
import com.github.aeddddd.ae2enhanced.storage.starlight.IStarlightStorageChannel;
import com.github.aeddddd.ae2enhanced.storage.starlight.StarlightStorageChannel;
import net.minecraftforge.fml.common.Loader;

/**
 * 存储通道注册管理器.
 * <p>
 * 根据 {@link ExternalStorageChannels} 端口以及 Forge 的 mod 加载状态,
 * 决定是否为 RF/Mana/Starlight 注册 AE2E 自有存储通道,避免与外部通道重复注册.
 * </p>
 */
public final class ChannelRegistrationManager {

    private static IStorageChannel<?> registeredEnergyChannel;
    private static IStorageChannel<?> registeredManaChannel;
    private static IStorageChannel<?> registeredStarlightChannel;

    private ChannelRegistrationManager() {
    }

    /**
     * 注册所有 AE2E 负责的存储通道.
     * 外部通道已存在时,本方法不再重复注册对应类型.
     */
    public static void registerChannels() {
        com.github.aeddddd.ae2enhanced.config.BootConfig boot =
                com.github.aeddddd.ae2enhanced.config.BootConfig.current();
        if (boot.channelEnabled("energy") && boot.internalChannelAllowed("energy")
                && !ExternalStorageChannels.isAvailable(ExternalStorageChannels.Kind.ENERGY)) {
            EnergyStorageChannel channel = new EnergyStorageChannel();
            AEApi.instance().storage().registerStorageChannel(IEnergyStorageChannel.class, channel);
            registeredEnergyChannel = channel;
        } else {
            registeredEnergyChannel = null;
        }

        if (!boot.channelEnabled("mana") || !boot.internalChannelAllowed("mana")
                || ExternalStorageChannels.isAvailable(ExternalStorageChannels.Kind.MANA)) {
            registeredManaChannel = null;
        } else if (Loader.isModLoaded("botania") && boot.integrationEnabled("botania")) {
            ManaStorageChannel channel = new ManaStorageChannel();
            AEApi.instance().storage().registerStorageChannel(IManaStorageChannel.class, channel);
            registeredManaChannel = channel;
        } else {
            registeredManaChannel = null;
        }

        if (boot.channelEnabled("starlight") && boot.integrationEnabled("astralsorcery")
                && Loader.isModLoaded("astralsorcery")) {
            StarlightStorageChannel channel = new StarlightStorageChannel();
            AEApi.instance().storage().registerStorageChannel(IStarlightStorageChannel.class, channel);
            registeredStarlightChannel = channel;
        } else {
            registeredStarlightChannel = null;
        }
    }

    /**
     * 判断给定通道是否为当前生效的能量通道(外部或 AE2E 自有).
     */
    public static boolean isEnergyChannel(IStorageChannel<?> channel) {
        if (channel == null || !com.github.aeddddd.ae2enhanced.config.BootConfig.current().channelEnabled("energy")) {
            return false;
        }
        if (ExternalStorageChannels.isAvailable(ExternalStorageChannels.Kind.ENERGY)) {
            return channel == ExternalStorageChannels.channel(ExternalStorageChannels.Kind.ENERGY);
        }
        return channel == registeredEnergyChannel;
    }

    /**
     * 判断给定通道是否为当前生效的 Mana 通道(外部或 AE2E 自有).
     */
    public static boolean isManaChannel(IStorageChannel<?> channel) {
        if (channel == null || !com.github.aeddddd.ae2enhanced.config.BootConfig.current().channelEnabled("mana")) {
            return false;
        }
        if (ExternalStorageChannels.isAvailable(ExternalStorageChannels.Kind.MANA)) {
            return channel == ExternalStorageChannels.channel(ExternalStorageChannels.Kind.MANA);
        }
        return channel == registeredManaChannel;
    }

    /**
     * 判断给定通道是否为当前生效的 Starlight 通道.
     */
    public static boolean isStarlightChannel(IStorageChannel<?> channel) {
        if (channel == null) {
            return false;
        }
        return channel == registeredStarlightChannel;
    }
}

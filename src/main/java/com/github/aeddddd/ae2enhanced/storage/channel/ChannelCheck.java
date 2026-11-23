package com.github.aeddddd.ae2enhanced.storage.channel;

import appeng.api.AEApi;
import appeng.api.storage.IStorageChannel;
import appeng.api.storage.data.IAEStack;
import com.github.aeddddd.ae2enhanced.observation.CheckObservation;
import com.github.aeddddd.ae2enhanced.observation.ObservationCheck;
import com.github.aeddddd.ae2enhanced.storage.ExternalStorageChannels;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.common.Loader;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 存储通道注册完整性检查.
 *
 * <p>核对逻辑（与 {@link ChannelRegistrationManager#registerChannels()} 的注册条件一致）：</p>
 * <ul>
 *   <li>能量通道：必须存在（AE2E 自注册或 Flux Applied 外部通道）</li>
 *   <li>Mana 通道：Botania 或 Botania_Applie 存在时应注册</li>
 *   <li>Starlight 通道：Astral Sorcery 存在时应注册</li>
 *   <li>气体/源质通道：由外部 mod（mekeng/thaumicenergistics）提供，仅按类名报告存在性</li>
 * </ul>
 */
public final class ChannelCheck implements ObservationCheck {

    private static final String KEY_PREFIX = "chat.ae2enhanced.check.channels.";

    @Override
    public String name() {
        return "channels";
    }

    @Override
    public String displayName() {
        return KEY_PREFIX + "name";
    }

    @Override
    public void run(MinecraftServer server, List<CheckObservation> out) {
        try {
            Collection<IStorageChannel<? extends IAEStack<?>>> channels =
                    AEApi.instance().storage().storageChannels();
            List<String> names = new ArrayList<>();
            boolean hasEnergy = false;
            boolean hasMana = false;
            boolean hasStarlight = false;
            boolean hasGas = false;
            boolean hasEssentia = false;
            for (IStorageChannel<?> channel : channels) {
                String className = channel.getClass().getName();
                names.add(className);
                if (ChannelRegistrationManager.isEnergyChannel(channel)) hasEnergy = true;
                if (ChannelRegistrationManager.isManaChannel(channel)) hasMana = true;
                if (ChannelRegistrationManager.isStarlightChannel(channel)) hasStarlight = true;
                String lower = className.toLowerCase();
                if (lower.contains("gas")) hasGas = true;
                if (lower.contains("essentia")) hasEssentia = true;
            }
            out.add(CheckObservation.ok(KEY_PREFIX + "registered", channels.size(), names));

            // 通道禁用时不报告缺失；启用时才校验提供方是否实际注册
            com.github.aeddddd.ae2enhanced.config.BootConfig boot =
                    com.github.aeddddd.ae2enhanced.config.BootConfig.current();
            if (boot.channelEnabled("energy") && !hasEnergy) {
                out.add(CheckObservation.error(KEY_PREFIX + "energy_missing"));
            }
            boolean manaExpected = boot.channelEnabled("mana")
                    && (ExternalStorageChannels.isAvailable(ExternalStorageChannels.Kind.MANA)
                    || (Loader.isModLoaded("botania") && boot.integrationEnabled("botania")));
            if (manaExpected && !hasMana) {
                out.add(CheckObservation.error(KEY_PREFIX + "mana_missing"));
            } else if (!manaExpected && hasMana) {
                out.add(CheckObservation.warn(KEY_PREFIX + "mana_unexpected"));
            }
            boolean starlightExpected = boot.channelEnabled("starlight")
                    && boot.integrationEnabled("astralsorcery") && Loader.isModLoaded("astralsorcery");
            if (starlightExpected && !hasStarlight) {
                out.add(CheckObservation.error(KEY_PREFIX + "starlight_missing"));
            } else if (!starlightExpected && hasStarlight) {
                out.add(CheckObservation.warn(KEY_PREFIX + "starlight_unexpected"));
            }
            if (Loader.isModLoaded("mekeng") && boot.integrationEnabled("mekanism")
                    && boot.channelEnabled("gas")) {
                out.add(hasGas
                        ? CheckObservation.ok(KEY_PREFIX + "gas_ok")
                        : CheckObservation.error(KEY_PREFIX + "gas_missing"));
            }
            if (Loader.isModLoaded("thaumicenergistics") && boot.integrationEnabled("thaumcraft")
                    && boot.channelEnabled("essentia")) {
                out.add(hasEssentia
                        ? CheckObservation.ok(KEY_PREFIX + "essentia_ok")
                        : CheckObservation.error(KEY_PREFIX + "essentia_missing"));
            }
        } catch (Exception e) {
            out.add(CheckObservation.error(KEY_PREFIX + "exception", String.valueOf(e)));
        }
    }
}

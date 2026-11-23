package com.github.aeddddd.ae2enhanced.mixin;

import com.github.aeddddd.ae2enhanced.util.compat.Ae2fcCompat;
import net.minecraftforge.fml.common.Loader;
import zone.rong.mixinbooter.ILateMixinLoader;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Late Mixin 加载器；通用兜底与可选联动配置严格分离。 */
public class LateMixinLoader implements ILateMixinLoader {

    private static boolean isMekCeuV10() {
        return com.github.aeddddd.ae2enhanced.integration.BootstrapCapabilities.hasMekCeuV10();
    }

    @Override
    public List<String> getMixinConfigs() {
        net.minecraftforge.common.config.ConfigManager.sync("ae2enhanced",
                net.minecraftforge.common.config.Config.Type.INSTANCE);
        return selectConfigs(com.github.aeddddd.ae2enhanced.config.BootConfig.capture());
    }

    List<String> selectConfigs(com.github.aeddddd.ae2enhanced.config.BootConfig boot) {
        List<String> configs = new ArrayList<>(Arrays.asList(
                "mixins.ae2enhanced.late.json",
                "mixins.ae2enhanced.late.access.json",
                "mixins.ae2enhanced.late.storage-access.json",
                "mixins.ae2enhanced.late.client-access.json",
                "mixins.ae2enhanced.late.tii.json"));
        if (boot.integrationEnabled("tii")) {
            configs.add("mixins.ae2enhanced.late.tii-compat.json");
        }
        if (boot.integrationEnabled("thaumcraft") && boot.channelEnabled("essentia")) {
            configs.add("mixins.ae2enhanced.late.thaumic.json");
        }
        if (!Ae2fcCompat.AE2FC_LOADED) {
            configs.add("mixins.ae2enhanced.late.vanillaadaptor.json");
        } else if (Ae2fcCompat.AE2FC_WRAP_CACHE_SUPPORTED) {
            configs.add("mixins.ae2enhanced.late.ae2fc.json");
        }
        if (Loader.isModLoaded("storagedrawers")) {
            configs.add("mixins.ae2enhanced.late.sd.json");
        }
        if (Loader.isModLoaded("cells")) {
            configs.add("mixins.ae2enhanced.late.cells.json");
        }
        if (Loader.isModLoaded("thermalexpansion")) {
            configs.add("mixins.ae2enhanced.late.thermal.json");
        }
        if (Loader.isModLoaded("mekanism") && boot.integrationEnabled("mekanism")) {
            configs.add(isMekCeuV10()
                    ? "mixins.ae2enhanced.late.mekceuv10.json"
                    : "mixins.ae2enhanced.late.mekanism.json");
        }
        if (Loader.isModLoaded("techreborn")) {
            configs.add("mixins.ae2enhanced.late.techreborn.json");
        }
        if (Loader.isModLoaded("enderio")) {
            configs.add("mixins.ae2enhanced.late.eio.json");
        }
        if (Loader.isModLoaded("industrialforegoing")) {
            configs.add("mixins.ae2enhanced.late.industrialforegoing.json");
        }
        if (Loader.isModLoaded("nuclearcraft")) {
            configs.add("mixins.ae2enhanced.late.nuclearcraft.json");
        }
        if (Loader.isModLoaded("thaumcraft") && boot.integrationEnabled("thaumcraft")) {
            configs.add("mixins.ae2enhanced.late.thaumcraft.json");
        }
        if (Loader.isModLoaded("botania") && boot.integrationEnabled("botania")) {
            configs.add("mixins.ae2enhanced.late.botania.json");
        }
        if (Loader.isModLoaded("modularmachinery")) {
            configs.add("mixins.ae2enhanced.late.mmce.json");
        }
        return configs;
    }
}

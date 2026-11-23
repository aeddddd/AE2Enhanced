package com.github.aeddddd.ae2enhanced.mixin;

import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;
import zone.rong.mixinbooter.Context;
import zone.rong.mixinbooter.IEarlyMixinLoader;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Coremod 空壳与原生类 Early Mixin 注册入口。 */
@IFMLLoadingPlugin.MCVersion(ForgeVersion.mcVersion)
@IFMLLoadingPlugin.Name("AE2EnhancedMixinPlugin")
public class AssemblyMixinPlugin implements IFMLLoadingPlugin, IEarlyMixinLoader {

    private static final String CONFIG_EARLY = "mixins.ae2enhanced.early.json";
    private static final String CONFIG_EARLY_RING = "mixins.ae2enhanced.late.ring.json";

    @Override
    public List<String> getMixinConfigs() {
        return Arrays.asList(CONFIG_EARLY, CONFIG_EARLY_RING);
    }

    @Override
    public boolean shouldMixinConfigQueue(Context context) {
        return true;
    }

    @Override
    public String[] getASMTransformerClass() {
        return new String[0];
    }

    @Override
    public String getModContainerClass() {
        return null;
    }

    @Nullable
    @Override
    public String getSetupClass() {
        return null;
    }

    @Override
    public void injectData(Map<String, Object> data) {
    }

    @Override
    public String getAccessTransformerClass() {
        return null;
    }
}

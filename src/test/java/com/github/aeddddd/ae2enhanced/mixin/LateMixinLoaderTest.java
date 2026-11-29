package com.github.aeddddd.ae2enhanced.mixin;

import com.github.aeddddd.ae2enhanced.config.BootConfig;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LateMixinLoaderTest {

    @BeforeAll
    static void boot() {
        com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap.boot();
    }

    @Test
    void disabledIntegrationsAndChannelsDoNotSelectTheirConditionalConfigs() {
        BootConfig.Integrations integrations = new BootConfig.Integrations(
                false, false, false, false, false, false, false);
        BootConfig.StorageChannels channels = new BootConfig.StorageChannels(
                false, false, false, false, false, false,
                BootConfig.ChannelProvider.EXTERNAL, BootConfig.ChannelProvider.EXTERNAL);
        BootConfig config = new BootConfig(false, integrations, channels);

        List<String> selected = new LateMixinLoader().selectConfigs(config);
        assertThat(selected).contains(
                "mixins.ae2enhanced.late.json",
                "mixins.ae2enhanced.late.access.json",
                "mixins.ae2enhanced.late.storage-access.json",
                "mixins.ae2enhanced.late.client-access.json",
                "mixins.ae2enhanced.late.tii.json");
        assertThat(selected).doesNotContain(
                "mixins.ae2enhanced.late.tii-compat.json",
                "mixins.ae2enhanced.late.thaumic.json",
                "mixins.ae2enhanced.late.mekanism.json",
                "mixins.ae2enhanced.late.thaumcraft.json",
                "mixins.ae2enhanced.late.botania.json",
                "mixins.ae2enhanced.late.projecte.json",
                "mixins.ae2enhanced.late.cellterminal.json");
    }

    @Test
    void enabledIntegrationsKeepTheirConditionalConfigs() {
        BootConfig config = new BootConfig(true);
        List<String> selected = new LateMixinLoader().selectConfigs(config);
        assertThat(selected).contains(
                "mixins.ae2enhanced.late.tii-compat.json",
                "mixins.ae2enhanced.late.thaumic.json");
        assertThat(selected).doesNotContain(
                "mixins.ae2enhanced.late.projecte.json",
                "mixins.ae2enhanced.late.cellterminal.json");
    }
}

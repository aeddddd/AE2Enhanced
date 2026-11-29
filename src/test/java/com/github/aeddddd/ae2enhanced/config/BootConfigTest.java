package com.github.aeddddd.ae2enhanced.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BootConfigTest {

    private static void assertThatconfigDoesNotDisableUnrelatedMods(BootConfig config) {
        assertThat(config.integrationEnabled("thaumcraft")).isTrue();
        assertThat(config.integrationEnabled("botania")).isTrue();
        assertThat(config.integrationEnabled("tii")).isTrue();
        assertThat(config.integrationEnabled("crafttweaker")).isTrue();
    }

    @Test
    void defaultsPreserveExistingAutoDetection() {
        BootConfig config = new BootConfig(true);
        assertThat(config.integrationEnabled("mekanism")).isTrue();
        assertThat(config.integrationEnabled("ftblib")).isTrue();
        assertThat(config.channelEnabled("energy")).isTrue();
        assertThat(config.externalChannelAllowed("energy")).isTrue();
        assertThat(config.internalChannelAllowed("mana")).isTrue();
        assertThat(config.externalChannelRequired("energy")).isFalse();
    }

    @Test
    void integrationAndChannelSwitchesAreIndependent() {
        BootConfig.Integrations integrations = new BootConfig.Integrations(
                false, true, true, false, true, false, true);
        BootConfig.StorageChannels channels = new BootConfig.StorageChannels(
                false, true, false, false, true, false,
                BootConfig.ChannelProvider.EXTERNAL, BootConfig.ChannelProvider.INTERNAL);
        BootConfig config = new BootConfig(true, integrations, channels);

        assertThat(config.integrationEnabled("mekeng")).isFalse();
        assertThat(config.integrationEnabled("projecte")).isFalse();
        assertThatconfigDoesNotDisableUnrelatedMods(config);
        assertThat(config.channelEnabled("energy")).isFalse();
        assertThat(config.channelEnabled("starlight")).isFalse();
        assertThat(config.channelEnabled("gas")).isFalse();
        assertThat(config.channelEnabled("mana")).isTrue();
        assertThat(config.externalChannelAllowed("energy")).isTrue();
        assertThat(config.internalChannelAllowed("energy")).isFalse();
        assertThat(config.externalChannelRequired("energy")).isTrue();
        assertThat(config.externalChannelAllowed("mana")).isFalse();
        assertThat(config.internalChannelAllowed("mana")).isTrue();
    }

    @Test
    void captureUsesTheSameForgeFieldsAsTheFrozenSnapshot() {
        boolean mekanism = AE2EnhancedConfig.compatibility.integrations.mekanism;
        boolean botania = AE2EnhancedConfig.compatibility.integrations.botania;
        boolean projecte = AE2EnhancedConfig.compatibility.integrations.projecte;
        boolean tii = AE2EnhancedConfig.compatibility.integrations.tii;
        String energyProvider = AE2EnhancedConfig.compatibility.storageChannels.energyProvider;
        try {
            AE2EnhancedConfig.compatibility.integrations.mekanism = false;
            AE2EnhancedConfig.compatibility.integrations.botania = false;
            AE2EnhancedConfig.compatibility.integrations.projecte = false;
            AE2EnhancedConfig.compatibility.integrations.tii = false;
            AE2EnhancedConfig.compatibility.storageChannels.energyProvider = "EXTERNAL";
            BootConfig config = BootConfig.capture();
            assertThat(config.integrationEnabled("mekanism")).isFalse();
            assertThat(config.integrationEnabled("botania")).isFalse();
            assertThat(config.integrationEnabled("projecte")).isFalse();
            assertThat(config.integrationEnabled("tii")).isFalse();
            assertThat(config.externalChannelRequired("energy")).isTrue();
        } finally {
            AE2EnhancedConfig.compatibility.integrations.mekanism = mekanism;
            AE2EnhancedConfig.compatibility.integrations.botania = botania;
            AE2EnhancedConfig.compatibility.integrations.projecte = projecte;
            AE2EnhancedConfig.compatibility.integrations.tii = tii;
            AE2EnhancedConfig.compatibility.storageChannels.energyProvider = energyProvider;
        }
    }

    @Test
    void providerParserFallsBackToAutoForInvalidValues() {
        assertThat(BootConfig.ChannelProvider.parse("external")).isEqualTo(BootConfig.ChannelProvider.EXTERNAL);
        assertThat(BootConfig.ChannelProvider.parse(" INTERNAL ")).isEqualTo(BootConfig.ChannelProvider.INTERNAL);
        assertThat(BootConfig.ChannelProvider.parse("invalid")).isEqualTo(BootConfig.ChannelProvider.AUTO);
        assertThat(BootConfig.ChannelProvider.parse(null)).isEqualTo(BootConfig.ChannelProvider.AUTO);
    }
}

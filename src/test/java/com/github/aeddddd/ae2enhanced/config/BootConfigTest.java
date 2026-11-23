package com.github.aeddddd.ae2enhanced.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BootConfigTest {

    private static void assertThatconfigDoesNotDisableUnrelatedMods(BootConfig config) {
        assertThat(config.integrationEnabled("thaumcraft")).isTrue();
        assertThat(config.integrationEnabled("botania")).isTrue();
        assertThat(config.integrationEnabled("astralsorcery")).isTrue();
        assertThat(config.integrationEnabled("tii")).isTrue();
        assertThat(config.integrationEnabled("crafttweaker")).isTrue();
    }

    @Test
    void defaultsPreserveExistingAutoDetection() {
        BootConfig config = new BootConfig(true, true, true, true, true);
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
                false, true, false, true, false, true, false, true, false, true);
        BootConfig.StorageChannels channels = new BootConfig.StorageChannels(
                false, true, false, false, true, false,
                BootConfig.ChannelProvider.EXTERNAL, BootConfig.ChannelProvider.INTERNAL);
        BootConfig config = new BootConfig(true, true, true, true, true, integrations, channels);

        assertThat(config.integrationEnabled("mekeng")).isFalse();
        assertThat(config.integrationEnabled("fluxapplied")).isFalse();
        assertThat(config.integrationEnabled("botaniaapplie")).isFalse();
        assertThatconfigDoesNotDisableUnrelatedMods(config);
        assertThat(config.channelEnabled("energy")).isFalse();
        assertThat(config.channelEnabled("starlight")).isFalse();
        assertThat(config.channelEnabled("gas")).isFalse();
        assertThat(config.channelEnabled("mana")).isTrue();
        assertThat(config.externalChannelAllowed("energy")).isFalse();
        assertThat(config.internalChannelAllowed("energy")).isFalse();
        assertThat(config.externalChannelRequired("energy")).isTrue();
        assertThat(config.externalChannelAllowed("mana")).isFalse();
        assertThat(config.internalChannelAllowed("mana")).isTrue();
    }

    @Test
    void captureUsesTheSameForgeFieldsAsTheFrozenSnapshot() {
        boolean mekanism = AE2EnhancedConfig.integrations.mekanism;
        boolean flux = AE2EnhancedConfig.integrations.fluxApplied;
        boolean botaniaApplie = AE2EnhancedConfig.integrations.botaniaApplie;
        boolean astral = AE2EnhancedConfig.integrations.astralSorcery;
        boolean projecte = AE2EnhancedConfig.integrations.projecte;
        boolean tii = AE2EnhancedConfig.integrations.tii;
        String energyProvider = AE2EnhancedConfig.storageChannels.energyProvider;
        try {
            AE2EnhancedConfig.integrations.mekanism = false;
            AE2EnhancedConfig.integrations.fluxApplied = false;
            AE2EnhancedConfig.integrations.botaniaApplie = false;
            AE2EnhancedConfig.integrations.astralSorcery = false;
            AE2EnhancedConfig.integrations.projecte = false;
            AE2EnhancedConfig.integrations.tii = false;
            AE2EnhancedConfig.storageChannels.energyProvider = "EXTERNAL";
            BootConfig config = BootConfig.capture();
            assertThat(config.integrationEnabled("mekanism")).isFalse();
            assertThat(config.integrationEnabled("fluxapplied")).isFalse();
            assertThat(config.integrationEnabled("botaniaapplie")).isFalse();
            assertThat(config.integrationEnabled("astralsorcery")).isFalse();
            assertThat(config.integrationEnabled("projecte")).isFalse();
            assertThat(config.integrationEnabled("tii")).isFalse();
            assertThat(config.externalChannelRequired("energy")).isTrue();
        } finally {
            AE2EnhancedConfig.integrations.mekanism = mekanism;
            AE2EnhancedConfig.integrations.fluxApplied = flux;
            AE2EnhancedConfig.integrations.botaniaApplie = botaniaApplie;
            AE2EnhancedConfig.integrations.astralSorcery = astral;
            AE2EnhancedConfig.integrations.projecte = projecte;
            AE2EnhancedConfig.integrations.tii = tii;
            AE2EnhancedConfig.storageChannels.energyProvider = energyProvider;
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

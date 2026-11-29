package com.github.aeddddd.ae2enhanced.config;

import java.util.Locale;
import java.util.Optional;

/** 启动期一次性冻结的条件开关；early Mixin 与 preInit 共用同一份快照。 */
public final class BootConfig {
    private static volatile BootConfig earlySnapshot;

    public final boolean emcInterfaceEnabled;
    public final Integrations integrations;
    public final StorageChannels storageChannels;

    public BootConfig(boolean emcInterfaceEnabled) {
        this(emcInterfaceEnabled, new Integrations(), new StorageChannels());
    }

    public BootConfig(boolean emcInterfaceEnabled,
            Integrations integrations, StorageChannels storageChannels) {
        this.emcInterfaceEnabled = emcInterfaceEnabled;
        this.integrations = integrations;
        this.storageChannels = storageChannels;
    }

    public static BootConfig capture() {
        return new BootConfig(AE2EnhancedConfig.server.emcInterface.enabled,
                Integrations.capture(), StorageChannels.capture());
    }

    public static synchronized BootConfig freeze() {
        if (earlySnapshot == null) {
            earlySnapshot = capture();
        }
        return earlySnapshot;
    }

    public static BootConfig current() {
        Optional<com.github.aeddddd.ae2enhanced.runtime.ModProcessScope> process =
                com.github.aeddddd.ae2enhanced.runtime.RuntimeScopes.currentProcess();
        if (process.isPresent()) {
            return process.get().bootConfig(BootConfig.class);
        }
        BootConfig early = earlySnapshot;
        return early != null ? early : capture();
    }

    public boolean integrationEnabled(String modId) {
        String id = modId.toLowerCase(Locale.ROOT);
        switch (id) {
            case "mekanism":
            case "mekeng":
                return integrations.mekanism;
            case "thaumcraft":
            case "thaumicenergistics":
                return integrations.thaumcraft;
            case "botania":
                return integrations.botania;
            case "projecte":
                return integrations.projecte;
            case "tii":
                return integrations.tii;
            case "ftblib":
            case "ftbutilities":
                return integrations.ftb;
            case "crafttweaker":
                return integrations.crafttweaker;
            default:
                return true;
        }
    }

    public boolean channelEnabled(String channel) {
        switch (channel.toLowerCase(Locale.ROOT)) {
            case "energy": return storageChannels.energy;
            case "mana": return storageChannels.mana;
            case "starlight": return storageChannels.starlight;
            case "gas": return storageChannels.gas;
            case "essentia": return storageChannels.essentia;
            case "emc": return storageChannels.emc;
            default: return true;
        }
    }

    public boolean externalChannelAllowed(String channel) {
        return provider(channel) != ChannelProvider.INTERNAL;
    }

    public boolean internalChannelAllowed(String channel) {
        return provider(channel) != ChannelProvider.EXTERNAL;
    }

    public boolean externalChannelRequired(String channel) {
        return provider(channel) == ChannelProvider.EXTERNAL;
    }

    private ChannelProvider provider(String channel) {
        return "mana".equalsIgnoreCase(channel) ? storageChannels.manaProvider : storageChannels.energyProvider;
    }

    public enum ChannelProvider {
        AUTO, EXTERNAL, INTERNAL;

        public static ChannelProvider parse(String value) {
            if (value != null) {
                try {
                    return valueOf(value.trim().toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException ignored) {
                }
            }
            return AUTO;
        }
    }

    public static final class Integrations {
        public final boolean mekanism;
        public final boolean thaumcraft;
        public final boolean botania;
        public final boolean projecte;
        public final boolean tii;
        public final boolean ftb;
        public final boolean crafttweaker;

        public Integrations() {
            this(true, true, true, true, true, true, true);
        }

        public Integrations(boolean mekanism, boolean thaumcraft, boolean botania,
                boolean projecte, boolean tii, boolean ftb, boolean crafttweaker) {
            this.mekanism = mekanism;
            this.thaumcraft = thaumcraft;
            this.botania = botania;
            this.projecte = projecte;
            this.tii = tii;
            this.ftb = ftb;
            this.crafttweaker = crafttweaker;
        }

        private static Integrations capture() {
            AE2EnhancedConfig.Integrations c = AE2EnhancedConfig.compatibility.integrations;
            return new Integrations(c.mekanism, c.thaumcraft, c.botania,
                    c.projecte, c.tii, c.ftb, c.crafttweaker);
        }
    }

    public static final class StorageChannels {
        public final boolean energy;
        public final boolean mana;
        public final boolean starlight;
        public final boolean gas;
        public final boolean essentia;
        public final boolean emc;
        public final ChannelProvider energyProvider;
        public final ChannelProvider manaProvider;

        public StorageChannels() {
            this(true, true, true, true, true, true, ChannelProvider.AUTO, ChannelProvider.AUTO);
        }

        public StorageChannels(boolean energy, boolean mana, boolean starlight, boolean gas,
                boolean essentia, boolean emc, ChannelProvider energyProvider, ChannelProvider manaProvider) {
            this.energy = energy;
            this.mana = mana;
            this.starlight = starlight;
            this.gas = gas;
            this.essentia = essentia;
            this.emc = emc;
            this.energyProvider = energyProvider;
            this.manaProvider = manaProvider;
        }

        private static StorageChannels capture() {
            AE2EnhancedConfig.StorageChannels c = AE2EnhancedConfig.compatibility.storageChannels;
            return new StorageChannels(c.energy, c.mana, c.starlight, c.gas, c.essentia, c.emc,
                    ChannelProvider.parse(c.energyProvider), ChannelProvider.parse(c.manaProvider));
        }
    }
}

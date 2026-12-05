package config;

class ConfigWriter {
    void set(boolean enabled) {
        AE2EnhancedConfig.server.crafting.specialCrafting = enabled;
    }
}

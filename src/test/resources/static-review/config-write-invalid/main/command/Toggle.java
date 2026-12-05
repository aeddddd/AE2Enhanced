package command;

class Toggle {
    void set(boolean enabled) {
        AE2EnhancedConfig.server.crafting.specialCrafting = enabled;
        AE2EnhancedConfig.server.crafting.count += 1;
        AE2EnhancedConfig.server.crafting.count++;
    }

    boolean read() {
        return AE2EnhancedConfig.server.crafting.specialCrafting;
    }
}

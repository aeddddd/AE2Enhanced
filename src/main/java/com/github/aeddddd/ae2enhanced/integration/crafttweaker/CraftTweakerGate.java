package com.github.aeddddd.ae2enhanced.integration.crafttweaker;

import crafttweaker.CraftTweakerAPI;
import crafttweaker.IAction;

/** CraftTweaker 保持脚本 API 形状，禁用时只阻止实际修改动作。 */
final class CraftTweakerGate {
    private CraftTweakerGate() {
    }

    static void apply(IAction action) {
        if (com.github.aeddddd.ae2enhanced.config.BootConfig.current().integrationEnabled("crafttweaker")) {
            CraftTweakerAPI.apply(action);
        }
    }
}

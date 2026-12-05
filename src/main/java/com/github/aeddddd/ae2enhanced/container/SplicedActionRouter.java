package com.github.aeddddd.ae2enhanced.container;

final class SplicedActionRouter {
    private SplicedActionRouter() {
    }

    static Target route(boolean interfaceAvailable, boolean interfaceVisible, long providerId,
            int slot, int slotCount, boolean hosted) {
        if (interfaceAvailable && providerId != 0L) {
            return interfaceVisible ? Target.INTERFACE : Target.DROP;
        }
        if (slot >= 0 && slot < slotCount && !hosted) {
            return Target.DROP;
        }
        return Target.OMNI;
    }

    static boolean isActionAllowed(int panelMask, String action) {
        if ("PanelVisibility".equals(action)) {
            return true;
        }
        if ("ClearCrafting".equals(action)) {
            return SplicedTermModules.isVisible(panelMask, SplicedTermModules.CRAFTING);
        }
        if ("CraftToNetwork".equals(action)) {
            // 按钮只随直接合成面板显示；面板可见性掩码可能在上报途中不同步，
            // 这里不再因掩码短暂缺 CRAFTING 位而丢弃开关。
            return true;
        }
        switch (action) {
            case "CraftMode":
            case "Encode":
            case "ClearPattern":
            case "MultiplyByTwo":
            case "MultiplyByThree":
            case "DivideByTwo":
            case "DivideByThree":
            case "IncreaseByOne":
            case "DecreaseByOne":
            case "Substitute":
            case "FluidSubstitute":
            case "CycleOutput":
            case "AutoRefillBlank":
            case "Scroll":
                return SplicedTermModules.isVisible(panelMask, SplicedTermModules.PATTERN);
            case "InterfaceLocate":
                return SplicedTermModules.isVisible(panelMask, SplicedTermModules.INTERFACE_TERMINAL);
            case "StorageTransfer":
                return SplicedTermModules.isVisible(panelMask, SplicedTermModules.STORAGE);
            default:
                return false;
        }
    }

    enum Target {
        OMNI,
        INTERFACE,
        DROP
    }
}

package com.github.aeddddd.ae2enhanced.mixin.late.ae2;

import appeng.api.networking.IGridNode;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.data.IAEItemStack;
import appeng.container.implementations.ContainerMEMonitorable;
import com.github.aeddddd.ae2enhanced.integration.storage.GridHugeStockFactory;
import com.github.aeddddd.ae2enhanced.storage.HugeStockSource;
import com.github.aeddddd.ae2enhanced.storage.HugeTerminalAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** 让 ME 终端容器暴露精确库存来源与聚合列表，供协议 71/72 查询。 */
@Mixin(value = ContainerMEMonitorable.class, remap = false)
public abstract class MixinContainerMEMonitorableHuge implements HugeTerminalAccess {

    @Shadow
    private IMEMonitor<IAEItemStack> monitor;
    @Shadow
    private IGridNode networkNode;

    @Override
    public HugeStockSource ae2e$hugeStockSource() {
        if (this.networkNode == null || this.networkNode.getGrid() == null) {
            return null;
        }
        return GridHugeStockFactory.fromGrid(this.networkNode.getGrid());
    }

    @Override
    public IMEMonitor<IAEItemStack> ae2e$terminalMonitor() {
        return this.monitor;
    }
}

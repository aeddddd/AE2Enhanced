package com.github.aeddddd.ae2enhanced.container.slot;

import appeng.container.slot.IOptionalSlotHost;
import appeng.container.slot.SlotPatternOutputs;
import net.minecraftforge.items.IItemHandler;

/**
 * 支持 visible 切换的样板输出槽位, 供 81 槽位编码终端使用.
 */
public class RCSlotPatternOutputs extends SlotPatternOutputs {

    public boolean visible = true;

    public RCSlotPatternOutputs(IItemHandler inv, IOptionalSlotHost host, int idx, int x, int y, int offX, int offY, int page) {
        super(inv, host, idx, x, y, offX, offY, page);
    }

    @Override
    public boolean shouldDisplay() {
        return this.visible;
    }
}

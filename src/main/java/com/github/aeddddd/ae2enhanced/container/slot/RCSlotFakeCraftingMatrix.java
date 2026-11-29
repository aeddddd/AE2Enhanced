package com.github.aeddddd.ae2enhanced.container.slot;

import appeng.container.slot.SlotFakeCraftingMatrix;
import net.minecraftforge.items.IItemHandler;

/**
 * 支持 visible 切换的假合成矩阵槽位, 供 81 槽位编码终端使用.
 */
public class RCSlotFakeCraftingMatrix extends SlotFakeCraftingMatrix {

    public boolean visible = true;

    public RCSlotFakeCraftingMatrix(IItemHandler inv, int idx, int x, int y) {
        super(inv, idx, x, y);
    }

    @Override
    public boolean shouldDisplay() {
        return this.visible;
    }
}

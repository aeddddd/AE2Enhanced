package com.github.aeddddd.ae2enhanced.container;

import com.github.aeddddd.ae2enhanced.tile.TileComputationCore;
import net.minecraft.inventory.IInventory;

public class ContainerComputationUnformed extends AbstractUnformedContainer {

    private static final int INV_Y = 180;

    public ContainerComputationUnformed(IInventory playerInv, TileComputationCore tile) {
        super(playerInv, tile, INV_Y);
    }
}

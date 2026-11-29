package com.github.aeddddd.ae2enhanced.container;

import com.github.aeddddd.ae2enhanced.tile.TileHyperdimensionalController;
import net.minecraft.inventory.IInventory;

public class ContainerHyperdimensionalUnformed extends AbstractUnformedContainer {

    private static final int INV_Y = 180;

    public ContainerHyperdimensionalUnformed(IInventory playerInv, TileHyperdimensionalController tile) {
        super(playerInv, tile, INV_Y);
    }
}

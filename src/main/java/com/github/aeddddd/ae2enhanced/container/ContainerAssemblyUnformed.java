package com.github.aeddddd.ae2enhanced.container;

import com.github.aeddddd.ae2enhanced.tile.TileAssemblyController;
import net.minecraft.inventory.IInventory;

public class ContainerAssemblyUnformed extends AbstractUnformedContainer {

    private static final int INV_Y = 270;

    public ContainerAssemblyUnformed(IInventory playerInv, TileAssemblyController tile) {
        super(playerInv, tile, INV_Y);
    }
}

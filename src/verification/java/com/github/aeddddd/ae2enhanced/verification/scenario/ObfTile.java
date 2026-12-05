package com.github.aeddddd.ae2enhanced.verification.scenario;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

final class ObfTile {
    private ObfTile() {
    }

    static void place(TileEntity tile, World world, BlockPos pos) {
        try {
            TileEntity.class.getMethod("func_145834_a", World.class).invoke(tile, world);
            TileEntity.class.getMethod("func_174878_a", BlockPos.class).invoke(tile, pos);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("could not position obfuscated performance Tile", exception);
        }
    }
}

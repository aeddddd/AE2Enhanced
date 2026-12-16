package com.github.aeddddd.ae2enhanced.block;

import com.github.aeddddd.ae2enhanced.test.util.AE2TestBootstrap;
import com.github.aeddddd.ae2enhanced.tile.TileAssemblyController;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BlockAssemblyControllerTest {

    private static final UUID STORE_ID = UUID.fromString("12345678-1234-5678-90ab-1234567890ac");

    @BeforeAll
    static void boot() {
        AE2TestBootstrap.boot();
    }

    private static TileAssemblyController place(BlockAssemblyController block, ItemStack stack, BlockPos pos) {
        World world = mock(World.class);
        TileAssemblyController placed = new TileAssemblyController();
        when(world.getTileEntity(pos)).thenReturn(placed);
        block.onBlockPlacedBy(world, pos, block.getDefaultState(), null, stack);
        return placed;
    }

    @Test
    void ordinaryDropRestoresRootPatternStoreId() {
        BlockAssemblyController block = new BlockAssemblyController();
        BlockPos pos = new BlockPos(4, 5, 6);
        TileAssemblyController tile = new TileAssemblyController();
        tile.setPatternStoreId(STORE_ID);
        IBlockAccess world = mock(IBlockAccess.class);
        when(world.getTileEntity(pos)).thenReturn(tile);
        NonNullList<ItemStack> drops = NonNullList.create();

        block.getDrops(drops, world, pos, block.getDefaultState(), 0);

        assertThat(drops).hasSize(1);
        ItemStack drop = drops.get(0);
        assertThat(BlockAssemblyController.readPatternStoreId(drop)).isEqualTo(STORE_ID);
        TileAssemblyController placed = place(block, drop, pos);
        assertThat(placed.getPatternStoreId()).isEqualTo(STORE_ID);
    }

    @Test
    void placementAlsoAcceptsBlockEntityTagCompatibilityPath() {
        BlockAssemblyController block = new BlockAssemblyController();
        ItemStack stack = new ItemStack(block);
        NBTTagCompound tileTag = new NBTTagCompound();
        tileTag.setUniqueId("patternStoreId", STORE_ID);
        stack.setTagInfo("BlockEntityTag", tileTag);

        TileAssemblyController placed = place(block, stack, BlockPos.ORIGIN);
        assertThat(placed.getPatternStoreId()).isEqualTo(STORE_ID);
    }
}

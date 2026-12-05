package com.github.aeddddd.ae2enhanced.dimension;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.guiapi.GuiCatalog;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import javax.annotation.Nullable;

/** 按使用者当前维度上下文打开管理界面的维度终端。 */
public final class BlockPersonalDimensionManager extends Block {
    public BlockPersonalDimensionManager() {
        super(Material.IRON);
        setRegistryName(AE2Enhanced.MOD_ID, "personal_dimension_manager");
        setTranslationKey(AE2Enhanced.MOD_ID + ".personal_dimension_manager");
        setHardness(3.0F);
        setResistance(10.0F);
        setHarvestLevel("pickaxe", 1);
        setCreativeTab(AE2Enhanced.CREATIVE_TAB);
    }

    @Override
    public boolean hasTileEntity(IBlockState state) {
        return true;
    }

    @Nullable
    @Override
    public TileEntity createTileEntity(World world, IBlockState state) {
        return new TilePersonalDimensionManager();
    }

    @Override
    public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player,
            EnumHand hand, EnumFacing facing, float hitX, float hitY, float hitZ) {
        if (!world.isRemote) {
            player.openGui(AE2Enhanced.instance, GuiCatalog.GUI_PERSONAL_DIMENSION_CONFIG,
                    world, pos.getX(), pos.getY(), pos.getZ());
        }
        return true;
    }
}

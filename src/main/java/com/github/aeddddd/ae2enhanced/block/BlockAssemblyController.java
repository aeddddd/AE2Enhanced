package com.github.aeddddd.ae2enhanced.block;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.guiapi.GuiCatalog;
import com.github.aeddddd.ae2enhanced.tile.AssemblyStructure;
import com.github.aeddddd.ae2enhanced.tile.TileAssemblyController;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyDirection;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import javax.annotation.Nullable;
import java.util.UUID;

public class BlockAssemblyController extends Block {

    public static final PropertyDirection FACING = PropertyDirection.create("facing", EnumFacing.Plane.HORIZONTAL);
    private static final String NBT_PATTERN_STORE_ID = "patternStoreId";
    private TileEntity harvestTileEntity;

    public BlockAssemblyController() {
        super(Material.IRON);
        setRegistryName(AE2Enhanced.MOD_ID, "assembly_controller");
        setTranslationKey(AE2Enhanced.MOD_ID + ".assembly_controller");
        setHardness(5.0F);
        setResistance(10.0F);
        setHarvestLevel("pickaxe", 2);
        setCreativeTab(AE2Enhanced.CREATIVE_TAB);
        setDefaultState(blockState.getBaseState().withProperty(FACING, EnumFacing.NORTH));
    }

    @Override
    protected BlockStateContainer createBlockState() {
        return new BlockStateContainer(this, FACING);
    }

    @Override
    public int getMetaFromState(IBlockState state) {
        return state.getValue(FACING).getHorizontalIndex();
    }

    @Override
    public IBlockState getStateFromMeta(int meta) {
        return getDefaultState().withProperty(FACING, EnumFacing.byHorizontalIndex(meta));
    }

    @Override
    public IBlockState getStateForPlacement(World world, BlockPos pos, EnumFacing facing, float hitX, float hitY, float hitZ, int meta, EntityLivingBase placer) {
        return getDefaultState().withProperty(FACING, placer.getHorizontalFacing().getOpposite());
    }

    @Override
    public boolean hasTileEntity(IBlockState state) {
        return true;
    }

    @Nullable
    @Override
    public TileEntity createTileEntity(World world, IBlockState state) {
        return new TileAssemblyController();
    }

    @Override
    public void onBlockAdded(World world, BlockPos pos, IBlockState state) {
        super.onBlockAdded(world, pos, state);
        if (!world.isRemote) {
            ControllerIndex index = ControllerIndex.get(world);
            if (index != null) {
                index.add(pos);
            }
        }
    }

    public static UUID readPatternStoreId(ItemStack stack) {
        NBTTagCompound tag = stack.getTagCompound();
        if (tag == null) return null;
        if (tag.hasUniqueId(NBT_PATTERN_STORE_ID)) return tag.getUniqueId(NBT_PATTERN_STORE_ID);
        if (tag.hasKey("BlockEntityTag", 10)) {
            NBTTagCompound tileTag = tag.getCompoundTag("BlockEntityTag");
            if (tileTag.hasUniqueId(NBT_PATTERN_STORE_ID)) return tileTag.getUniqueId(NBT_PATTERN_STORE_ID);
        }
        return null;
    }

    @Override
    public void harvestBlock(World world, EntityPlayer player, BlockPos pos, IBlockState state,
                             @Nullable TileEntity te, ItemStack tool) {
        TileEntity previous = harvestTileEntity;
        harvestTileEntity = te;
        try {
            super.harvestBlock(world, player, pos, state, te, tool);
        } finally {
            harvestTileEntity = previous;
        }
    }

    @Override
    public void getDrops(NonNullList<ItemStack> drops, IBlockAccess world, BlockPos pos,
                         IBlockState state, int fortune) {
        ItemStack stack = new ItemStack(this);
        TileEntity te = harvestTileEntity != null ? harvestTileEntity : world.getTileEntity(pos);
        if (te instanceof TileAssemblyController) {
            UUID storeId = ((TileAssemblyController) te).getPatternStoreId();
            if (storeId != null) {
                NBTTagCompound tag = new NBTTagCompound();
                tag.setUniqueId(NBT_PATTERN_STORE_ID, storeId);
                stack.setTagCompound(tag);
            }
        }
        drops.add(stack);
    }

    @Override
    public void onBlockPlacedBy(World world, BlockPos pos, IBlockState state, EntityLivingBase placer,
                                ItemStack stack) {
        super.onBlockPlacedBy(world, pos, state, placer, stack);
        if (world.isRemote) return;
        TileEntity te = world.getTileEntity(pos);
        if (!(te instanceof TileAssemblyController)) return;
        UUID storeId = readPatternStoreId(stack);
        if (storeId != null) {
            ((TileAssemblyController) te).setPatternStoreId(storeId);
        }
    }

    @Override
    public void breakBlock(World world, BlockPos pos, IBlockState state) {
        if (!world.isRemote) {
            ControllerIndex index = ControllerIndex.get(world);
            if (index != null) {
                index.remove(pos);
            }
            AssemblyStructure.disassemble(world, pos);
        }
        super.breakBlock(world, pos, state);
    }

    @Override
    public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand, EnumFacing facing, float hitX, float hitY, float hitZ) {
        if (player.isSneaking()) return false;
        if (!world.isRemote) {
            TileEntity te = world.getTileEntity(pos);
            if (te instanceof TileAssemblyController) {
                TileAssemblyController tile = (TileAssemblyController) te;
                com.github.aeddddd.ae2enhanced.structureapi.StructureValidationResult result = AssemblyStructure.validate(world, pos);
                if (result == com.github.aeddddd.ae2enhanced.structureapi.StructureValidationResult.VALID && !tile.isFormed()) {
                    AssemblyStructure.assemble(world, pos);
                } else if (result == com.github.aeddddd.ae2enhanced.structureapi.StructureValidationResult.INVALID && tile.isFormed()) {
                    AssemblyStructure.disassemble(world, pos);
                } else if (result == com.github.aeddddd.ae2enhanced.structureapi.StructureValidationResult.DEFER_UNLOADED) {
                    StructureEventHandler.defer(world, pos);
                }
                player.openGui(AE2Enhanced.instance, GuiCatalog.GUI_ASSEMBLY_CONTROLLER, world, pos.getX(), pos.getY(), pos.getZ());
            }
        }
        return true;
    }
}

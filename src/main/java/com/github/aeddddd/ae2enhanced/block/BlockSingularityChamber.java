package com.github.aeddddd.ae2enhanced.block;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.guiapi.GuiCatalog;
import com.github.aeddddd.ae2enhanced.tile.TileSingularityChamber;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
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

/**
 * 奇点处理仓, 后期单方块高并行处理机器.
 * 右键打开 GUI; 生存模式破坏时以 BlockEntityTag 保留能量/缓存/卡片/任务状态.
 */
public class BlockSingularityChamber extends Block {

    /**
     * 只在 super.harvestBlock 的同步调用栈内有效.
     * Forge 1.12 的 tryHarvestBlock 会在移除方块前捕获 TE, 移除后才把它传给 harvestBlock,
     * 此时 world.getTileEntity 已返回 null, 必须用传入的 TE 才能写出完整 BlockEntityTag.
     * 嵌套 harvestBlock（例如 HarvestDropsEvent 中再破坏方块）按栈保存并恢复.
     */
    private TileEntity harvestTileEntity;

    public BlockSingularityChamber() {
        super(Material.IRON);
        setRegistryName(AE2Enhanced.MOD_ID, "singularity_chamber");
        setTranslationKey(AE2Enhanced.MOD_ID + ".singularity_chamber");
        setHardness(5.0F);
        setResistance(10.0F);
        setCreativeTab(AE2Enhanced.CREATIVE_TAB);
    }

    @Override
    public boolean hasTileEntity(IBlockState state) {
        return true;
    }

    // ---- 透明框架外观: 非实心 + CUTOUT 渲染层, 窗口可见内部 TESR 奇点 ----

    @Override
    public boolean isOpaqueCube(IBlockState state) {
        return false;
    }

    @Override
    public boolean isFullCube(IBlockState state) {
        return false;
    }

    @net.minecraftforge.fml.relauncher.SideOnly(net.minecraftforge.fml.relauncher.Side.CLIENT)
    @Override
    public net.minecraft.util.BlockRenderLayer getRenderLayer() {
        return net.minecraft.util.BlockRenderLayer.CUTOUT;
    }

    @Nullable
    @Override
    public TileEntity createTileEntity(World world, IBlockState state) {
        return new TileSingularityChamber();
    }

    @Override
    public boolean onBlockActivated(World world, BlockPos pos, IBlockState state,
                                    EntityPlayer player, EnumHand hand, EnumFacing facing,
                                    float hitX, float hitY, float hitZ) {
        if (!world.isRemote) {
            player.openGui(AE2Enhanced.instance, GuiCatalog.GUI_SINGULARITY_CHAMBER,
                    world, pos.getX(), pos.getY(), pos.getZ());
        }
        return true;
    }

    /**
     * 生存模式玩家破坏时, Forge 会把移除前捕获的 TE 传进来.
     * 暂存后调用原版 harvestBlock, 保持统计、HarvestDropsEvent 与 spawnAsEntity 语义;
     * 掉落只由原版路径产生, 不会在 getDrops 之外重复添加.
     * 创造模式不调用 harvestBlock（vanilla 行为, 无掉落物）.
     */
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

    /**
     * 破坏时保留 Tile 的能量/Long 缓存/卡片/进行中任务到掉落物 NBT,
     * 放置时由 ItemBlock 的 BlockEntityTag 机制自动恢复.
     * 玩家生存破坏走 harvestTileEntity; 爆炸/工具等非 harvestBlock 路径回退到世界中的 TE.
     */
    @Override
    public void getDrops(NonNullList<ItemStack> drops, IBlockAccess world, BlockPos pos,
                         IBlockState state, int fortune) {
        TileEntity te = harvestTileEntity != null ? harvestTileEntity : world.getTileEntity(pos);
        drops.add(createDrop(te));
    }

    ItemStack createDrop(@Nullable TileEntity te) {
        ItemStack stack = new ItemStack(this);
        if (te instanceof TileSingularityChamber) {
            NBTTagCompound tag = te.writeToNBT(new NBTTagCompound());
            // 坐标由放置时重新写入, 避免旧坐标污染
            tag.removeTag("x");
            tag.removeTag("y");
            tag.removeTag("z");
            stack.setTagInfo("BlockEntityTag", tag);
        }
        return stack;
    }
}

package com.github.aeddddd.ae2enhanced.block;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.guiapi.GuiCatalog;
import com.github.aeddddd.ae2enhanced.tile.TileChunkPowerNode;
import net.minecraft.block.properties.PropertyEnum;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.IStringSerializable;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import javax.annotation.Nullable;

/**
 * 区块供电节点方块.
 *
 * <p>外观与无线频道发生器一致(红色指示灯),消耗 1 个 AE 频道.
 * 从连接的 ME 网络 RF 存储通道提取能量,向所在区块内所有可接收能量的设备供能.</p>
 */
public class BlockChunkPowerNode extends BlockDirectionalNode {

    public static final PropertyEnum<State> STATE = PropertyEnum.create("state", State.class);

    public BlockChunkPowerNode() {
        this("chunk_power_node");
    }

    protected BlockChunkPowerNode(String name) {
        super(name);
        setDefaultState(blockState.getBaseState()
            .withProperty(FACING, EnumFacing.NORTH)
            .withProperty(STATE, State.OFF));
    }

    @Override
    protected BlockStateContainer createBlockState() {
        return new BlockStateContainer(this, FACING, STATE);
    }

    @Override
    public IBlockState getActualState(IBlockState state, IBlockAccess worldIn, BlockPos pos) {
        State visualState = State.OFF;
        TileEntity te = worldIn.getTileEntity(pos);
        if (te instanceof TileChunkPowerNode) {
            TileChunkPowerNode tile = (TileChunkPowerNode) te;
            if (tile.isActive()) {
                visualState = State.HAS_CHANNEL;
            } else if (tile.isPowered()) {
                visualState = State.ON;
            }
        }
        return super.getActualState(state, worldIn, pos)
            .withProperty(STATE, visualState);
    }

    @Override
    public void onBlockPlacedBy(World world, BlockPos pos, IBlockState state,
                                 EntityLivingBase placer, ItemStack stack) {
        TileEntity te = world.getTileEntity(pos);
        if (te instanceof TileChunkPowerNode) {
            ((TileChunkPowerNode) te).setForward(state.getValue(FACING));
        }
    }

    @Nullable
    @Override
    public TileEntity createTileEntity(World world, IBlockState state) {
        return new TileChunkPowerNode();
    }

    @Override
    public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand, EnumFacing facing, float hitX, float hitY, float hitZ) {
        if (hand != EnumHand.MAIN_HAND) return false;
        TileEntity te = world.getTileEntity(pos);
        if (!(te instanceof TileChunkPowerNode)) {
            return super.onBlockActivated(world, pos, state, player, hand, facing, hitX, hitY, hitZ);
        }
        if (player.isSneaking()) {
            // 潜行右键：高亮显示供电目标
            if (!world.isRemote) {
                TileChunkPowerNode node = (TileChunkPowerNode) te;
                java.util.List<BlockPos> targets = node.getCachedTargets();
                AE2Enhanced.network.sendTo(
                        new com.github.aeddddd.ae2enhanced.network.packet.PacketChunkPowerHighlight(targets, 100),
                        (net.minecraft.entity.player.EntityPlayerMP) player);
            }
            return true;
        }
        // 普通右键：打开供电节点 GUI
        if (!world.isRemote) {
            player.openGui(AE2Enhanced.instance, GuiCatalog.GUI_CHUNK_POWER_NODE,
                world, pos.getX(), pos.getY(), pos.getZ());
        }
        return true;
    }

    public enum State implements IStringSerializable {
        OFF, ON, HAS_CHANNEL;

        @Override
        public String getName() {
            return this.name().toLowerCase();
        }
    }
}

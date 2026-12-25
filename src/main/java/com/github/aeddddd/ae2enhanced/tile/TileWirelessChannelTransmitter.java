package com.github.aeddddd.ae2enhanced.tile;

import appeng.api.networking.IGridNode;
import appeng.api.networking.events.MENetworkChannelsChanged;
import appeng.api.networking.events.MENetworkEventSubscribe;
import appeng.api.networking.events.MENetworkPowerStatusChange;
import appeng.api.util.AECableType;
import appeng.api.util.AEPartLocation;
import appeng.me.GridAccessException;
import appeng.me.helpers.AENetworkProxy;
import appeng.util.Platform;
import com.github.aeddddd.ae2enhanced.item.ItemChannelReceiverCard;
import net.minecraft.block.state.IBlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.items.ItemStackHandler;

import javax.annotation.Nonnull;
import java.util.EnumSet;

/**
 * F1a：无线频道发生器的 TileEntity.
 *
 * <p>具有 AE 网络代理、2 槽物品栏(输入/输出频道卡)、
 * 周期性绑定处理与客户端状态同步.</p>
 */
public class TileWirelessChannelTransmitter extends TileAENetworkBase implements ITickable {

    public static final int SLOT_CARD = 0;

    private EnumFacing forward = EnumFacing.NORTH;
    private NBTTagCompound pendingNode;
    private final ItemStackHandler inventory = new ItemStackHandler(1) {
        @Override
        public int getSlotLimit(int slot) {
            return 1;
        }

        @Override
        protected void onContentsChanged(int slot) {
            TileWirelessChannelTransmitter.this.markDirty();
        }

        @Override
        public boolean isItemValid(int slot, @Nonnull ItemStack stack) {
            return stack.getItem() instanceof ItemChannelReceiverCard;
        }
    };

    public TileWirelessChannelTransmitter() {
    }

    // ---------- 朝向与代理 ----------

    public void setForward(EnumFacing facing) {
        this.forward = facing != null ? facing : EnumFacing.NORTH;
        AENetworkProxy proxy = getProxy();
        if (proxy != null) {
            proxy.setValidSides(EnumSet.of(this.forward.getOpposite()));
        }
        markDirty();
    }

    @Override
    protected String getProxyName() {
        return "wireless_channel_transmitter";
    }

    @Override
    protected ItemStack getProxyRepresentation() {
        return new ItemStack(getBlockType());
    }

    @Override
    public void disassemble() {
        if (world != null && !world.isRemote) {
            dropInventory(world, pos);
        }
    }

    @Override
    public void securityBreak() {
        if (world != null && !world.isRemote) {
            dropInventory(world, pos);
            world.destroyBlock(pos, true);
        }
    }

    @Override
    public AECableType getCableConnectionType(@Nonnull AEPartLocation dir) {
        if (this.forward != null && dir.getFacing() == this.forward.getOpposite()) {
            return AECableType.DENSE_SMART;
        }
        return AECableType.NONE;
    }

    @Override
    public IGridNode getGridNode(@Nonnull AEPartLocation dir) {
        // INTERNAL 用于远程查询(如频道接收卡查找发射器节点)
        if (dir == AEPartLocation.INTERNAL) {
            return getProxy().getNode();
        }
        // 仅背面暴露节点(用于线缆连接)
        if (this.forward != null && dir.getFacing() == this.forward.getOpposite()) {
            return getProxy().getNode();
        }
        return null;
    }

    // ---------- 初始化 ----------

    @Override
    public void validate() {
        super.validate();
    }

    @Override
    public void update() {
        if (world == null || world.isRemote) return;

        if (needsReady()) {
            clearNeedsReady();
            if (pendingNode != null) {
                getProxy().readFromNBT(pendingNode);
                pendingNode = null;
            }
            getProxy().setValidSides(EnumSet.of(forward.getOpposite()));
            getProxy().setFlags(
                appeng.api.networking.GridFlags.DENSE_CAPACITY,
                appeng.api.networking.GridFlags.REQUIRE_CHANNEL
            );
            getProxy().setIdlePowerUsage(com.github.aeddddd.ae2enhanced.config.ServerConfig.current().wirelessChannel.transmitterPower);
            getProxy().onReady();
        }

        processBinding();
        syncClientState(isPowered(), isActive());
    }

    // ---------- AE 网络事件 ----------

    @MENetworkEventSubscribe
    public void chanRender(MENetworkChannelsChanged c) {
        if (world != null && !world.isRemote) {
            IBlockState state = world.getBlockState(pos);
            world.notifyBlockUpdate(pos, state, state, 2);
        }
    }

    @MENetworkEventSubscribe
    public void powerRender(MENetworkPowerStatusChange c) {
        if (world != null && !world.isRemote) {
            IBlockState state = world.getBlockState(pos);
            world.notifyBlockUpdate(pos, state, state, 2);
        }
    }

    // ---------- 状态访问 ----------

    public boolean isPowered() {
        if (world != null && world.isRemote) {
            return (this.clientFlags & 1) == 1;
        }
        try {
            return getProxy().getEnergy().isNetworkPowered();
        } catch (GridAccessException e) {
            return false;
        }
    }

    public boolean isActive() {
        if (world != null && world.isRemote) {
            return isPowered() && (this.clientFlags & 2) == 2;
        }
        try {
            return getProxy().isActive();
        } catch (Exception e) {
            return false;
        }
    }

    // ---------- 物品栏 ----------

    public ItemStackHandler getInventory() {
        return this.inventory;
    }

    public void processBinding() {
        ItemStack stack = this.inventory.getStackInSlot(SLOT_CARD);
        if (stack.isEmpty()) return;

        if (stack.getItem() instanceof ItemChannelReceiverCard) {
            if (ItemChannelReceiverCard.isBound(stack)) return;
            BlockPos tp = this.pos;
            int dim = this.world.provider.getDimension();
            ItemChannelReceiverCard.bindToTransmitter(stack, tp, dim, this.forward);
            this.markDirty();
        }
        // 通用内存卡的网络绑定已迁移至 AE2 安全终端(右键绑定),
    }

    public void dropInventory(World world, BlockPos pos) {
        for (int i = 0; i < this.inventory.getSlots(); i++) {
            ItemStack stack = this.inventory.extractItem(i, Integer.MAX_VALUE, false);
            if (!stack.isEmpty()) {
                Platform.spawnDrops(world, pos, java.util.Collections.singletonList(stack));
            }
        }
    }

    // ---------- NBT ----------

    @Override
    public void readFromNBT(NBTTagCompound compound) {
        super.readFromNBT(compound);
        this.forward = readFacing(compound);
        if (compound.hasKey("inv", 10)) this.inventory.deserializeNBT(compound.getCompoundTag("inv"));
        this.clientFlags = 0;
        pendingNode = null;
        if (compound.hasKey(getProxyName(), 10)) {
            pendingNode = new NBTTagCompound();
            pendingNode.setTag(getProxyName(), compound.getCompoundTag(getProxyName()).copy());
        }
    }

    private static EnumFacing readFacing(NBTTagCompound tag) {
        int index = tag.getInteger("forward");
        return tag.hasKey("forward", 99) && index >= 0 && index < 6 ? EnumFacing.byIndex(index) : EnumFacing.NORTH;
    }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound compound) {
        super.writeToNBT(compound);
        if (pendingNode != null) compound.merge(pendingNode);
        else if (!needsReady()) getProxy().writeToNBT(compound);
        compound.setInteger("forward", this.forward.getIndex());
        compound.setTag("inv", this.inventory.serializeNBT());
        compound.setInteger("clientFlags", this.clientFlags);
        return compound;
    }

    // ---------- 网络同步 ----------

    @Override
    public NBTTagCompound getUpdateTag() {
        NBTTagCompound tag = super.writeToNBT(new NBTTagCompound());
        tag.setInteger("forward", this.forward.getIndex());
        tag.setInteger("clientFlags", this.clientFlags);
        return tag;
    }

    @Override
    public void handleUpdateTag(NBTTagCompound tag) {
        this.forward = readFacing(tag);
        this.clientFlags = tag.getInteger("clientFlags");
    }

    @Override
    public SPacketUpdateTileEntity getUpdatePacket() {
        return new SPacketUpdateTileEntity(this.pos, 0, getUpdateTag());
    }

    @Override
    public void onDataPacket(NetworkManager net, SPacketUpdateTileEntity pkt) {
        handleUpdateTag(pkt.getNbtCompound());
    }
}

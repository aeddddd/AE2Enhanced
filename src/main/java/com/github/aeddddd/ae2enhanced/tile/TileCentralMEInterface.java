package com.github.aeddddd.ae2enhanced.tile;

import appeng.api.config.Upgrades;
import appeng.api.networking.GridFlags;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.events.MENetworkChannelsChanged;
import appeng.api.networking.events.MENetworkEventSubscribe;
import appeng.api.networking.events.MENetworkPowerStatusChange;
import appeng.api.networking.pathing.IPathingGrid;
import appeng.api.networking.ticking.IGridTickable;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.networking.ticking.TickingRequest;
import appeng.api.util.AECableType;
import appeng.api.util.AEPartLocation;
import appeng.api.util.IConfigManager;
import appeng.util.inv.IInventoryDestination;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.parts.automation.StackUpgradeInventory;
import appeng.util.IConfigManagerHost;
import appeng.util.inv.IAEAppEngInventory;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.centralinterface.DualityCentralInterface;
import com.github.aeddddd.ae2enhanced.centralinterface.ICentralInterfaceHost;
import com.github.aeddddd.ae2enhanced.centralinterface.TargetBinding;
import com.github.aeddddd.ae2enhanced.item.ItemChannelReceiverCard;
import com.github.aeddddd.ae2enhanced.tile.packet.PacketCentralBindingOutline;
import com.github.aeddddd.ae2enhanced.tile.network.WirelessChannelConnectionHelper;
import net.minecraft.block.state.IBlockState;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraftforge.items.IItemHandler;

import javax.annotation.Nonnull;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 中枢 ME 接口的 TileEntity.
 *
 * 委托所有核心逻辑给 {@link DualityCentralInterface},
 * 自身仅承担生命周期管理与 AE2 接口适配.
 */
public class TileCentralMEInterface extends TileAENetworkBase
    implements ICentralInterfaceHost, IGridTickable, ICraftingProvider,
               IAEAppEngInventory, IInventoryDestination, IConfigManagerHost,
               appeng.api.implementations.IUpgradeableHost, ITickable,
               com.github.aeddddd.ae2enhanced.item.memorycard.api.CentralBindingTarget {

    private DualityCentralInterface duality;
    private StackUpgradeInventory upgrades;

    private int channelCardTickCounter = 0;
    private boolean lastChannelCardState = false;

    /**
     * 绑定列表的键名.
     *
     * <p>存档 NBT 与客户端更新包共用该键，两者的值都是
     * {@link TargetBinding#writeToNBT()} 列表，因此 {@code DualityCentralInterface.readFromNBT}
     * 对二者都能正确解析。</p>
     */
    private static final String TAG_BINDINGS = "bindings";

    private static final Set<TileCentralMEInterface> ACTIVE_INTERFACES = Collections.newSetFromMap(new WeakHashMap<>());

    public TileCentralMEInterface() {
    }

    public static Set<TileCentralMEInterface> getActiveInterfaces() {
        return ACTIVE_INTERFACES;
    }

    // ---- ICentralInterfaceHost ----

    @Override
    public DualityCentralInterface getInterfaceDuality() {
        if (this.duality == null) {
            this.duality = new DualityCentralInterface(this);
        }
        return this.duality;
    }

    @Override
    public List<TargetBinding> getTargets() {
        return getInterfaceDuality().getBindings();
    }

    @Override
    public void saveChanges() {
        this.markDirty();
    }

    // ---- TileAENetworkBase ----

    @Override
    protected String getProxyName() {
        return "central_me_interface";
    }

    @Override
    protected ItemStack getProxyRepresentation() {
        return new ItemStack(getBlockType());
    }

    /**
     * 掉落中枢 ME 接口的所有内容物(样板、存储/返回栏、升级卡).
     */
    public void dropAllContents() {
        if (world == null || world.isRemote) return;
        DualityCentralInterface duality = getInterfaceDuality();
        duality.clearContents();
        // 升级卡
        appeng.util.Platform.spawnDrops(world, pos, getUpgradeStacks());
        clearUpgradeInventory();
    }

    private void clearUpgradeInventory() {
        IItemHandler upgrades = getInventoryByName("upgrades");
        if (upgrades != null) {
            for (int i = 0; i < upgrades.getSlots(); i++) {
                upgrades.extractItem(i, Integer.MAX_VALUE, false);
            }
        }
    }

    private java.util.List<ItemStack> getUpgradeStacks() {
        java.util.List<ItemStack> list = new java.util.ArrayList<>();
        IItemHandler upgrades = getInventoryByName("upgrades");
        if (upgrades != null) {
            for (int i = 0; i < upgrades.getSlots(); i++) {
                ItemStack stack = upgrades.getStackInSlot(i);
                if (!stack.isEmpty()) {
                    list.add(stack);
                }
            }
        }
        return list;
    }

    @Override
    public void disassemble() {
        if (world != null && !world.isRemote) {
            dropAllContents();
        }
    }

    @Override
    public void securityBreak() {
        if (world != null && !world.isRemote) {
            // 安全破坏时不掉落物品,与标准 AE2 行为一致
            world.destroyBlock(pos, false);
        }
    }

    @Override
    public appeng.api.networking.IGridNode getActionableNode() {
        return getProxy().getNode();
    }

    // ---- IGridTickable ----

    @Override
    public TickingRequest getTickingRequest(IGridNode node) {
        return getInterfaceDuality().getTickingRequest(node);
    }

    @Override
    public TickRateModulation tickingRequest(IGridNode node, int ticksSinceLastCall) {
        return getInterfaceDuality().tickingRequest(node, ticksSinceLastCall);
    }

    // ---- ICraftingProvider ----

    @Override
    public void provideCrafting(appeng.api.networking.crafting.ICraftingProviderHelper craftingTracker) {
        getInterfaceDuality().provideCrafting(craftingTracker);
    }

    @Override
    public boolean pushPattern(appeng.api.networking.crafting.ICraftingPatternDetails patternDetails, InventoryCrafting table) {
        return getInterfaceDuality().pushPattern(patternDetails, table);
    }

    @Override
    public boolean isBusy() {
        return getInterfaceDuality().isBusy();
    }

    // ---- IAEAppEngInventory ----

    @Override
    public void onChangeInventory(IItemHandler inv, int slot, appeng.util.inv.InvOperation mc, ItemStack removed, ItemStack added) {
        getInterfaceDuality().onChangeInventory(inv, slot, mc, removed, added);
        if (inv == getUpgrades()) {
            updateChannelCardState();
        }
    }

    // ---- IInventoryDestination ----

    @Override
    public boolean canInsert(ItemStack stack) {
        return getInterfaceDuality().canInsert(stack);
    }

    // ---- IConfigManagerHost ----

    @Override
    public IConfigManager getConfigManager() {
        return getInterfaceDuality().getConfigManager();
    }

    @Override
    public void updateSetting(IConfigManager manager, Enum settingName, Enum newValue) {
        this.markDirty();
    }

    // ---- IUpgradeableHost (via IConfigManagerHost + extra methods) ----

    public int getInstalledUpgrades(Upgrades u) {
        return getUpgrades().getInstalledUpgrades(u);
    }

    public IItemHandler getInventoryByName(String name) {
        if ("upgrades".equals(name)) {
            return getUpgrades();
        }
        return getInterfaceDuality().getInventoryByName(name);
    }

    @Override
    public net.minecraft.tileentity.TileEntity getTile() {
        return this;
    }

    private StackUpgradeInventory getUpgrades() {
        if (this.upgrades == null) {
            // 不能使用 proxy 表示：NBT 读取发生在 setPos 之前，getBlockType() 会落到原点方块，
            // 导致升级卡上限被永久缓存为 0（样板扩展卡插入后立即掉出）。按注册名取稳定表示。
            net.minecraft.block.Block block = net.minecraft.block.Block.getBlockFromName(
                    AE2Enhanced.MOD_ID + ":central_me_interface");
            ItemStack representation = block == null
                    ? getProxy().getMachineRepresentation() : new ItemStack(block);
            this.upgrades = new StackUpgradeInventory(representation, this, 4);
        }
        return this.upgrades;
    }

    private boolean hasChannelReceiverCard() {
        IItemHandler upgrades = getUpgrades();
        for (int i = 0; i < upgrades.getSlots(); i++) {
            ItemStack stack = upgrades.getStackInSlot(i);
            if (!stack.isEmpty() && stack.getItem() instanceof ItemChannelReceiverCard) {
                return true;
            }
        }
        return false;
    }

    private void updateChannelCardState() {
        boolean hasCard = hasChannelReceiverCard();
        if (hasCard == this.lastChannelCardState) {
            return;
        }
        this.lastChannelCardState = hasCard;
        if (hasCard) {
            getProxy().setFlags(GridFlags.REQUIRE_CHANNEL, GridFlags.DENSE_CAPACITY);
        } else {
            getProxy().setFlags(GridFlags.REQUIRE_CHANNEL);
        }
        IGridNode node = getProxy().getNode();
        if (node != null) {
            node.updateState();
            IGrid grid = node.getGrid();
            if (grid != null) {
                IPathingGrid pathing = grid.getCache(IPathingGrid.class);
                if (pathing != null) {
                    pathing.repath();
                }
            }
        }
        if (this.world != null) {
            IBlockState state = this.world.getBlockState(this.pos);
            this.world.notifyBlockUpdate(this.pos, state, state, 2);
        }
    }

    // ---- ITickable (Minecraft native tick) ----

    @Override
    public AECableType getCableConnectionType(@Nonnull AEPartLocation dir) {
        return hasChannelReceiverCard() ? AECableType.DENSE_SMART : AECableType.SMART;
    }

    @Override
    public net.minecraft.tileentity.TileEntity getTileEntity() {
        return this;
    }

    @Override
    public <T> T getCapability(net.minecraftforge.common.capabilities.Capability<T> capability, @javax.annotation.Nullable EnumFacing facing) {
        T result = getInterfaceDuality().getCapability(capability, facing);
        if (result != null) {
            return result;
        }
        return super.getCapability(capability, facing);
    }

    @Override
    public void validate() {
        super.validate();
        if (world != null && world.isRemote) {
            ACTIVE_INTERFACES.add(this);
        }
    }

    @Override
    public void invalidate() {
        super.invalidate();
        detachInterface();
    }

    @Override
    public void onChunkUnload() {
        super.onChunkUnload();
        detachInterface();
    }

    private void detachInterface() {
        if (world == null) return;
        if (world.isRemote) {
            // 描边快照也会创建 duality。即使单机有集成服务器，客户端也不持有物理会话。
            ACTIVE_INTERFACES.remove(this);
        } else if (this.duality != null) {
            this.duality.destroy();
        }
    }

    @MENetworkEventSubscribe
    public void ae2e$onChannelsChanged(MENetworkChannelsChanged event) {
        getInterfaceDuality().onGridStateChanged();
    }

    @MENetworkEventSubscribe
    public void ae2e$onPowerStatusChanged(MENetworkPowerStatusChange event) {
        getInterfaceDuality().onGridStateChanged();
    }

    @Override
    public void gridChanged() {
        getInterfaceDuality().onGridStateChanged();
    }

    @Override
    public void update() {
        if (world == null || world.isRemote) return;
        if (needsReady()) {
            clearNeedsReady();
            getProxy().setFlags(GridFlags.REQUIRE_CHANNEL);
            getProxy().onReady();
            getInterfaceDuality().initialize();
            updateChannelCardState();
            WirelessChannelConnectionHelper.tryConnect(this);
        }
        getInterfaceDuality().publishPatternChangeIfReady();
        if (++this.channelCardTickCounter >= 20) {
            this.channelCardTickCounter = 0;
            if (hasChannelReceiverCard()) {
                updateChannelCardState();
                WirelessChannelConnectionHelper.tryConnect(this);
            } else {
                WirelessChannelConnectionHelper.destroyConnection(this);
            }
        }
    }

    // ---- NBT ----

    @Override
    public void readFromNBT(NBTTagCompound compound) {
        super.readFromNBT(compound);
        getInterfaceDuality().readFromNBT(compound);
        getUpgrades().readFromNBT(compound, "upgrades");
    }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound compound) {
        super.writeToNBT(compound);
        getInterfaceDuality().writeToNBT(compound);
        getUpgrades().writeToNBT(compound, "upgrades");
        return compound;
    }

    // ---- 绑定管理 ----

    public void addBinding(TargetBinding binding) {
        getInterfaceDuality().addBinding(binding);
        this.markDirty();
        syncToClient();
    }

    public void removeBinding(TargetBinding binding) {
        getInterfaceDuality().removeBinding(binding);
        this.markDirty();
        syncToClient();
    }

    public void clearBindings() {
        getInterfaceDuality().clearBindings();
        this.markDirty();
        syncToClient();
    }

    @Override
    public int bindSelections(net.minecraft.world.World world,
            java.util.List<com.github.aeddddd.ae2enhanced.item.ItemUniversalMemoryCard.SelectionEntry> selections) {
        int bound = 0;
        for (com.github.aeddddd.ae2enhanced.item.ItemUniversalMemoryCard.SelectionEntry entry : selections) {
            if (entry.dim != world.provider.getDimension() || !world.isBlockLoaded(entry.pos)) continue;
            if (world.getTileEntity(entry.pos) == null) continue;
            String blockId = world.getBlockState(entry.pos).getBlock().getRegistryName().toString();
            addBinding(new TargetBinding(entry.pos, entry.dim, blockId));
            bound++;
        }
        return bound;
    }

    @Override
    public int clearBindingSelections() {
        int count = getInterfaceDuality().getBindings().size();
        clearBindings();
        return count;
    }

    private void syncToClient() {
        if (world != null && !world.isRemote) {
            net.minecraft.block.state.IBlockState state = world.getBlockState(pos);
            world.notifyBlockUpdate(pos, state, state, 2);
            sendBindingOutline();
        }
    }

    /**
     * 把绑定坐标列表发给正在跟踪本方块所在区块的玩家（描边渲染的数据来源）.
     *
     * <p>只发给"区块已下发给该玩家"的客户端：描边渲染要求接口方块实体在客户端存在，
     * 而这个条件与该集合重合，因此无需按距离估算同步半径。</p>
     */
    private void sendBindingOutline() {
        if (!(world instanceof net.minecraft.world.WorldServer)) {
            return;
        }
        net.minecraft.server.management.PlayerChunkMapEntry entry =
                ((net.minecraft.world.WorldServer) world).getPlayerChunkMap()
                        .getEntry(pos.getX() >> 4, pos.getZ() >> 4);
        if (entry == null) {
            return;
        }
        List<net.minecraft.entity.player.EntityPlayerMP> watchers = entry.getWatchingPlayers();
        if (watchers.isEmpty()) {
            return;
        }
        PacketCentralBindingOutline packet = new PacketCentralBindingOutline(
                world.provider.getDimension(), pos, getInterfaceDuality().getBindings());
        for (net.minecraft.entity.player.EntityPlayerMP player : watchers) {
            AE2Enhanced.network.sendTo(packet, player);
        }
    }

    /**
     * 应用客户端描边数据快照（服务端调用无操作）.
     *
     * <p>由 {@link PacketCentralBindingOutline} 与 {@link #handleUpdateTag} 调用；
     * 服务端权威绑定列表不允许被描边快照覆盖，因此这里显式拒绝非远程世界。</p>
     */
    public void applyBindingSnapshot(List<TargetBinding> bindings) {
        if (world != null && !world.isRemote) {
            return;
        }
        getInterfaceDuality().setBindingSnapshot(bindings);
    }

    // ---- 客户端同步 ----

    /**
     * 客户端更新包：只携带绑定坐标列表（描边渲染所需）.
     *
     * <p>旧实现把 duality 全量 NBT（9 格 config + 36 个样板 + 9 格 storage + 待注入产物）
     * 塞进更新包发给所有追踪客户端，而客户端实际只消费其中的 bindings。
     * config / 样板 / storage 的客户端内容由 Container 槽位协议同步（与 AE2 原版接口一致），
     * 因此这里只保留绑定列表；{@code getUpdateTag} 不是存档 NBT，不影响持久化。</p>
     */
    @Override
    public NBTTagCompound getUpdateTag() {
        NBTTagCompound tag = super.getUpdateTag();
        NBTTagList list = new NBTTagList();
        for (TargetBinding binding : getInterfaceDuality().getBindings()) {
            list.appendTag(binding.writeToNBT());
        }
        tag.setTag(TAG_BINDINGS, list);
        return tag;
    }

    @Override
    public void handleUpdateTag(NBTTagCompound tag) {
        // 更新包只含绑定列表；不能走完整 readFromNBT 重置 config/样板/storage/升级。
        applyBindingTag(tag);
    }

    /** 从更新包读取绑定列表并写入客户端快照；无该键时保持现状. */
    private void applyBindingTag(NBTTagCompound tag) {
        if (!tag.hasKey(TAG_BINDINGS)) {
            return;
        }
        NBTTagList list = tag.getTagList(TAG_BINDINGS, 10);
        List<TargetBinding> bindings = new java.util.ArrayList<>(list.tagCount());
        for (int i = 0; i < list.tagCount(); i++) {
            bindings.add(TargetBinding.readFromNBT(list.getCompoundTagAt(i)));
        }
        applyBindingSnapshot(bindings);
    }

    @Override
    public net.minecraft.network.play.server.SPacketUpdateTileEntity getUpdatePacket() {
        return new net.minecraft.network.play.server.SPacketUpdateTileEntity(pos, -1, getUpdateTag());
    }

    @Override
    public void onDataPacket(net.minecraft.network.NetworkManager net, net.minecraft.network.play.server.SPacketUpdateTileEntity pkt) {
        handleUpdateTag(pkt.getNbtCompound());
    }
}

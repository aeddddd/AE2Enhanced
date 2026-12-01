package com.github.aeddddd.ae2enhanced.mixin.late.sd;

import appeng.api.networking.IGridNode;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.data.IAEItemStack;
import appeng.capabilities.Capabilities;
import appeng.me.helpers.IGridProxyable;
import appeng.me.storage.ITickingMonitor;
import appeng.parts.misc.PartStorageBus;
import com.github.aeddddd.ae2enhanced.integration.drawer.DrawerMonitorWrapper;
import com.github.aeddddd.ae2enhanced.integration.drawer.sd.StorageDrawersAdapter;
import com.jaquadro.minecraft.storagedrawers.api.capabilities.IItemRepository;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.items.CapabilityItemHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 替换 StorageDrawers 的 ItemRepositoryAdapter 为 Hash 索引优化版本,
 * 并在存储总线因区块加载顺序导致未连接时自动重试.
 *
 * <p>在 {@link PartStorageBus#getInventoryWrapper} 返回 ItemRepositoryAdapter 时,
 * 使用 {@link StorageDrawersAdapter} + {@link DrawerMonitorWrapper} 替代,
 * 使 getAvailableItems() 利用 TileEntityController.drawerPrimaryLookup Hash 索引.</p>
 *
 * <p>额外增加重连逻辑：存储总线加入世界后的一段时间内,如果仍未连接到有效容器,
 * 会自动重新扫描相邻方块,避免重进存档后因相邻方块未加载而必须手动破坏重放.
 * 重建监视器会让适配器重新做一次全量扫描, 因此只有相邻 tile 或其可用能力集合
 * 相对上一次尝试发生变化时才触发 resetCache.</p>
 */
@Mixin(value = PartStorageBus.class, remap = false)
public class MixinPartStorageBus {

    private static final int CAP_ACCESSOR = 1;
    private static final int CAP_REPOSITORY = 2;
    private static final int CAP_ITEM_HANDLER = 4;
    private static final int RECONNECT_COOLDOWN_TICKS = 100;

    @Shadow
    protected ITickingMonitor monitor;

    @Shadow
    protected void resetCache(boolean fullReset) {
    }

    // 加入世界后尝试重连的剩余次数
    @Unique
    private int ae2enhanced$reconnectAttempts = 0;
    // 上一次已触发重建的相邻 tile 及其能力集合
    @Unique
    private TileEntity ae2enhanced$lastReconnectTarget;
    @Unique
    private int ae2enhanced$lastReconnectCapabilities = -1;
    @Unique
    private int ae2enhanced$reconnectCooldown;

    @Inject(method = "getInventoryWrapper", at = @At("RETURN"), cancellable = true)
    private void ae2enhanced$replaceItemRepositoryAdapter(TileEntity target, CallbackInfoReturnable<IMEInventory<IAEItemStack>> cir) {
        IMEInventory<IAEItemStack> result = cir.getReturnValue();
        // 只有当返回的是 ItemRepositoryAdapter 时才替换
        if (result != null && result.getClass().getName().equals("appeng.parts.misc.ItemRepositoryAdapter")) {
            try {
                EnumFacing targetSide = ((PartStorageBus) (Object) this).getSide().getFacing().getOpposite();
                if (PartStorageBus.ITEM_REPOSITORY_CAPABILITY != null
                        && target.hasCapability(PartStorageBus.ITEM_REPOSITORY_CAPABILITY, targetSide)) {
                    IItemRepository repo = target.getCapability(PartStorageBus.ITEM_REPOSITORY_CAPABILITY, targetSide);
                    if (repo != null) {
                        appeng.api.storage.channels.IItemStorageChannel channel =
                                appeng.api.AEApi.instance().storage().getStorageChannel(
                                        appeng.api.storage.channels.IItemStorageChannel.class);
                        StorageDrawersAdapter adapter = new StorageDrawersAdapter(repo, target, channel);
                        DrawerMonitorWrapper monitor = new DrawerMonitorWrapper(adapter, channel,
                                (IGridProxyable) (Object) this);
                        cir.setReturnValue(monitor);
                    }
                }
            } catch (Exception ignored) {
                // 任何异常保持原有行为
            }
        }
    }

    @Inject(method = "tickingRequest", at = @At("RETURN"), cancellable = true)
    private void ae2enhanced$reconnectIfDisconnected(IGridNode node, int ticksSinceLastCall,
                                                     CallbackInfoReturnable<TickRateModulation> cir) {
        if (this.monitor != null) {
            // 已连接: 结束重连窗口并清除"已尝试"标记, 允许下次断连重新探测
            this.ae2enhanced$reconnectAttempts = 0;
            this.ae2enhanced$lastReconnectTarget = null;
            this.ae2enhanced$lastReconnectCapabilities = -1;
            this.ae2enhanced$reconnectCooldown = 0;
            return;
        }

        if (this.ae2enhanced$reconnectCooldown > 0) {
            if (--this.ae2enhanced$reconnectCooldown == 0) {
                // 冷却结束：允许同一相邻方块再开一个探测窗口，避免永久放弃。
                this.ae2enhanced$lastReconnectTarget = null;
                this.ae2enhanced$lastReconnectCapabilities = -1;
            }
            return;
        }

        TileEntity target = ae2enhanced$getNeighborTile();
        if (!ae2enhanced$isStorageDrawersTarget(target)) {
            // 相邻方块不是 SD 容器(或尚未加载出该 tile), 没有可重连的对象
            this.ae2enhanced$reconnectAttempts = 0;
            return;
        }

        if (this.ae2enhanced$reconnectAttempts == 0) {
            // 首次或上一个窗口结束后, 只有相邻 tile/能力集合变化才重新开窗;
            // 状态未变时再次 reset 只会重复整表扫描, 结果必然相同
            if (!ae2enhanced$rebuildWanted(target)) {
                this.ae2enhanced$reconnectCooldown = RECONNECT_COOLDOWN_TICKS;
                return;
            }
            this.ae2enhanced$reconnectAttempts = 8;
        }

        this.ae2enhanced$reconnectAttempts--;
        if (ae2enhanced$markRebuild(target)) {
            this.resetCache(true);
        }
        // 仍未连接且还有剩余次数时保持唤醒,继续重试
        if (this.ae2enhanced$reconnectAttempts > 0) {
            cir.setReturnValue(TickRateModulation.URGENT);
        } else {
            // 窗口耗尽仍未连接：进入冷却，之后允许同一目标再试，而不是永久放弃。
            this.ae2enhanced$reconnectCooldown = RECONNECT_COOLDOWN_TICKS;
        }
    }

    /**
     * 相邻 tile 或它的能力集合相对上一次尝试是否已变化; 未变化时重建监视器只会白做一次全表扫描.
     * 本方法只做判断, 不记录状态.
     */
    private boolean ae2enhanced$rebuildWanted(TileEntity target) {
        int capabilities = ae2enhanced$capabilityMask(target);
        return capabilities < 0
                || target != this.ae2enhanced$lastReconnectTarget
                || capabilities != this.ae2enhanced$lastReconnectCapabilities;
    }

    /**
     * 记录本次尝试的相邻 tile 与能力集合, 并在状态相对上次已变化时返回 true (需要重建).
     */
    private boolean ae2enhanced$markRebuild(TileEntity target) {
        int capabilities = ae2enhanced$capabilityMask(target);
        if (capabilities < 0) {
            // 能力探测失败时不缓存判断,下次 tick 再试
            return true;
        }
        if (target == this.ae2enhanced$lastReconnectTarget
                && capabilities == this.ae2enhanced$lastReconnectCapabilities) {
            return false;
        }
        this.ae2enhanced$lastReconnectTarget = target;
        this.ae2enhanced$lastReconnectCapabilities = capabilities;
        return true;
    }

    private int ae2enhanced$capabilityMask(TileEntity target) {
        if (target == null) {
            return 0;
        }
        int mask = 0;
        try {
            EnumFacing targetSide = ((PartStorageBus) (Object) this).getSide().getFacing().getOpposite();
            Capability<?> accessorCapability = Capabilities.STORAGE_MONITORABLE_ACCESSOR;
            if (accessorCapability != null && target.hasCapability(accessorCapability, targetSide)) {
                mask |= CAP_ACCESSOR;
            }
            Capability<IItemRepository> repositoryCapability = PartStorageBus.ITEM_REPOSITORY_CAPABILITY;
            if (repositoryCapability != null && target.hasCapability(repositoryCapability, targetSide)) {
                mask |= CAP_REPOSITORY;
            }
            if (target.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, targetSide)) {
                mask |= CAP_ITEM_HANDLER;
            }
        } catch (Exception ignored) {
            return -1;
        }
        return mask;
    }

    private TileEntity ae2enhanced$getNeighborTile() {
        try {
            PartStorageBus self = (PartStorageBus) (Object) this;
            TileEntity hostTile = self.getHost().getTile();
            EnumFacing facing = self.getSide().getFacing();
            BlockPos neighbor = hostTile.getPos().offset(facing);
            return hostTile.getWorld().getTileEntity(neighbor);
        } catch (Exception ignored) {
            return null;
        }
    }

    private boolean ae2enhanced$isStorageDrawersTarget(TileEntity target) {
        if (target == null || PartStorageBus.ITEM_REPOSITORY_CAPABILITY == null) {
            return false;
        }
        try {
            PartStorageBus self = (PartStorageBus) (Object) this;
            EnumFacing targetSide = self.getSide().getFacing().getOpposite();
            return target.hasCapability(PartStorageBus.ITEM_REPOSITORY_CAPABILITY, targetSide);
        } catch (Exception ignored) {
            return false;
        }
    }
}

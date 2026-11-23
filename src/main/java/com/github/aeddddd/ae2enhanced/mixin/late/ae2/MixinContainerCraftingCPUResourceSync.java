package com.github.aeddddd.ae2enhanced.mixin.late.ae2;

import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.container.implementations.ContainerCraftingCPU;
import appeng.me.cluster.implementations.CraftingCPUCluster;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.config.ServerConfig;
import com.github.aeddddd.ae2enhanced.crafting.CraftingResourceStatus;
import com.github.aeddddd.ae2enhanced.crafting.CraftingResourceStatusService;
import com.github.aeddddd.ae2enhanced.network.packet.PacketCraftingResourceSync;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.IContainerListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

@Mixin(value = ContainerCraftingCPU.class, remap = false)
public abstract class MixinContainerCraftingCPUResourceSync {
    @Unique
    private static final AtomicLong NEXT_SESSION = new AtomicLong(1L);
    @Shadow
    private CraftingCPUCluster monitor;
    @Shadow
    private IGrid network;
    @Unique
    private long ae2e$session = NEXT_SESSION.getAndIncrement();
    @Unique
    private List<CraftingResourceStatus> ae2e$lastSent = Collections.emptyList();
    @Unique
    private long ae2e$lastSyncTick = Long.MIN_VALUE;
    @Unique
    private boolean ae2e$forceSync = true;

    @Inject(method = "setCPU", at = @At("TAIL"))
    private void ae2e$selectCpu(ICraftingCPU cpu, CallbackInfo ci) {
        ae2e$session = NEXT_SESSION.getAndIncrement();
        ae2e$forceSync = true;
        ae2e$lastSent = Collections.emptyList();
    }

    @Inject(method = "func_75142_b", at = @At("HEAD"))
    private void ae2e$syncResources(CallbackInfo ci) {
        if (network == null) return;
        long tick = ae2e$firstPlayerTick();
        if (!ae2e$forceSync && tick - ae2e$lastSyncTick < ServerConfig.current().terminal.guiSyncFloodIntervalTicks) {
            return;
        }
        ae2e$lastSyncTick = tick;
        List<CraftingResourceStatus> statuses = monitor == null ? Collections.emptyList()
                : CraftingResourceStatusService.snapshot(monitor, network);
        if (!ae2e$forceSync && statuses.equals(ae2e$lastSent)) return;
        ae2e$forceSync = false;
        ae2e$lastSent = statuses;
        long revision = statuses.isEmpty() ? 0L : statuses.get(0).statusRevision;
        PacketCraftingResourceSync packet = new PacketCraftingResourceSync(ae2e$session, revision, statuses);
        for (IContainerListener listener : ((com.github.aeddddd.ae2enhanced.mixin.late.accessor.IContainerListenersAccessor) this).ae2e$listeners()) {
            if (listener instanceof EntityPlayerMP) {
                AE2Enhanced.network.sendTo(packet, (EntityPlayerMP) listener);
            }
        }
    }

    @Unique
    private long ae2e$firstPlayerTick() {
        for (IContainerListener listener : ((com.github.aeddddd.ae2enhanced.mixin.late.accessor.IContainerListenersAccessor) this).ae2e$listeners()) {
            if (listener instanceof EntityPlayerMP) {
                return ((EntityPlayerMP) listener).world.getTotalWorldTime();
            }
        }
        return ae2e$lastSyncTick == Long.MIN_VALUE ? 0L : ae2e$lastSyncTick + 1L;
    }
}

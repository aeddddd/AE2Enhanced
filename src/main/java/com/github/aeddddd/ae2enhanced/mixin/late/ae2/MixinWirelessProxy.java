package com.github.aeddddd.ae2enhanced.mixin.late.ae2;

import appeng.api.networking.IGridNode;
import appeng.helpers.IInterfaceHost;
import appeng.fluids.helper.IFluidInterfaceHost;
import appeng.me.helpers.AENetworkProxy;
import appeng.util.Platform;
import appeng.util.inv.IAEAppEngInventory;
import com.github.aeddddd.ae2enhanced.tile.network.WirelessChannelConnectionHelper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = AENetworkProxy.class, remap = false)
public class MixinWirelessProxy {
    @Shadow private IGridNode node;

    @Inject(method = "onReady", at = @At("TAIL"))
    private void ae2e$receiverReady(CallbackInfo ci) {
        if (!Platform.isServer() || node == null) return;
        Object host = node.getMachine();
        if (host instanceof IFluidInterfaceHost) {
            WirelessChannelConnectionHelper.tryConnect(((IFluidInterfaceHost) host).getDualityFluidInterface());
        } else if (host instanceof IAEAppEngInventory) {
            WirelessChannelConnectionHelper.tryConnect((IAEAppEngInventory) host);
        } else if (host instanceof IInterfaceHost) {
            WirelessChannelConnectionHelper.tryConnect(((IInterfaceHost) host).getInterfaceDuality());
        }
    }

    @Inject(method = "invalidate", at = @At("HEAD"))
    private void ae2e$forgetWirelessNode(CallbackInfo ci) {
        if (node != null && Platform.isServer()) WirelessChannelConnectionHelper.onInvalidated(node);
    }
}

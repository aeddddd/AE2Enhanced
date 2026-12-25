package com.github.aeddddd.ae2enhanced.util;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEStack;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.util.compat.Ae2fcFluidHelper;
import com.github.aeddddd.ae2enhanced.util.compat.Ae2fcGasHelper;
import com.github.aeddddd.ae2enhanced.util.reflection.GasReflectionHelper;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fluids.capability.IFluidHandler;

import java.util.function.Function;

/** Simulation limits the request. Only committed amounts count; the bus owns no inventory. */
public final class BusTransfer {
    private BusTransfer() {}

    public interface Receiver<T> {
        int accept(T stack) throws Exception;
    }

    public static <T extends IAEStack<T>> long exportTo(IMEMonitor<T> network, IActionSource source, T request,
                                                Receiver<T> target, Function<T, ItemStack> pack,
                                                TileEntity host) throws Exception {
        T taken = network.extractItems(request, Actionable.MODULATE, source);
        if (taken == null || taken.getStackSize() <= 0) return 0;
        long amount = taken.getStackSize();
        long sent = Math.max(0L, Math.min(amount, target.accept(taken.copy())));
        if (sent < amount) {
            taken.setStackSize(amount - sent);
            T rejected = network.injectItems(taken, Actionable.MODULATE, source);
            if (rejected != null && rejected.getStackSize() > 0) spill(host, rejected, pack);
        }
        return sent;
    }

    public static <T extends IAEStack<T>> long importFrom(IMEMonitor<T> network, IActionSource source, T actual,
                                                 Receiver<T> refund, Function<T, ItemStack> pack,
                                                 TileEntity host) throws Exception {
        long amount = actual.getStackSize();
        T rejected = network.injectItems(actual, Actionable.MODULATE, source);
        if (rejected == null || rejected.getStackSize() <= 0) return amount;
        long remainder = rejected.getStackSize();
        long returned = Math.max(0, refund.accept(rejected.copy()));
        if (returned < remainder) {
            rejected.setStackSize(remainder - returned);
            spill(host, rejected, pack);
        }
        return Math.max(0L, amount - remainder);
    }

    public static long sendFluid(IMEMonitor<IAEFluidStack> inv, IActionSource source, IAEFluidStack request,
                          IFluidHandler tank, TileEntity host) throws Exception {
        return exportTo(inv, source, request, s -> tank.fill(s.getFluidStack(), true),
                s -> Ae2fcFluidHelper.packFluid2Drops(s.getFluidStack()), host);
    }

    public static long takeFluid(IMEMonitor<IAEFluidStack> inv, IActionSource source, IAEFluidStack actual,
                          IFluidHandler tank, TileEntity host) throws Exception {
        return importFrom(inv, source, actual, s -> tank.fill(s.getFluidStack(), true),
                s -> Ae2fcFluidHelper.packFluid2Drops(s.getFluidStack()), host);
    }

    public static <T extends IAEStack<T>> long gas(boolean exporting, IMEMonitor<T> inv, IActionSource source, T stack,
                                          Function<T, Object> gasStack, Object handler, EnumFacing side,
                                          TileEntity host) throws Exception {
        Receiver<T> receive = s -> GasReflectionHelper.receiveGas(handler, side, gasStack.apply(s), true);
        Function<T, ItemStack> pack = s -> Ae2fcGasHelper.packGas2Drops(gasStack.apply(s));
        return exporting ? exportTo(inv, source, stack, receive, pack, host)
                : importFrom(inv, source, stack, receive, pack, host);
    }

    private static <T extends IAEStack<T>> void spill(TileEntity host, T rejected, Function<T, ItemStack> pack) {
        ItemStack drop = pack.apply(rejected);
        if (drop == null || drop.isEmpty()) {
            AE2Enhanced.LOGGER.error("Bus at {} cannot represent rejected resource {} x {}",
                    host.getPos(), rejected, rejected.getStackSize());
            return;
        }
        dropItems(host, drop);
    }

    public static void dropItems(TileEntity host, ItemStack stack) {
        if (stack.isEmpty()) return;
        BlockPos pos = host.getPos();
        ItemStack left = stack.copy();
        while (!left.isEmpty()) {
            ItemStack part = left.splitStack(Math.max(1, Math.min(127, left.getMaxStackSize())));
            if (!host.getWorld().spawnEntity(new EntityItem(host.getWorld(),
                    pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, part))) {
                AE2Enhanced.LOGGER.error("Bus at {} failed to spawn {} x {}", pos, part,
                        left.getCount() + part.getCount());
                return;
            }
        }
    }
}

package com.github.aeddddd.ae2enhanced.item.reflection;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.data.IAEItemStack;
import appeng.tile.inventory.AppEngInternalAEInventory;
import com.github.aeddddd.ae2enhanced.item.ItemEssentiaDrop;
import com.github.aeddddd.ae2enhanced.item.ItemRegistry;
import com.github.aeddddd.ae2enhanced.item.fakeitem.FakeEssentias;
import com.github.aeddddd.ae2enhanced.item.fakeitem.FakeItemRegister;
import com.github.aeddddd.ae2enhanced.util.essentia.EssentiaChannelAccessor;
import com.github.aeddddd.ae2enhanced.util.BusTransfer;
import net.minecraft.item.ItemStack;
import thaumcraft.api.aspects.IEssentiaTransport;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import thaumicenergistics.api.EssentiaStack;
import thaumicenergistics.api.storage.IAEEssentiaStack;
import thaumicenergistics.integration.appeng.AEEssentiaStack;

/**
 * 所有涉及 thaumcraft / thaumicenergistics 的 Essentia 逻辑集中在此处.
 * 此类只在运行时通过 Class.forName 加载,避免在 Part 类加载时触发
 * thaumicenergistics 类缺失导致的 NoClassDefFoundError.
 */
public class EssentiaBusHelper {

    private static long transfer(boolean exporting, IEssentiaTransport transport, EnumFacing side,
                                 IMEMonitor<IAEEssentiaStack> inv, IAEEssentiaStack stack,
                                 IActionSource source) throws Exception {
        // IEssentiaTransport has no simulated add. Only deliver what the network actually yielded.
        BusTransfer.Receiver<IAEEssentiaStack> receive = s ->
                transport.addEssentia(s.getAspect(), (int) s.getStackSize(), side);
        TileEntity target = (TileEntity) transport;
        return exporting ? BusTransfer.exportTo(inv, source, stack, receive, EssentiaBusHelper::drop, target)
                : BusTransfer.importFrom(inv, source, stack, receive, EssentiaBusHelper::drop, target);
    }

    private static ItemStack drop(IAEEssentiaStack stack) {
        IAEItemStack packed = packEssentia(stack);
        return packed == null ? ItemStack.EMPTY : packed.createItemStack();
    }

    // region FakeEssentias 功能(供 Mixin / Helper 自身使用)

    public static IAEItemStack packEssentia(IAEEssentiaStack essentiaStack) {
        return FakeItemRegister.packAEStack(essentiaStack, ItemRegistry.ESSENTIA_DROP);
    }

    public static IAEEssentiaStack unpackEssentia(IAEItemStack itemStack) {
        return FakeEssentias.unpackEssentia(itemStack);
    }

    // endregion

    // region Import Bus

    @SuppressWarnings("unchecked")
    public static boolean importEssentias(appeng.api.networking.IGrid grid, TileEntity target, EnumFacing opposite,
                                           AppEngInternalAEInventory config, IActionSource source) throws Exception {
        thaumcraft.api.aspects.IEssentiaTransport transport = (thaumcraft.api.aspects.IEssentiaTransport) target;
        IMEMonitor<IAEEssentiaStack> inv = (IMEMonitor<IAEEssentiaStack>) EssentiaChannelAccessor.getEssentiaInventory(grid);
        if (inv == null) return false;

        for (int x = 0; x < config.getSlots(); x++) {
            if (tryImportEssentiaSlot(transport, inv, config.getAEStackInSlot(x), opposite, source)) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    public static boolean importEssentiaSlot(appeng.api.networking.IGrid grid, TileEntity target, EnumFacing opposite,
                                              IAEItemStack filter, IActionSource source) throws Exception {
        thaumcraft.api.aspects.IEssentiaTransport transport = (thaumcraft.api.aspects.IEssentiaTransport) target;
        IMEMonitor<IAEEssentiaStack> inv = (IMEMonitor<IAEEssentiaStack>) EssentiaChannelAccessor.getEssentiaInventory(grid);
        if (inv == null) return false;
        return tryImportEssentiaSlot(transport, inv, filter, opposite, source);
    }

    private static boolean tryImportEssentiaSlot(thaumcraft.api.aspects.IEssentiaTransport transport,
                                                  IMEMonitor<IAEEssentiaStack> inv, IAEItemStack filter,
                                                  EnumFacing opposite, IActionSource source) throws Exception {
        if (filter == null || !ItemEssentiaDrop.isEssentiaDrop(filter.createItemStack())) return false;

        IAEEssentiaStack wanted = unpackEssentia(filter);
        if (wanted == null || wanted.getAspect() == null) return false;

        int available = transport.getEssentiaAmount(opposite);
        if (available <= 0) return false;

        int toTake = Math.min(available, 64);
        EssentiaStack essStack = new EssentiaStack(wanted.getAspect().getTag(), toTake);
        IAEEssentiaStack aeEss = AEEssentiaStack.fromEssentiaStack(essStack);
        if (aeEss == null) return false;

        IAEEssentiaStack notInserted = inv.injectItems(aeEss, Actionable.SIMULATE, source);
        long canInsert = aeEss.getStackSize() - (notInserted != null ? notInserted.getStackSize() : 0);
        if (canInsert <= 0) return false;

        int actual = transport.takeEssentia(wanted.getAspect(), (int) canInsert, opposite);
        if (actual > 0) {
            EssentiaStack actualStack = new EssentiaStack(wanted.getAspect().getTag(), actual);
            IAEEssentiaStack toInsert = AEEssentiaStack.fromEssentiaStack(actualStack);
            return transfer(false, transport, opposite, inv, toInsert, source) > 0;
        }
        return false;
    }

    // endregion

    // region Export Bus (Single Slot)

    @SuppressWarnings("unchecked")
    public static boolean exportEssentiaSlot(appeng.api.networking.IGrid grid, TileEntity target, EnumFacing opposite,
                                              IAEItemStack filter, IActionSource source) throws Exception {
        thaumcraft.api.aspects.IEssentiaTransport transport = (thaumcraft.api.aspects.IEssentiaTransport) target;

        // 复用 EssentiaChannelAccessor 的静态缓存通道，避免每次调用 Class.forName + getMethod
        IMEMonitor<IAEEssentiaStack> inv = (IMEMonitor<IAEEssentiaStack>) EssentiaChannelAccessor.getEssentiaInventory(grid);
        if (inv == null) return false;

        if (filter == null || !ItemEssentiaDrop.isEssentiaDrop(filter.createItemStack())) return false;

        IAEEssentiaStack wanted = unpackEssentia(filter);
        if (wanted == null || wanted.getAspect() == null) return false;

        int toSend = (int) Math.min(wanted.getStackSize(), 64);
        EssentiaStack essStack = new EssentiaStack(wanted.getAspect().getTag(), toSend);
        IAEEssentiaStack aeEss = AEEssentiaStack.fromEssentiaStack(essStack);
        if (aeEss == null) return false;

        IAEEssentiaStack out = inv.extractItems(aeEss, Actionable.SIMULATE, source);
        if (out == null || out.getStackSize() <= 0) return false;

        return transfer(true, transport, opposite, inv, out.copy(), source) > 0;
    }

    // endregion

    // region Export Bus

    @SuppressWarnings("unchecked")
    public static boolean exportEssentias(appeng.api.networking.IGrid grid, TileEntity target, EnumFacing opposite,
                                           AppEngInternalAEInventory config, IActionSource source) throws Exception {
        thaumcraft.api.aspects.IEssentiaTransport transport = (thaumcraft.api.aspects.IEssentiaTransport) target;

        // 复用 EssentiaChannelAccessor 的静态缓存通道，避免每次调用 Class.forName + getMethod
        IMEMonitor<IAEEssentiaStack> inv = (IMEMonitor<IAEEssentiaStack>) EssentiaChannelAccessor.getEssentiaInventory(grid);
        if (inv == null) return false;

        boolean worked = false;

        for (int x = 0; x < config.getSlots(); x++) {
            IAEItemStack filter = config.getAEStackInSlot(x);
            if (filter == null || !ItemEssentiaDrop.isEssentiaDrop(filter.createItemStack())) continue;

            IAEEssentiaStack wanted = unpackEssentia(filter);
            if (wanted == null || wanted.getAspect() == null) continue;

            int toSend = (int) Math.min(wanted.getStackSize(), 64);
            EssentiaStack essStack = new EssentiaStack(wanted.getAspect().getTag(), toSend);
            IAEEssentiaStack aeEss = AEEssentiaStack.fromEssentiaStack(essStack);
            if (aeEss == null) continue;

            IAEEssentiaStack out = inv.extractItems(aeEss, Actionable.SIMULATE, source);
            if (out == null || out.getStackSize() <= 0) continue;

            if (transfer(true, transport, opposite, inv, out.copy(), source) > 0) {
                worked = true;
                break;
            }
        }

        return worked;
    }

    // endregion

    // region Stocking Bus

    @SuppressWarnings("unchecked")
    public static long stockEssentias(appeng.api.networking.IGrid grid, TileEntity target, EnumFacing opposite,
                                       IAEItemStack filter, long targetAmount, long maxWork,
                                       int modeOrdinal, IActionSource source) throws Exception {
        thaumcraft.api.aspects.IEssentiaTransport transport = (thaumcraft.api.aspects.IEssentiaTransport) target;

        // 复用 EssentiaChannelAccessor 的静态缓存通道，避免每次调用 Class.forName + getMethod
        IMEMonitor<IAEEssentiaStack> inv = (IMEMonitor<IAEEssentiaStack>) EssentiaChannelAccessor.getEssentiaInventory(grid);
        if (inv == null) return 0;

        IAEEssentiaStack wanted = unpackEssentia(filter);
        if (wanted == null || wanted.getAspect() == null) {
            return 0;
        }

        int actual = 0;
        thaumcraft.api.aspects.Aspect faceAspect = transport.getEssentiaType(opposite);
        if (faceAspect != null && faceAspect.equals(wanted.getAspect())) {
            actual = transport.getEssentiaAmount(opposite);
        }
        long delta = targetAmount - actual;
        long consumed = 0;

        // 补货：网络 → 外部
        if (delta > 0 && modeOrdinal != 2) { // RECOVER_ONLY = 2
            int toSupply = (int) Math.min(delta, maxWork);
            EssentiaStack essStack = new EssentiaStack(wanted.getAspect().getTag(), toSupply);
            IAEEssentiaStack aeEss = AEEssentiaStack.fromEssentiaStack(essStack);
            if (aeEss != null) {
                IAEEssentiaStack out = inv.extractItems(aeEss, Actionable.SIMULATE, source);
                long canExtract = out != null ? out.getStackSize() : 0;
                if (canExtract > 0) {
                    consumed = transfer(true, transport, opposite, inv, out.copy(), source);
                }
            }
        }

        // 回收：外部 → 网络
        if (delta < 0 && modeOrdinal != 1) { // SUPPLY_ONLY = 1
            int toRecover = (int) Math.min(-delta, maxWork);
            toRecover = (int) Math.min(toRecover, actual);
            if (toRecover > 0) {
                EssentiaStack essStack = new EssentiaStack(wanted.getAspect().getTag(), toRecover);
                IAEEssentiaStack aeEss = AEEssentiaStack.fromEssentiaStack(essStack);
                if (aeEss != null) {
                    IAEEssentiaStack notInserted = inv.injectItems(aeEss, Actionable.SIMULATE, source);
                    long canInsert = aeEss.getStackSize() - (notInserted != null ? notInserted.getStackSize() : 0);
                    if (canInsert > 0) {
                        int taken = transport.takeEssentia(wanted.getAspect(), (int) canInsert, opposite);
                        if (taken > 0) {
                            EssentiaStack insertStack = new EssentiaStack(wanted.getAspect().getTag(), taken);
                            IAEEssentiaStack toInsert = AEEssentiaStack.fromEssentiaStack(insertStack);
                            consumed = transfer(false, transport, opposite, inv, toInsert, source);
                        }
                    }
                }
            }
        }

        return consumed;
    }

    // endregion
}

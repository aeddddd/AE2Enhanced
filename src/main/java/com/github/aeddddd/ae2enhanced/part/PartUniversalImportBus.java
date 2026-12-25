package com.github.aeddddd.ae2enhanced.part;



import appeng.api.config.FuzzyMode;
import appeng.api.config.Settings;
import appeng.api.config.Upgrades;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.parts.IPartModel;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.channels.IFluidStorageChannel;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.config.Actionable;
import com.github.aeddddd.ae2enhanced.util.BusTransfer;
import appeng.api.storage.data.IAEItemStack;
import appeng.core.settings.TickRates;
import appeng.fluids.util.AEFluidStack;
import appeng.items.parts.PartModels;
import appeng.parts.PartModel;
import appeng.util.InventoryAdaptor;
import appeng.util.Platform;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.guiapi.GuiCatalog;


import com.github.aeddddd.ae2enhanced.util.reflection.GasReflectionHelper;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fml.common.Loader;

/**
 * E1a：通用输入总线.
 * 同时支持物品、流体、气体(Mekanism)、源质(Thaumcraft)的导入.
 */
public class PartUniversalImportBus extends PartUniversalBusBase {

    @PartModels
    public static final ResourceLocation[] MODELS = new ResourceLocation[]{
            new ResourceLocation(AE2Enhanced.MOD_ID, "part/universal_import_bus_base"),
            new ResourceLocation("appliedenergistics2", "part/import_bus_off"),
            new ResourceLocation("appliedenergistics2", "part/import_bus_on"),
            new ResourceLocation("appliedenergistics2", "part/import_bus_has_channel")
    };

    public static final IPartModel MODELS_OFF = new PartModel(new ResourceLocation[]{MODELS[0], MODELS[1]});
    public static final IPartModel MODELS_ON = new PartModel(new ResourceLocation[]{MODELS[0], MODELS[2]});
    public static final IPartModel MODELS_HAS_CHANNEL = new PartModel(new ResourceLocation[]{MODELS[0], MODELS[3]});

    // 源质反射缓存：静态初始化一次，加载失败（Thaumcraft/ThaumicEnergistics 缺席）则源质功能静默禁用
    // 使用 MethodHandle(static final 可被 JIT 常量折叠内联),避免每 tick Method.invoke 的访问检查与参数装箱开销
    private static final Class<?> IE_TRANSPORT_CLASS;
    private static final java.lang.invoke.MethodHandle ESSENTIA_IMPORT_SLOT_HANDLE;
    private static final java.lang.invoke.MethodHandle ESSENTIA_IMPORT_ALL_HANDLE;
    static {
        Class<?> ieTransport = null;
        java.lang.invoke.MethodHandle importSlot = null;
        java.lang.invoke.MethodHandle importAll = null;
        try {
            if (Loader.isModLoaded("thaumcraft") && Loader.isModLoaded("thaumicenergistics")) {
                ieTransport = Class.forName("thaumcraft.api.aspects.IEssentiaTransport");
                Class<?> helperClass = Class.forName("com.github.aeddddd.ae2enhanced.item.reflection.EssentiaBusHelper");
                java.lang.invoke.MethodHandles.Lookup lookup = java.lang.invoke.MethodHandles.publicLookup();
                importSlot = lookup.unreflect(helperClass.getMethod("importEssentiaSlot",
                        appeng.api.networking.IGrid.class, TileEntity.class, EnumFacing.class,
                        IAEItemStack.class, appeng.api.networking.security.IActionSource.class));
                importAll = lookup.unreflect(helperClass.getMethod("importEssentias",
                        appeng.api.networking.IGrid.class, TileEntity.class, EnumFacing.class,
                        appeng.tile.inventory.AppEngInternalAEInventory.class, appeng.api.networking.security.IActionSource.class));
            }
        } catch (Throwable t) {
            ieTransport = null;
            importSlot = null;
            importAll = null;
        }
        IE_TRANSPORT_CLASS = ieTransport;
        ESSENTIA_IMPORT_SLOT_HANDLE = importSlot;
        ESSENTIA_IMPORT_ALL_HANDLE = importAll;
    }

    public PartUniversalImportBus(ItemStack is) {
        super(is, 63, MODELS_OFF, MODELS_ON, MODELS_HAS_CHANNEL);
    }

    @Override
    protected int getUpgradeSlots() {
        return 5 + com.github.aeddddd.ae2enhanced.config.ServerConfig.current().wirelessChannel.extraUpgradeSlots;
    }

    @Override
    protected TickRates getTickRates() {
        return TickRates.ImportBus;
    }

    @Override
    protected int getGuiId() {
        return GuiCatalog.GUI_UNIVERSAL_IMPORT_BUS;
    }

    // region Item Import

    @Override
    protected boolean processItemSlot(TileEntity target, EnumFacing opposite, IAEItemStack filter) throws Exception {
        InventoryAdaptor adaptor = InventoryAdaptor.getAdaptor(target, opposite);
        if (adaptor == null) return false;

        IMEMonitor<IAEItemStack> inv = this.getProxy().getStorage().getInventory(
                appeng.api.AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class));
        IEnergyGrid energy = this.getProxy().getEnergy();
        FuzzyMode fzMode = (FuzzyMode) this.getConfigManager().getSetting(Settings.FUZZY_MODE);

        long itemsToSend = this.calculateItemsToSend();
        boolean worked = false;

        while (itemsToSend > 0) {
            if (!this.importItemStack(adaptor, filter, inv, energy, fzMode, itemsToSend)) break;
            worked = true;
            itemsToSend--;
        }

        return worked;
    }

    @Override
    protected boolean processItemUnfiltered(TileEntity target, EnumFacing opposite) throws Exception {
        InventoryAdaptor adaptor = InventoryAdaptor.getAdaptor(target, opposite);
        if (adaptor == null) return false;

        IMEMonitor<IAEItemStack> inv = this.getProxy().getStorage().getInventory(
                appeng.api.AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class));
        IEnergyGrid energy = this.getProxy().getEnergy();
        FuzzyMode fzMode = (FuzzyMode) this.getConfigManager().getSetting(Settings.FUZZY_MODE);

        long itemsToSend = this.calculateItemsToSend();
        boolean worked = false;

        while (itemsToSend > 0) {
            if (!this.importItemStack(adaptor, null, inv, energy, fzMode, itemsToSend)) break;
            worked = true;
            itemsToSend--;
        }

        return worked;
    }

    private boolean importItemStack(InventoryAdaptor adaptor, IAEItemStack filter,
                                     IMEMonitor<IAEItemStack> inv, IEnergyGrid energy,
                                     FuzzyMode fzMode, long max) {
        ItemStack filterStack = filter == null ? ItemStack.EMPTY : filter.getDefinition();
        // 参考 AE2 原生 PartImportBus：安装模糊卡时按 fzMode 模糊匹配提取
        ItemStack preview = !filterStack.isEmpty() && this.getInstalledUpgrades(Upgrades.FUZZY) > 0
                ? adaptor.simulateSimilarRemove(1, filterStack, fzMode, null)
                : adaptor.simulateRemove(1, filterStack, null);
        if (preview.isEmpty()) return false;
        IAEItemStack refused = Platform.poweredInsert(energy, inv, AEItemStack.fromItemStack(preview),
                this.source, Actionable.SIMULATE);
        if (refused != null && refused.getStackSize() > 0) return false;
        ItemStack stack = adaptor.removeItems(1, preview, null);
        if (stack.isEmpty()) return false;

        IAEItemStack aeStack = AEItemStack.fromItemStack(stack);
        if (aeStack == null) {
            BusTransfer.dropItems(getTile(), adaptor.addItems(stack));
            return false;
        }

        IAEItemStack notInserted = Platform.poweredInsert(energy, inv, aeStack, this.source);
        if (notInserted != null && notInserted.getStackSize() > 0) {
            // 退回未成功部分
            ItemStack spill = notInserted.createItemStack();
            BusTransfer.dropItems(getTile(), adaptor.addItems(spill));
            if (notInserted.getStackSize() >= stack.getCount()) {
                return false; // 完全失败
            }
        }
        return true;
    }

    // endregion

    // region Fluid Import

    @Override
    protected boolean processFluidSlot(TileEntity target, EnumFacing opposite, IAEItemStack filter) throws Exception {
        IFluidHandler fh = target.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, opposite);
        if (fh == null) return false;

        IMEMonitor<IAEFluidStack> inv = this.getProxy().getStorage().getInventory(
                appeng.api.AEApi.instance().storage().getStorageChannel(IFluidStorageChannel.class));

        IAEFluidStack wanted = com.github.aeddddd.ae2enhanced.util.compat.Ae2fcFluidHelper.unpackAe2fcFluid(filter);
        if (wanted == null || wanted.getFluid() == null) return false;

        FluidStack request = wanted.getFluidStack().copy();
        request.amount = 1000;
        FluidStack drained = fh.drain(request, false);
        if (drained == null || drained.amount <= 0) return false;
        drained = com.github.aeddddd.ae2enhanced.util.compat.Ae2fcFluidHelper.canonicalizeFluidStack(drained);

        IAEFluidStack aeFluid = AEFluidStack.fromFluidStack(drained);
        if (aeFluid == null) return false;

        IAEFluidStack notInserted = inv.injectItems(aeFluid, appeng.api.config.Actionable.SIMULATE, this.source);
        long canInsert = aeFluid.getStackSize() - (notInserted != null ? notInserted.getStackSize() : 0);
        if (canInsert <= 0) return false;

        request.amount = (int) canInsert;
        FluidStack actual = fh.drain(request, true);
        if (actual != null && actual.amount > 0) {
            actual = com.github.aeddddd.ae2enhanced.util.compat.Ae2fcFluidHelper.canonicalizeFluidStack(actual);
            IAEFluidStack toInsert = AEFluidStack.fromFluidStack(actual);
            return BusTransfer.takeFluid(inv, this.source, toInsert, fh, getTile()) > 0;
        }
        return false;
    }

    @Override
    protected boolean processFluidUnfiltered(TileEntity target, EnumFacing opposite) throws Exception {
        IFluidHandler fh = target.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, opposite);
        if (fh == null) return false;

        IMEMonitor<IAEFluidStack> inv = this.getProxy().getStorage().getInventory(
                appeng.api.AEApi.instance().storage().getStorageChannel(IFluidStorageChannel.class));

        FluidStack drained = fh.drain(1000, false);
        if (drained != null && drained.amount > 0) {
            drained = com.github.aeddddd.ae2enhanced.util.compat.Ae2fcFluidHelper.canonicalizeFluidStack(drained);
            IAEFluidStack aeFluid = AEFluidStack.fromFluidStack(drained);
            if (aeFluid != null) {
                IAEFluidStack notInserted = inv.injectItems(aeFluid, appeng.api.config.Actionable.SIMULATE, this.source);
                long canInsert = aeFluid.getStackSize() - (notInserted != null ? notInserted.getStackSize() : 0);
                if (canInsert > 0) {
                    FluidStack actual = fh.drain((int) canInsert, true);
                    if (actual != null && actual.amount > 0) {
                        actual = com.github.aeddddd.ae2enhanced.util.compat.Ae2fcFluidHelper.canonicalizeFluidStack(actual);
                        return BusTransfer.takeFluid(inv, this.source, AEFluidStack.fromFluidStack(actual), fh, getTile()) > 0;
                    }
                }
            }
        }
        return false;
    }

    // endregion

    // region Gas Import

    @Override
    protected boolean processGasSlot(TileEntity target, EnumFacing opposite, IAEItemStack filter) throws Exception {
        if (!GasReflectionHelper.isAvailable()) return false;

        Object gasHandler = GasReflectionHelper.getGasHandler(target, opposite);
        if (gasHandler == null) return false;

        try {
            IMEMonitor<?> rawInv = GasReflectionHelper.getGasInventory(this.getProxy().getGrid());
            if (rawInv == null) return false;
            @SuppressWarnings("unchecked")
            IMEMonitor<com.mekeng.github.common.me.data.IAEGasStack> inv =
                    (IMEMonitor<com.mekeng.github.common.me.data.IAEGasStack>) rawInv;

            com.mekeng.github.common.me.data.IAEGasStack wanted = com.github.aeddddd.ae2enhanced.util.compat.Ae2fcGasHelper.unpackGas(filter);
            if (wanted == null || wanted.getGas() == null) return false;

            Object drained = GasReflectionHelper.drawGas(gasHandler, opposite, 1000, false);
            if (drained == null || !wanted.getGas().equals(GasReflectionHelper.getGasType(drained))) return false;

            int amount = GasReflectionHelper.getGasAmount(drained);
            if (amount <= 0) return false;

            com.mekeng.github.common.me.data.impl.AEGasStack aeGas =
                    com.mekeng.github.common.me.data.impl.AEGasStack.of((mekanism.api.gas.GasStack) drained);
            if (aeGas == null) return false;

            com.mekeng.github.common.me.data.IAEGasStack notInserted = inv.injectItems(aeGas, appeng.api.config.Actionable.SIMULATE, this.source);
            long canInsert = aeGas.getStackSize() - (notInserted != null ? notInserted.getStackSize() : 0);
            if (canInsert <= 0) return false;

            Object actual = GasReflectionHelper.drawGas(gasHandler, opposite, (int) canInsert, true);
            if (actual != null) {
                int actualAmount = GasReflectionHelper.getGasAmount(actual);
                if (actualAmount > 0) {
                    com.mekeng.github.common.me.data.impl.AEGasStack toInsert =
                            com.mekeng.github.common.me.data.impl.AEGasStack.of((mekanism.api.gas.GasStack) actual);
                    return BusTransfer.gas(false, inv, this.source, toInsert, s -> s.getGasStack(),
                            gasHandler, opposite, getTile()) > 0;
                }
            }
            return false;
        } catch (Exception e) {
            AE2Enhanced.LOGGER.error("[AE2E] Gas import slot failed", e);
            return false;
        }
    }

    @Override
    protected boolean processGasUnfiltered(TileEntity target, EnumFacing opposite) throws Exception {
        if (!GasReflectionHelper.isAvailable()) return false;

        Object gasHandler = GasReflectionHelper.getGasHandler(target, opposite);
        if (gasHandler == null) return false;

        try {
            IMEMonitor<?> rawInv = GasReflectionHelper.getGasInventory(this.getProxy().getGrid());
            if (rawInv == null) return false;
            @SuppressWarnings("unchecked")
            IMEMonitor<com.mekeng.github.common.me.data.IAEGasStack> inv =
                    (IMEMonitor<com.mekeng.github.common.me.data.IAEGasStack>) rawInv;

            Object drained = GasReflectionHelper.drawGas(gasHandler, opposite, 1000, false);
            if (drained != null) {
                int amount = GasReflectionHelper.getGasAmount(drained);
                if (amount > 0) {
                    com.mekeng.github.common.me.data.impl.AEGasStack aeGas =
                            com.mekeng.github.common.me.data.impl.AEGasStack.of((mekanism.api.gas.GasStack) drained);
                    if (aeGas != null) {
                        com.mekeng.github.common.me.data.IAEGasStack notInserted = inv.injectItems(aeGas, appeng.api.config.Actionable.SIMULATE, this.source);
                        long canInsert = aeGas.getStackSize() - (notInserted != null ? notInserted.getStackSize() : 0);
                        if (canInsert > 0) {
                            Object actual = GasReflectionHelper.drawGas(gasHandler, opposite, (int) canInsert, true);
                            if (actual != null) {
                                int actualAmount = GasReflectionHelper.getGasAmount(actual);
                                if (actualAmount > 0) {
                                    com.mekeng.github.common.me.data.impl.AEGasStack toInsert =
                                            com.mekeng.github.common.me.data.impl.AEGasStack.of((mekanism.api.gas.GasStack) actual);
                                    return BusTransfer.gas(false, inv, this.source, toInsert, s -> s.getGasStack(),
                                            gasHandler, opposite, getTile()) > 0;
                                }
                            }
                        }
                    }
                }
            }
            return false;
        } catch (Exception e) {
            AE2Enhanced.LOGGER.error("[AE2E] Gas import unfiltered failed", e);
            return false;
        }
    }

    // endregion

    // region Essentia Import

    @Override
    protected boolean processEssentiaSlot(TileEntity target, EnumFacing opposite, IAEItemStack filter) throws Exception {
        if (IE_TRANSPORT_CLASS == null || ESSENTIA_IMPORT_SLOT_HANDLE == null) return false;
        if (!IE_TRANSPORT_CLASS.isInstance(target)) return false;

        try {
            return (boolean) ESSENTIA_IMPORT_SLOT_HANDLE.invokeExact(
                    this.getProxy().getGrid(), target, opposite, filter, this.source);
        } catch (Error e) {
            throw e;
        } catch (Throwable e) {
            AE2Enhanced.LOGGER.error("[AE2E] Essentia import slot failed", e);
            return false;
        }
    }

    @Override
    protected boolean processEssentiaUnfiltered(TileEntity target, EnumFacing opposite) throws Exception {
        if (IE_TRANSPORT_CLASS == null || ESSENTIA_IMPORT_ALL_HANDLE == null) return false;
        if (!IE_TRANSPORT_CLASS.isInstance(target)) return false;

        try {
            return (boolean) ESSENTIA_IMPORT_ALL_HANDLE.invokeExact(
                    this.getProxy().getGrid(), target, opposite, this.config, this.source);
        } catch (Error e) {
            throw e;
        } catch (Throwable e) {
            AE2Enhanced.LOGGER.error("[AE2E] Essentia import unfiltered failed", e);
            return false;
        }
    }

    // endregion
}

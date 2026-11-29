package com.github.aeddddd.ae2enhanced.item;

import appeng.api.AEApi;
import appeng.api.config.Settings;
import appeng.api.config.SortDir;
import appeng.api.config.SortOrder;
import appeng.api.config.ViewItems;
import appeng.api.features.IWirelessTermHandler;
import appeng.api.util.IConfigManager;
import appeng.core.AEConfig;
import appeng.items.tools.powered.powersink.AEBasePoweredItem;
import appeng.util.ConfigManager;
import appeng.util.Platform;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fml.common.Optional;

import java.util.UUID;

/**
 * 全能无线终端的共享宿主链路：无线 handler 注册、加密绑定、供电、storageId 与 Baubles 饰品位。
 *
 * <p>本类只承担两代终端共用的能力，不提供可实例化的注册名；当前唯一具体实现是
 * {@link ItemOmniWirelessTerminalV2}。旧一代终端已移除，旧存档由
 * {@code GameRegistryManager} 的 MissingMappings 重映射到第二代。</p>
 */
@Optional.InterfaceList({
        @Optional.Interface(iface = "baubles.api.IBauble", modid = "baubles")
})
public abstract class ItemOmniWirelessTerminalBase extends AEBasePoweredItem
        implements IWirelessTermHandler, baubles.api.IBauble {

    /** 供具体终端指定自己的注册名——setRegistryName 只能调用一次。 */
    protected ItemOmniWirelessTerminalBase(String registryName) {
        super(AEConfig.instance().getWirelessTerminalBattery());
        setMaxStackSize(1);
        setCreativeTab(AE2Enhanced.CREATIVE_TAB);
        setTranslationKey("ae2enhanced." + registryName);
        setRegistryName(registryName);
        AEApi.instance().registries().wireless().registerWirelessHandler(this);
    }

    /** 只读存储 UUID；未分配时返回全零值，不修改客户端物品 NBT。 */
    public static UUID getStorageId(ItemStack stack) {
        NBTTagCompound tag = stack.getTagCompound();
        return tag != null && tag.hasUniqueId("storageId")
                ? tag.getUniqueId("storageId") : new UUID(0L, 0L);
    }

    public static UUID ensureStorageId(ItemStack stack) {
        NBTTagCompound tag = Platform.openNbtData(stack);
        if (!tag.hasUniqueId("storageId")) {
            tag.setUniqueId("storageId", UUID.randomUUID());
        }
        return tag.getUniqueId("storageId");
    }

    @Override
    public boolean canHandle(ItemStack is) {
        return is.getItem() == this;
    }

    @Override
    public String getEncryptionKey(ItemStack item) {
        return Platform.openNbtData(item).getString("encryptionKey");
    }

    @Override
    public void setEncryptionKey(ItemStack item, String encKey, String name) {
        Platform.openNbtData(item).setString("encryptionKey", encKey);
    }

    @Override
    public boolean usePower(EntityPlayer player, double amt, ItemStack is) {
        return this.extractAEPower(is, amt, appeng.api.config.Actionable.MODULATE) >= amt - 0.5;
    }

    @Override
    public boolean hasPower(EntityPlayer player, double amt, ItemStack is) {
        return this.getAECurrentPower(is) >= amt;
    }

    @Override
    public IConfigManager getConfigManager(ItemStack target) {
        ConfigManager out = new ConfigManager((manager, settingName, newValue) -> {
            NBTTagCompound data = Platform.openNbtData(target);
            manager.writeToNBT(data);
        });
        out.registerSetting(Settings.SORT_BY, SortOrder.NAME);
        out.registerSetting(Settings.VIEW_MODE, ViewItems.ALL);
        out.registerSetting(Settings.SORT_DIRECTION, SortDir.ASCENDING);
        out.readFromNBT(Platform.openNbtData(target).copy());
        return out;
    }

    @Override
    public boolean shouldCauseReequipAnimation(ItemStack oldStack, ItemStack newStack, boolean slotChanged) {
        return slotChanged;
    }

    @Override
    public net.minecraftforge.fml.common.network.IGuiHandler getGuiHandler(ItemStack is) {
        // 返回 AE2 无线终端的 GuiBridge, 避免 GuiCraftAmount.initGui() 中的 ClassCastException.
        // Omni Terminal 没有自己的 GuiBridge enum 值, 使用 GUI_WIRELESS_TERM 作为回退.
        return appeng.core.sync.GuiBridge.GUI_WIRELESS_TERM;
    }

    @net.minecraftforge.fml.relauncher.SideOnly(net.minecraftforge.fml.relauncher.Side.CLIENT)
    @Override
    public boolean isFull3D() {
        return false;
    }

    // === Baubles 饰品支持 ===

    @Override
    @Optional.Method(modid = "baubles")
    public baubles.api.BaubleType getBaubleType(ItemStack itemStack) {
        return baubles.api.BaubleType.TRINKET;
    }

    @Override
    @Optional.Method(modid = "baubles")
    public boolean canEquip(ItemStack stack, EntityLivingBase player) {
        return true;
    }

    @Override
    @Optional.Method(modid = "baubles")
    public boolean willAutoSync(ItemStack stack, EntityLivingBase player) {
        return true;
    }
}

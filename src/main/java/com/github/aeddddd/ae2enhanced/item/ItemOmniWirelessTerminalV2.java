package com.github.aeddddd.ae2enhanced.item;

import appeng.core.localization.PlayerMessages;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.guiapi.GuiCatalog;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ActionResult;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.world.World;

/**
 * 全能无线终端："可拼接面板"终端。
 *
 * <p>无线宿主链路（{@code IWirelessTermHandler} 注册、供电、{@code getStorageId} 的 UUID、
 * Baubles 饰品位）全部继承自 {@link ItemOmniWirelessTerminalBase}，本类只负责打开
 * {@link GuiCatalog#GUI_SPLICED_TERMINAL}（15，可拼接）。</p>
 *
 * <p>旧一代终端物品已移除；旧存档中的 {@code ae2enhanced:omni_wireless_terminal}
 * 由 MissingMappings 重映射到本物品，NBT（storageId、绑定、电量、布局）原样保留。</p>
 */
public class ItemOmniWirelessTerminalV2 extends ItemOmniWirelessTerminalBase {

    public ItemOmniWirelessTerminalV2() {
        // 父类含名构造器完成注册名/翻译键/无线处理器注册
        super("omni_wireless_terminal_ii");
    }

    /**
     * 与基类相同的开启前校验（加密密钥 / 电量），然后打开可拼接终端 GUI。
     */
    @Override
    public ActionResult<ItemStack> onItemRightClick(World world, EntityPlayer player, EnumHand hand) {
        if (!world.isRemote) {
            ItemStack held = player.getHeldItem(hand);
            String key = this.getEncryptionKey(held);
            if (key.isEmpty()) {
                player.sendMessage(PlayerMessages.DeviceNotLinked.get());
                return new ActionResult<>(EnumActionResult.FAIL, held);
            }
            if (!this.hasPower(player, 0.5, held)) {
                player.sendMessage(PlayerMessages.DeviceNotPowered.get());
                return new ActionResult<>(EnumActionResult.FAIL, held);
            }
            int slot = player.inventory.currentItem;
            if (hand == EnumHand.OFF_HAND) {
                slot = 40;
            }
            player.openGui(AE2Enhanced.instance, GuiCatalog.GUI_SPLICED_TERMINAL, world, slot, 0, 0);
        }
        return new ActionResult<>(EnumActionResult.SUCCESS, player.getHeldItem(hand));
    }
}

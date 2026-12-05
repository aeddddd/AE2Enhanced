package com.github.aeddddd.ae2enhanced.omni;

import com.github.aeddddd.ae2enhanced.item.ItemOmniWirelessTerminalBase;
import com.github.aeddddd.ae2enhanced.ring.RingLocator;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;

/**
 * 在玩家身上查找 Omni Terminal 的共享工具类.
 * 搜索顺序：主手 → 副手 → 物品栏 → Baubles(反射,避免硬引用).
 */
public class OmniTerminalFinder {

    public static ItemStack findOmniTerminal(EntityPlayer player) {
        ItemStack main = player.getHeldItemMainhand();
        if (main.getItem() instanceof ItemOmniWirelessTerminalBase) {
            return main;
        }
        ItemStack off = player.getHeldItemOffhand();
        if (off.getItem() instanceof ItemOmniWirelessTerminalBase) {
            return off;
        }
        for (int i = 0; i < player.inventory.getSizeInventory(); i++) {
            ItemStack stack = player.inventory.getStackInSlot(i);
            if (stack.getItem() instanceof ItemOmniWirelessTerminalBase) {
                return stack;
            }
        }
        return findInBaubles(player);
    }

    /** 按打开 GUI 时记录的真实槽位读取终端，不重新搜索其它终端。 */
    public static ItemStack findExactSlot(EntityPlayer player, int slot, int bauble) {
        if (bauble == 1) {
            ItemStack stack = RingLocator.findBaubleStackInSlot(player, slot);
            if (!stack.isEmpty() && stack.getItem() instanceof ItemOmniWirelessTerminalBase) {
                return stack;
            }
        }
        if (bauble == 0 && slot >= 0 && slot < player.inventory.getSizeInventory()) {
            ItemStack stack = player.inventory.getStackInSlot(slot);
            if (stack.getItem() instanceof ItemOmniWirelessTerminalBase) {
                return stack;
            }
        }
        return ItemStack.EMPTY;
    }

    public static int findSlotIndex(EntityPlayer player, ItemStack target) {
        if (player.getHeldItemMainhand() == target) {
            return player.inventory.currentItem;
        }
        if (player.getHeldItemOffhand() == target) {
            return 40;
        }
        for (int i = 0; i < player.inventory.getSizeInventory(); i++) {
            if (player.inventory.getStackInSlot(i) == target) {
                return i;
            }
        }
        return findBaubleSlot(player, target);
    }

    public static boolean isInBaublesSlot(EntityPlayer player, ItemStack target) {
        return findBaubleSlot(player, target) >= 0;
    }

    private static ItemStack findInBaubles(EntityPlayer player) {
        return RingLocator.findBaubleStack(player,
                stack -> stack.getItem() instanceof ItemOmniWirelessTerminalBase);
    }

    private static int findBaubleSlot(EntityPlayer player, ItemStack target) {
        return RingLocator.findBaubleSlot(player, target);
    }
}

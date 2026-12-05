package com.github.aeddddd.ae2enhanced.container;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.storage.IMEInventoryHandler;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.helpers.InventoryAction;
import appeng.util.Platform;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.util.text.TextComponentTranslation;

/**
 * 把直接合成输出改送到 ME 网络。
 *
 * <p>合成仍然走 AE2 的 {@code doAction -> SlotCraftingTerm.doClick}（原料由它消耗），
 * 本类只比较点击前后的产物数量，把“这次新增的产物”从光标/背包移到网络。不能直接对
 * 输出槽调用 {@code onTake}：{@code SlotCraftingTerm.onTake} 是空实现，会跳过配方消耗。</p>
 */
final class CraftOutputRouter {

    private CraftOutputRouter() {
    }

    static void route(ContainerSplicedTerm container, EntityPlayerMP player,
            InventoryAction action, int slot, Runnable craftAction) {
        ItemStack result = container.inventorySlots.get(slot).getStack().copy();
        if (result.isEmpty()) {
            craftAction.run();
            return;
        }
        int before = count(player, result);
        craftAction.run();
        int gained = count(player, result) - before;
        if (gained <= 0) {
            return;
        }
        ItemStack toSend = result.copy();
        toSend.setCount(gained);
        if (canInsert(container, toSend)) {
            container.insertCraftedToNetwork(toSend);
            remove(player, result, gained);
            status(player, "message.ae2enhanced.craft_to_network.sent");
        } else {
            AE2Enhanced.LOGGER.warn("[AE2E] craft-to-network insert rejected for {} x{}",
                    result.getItem().getRegistryName(), gained);
            status(player, "message.ae2enhanced.craft_to_network.rejected");
        }
    }

    static void status(EntityPlayer player, String key) {
        if (player instanceof EntityPlayerMP) {
            ((EntityPlayerMP) player).sendStatusMessage(new TextComponentTranslation(key), true);
        }
    }

    private static boolean canInsert(ContainerSplicedTerm container, ItemStack crafted) {
        IMEInventoryHandler<IAEItemStack> storage = container.networkStorage();
        if (storage == null || container.getPowerSource() == null || crafted.isEmpty()) {
            return false;
        }
        IItemStorageChannel channel = AEApi.instance().storage()
                .getStorageChannel(IItemStorageChannel.class);
        IAEItemStack request = channel.createStack(crafted);
        if (request == null) {
            return false;
        }
        IAEItemStack remainder = Platform.poweredInsert(container.getPowerSource(), storage, request,
                container.getActionSource(), Actionable.SIMULATE);
        return remainder == null || remainder.getStackSize() <= 0L;
    }

    private static boolean sameCrafted(ItemStack left, ItemStack right) {
        return !left.isEmpty() && !right.isEmpty()
                && left.getItem() == right.getItem()
                && left.getMetadata() == right.getMetadata()
                && ItemStack.areItemStackTagsEqual(left, right);
    }

    private static int count(EntityPlayer player, ItemStack like) {
        int total = 0;
        ItemStack cursor = player.inventory.getItemStack();
        if (sameCrafted(cursor, like)) {
            total += cursor.getCount();
        }
        for (int index = 0; index < player.inventory.getSizeInventory(); index++) {
            ItemStack stack = player.inventory.getStackInSlot(index);
            if (sameCrafted(stack, like)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    private static void remove(EntityPlayer player, ItemStack like, int amount) {
        int remaining = amount;
        ItemStack cursor = player.inventory.getItemStack();
        if (sameCrafted(cursor, like)) {
            int take = Math.min(remaining, cursor.getCount());
            cursor.shrink(take);
            remaining -= take;
            if (cursor.isEmpty()) {
                player.inventory.setItemStack(ItemStack.EMPTY);
            }
        }
        for (int index = 0; index < player.inventory.getSizeInventory() && remaining > 0; index++) {
            ItemStack stack = player.inventory.getStackInSlot(index);
            if (!sameCrafted(stack, like)) {
                continue;
            }
            int take = Math.min(remaining, stack.getCount());
            stack.shrink(take);
            remaining -= take;
            if (stack.isEmpty()) {
                player.inventory.setInventorySlotContents(index, ItemStack.EMPTY);
            }
        }
    }
}

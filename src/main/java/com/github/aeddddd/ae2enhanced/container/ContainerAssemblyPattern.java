package com.github.aeddddd.ae2enhanced.container;

import com.github.aeddddd.ae2enhanced.tile.TileAssemblyController;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.Slot;
import net.minecraftforge.items.SlotItemHandler;
import net.minecraft.item.ItemStack;


public class ContainerAssemblyPattern extends Container {

    private static final int PATTERN_X = 8;
    private static final int PATTERN_Y = 25;
    private static final int INV_X = 80;
    private static final int INV_Y = 145;
    private static final int HOTBAR_Y = 203;

    private final TileAssemblyController tile;
    private final int page;
    private final int patternSlotCount;

    public ContainerAssemblyPattern(IInventory playerInv, TileAssemblyController tile, int page, int patternPages) {
        this.tile = tile;
        this.page = page;
        int capacity = tile.getPatternSlotCount();
        int pageIndex = Math.max(0, page) * TileAssemblyController.PATTERN_SLOTS_PER_PAGE;
        int size = Math.max(0, Math.min(TileAssemblyController.PATTERN_SLOTS_PER_PAGE,
                Math.min(patternPages * TileAssemblyController.PATTERN_SLOTS_PER_PAGE, capacity) - pageIndex));

        this.patternSlotCount = size;

        // 样板区是索引：页面窗口只挂当前页的虚拟槽位，服务端直接读写索引，客户端只缓存本页
        PatternWindowHandler window = new PatternWindowHandler(tile, size);
        window.setBaseSlot(pageIndex);
        for (int i = 0; i < size; i++) {
            int row = i / 17;
            int col = i % 17;
            this.addSlotToContainer(new SlotItemHandler(window, i,
                PATTERN_X + col * 18, PATTERN_Y + row * 18) {
                @Override
                public boolean isItemValid(ItemStack stack) {
                    // 仅允许 crafting=1 的合成样板
                    return !stack.isEmpty() && TileAssemblyController.isValidPattern(stack);
                }

                @Override
                public int getSlotStackLimit() {
                    return 1;
                }

                @Override
                public int getItemStackLimit(ItemStack stack) {
                    return 1;
                }
            });
        }

        // 玩家背包 3行×9列
        for (int row = 0; row < 3; ++row) {
            for (int col = 0; col < 9; ++col) {
                this.addSlotToContainer(new Slot(playerInv, col + row * 9 + 9,
                    INV_X + col * 18, INV_Y + row * 18));
            }
        }

        // 玩家快捷栏
        for (int col = 0; col < 9; ++col) {
            this.addSlotToContainer(new Slot(playerInv, col,
                INV_X + col * 18, HOTBAR_Y));
        }
    }

    @Override
    public boolean canInteractWith(EntityPlayer playerIn) {
        return tile.getWorld().getTileEntity(tile.getPos()) == tile
                && playerIn.getDistanceSq(tile.getPos()) <= 64.0;
    }

    @Override
    public ItemStack transferStackInSlot(EntityPlayer playerIn, int index) {
        ItemStack itemstack = ItemStack.EMPTY;
        Slot slot = this.inventorySlots.get(index);
        if (slot != null && slot.getHasStack()) {
            ItemStack itemstack1 = slot.getStack();
            itemstack = itemstack1.copy();

            int patternEnd = this.patternSlotCount;
            int playerStart = patternEnd;
            int playerEnd = playerStart + 36;

            if (index < patternEnd) {
                // 从样板槽移到玩家背包
                if (!this.mergeItemStack(itemstack1, playerStart, playerEnd, true)) {
                    return ItemStack.EMPTY;
                }
            } else {
                // 从玩家背包移到样板槽：显式过滤，只允许 crafting=1 的合成样板
                if (!itemstack1.isEmpty() && TileAssemblyController.isValidPattern(itemstack1)) {
                    if (!this.mergeItemStack(itemstack1, 0, patternEnd, false)) {
                        return ItemStack.EMPTY;
                    }
                } else {
                    return ItemStack.EMPTY;
                }
            }

            if (itemstack1.isEmpty()) {
                slot.putStack(ItemStack.EMPTY);
            } else {
                slot.onSlotChanged();
            }
        }
        return itemstack;
    }

}

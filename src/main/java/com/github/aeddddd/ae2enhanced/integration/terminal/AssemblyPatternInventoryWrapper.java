package com.github.aeddddd.ae2enhanced.integration.terminal;

import com.github.aeddddd.ae2enhanced.tile.TileAssemblyController;
import net.minecraft.item.ItemStack;
import net.minecraftforge.items.IItemHandler;

import javax.annotation.Nonnull;

/**
 * 包装装配中枢控制器的样板索引,仅向接口终端暴露样板视图.
 *
 * <p>样板区不在 {@code ITEM_HANDLER_CAPABILITY} 里，包装器按索引视图读写：
 * 槽位号即样板索引，取出可用，插入恒被拒绝（入口只有导入与自动上传）。</p>
 */
public class AssemblyPatternInventoryWrapper implements IItemHandler {

    private final TileAssemblyController controller;

    public AssemblyPatternInventoryWrapper(TileAssemblyController controller) {
        this.controller = controller;
    }

    @Override
    public int getSlots() {
        // 无限容量只暴露已解锁行，避免接口终端创建上万行 tracker。
        return Math.min(controller.getPatternSlotCount(),
                controller.getUnlockedPatternRows() * 9);
    }

    @Override
    @Nonnull
    public ItemStack getStackInSlot(int slot) {
        if (!isValidSlot(slot)) {
            return ItemStack.EMPTY;
        }
        return controller.getPatternSlotStack(slot);
    }

    @Override
    @Nonnull
    public ItemStack insertItem(int slot, @Nonnull ItemStack stack, boolean simulate) {
        if (!isValidSlot(slot) || stack.isEmpty()) {
            return stack;
        }
        // 仅允许 crafting=1 的合成样板
        if (!TileAssemblyController.isValidPattern(stack)) {
            return stack;
        }
        return controller.insertPatternSlotStack(slot, stack, simulate);
    }

    @Override
    @Nonnull
    public ItemStack extractItem(int slot, int amount, boolean simulate) {
        if (!isValidSlot(slot) || amount <= 0) {
            return ItemStack.EMPTY;
        }
        return controller.extractPatternSlotStack(slot, amount, simulate);
    }

    @Override
    public int getSlotLimit(int slot) {
        if (!isValidSlot(slot)) {
            return 0;
        }
        return 1;
    }

    /**
     * 注意：包装器的 isItemValid 与样板索引的语义一致,
     * 但接口终端还会额外校验 ICraftingPatternItem.
     */
    private boolean isValidSlot(int slot) {
        return slot >= 0 && slot < getSlots();
    }
}

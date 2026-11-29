package com.github.aeddddd.ae2enhanced.container;

import com.github.aeddddd.ae2enhanced.tile.TileAssemblyController;
import net.minecraft.item.ItemStack;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.IItemHandlerModifiable;

import javax.annotation.Nonnull;

/**
 * 装配枢纽样板槽的 9×6 窗口视图.
 *
 * <p>容器只挂 54 个槽位；滚轮改变 baseSlot，底层仍是控制器的索引样板 handler。
 * 这样无限容量/大容量不需要把全部槽位暴露给 GUI 或网络同步。</p>
 */
public final class PatternWindowHandler implements IItemHandlerModifiable {

    public static final int COLUMNS = 9;
    public static final int ROWS = 6;
    public static final int WINDOW_SLOTS = COLUMNS * ROWS;

    private final IItemHandler backing;
    private final int offset;
    private int baseSlot;

    public PatternWindowHandler(TileAssemblyController controller) {
        this.backing = controller.getItemHandler();
        this.offset = TileAssemblyController.UPGRADE_SLOTS;
        this.baseSlot = 0;
    }

    public int getBaseSlot() {
        return baseSlot;
    }

    public void setBaseSlot(int baseSlot) {
        this.baseSlot = Math.max(0, baseSlot);
    }

    private int realSlot(int slot) {
        return offset + baseSlot + slot;
    }

    @Override
    public int getSlots() {
        return WINDOW_SLOTS;
    }

    @Override
    @Nonnull
    public ItemStack getStackInSlot(int slot) {
        if (slot < 0 || slot >= WINDOW_SLOTS) {
            return ItemStack.EMPTY;
        }
        int real = realSlot(slot);
        if (real >= backing.getSlots()) {
            return ItemStack.EMPTY;
        }
        return backing.getStackInSlot(real);
    }

    @Override
    public void setStackInSlot(int slot, @Nonnull ItemStack stack) {
        if (slot < 0 || slot >= WINDOW_SLOTS) {
            return;
        }
        int real = realSlot(slot);
        if (real >= backing.getSlots()) {
            return;
        }
        if (backing instanceof IItemHandlerModifiable) {
            ((IItemHandlerModifiable) backing).setStackInSlot(real, stack);
        }
    }

    @Override
    @Nonnull
    public ItemStack insertItem(int slot, @Nonnull ItemStack stack, boolean simulate) {
        if (slot < 0 || slot >= WINDOW_SLOTS) {
            return stack;
        }
        int real = realSlot(slot);
        if (real >= backing.getSlots()) {
            return stack;
        }
        return backing.insertItem(real, stack, simulate);
    }

    @Override
    @Nonnull
    public ItemStack extractItem(int slot, int amount, boolean simulate) {
        if (slot < 0 || slot >= WINDOW_SLOTS || amount <= 0) {
            return ItemStack.EMPTY;
        }
        int real = realSlot(slot);
        if (real >= backing.getSlots()) {
            return ItemStack.EMPTY;
        }
        return backing.extractItem(real, amount, simulate);
    }

    @Override
    public int getSlotLimit(int slot) {
        return 1;
    }

    @Override
    public boolean isItemValid(int slot, @Nonnull ItemStack stack) {
        return slot >= 0 && slot < WINDOW_SLOTS && TileAssemblyController.isValidPattern(stack);
    }
}

package com.github.aeddddd.ae2enhanced.container;

import com.github.aeddddd.ae2enhanced.tile.TileAssemblyController;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraftforge.items.IItemHandlerModifiable;

import javax.annotation.Nonnull;
import java.util.Arrays;

/**
 * 装配枢纽样板槽的 9×6 窗口视图.
 *
 * <p>样板区是索引而不是物品槽：容器只挂 54 个窗口槽位，服务端直接读写控制器索引，
 * 客户端只缓存当前窗口的 54 个 {@link ItemStack}，不持有全量样板。</p>
 */
public final class PatternWindowHandler implements IItemHandlerModifiable {

    public static final int COLUMNS = 9;
    public static final int ROWS = 6;
    public static final int WINDOW_SLOTS = COLUMNS * ROWS;

    private final TileAssemblyController controller;
    private final ItemStack[] clientWindow;
    private final int windowSlots;
    private int baseSlot;
    private int[] mapping;

    public PatternWindowHandler(TileAssemblyController controller) {
        this(controller, WINDOW_SLOTS);
    }

    public PatternWindowHandler(TileAssemblyController controller, int windowSlots) {
        this.controller = controller;
        this.windowSlots = Math.max(0, windowSlots);
        this.clientWindow = new ItemStack[this.windowSlots];
        Arrays.fill(this.clientWindow, ItemStack.EMPTY);
    }

    public void setBaseSlot(int baseSlot) {
        this.baseSlot = Math.max(0, baseSlot);
    }

    /** 设置过滤映射（样板索引列表）；null 表示按顺序显示全部槽位. */
    public void setMapping(int[] mapping) {
        this.mapping = mapping;
    }

    /** 窗口槽是否映射到真实样板索引. */
    public boolean hasSlot(int slot) {
        return absoluteSlot(slot) >= 0;
    }

    private boolean clientView() {
        World world = controller.getWorld();
        return world == null || world.isRemote;
    }

    private int absoluteSlot(int slot) {
        int visible = baseSlot + slot;
        if (mapping == null) {
            return visible;
        }
        if (visible < 0 || visible >= mapping.length) {
            return -1;
        }
        return mapping[visible];
    }

    @Override
    public int getSlots() {
        return windowSlots;
    }

    @Override
    @Nonnull
    public ItemStack getStackInSlot(int slot) {
        if (slot < 0 || slot >= windowSlots) {
            return ItemStack.EMPTY;
        }
        int absolute = absoluteSlot(slot);
        if (absolute < 0) {
            return ItemStack.EMPTY;
        }
        if (clientView()) {
            return clientWindow[slot];
        }
        return controller.getPatternSlotStack(absolute);
    }

    @Override
    public void setStackInSlot(int slot, @Nonnull ItemStack stack) {
        if (slot < 0 || slot >= windowSlots) {
            return;
        }
        int absolute = absoluteSlot(slot);
        if (absolute < 0) {
            return;
        }
        if (clientView()) {
            clientWindow[slot] = stack.isEmpty() ? ItemStack.EMPTY : stack.copy();
            return;
        }
        if (stack.isEmpty()) {
            controller.setPatternSlotStack(absolute, ItemStack.EMPTY);
            return;
        }
        // 放置走插入：写入第一个空索引，自动合并空槽.
        controller.insertPatternSlotStack(absolute, stack, false);
    }

    @Override
    @Nonnull
    public ItemStack insertItem(int slot, @Nonnull ItemStack stack, boolean simulate) {
        if (slot < 0 || slot >= windowSlots) {
            return stack;
        }
        int absolute = absoluteSlot(slot);
        if (absolute < 0) {
            return stack;
        }
        if (clientView()) {
            if (stack.isEmpty() || !clientWindow[slot].isEmpty()) {
                return stack;
            }
            ItemStack single = stack.copy();
            single.setCount(1);
            if (!simulate) {
                clientWindow[slot] = single;
            }
            if (stack.getCount() <= 1) {
                return ItemStack.EMPTY;
            }
            ItemStack remainder = stack.copy();
            remainder.setCount(stack.getCount() - 1);
            return remainder;
        }
        return controller.insertPatternSlotStack(absolute, stack, simulate);
    }

    @Override
    @Nonnull
    public ItemStack extractItem(int slot, int amount, boolean simulate) {
        if (slot < 0 || slot >= windowSlots || amount <= 0) {
            return ItemStack.EMPTY;
        }
        int absolute = absoluteSlot(slot);
        if (absolute < 0) {
            return ItemStack.EMPTY;
        }
        if (clientView()) {
            ItemStack current = clientWindow[slot];
            if (current.isEmpty()) {
                return ItemStack.EMPTY;
            }
            if (!simulate) {
                clientWindow[slot] = ItemStack.EMPTY;
            }
            return current.copy();
        }
        return controller.extractPatternSlotStack(absolute, amount, simulate);
    }

    @Override
    public int getSlotLimit(int slot) {
        return absoluteSlot(slot) < 0 ? 0 : 1;
    }

    @Override
    public boolean isItemValid(int slot, @Nonnull ItemStack stack) {
        return absoluteSlot(slot) >= 0 && TileAssemblyController.isValidPattern(stack);
    }
}

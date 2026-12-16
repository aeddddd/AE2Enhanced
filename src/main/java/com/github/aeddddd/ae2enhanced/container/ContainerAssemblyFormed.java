package com.github.aeddddd.ae2enhanced.container;

import com.github.aeddddd.ae2enhanced.crafting.AssemblyHubUpgradeRegistry;
import com.github.aeddddd.ae2enhanced.item.ItemUpgradeCard;
import com.github.aeddddd.ae2enhanced.tile.TileAssemblyController;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IContainerListener;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.SlotItemHandler;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * 装配枢纽统一容器：升级 6 槽 + 9×6 样板窗口 + 玩家背包.
 */
public class ContainerAssemblyFormed extends Container {

    public static final int UPGRADE_SLOTS = TileAssemblyController.UPGRADE_SLOTS;
    public static final int PATTERN_START = UPGRADE_SLOTS;
    public static final int PATTERN_END = PATTERN_START + PatternWindowHandler.WINDOW_SLOTS;
    public static final int PLAYER_START = PATTERN_END;
    public static final int PLAYER_END = PLAYER_START + 36;

    private static final int UPGRADE_X = 208;
    private static final int UPGRADE_Y = 23;
    private static final int PATTERN_X = 26;
    private static final int PATTERN_Y = 37;
    private static final int INV_X = 26;
    private static final int INV_Y = 159;
    private static final int HOTBAR_Y = 217;

    private final TileAssemblyController tile;
    private final PatternWindowHandler window;
    private int baseRow;
    private boolean syncQuickMoveRow;
    private int[] filter;
    private String filterQuery = "";
    private long filterRevision = Long.MIN_VALUE;

    public ContainerAssemblyFormed(IInventory playerInv, TileAssemblyController tile) {
        this.tile = tile;
        this.window = new PatternWindowHandler(tile);
        IItemHandler resolved = tile.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null);
        if (resolved == null) {
            resolved = tile.getItemHandler();
        }
        final IItemHandler handler = resolved;

        // 升级槽 0-5: 2×3
        for (int index = 0; index < UPGRADE_SLOTS; index++) {
            final int slotIndex = index;
            int col = index % 2;
            int row = index / 2;
            this.addSlotToContainer(new SlotItemHandler(handler, index,
                    UPGRADE_X + col * 18, UPGRADE_Y + row * 18) {
                @Override
                public boolean isItemValid(ItemStack stack) {
                    if (stack.getItem() instanceof ItemUpgradeCard
                            && stack.getMetadata() == slotIndex) {
                        return true;
                    }
                    AssemblyHubUpgradeRegistry.UpgradeDefinition def =
                            AssemblyHubUpgradeRegistry.findFor(stack);
                    if (def != null) {
                        if (slotIndex == 0
                                && def.type == AssemblyHubUpgradeRegistry.UpgradeType.PARALLEL) {
                            return true;
                        }
                        if (slotIndex == 1
                                && def.type == AssemblyHubUpgradeRegistry.UpgradeType.SPEED) {
                            return true;
                        }
                    }
                    return false;
                }

                @Override
                public int getItemStackLimit(ItemStack stack) {
                    int custom = AssemblyHubUpgradeRegistry.getCustomMaxStack(stack);
                    if (custom > 0) return custom;
                    return ItemUpgradeCard.getMaxStackForMeta(slotIndex);
                }

                @Override
                public int getSlotStackLimit() {
                    ItemStack current = handler.getStackInSlot(slotIndex);
                    int custom = AssemblyHubUpgradeRegistry.getCustomMaxStack(current);
                    if (custom > 0) return custom;
                    return ItemUpgradeCard.getMaxStackForMeta(slotIndex);
                }

                @Override
                public boolean canTakeStack(EntityPlayer playerIn) {
                    if (slotIndex == ItemUpgradeCard.META_CAPACITY) {
                        ItemStack stack = handler.getStackInSlot(slotIndex);
                        int newCount = Math.max(0, stack.getCount() - 1);
                        return tile.canReduceCapacity(newCount);
                    }
                    return super.canTakeStack(playerIn);
                }

                @Override
                public void putStack(ItemStack stack) {
                    if (slotIndex == ItemUpgradeCard.META_CAPACITY) {
                        int next = stack.isEmpty() ? 0 : stack.getCount();
                        int current = handler.getStackInSlot(slotIndex).getCount();
                        // 数字键交换/整叠替换不会经过 extractItem，必须在这里拦.
                        if (next < current && !tile.canReduceCapacity(next)) {
                            return;
                        }
                    }
                    super.putStack(stack);
                }
            });
        }

        // 样板窗口 9×6
        for (int index = 0; index < PatternWindowHandler.WINDOW_SLOTS; index++) {
            int col = index % PatternWindowHandler.COLUMNS;
            int row = index / PatternWindowHandler.COLUMNS;
            final int absoluteRowOffset = row;
            this.addSlotToContainer(new SlotItemHandler(window, index,
                    PATTERN_X + col * 18, PATTERN_Y + row * 18) {
                @Override
                public boolean isItemValid(@Nonnull ItemStack stack) {
                    return isEnabled() && TileAssemblyController.isValidPattern(stack);
                }

                @Override
                public int getSlotStackLimit() {
                    return 1;
                }

                @Override
                public int getItemStackLimit(ItemStack stack) {
                    // 父类 SlotItemHandler 的实现会临时 setStackInSlot(EMPTY) 再恢复，
                    // 对样板槽等于 removePatternRecord+addPatternRecord，必须绕开。
                    return 1;
                }

                @Override
                public boolean isEnabled() {
                    return window.hasSlot(absoluteRowOffset);
                }
            });
        }

        // 玩家背包 3×9 + 快捷栏
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                this.addSlotToContainer(new Slot(playerInv, col + row * 9 + 9,
                        INV_X + col * 18, INV_Y + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) {
            this.addSlotToContainer(new Slot(playerInv, col,
                    INV_X + col * 18, HOTBAR_Y));
        }
    }

    public TileAssemblyController getTile() {
        return tile;
    }

    public int getBaseRow() {
        return baseRow;
    }

    public void setBaseRow(int row) {
        this.baseRow = Math.max(0, Math.min(maxBaseRow(), row));
        this.window.setBaseSlot(baseRow * PatternWindowHandler.COLUMNS);
    }

    public int maxBaseRow() {
        if (filter != null) {
            int rows = (filter.length + PatternWindowHandler.COLUMNS - 1) / PatternWindowHandler.COLUMNS;
            return Math.max(0, rows - PatternWindowHandler.ROWS);
        }
        int clientRows = window.clientFilterMaxBaseRow();
        if (clientRows >= 0) {
            return clientRows;
        }
        int rows = Math.min(tile.getPatternRowCount(), tile.getUnlockedPatternRows());
        return Math.max(0, rows - PatternWindowHandler.ROWS);
    }

    /** 客户端只收命中总数与当前窗口可见位图，不持有完整索引映射. */
    public void applyClientFilterSummary(int matchCount, long visibleMask) {
        this.window.setClientFilterSummary(matchCount, visibleMask);
    }

    /** 当前过滤命中总数；-1 表示没有搜索过滤. */
    public int filterMatchCount() {
        return this.filter == null ? -1 : this.filter.length;
    }

    /** 当前窗口 54 个位置里可交互的位图（仅服务端映射有效）. */
    public long visibleSlotMask() {
        long mask = 0L;
        for (int slot = 0; slot < PatternWindowHandler.WINDOW_SLOTS; slot++) {
            if (this.window.hasSlot(slot)) {
                mask |= 1L << slot;
            }
        }
        return mask;
    }

    /** 搜索过滤：null 表示显示全部；设置后窗口按命中索引映射. */
    public void setFilter(@Nullable int[] filter) {
        this.filter = filter;
        this.filterRevision = tile.getPatternRevision();
        this.window.setMapping(filter);
        setBaseRow(0);
    }

    /**
     * 应用搜索词并记住它。样板增删/补位后 revision 变化时用同一搜索词重算，
     * 而不是静默清空过滤（否则客户端搜索框还显示着词，窗口却已经回到全量）。
     */
    public void applySearch(String query) {
        this.filterQuery = query == null ? "" : query.trim();
        setFilter(this.filterQuery.isEmpty() ? null : tile.findMatchingSlots(this.filterQuery));
    }

    @Override
    public void detectAndSendChanges() {
        if (filterRevision != tile.getPatternRevision()) {
            // 样板增删/补位后旧索引失效：有搜索词就重算，无搜索词保持全量视图.
            if (filterQuery.isEmpty()) {
                filterRevision = tile.getPatternRevision();
                setBaseRow(baseRow);
            } else {
                setFilter(tile.findMatchingSlots(filterQuery));
            }
        }
        super.detectAndSendChanges();
        if (syncQuickMoveRow) {
            syncQuickMoveRow = false;
            for (IContainerListener listener : listeners) {
                listener.sendWindowProperty(this, 0, baseRow & 0xffff);
                listener.sendWindowProperty(this, 1, baseRow >>> 16);
            }
        }
    }

    // 原版窗口属性按有符号 short 传输。服务端确认的行号可能先于 Tile 的解锁行同步到达。
    private int pendingRowLow;

    @Override
    public void updateProgressBar(int id, int value) {
        if (id == 0) pendingRowLow = value & 0xffff;
        if (id == 1) {
            baseRow = (value << 16) | pendingRowLow;
            window.setBaseSlot(baseRow * PatternWindowHandler.COLUMNS);
        }
    }

    @Override
    public boolean canInteractWith(EntityPlayer playerIn) {
        return tile.getWorld() != null
                && tile.getWorld().getTileEntity(tile.getPos()) == tile
                && playerIn.getDistanceSq(tile.getPos()) <= 64.0;
    }

    @Override
    public ItemStack transferStackInSlot(EntityPlayer playerIn, int index) {
        ItemStack itemstack = ItemStack.EMPTY;
        Slot slot = this.inventorySlots.get(index);
        if (slot == null || !slot.getHasStack()) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getStack();
        itemstack = stack.copy();

        if (index >= PLAYER_START) {
            int upgradeTarget = -1;
            if (stack.getItem() instanceof ItemUpgradeCard) {
                int meta = stack.getMetadata();
                if (meta >= 0 && meta < UPGRADE_SLOTS) {
                    upgradeTarget = meta;
                }
            }
            if (upgradeTarget < 0) {
                AssemblyHubUpgradeRegistry.UpgradeDefinition def =
                        AssemblyHubUpgradeRegistry.findFor(stack);
                if (def != null && def.type == AssemblyHubUpgradeRegistry.UpgradeType.PARALLEL) {
                    upgradeTarget = 0;
                } else if (def != null
                        && def.type == AssemblyHubUpgradeRegistry.UpgradeType.SPEED) {
                    upgradeTarget = 1;
                }
            }
            if (upgradeTarget >= 0) {
                if (!this.mergeItemStack(stack, upgradeTarget, upgradeTarget + 1, false)) {
                    return ItemStack.EMPTY;
                }
            } else if (TileAssemblyController.isValidPattern(stack)) {
                if (filter != null || window.clientFilterMaxBaseRow() >= 0) {
                    return ItemStack.EMPTY;
                }
                if (tile.getWorld().isRemote) {
                    if (tile.getPatternCount() >= tile.getPatternSlotCount()) return ItemStack.EMPTY;
                } else {
                    int target = tile.insertFirstFreePattern(stack);
                    if (target < 0) return ItemStack.EMPTY;
                    int row = target / PatternWindowHandler.COLUMNS;
                    if (row < baseRow || row >= baseRow + PatternWindowHandler.ROWS) {
                        setBaseRow(row);
                        syncQuickMoveRow = true;
                    }
                }
                stack.shrink(1);
            } else {
                return ItemStack.EMPTY;
            }
        } else {
            if (index == ItemUpgradeCard.META_CAPACITY) {
                // Shift 点击会把整叠移出，按“移除全部”校验，避免高位样板被隐藏.
                if (!tile.canReduceCapacity(0)) {
                    return ItemStack.EMPTY;
                }
            }
            if (!this.mergeItemStack(stack, PLAYER_START, PLAYER_END, true)) {
                return ItemStack.EMPTY;
            }
        }

        if (stack.isEmpty()) {
            slot.putStack(ItemStack.EMPTY);
        } else {
            slot.onSlotChanged();
        }
        return itemstack;
    }
}

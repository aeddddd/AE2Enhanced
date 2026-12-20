package com.github.aeddddd.ae2enhanced.container.omni;

import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.items.IItemHandlerModifiable;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToIntFunction;

/** 一次真实 3×3 工作台转移。按物品身份合并库存，不能让宽松槽抢走唯一能填固定槽的材料。 */
public final class CraftingChoiceTransfer {
    private static final int SLOTS = 9;
    private final IInventory player;
    private final int locked;
    private final ToIntFunction<ItemStack> simulate;
    private final Function<ItemStack, ItemStack> extract;
    private final Consumer<ItemStack> refund;

    public CraftingChoiceTransfer(IInventory player, int locked, ToIntFunction<ItemStack> simulate,
            Function<ItemStack, ItemStack> extract, Consumer<ItemStack> refund) {
        this.player = player;
        this.locked = locked;
        this.simulate = simulate;
        this.extract = extract;
        this.refund = refund;
    }

    private static NBTTagCompound key(ItemStack stack) {
        NBTTagCompound key = stack.serializeNBT();
        key.removeTag("Count");
        return key;
    }

    public void replace(IItemHandlerModifiable grid, Map<Integer, List<ItemStack>> choices) {
        Map<NBTTagCompound, Material> materials = new LinkedHashMap<>();
        for (int slot = 0; slot < SLOTS; slot++) {
            List<ItemStack> list = choices.get(slot);
            if (list == null) continue;
            for (int rank = 0; rank < list.size(); rank++) {
                ItemStack stack = list.get(rank);
                if (stack.isEmpty()) continue;
                Material material = materials.computeIfAbsent(key(stack), ignored -> new Material(stack));
                if (material.amount[slot] == 0) {
                    material.amount[slot] = stack.getCount();
                    material.rank[slot] = rank;
                    material.slots |= 1 << slot;
                    material.total += stack.getCount();
                }
            }
        }
        if (materials.isEmpty()) return;
        for (int slot = 0; slot < SLOTS; slot++) {
            ItemStack old = grid.getStackInSlot(slot);
            if (!old.isEmpty()) {
                grid.setStackInSlot(slot, ItemStack.EMPTY);
                refund.accept(old);
            }
        }

        // 每种材料仅模拟一次。状态是已经填好的槽位集合（至多 512 种），
        // 按填满格数、背包取料数、非展示格数、JEI 顺序依次择优。
        Plan[] plans = new Plan[1 << SLOTS];
        int[] needed = new int[plans.length];
        long[] penalties = new long[plans.length];
        plans[0] = new Plan(null, null, 0, 0);
        for (Material material : materials.values()) {
            material.network = Math.min(material.total, Math.max(0, simulate.applyAsInt(material.stack(material.total))));
            int available = material.network + countInBag(material.prototype, material.total - material.network);
            if (available > 0) material.extend(plans, available, needed, penalties);
        }
        int best = 0;
        for (int mask = 1; mask < plans.length; mask++) {
            if (plans[mask] == null) continue;
            int fill = Integer.bitCount(mask) - Integer.bitCount(best);
            if (fill > 0 || fill == 0 && plans[mask].cost < plans[best].cost) best = mask;
        }
        Material[] assignment = new Material[SLOTS];
        for (Plan plan = plans[best]; plan.previous != null; plan = plan.previous) {
            for (int i = 0; i < SLOTS; i++) if ((plan.slots & (1 << i)) != 0) assignment[i] = plan.material;
        }
        for (int slot = 0; slot < SLOTS; slot++) {
            Material material = assignment[slot];
            if (material == null) continue;
            ItemStack taken = take(material, material.amount[slot]);
            if (!taken.isEmpty()) grid.setStackInSlot(slot, taken);
        }
    }

    private static boolean same(ItemStack a, ItemStack b) {
        return !a.isEmpty() && a.isItemEqual(b) && ItemStack.areItemStackTagsEqual(a, b);
    }

    private int countInBag(ItemStack key, int limit) {
        int count = 0;
        for (int i = 0; count < limit && i < player.getSizeInventory(); i++) {
            if (i == locked) continue;
            ItemStack stack = player.getStackInSlot(i);
            if (same(stack, key)) count += Math.min(stack.getCount(), limit - count);
        }
        return count;
    }

    private ItemStack take(Material material, int amount) {
        int request = Math.min(amount, material.network);
        ItemStack taken = request == 0 ? ItemStack.EMPTY : extract.apply(material.stack(request));
        if (!taken.isEmpty() && (!same(taken, material.prototype) || taken.getCount() > request)) {
            refund.accept(taken);
            return ItemStack.EMPTY;
        }
        material.network -= taken.getCount();
        // 实取可能短于模拟；同种材料可以由背包补齐，凑不齐整格时退还实取量。
        if (countInBag(material.prototype, amount - taken.getCount()) == amount - taken.getCount()) {
            for (int i = 0; i < player.getSizeInventory() && taken.getCount() < amount; i++) {
                if (i == locked || !same(player.getStackInSlot(i), material.prototype)) continue;
                ItemStack part = player.decrStackSize(i, amount - taken.getCount());
                if (part.isEmpty()) continue;
                if (taken.isEmpty()) taken = part;
                else taken.grow(part.getCount());
                player.markDirty();
            }
        }
        if (taken.getCount() == amount) return taken;
        if (!taken.isEmpty()) refund.accept(taken);
        return ItemStack.EMPTY;
    }

    private static final class Plan {
        final Plan previous;
        final Material material;
        final int slots;
        final long cost;

        Plan(Plan previous, Material material, int slots, long cost) {
            this.previous = previous;
            this.material = material;
            this.slots = slots;
            this.cost = cost;
        }
    }

    private static final class Material {
        final ItemStack prototype;
        final int[] amount = new int[SLOTS];
        final int[] rank = new int[SLOTS];
        int slots, total, network;

        Material(ItemStack prototype) { this.prototype = prototype; }

        ItemStack stack(int count) {
            ItemStack stack = prototype.copy();
            stack.setCount(count);
            return stack;
        }

        void extend(Plan[] plans, int available, int[] needed, long[] penalties) {
            // 按已填掩码倒序更新：本轮新增状态不能再使用同一份库存。
            // 每格至多 512 个候选，低 16 位足以容纳九格的排名和；中 16 位计替代格数。
            for (int subset = 1; subset <= slots; subset++) {
                if ((subset & slots) != subset) continue;
                int bit = Integer.numberOfTrailingZeros(subset);
                int rest = subset & (subset - 1);
                needed[subset] = needed[rest] + amount[bit];
                penalties[subset] = penalties[rest] + (rank[bit] == 0 ? 0 : (1L << 16) + rank[bit]);
            }
            for (int mask = plans.length - 1; mask >= 0; mask--) {
                if (plans[mask] == null) continue;
                int free = slots & ~mask;
                for (int subset = free; subset != 0; subset = (subset - 1) & free) {
                    if (needed[subset] > available) continue;
                    long cost = plans[mask].cost + penalties[subset] + ((long) Math.max(0, needed[subset] - network) << 32);
                    int next = mask | subset;
                    if (plans[next] == null || cost < plans[next].cost) {
                        plans[next] = new Plan(plans[mask], this, subset, cost);
                    }
                }
            }
        }
    }
}

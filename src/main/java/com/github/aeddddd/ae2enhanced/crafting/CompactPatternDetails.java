package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.craftingapi.PatternReturns;
import com.github.aeddddd.ae2enhanced.craftingapi.ReturnsProvider;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.world.World;

import javax.annotation.Nonnull;
import java.util.List;

/**
 * 由 {@link AssemblyPatternRecord} 直接构造的轻量样板详情.
 *
 * <p>virtual 样板不构造 AE2 {@code PatternHelper}；只有 real 样板在真正执行
 * 真实配方时才委托给 {@link #sourceDetails}。这样加载和 {@code provideCrafting}
 * 不会对全部样板执行 NBT 深度解析与配方全表匹配。</p>
 */
public final class CompactPatternDetails implements ICraftingPatternDetails, IPatternHelperAccess, ReturnsProvider {

    private final AssemblyPatternRecord record;

    CompactPatternDetails(@Nonnull AssemblyPatternRecord record) {
        this.record = record;
    }

    @Nonnull
    public AssemblyPatternRecord record() {
        return record;
    }

    @Override
    @Nonnull
    public ItemStack getPattern() {
        return record.patternCopy();
    }

    @Override
    public boolean isValidItemForSlot(int slotIndex, ItemStack item, World world) {
        IAEItemStack[] inputs = record.inputs();
        if (slotIndex < 0 || slotIndex >= inputs.length) {
            return false;
        }
        IAEItemStack expected = inputs[slotIndex];
        if (expected == null) {
            return item.isEmpty();
        }
        if (item.isEmpty()) {
            return false;
        }
        IAEItemStack candidate = AEItemStack.fromItemStack(item);
        if (candidate == null) {
            return false;
        }
        if (expected.equals(candidate)) {
            return true;
        }
        if (record.canSubstitute()) {
            for (IAEItemStack substitute : record.substitutes(slotIndex)) {
                if (substitute != null && substitute.equals(candidate)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public boolean isCraftable() {
        return record.isCraftable();
    }

    @Override
    @Nonnull
    public IAEItemStack[] getInputs() {
        return record.inputs();
    }

    @Override
    @Nonnull
    public IAEItemStack[] getCondensedInputs() {
        return record.condensedInputs();
    }

    @Override
    @Nonnull
    public IAEItemStack[] getCondensedOutputs() {
        return record.condensedOutputs();
    }

    @Override
    @Nonnull
    public IAEItemStack[] getOutputs() {
        return record.outputs();
    }

    @Override
    public boolean canSubstitute() {
        return record.canSubstitute();
    }

    @Override
    @Nonnull
    public List<IAEItemStack> getSubstituteInputs(int slot) {
        return record.substitutes(slot);
    }

    @Override
    @Nonnull
    public ItemStack getOutput(InventoryCrafting craftingGrid, World world) {
        ICraftingPatternDetails source = record.sourceDetails();
        if (source != null) {
            ItemStack result = source.getOutput(craftingGrid, world);
            if (result != null && !result.isEmpty()) {
                return result;
            }
        }
        IAEItemStack[] outputs = record.outputs();
        for (IAEItemStack output : outputs) {
            if (output != null && output.getStackSize() > 0) {
                return output.createItemStack();
            }
        }
        return ItemStack.EMPTY;
    }

    @Override
    public IRecipe ae2enhanced$standardRecipe() {
        ICraftingPatternDetails source = record.sourceDetails();
        return source instanceof IPatternHelperAccess
                ? ((IPatternHelperAccess) source).ae2enhanced$standardRecipe() : null;
    }

    @Override
    public InventoryCrafting ae2enhanced$craftingTemplate() {
        ICraftingPatternDetails source = record.sourceDetails();
        return source instanceof IPatternHelperAccess
                ? ((IPatternHelperAccess) source).ae2enhanced$craftingTemplate() : null;
    }

    @Override
    public java.util.Map<IAEItemStack, Long> returnsPerCraft() {
        ICraftingPatternDetails source = record.sourceDetails();
        return source == null ? java.util.Collections.emptyMap() : PatternReturns.perCraft(source);
    }

    @Override
    public int getPriority() {
        return record.priority();
    }

    @Override
    public void setPriority(int priority) {
        record.setPriority(priority);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CompactPatternDetails)) return false;
        CompactPatternDetails other = (CompactPatternDetails) o;
        return record.keyHigh() == other.record.keyHigh()
                && record.keyLow() == other.record.keyLow();
    }

    @Override
    public int hashCode() {
        long high = record.keyHigh();
        long low = record.keyLow();
        int result = (int) (high ^ (high >>> 32));
        return 31 * result + (int) (low ^ (low >>> 32));
    }

    @Override
    public String toString() {
        return "CompactPatternDetails{virtual=" + record.isVirtual() + ", refs=" + record.refCount + '}';
    }
}

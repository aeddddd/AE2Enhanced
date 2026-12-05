package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.craftingapi.PatternReturns;
import com.github.aeddddd.ae2enhanced.craftingapi.ReturnsProvider;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.world.World;

import javax.annotation.Nonnull;
import java.util.List;

/**
 * 把「不需要流体替换」的 ae2fc 流体类样板还原成普通合成样板视图.
 *
 * <p>{@code FluidCraftingPatternDetails.isCraftable()} 恒为 false，即使该样板实际没有
 * 使用流体替换。这类样板应当按普通合成样板参与计划与执行，因此这里仅覆盖
 * {@link #isCraftable()}，其余全部委托原始 details.</p>
 */
public final class CraftablePatternView implements ICraftingPatternDetails, IPatternHelperAccess, ReturnsProvider {

    private final ICraftingPatternDetails delegate;

    public CraftablePatternView(@Nonnull ICraftingPatternDetails delegate) {
        this.delegate = delegate;
    }

    @Override
    public ItemStack getPattern() {
        return delegate.getPattern();
    }

    @Override
    public boolean isValidItemForSlot(int slotIndex, ItemStack item, World world) {
        return delegate.isValidItemForSlot(slotIndex, item, world);
    }

    @Override
    public boolean isCraftable() {
        return true;
    }

    @Override
    public IAEItemStack[] getInputs() {
        return delegate.getInputs();
    }

    @Override
    public IAEItemStack[] getCondensedInputs() {
        return delegate.getCondensedInputs();
    }

    @Override
    public IAEItemStack[] getOutputs() {
        return delegate.getOutputs();
    }

    @Override
    public IAEItemStack[] getCondensedOutputs() {
        return delegate.getCondensedOutputs();
    }

    @Override
    public boolean canSubstitute() {
        return delegate.canSubstitute();
    }

    @Override
    public List<IAEItemStack> getSubstituteInputs(int slot) {
        return delegate.getSubstituteInputs(slot);
    }

    @Override
    public ItemStack getOutput(InventoryCrafting craftingGrid, World world) {
        return delegate.getOutput(craftingGrid, world);
    }

    @Override
    public IRecipe ae2enhanced$standardRecipe() {
        return delegate instanceof IPatternHelperAccess
                ? ((IPatternHelperAccess) delegate).ae2enhanced$standardRecipe() : null;
    }

    @Override
    public InventoryCrafting ae2enhanced$craftingTemplate() {
        return delegate instanceof IPatternHelperAccess
                ? ((IPatternHelperAccess) delegate).ae2enhanced$craftingTemplate() : null;
    }

    @Override
    public java.util.Map<IAEItemStack, Long> returnsPerCraft() {
        return PatternReturns.perCraft(delegate);
    }

    @Override
    public int getPriority() {
        return delegate.getPriority();
    }

    @Override
    public void setPriority(int priority) {
        delegate.setPriority(priority);
    }
}

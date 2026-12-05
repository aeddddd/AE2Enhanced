package com.github.aeddddd.ae2enhanced.verification.scenario;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

import java.util.Collections;
import java.util.List;

final class PerfPattern implements ICraftingPatternDetails {
    private final ItemStack patternItem;
    private final IAEItemStack[] inputs;
    private final IAEItemStack[] outputs;
    private int priority;

    PerfPattern(ItemStack patternItem, IAEItemStack[] inputs, IAEItemStack[] outputs) {
        this.patternItem = patternItem.copy();
        this.inputs = copies(inputs);
        this.outputs = copies(outputs);
    }

    @Override
    public ItemStack getPattern() {
        return patternItem.copy();
    }

    @Override
    public boolean isValidItemForSlot(int slot, ItemStack stack, World world) {
        return false;
    }

    @Override
    public boolean isCraftable() {
        return true;
    }

    @Override
    public IAEItemStack[] getInputs() {
        return copies(inputs);
    }

    @Override
    public IAEItemStack[] getCondensedInputs() {
        return copies(inputs);
    }

    @Override
    public IAEItemStack[] getCondensedOutputs() {
        return copies(outputs);
    }

    @Override
    public IAEItemStack[] getOutputs() {
        return copies(outputs);
    }

    @Override
    public boolean canSubstitute() {
        return false;
    }

    @Override
    public List<IAEItemStack> getSubstituteInputs(int slot) {
        return Collections.emptyList();
    }

    @Override
    public ItemStack getOutput(InventoryCrafting crafting, World world) {
        return outputs.length == 0 || outputs[0] == null ? ItemStack.EMPTY : outputs[0].createItemStack();
    }

    @Override
    public int getPriority() {
        return priority;
    }

    @Override
    public void setPriority(int priority) {
        this.priority = priority;
    }

    private static IAEItemStack[] copies(IAEItemStack[] stacks) {
        if (stacks == null) {
            return new IAEItemStack[0];
        }
        IAEItemStack[] result = new IAEItemStack[stacks.length];
        for (int i = 0; i < stacks.length; i++) {
            result[i] = stacks[i] == null ? null : stacks[i].copy();
        }
        return result;
    }
}

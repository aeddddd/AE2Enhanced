package com.github.aeddddd.ae2enhanced.verification.scenario;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.diag.plansnapshot.PlanSnapshot;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecipeMathematics;
import com.github.aeddddd.ae2enhanced.specialcrafting.RecursiveCraftingHelper;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.JsonToNBT;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;

import java.io.File;
import java.math.BigInteger;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class SnapshotPerfFixture {
    final Map<IAEItemStack, List<ICraftingPatternDetails>> patternsByOutput = new LinkedHashMap<>();
    final List<ICraftingPatternDetails> patterns = new ArrayList<>();
    final Map<IAEItemStack, BigInteger> stock = new LinkedHashMap<>();
    final IAEItemStack root;
    final BigInteger target;
    final String sha256;

    private SnapshotPerfFixture(IAEItemStack root, BigInteger target, String sha256) {
        this.root = root;
        this.target = target;
        this.sha256 = sha256;
    }

    static SnapshotPerfFixture load(File file, String expectedHash) throws Exception {
        if (!file.isFile()) {
            throw new IllegalStateException("planner snapshot is missing: " + file.getAbsolutePath());
        }
        String actualHash = sha256(Files.readAllBytes(file.toPath()));
        if (expectedHash == null || expectedHash.trim().isEmpty()) {
            throw new IllegalStateException("planner snapshot expected SHA-256 is empty");
        }
        if (!expectedHash.equalsIgnoreCase(actualHash)) {
            throw new IllegalStateException("planner snapshot SHA-256 mismatch: expected=" + expectedHash
                    + " actual=" + actualHash);
        }
        PlanSnapshot snapshot = PlanSnapshot.load(file);
        if (snapshot == null || snapshot.root == null) {
            throw new IllegalStateException("planner snapshot has no root request");
        }
        Map<String, Item> items = new HashMap<>();
        IAEItemStack root = toAe(snapshot.root, items);
        if (root == null) {
            throw new IllegalStateException("planner snapshot root could not be restored");
        }
        SnapshotPerfFixture result = new SnapshotPerfFixture(root,
                BigInteger.valueOf(Math.max(1L, snapshot.root.count)), actualHash);
        for (PlanSnapshot.StackRef ref : snapshot.stock) {
            IAEItemStack stack = toAe(ref, items);
            if (stack != null && ref.count > 0L) {
                IAEItemStack key = RecursiveCraftingHelper.canon(stack);
                result.stock.merge(key, BigInteger.valueOf(ref.count), BigInteger::add);
            }
        }
        for (PlanSnapshot.PatternEntry entry : snapshot.patterns) {
            SnapshotPattern pattern = new SnapshotPattern(entry, items);
            result.patterns.add(pattern);
            for (IAEItemStack output : pattern.getCondensedOutputs()) {
                if (output != null) {
                    IAEItemStack key = RecursiveCraftingHelper.canon(output);
                    result.patternsByOutput.computeIfAbsent(key, ignored -> new ArrayList<>()).add(pattern);
                }
            }
        }
        if (result.patterns.isEmpty() || result.patternsByOutput.isEmpty()) {
            throw new IllegalStateException("planner snapshot contains no usable patterns");
        }
        return result;
    }

    private static IAEItemStack toAe(PlanSnapshot.StackRef ref, Map<String, Item> items) {
        if (ref == null || ref.id == null) {
            return null;
        }
        Item item = items.computeIfAbsent(ref.id, id -> {
            Item created = new Item();
            created.setRegistryName(new ResourceLocation(id));
            return created;
        });
        NBTTagCompound tag = null;
        if (ref.nbt != null && !ref.nbt.isEmpty()) {
            try {
                tag = JsonToNBT.getTagFromJson(ref.nbt);
            } catch (Exception exception) {
                throw new IllegalStateException("planner snapshot NBT is invalid for " + ref.id, exception);
            }
        }
        ItemStack definition = new ItemStack(item, 1, ref.meta);
        definition.setTagCompound(tag);
        try {
            Class<?> sharedType = Class.forName("appeng.util.item.AESharedItemStack");
            java.lang.reflect.Constructor<?> shared = sharedType.getDeclaredConstructor(ItemStack.class);
            java.lang.reflect.Constructor<?> constructor = AEItemStack.class.getDeclaredConstructor(sharedType,
                    long.class);
            shared.setAccessible(true);
            constructor.setAccessible(true);
            IAEItemStack stack = (IAEItemStack) constructor.newInstance(shared.newInstance(definition), 1L);
            stack.setStackSize(Math.max(1L, ref.count));
            return stack;
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("could not restore independent snapshot stack", exception);
        }
    }

    private static String sha256(byte[] bytes) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        StringBuilder result = new StringBuilder();
        for (byte value : digest.digest(bytes)) {
            result.append(String.format(java.util.Locale.ROOT, "%02x", value));
        }
        return result.toString();
    }

    private static final class SnapshotPattern implements ICraftingPatternDetails,
            com.github.aeddddd.ae2enhanced.craftingapi.ReturnsProvider {
        private final IAEItemStack[] inputs;
        private final IAEItemStack[] outputs;
        private final IAEItemStack[] rawSlots;
        private final boolean craftable;
        private final boolean substitute;
        private final int priority;
        private final Map<Integer, List<IAEItemStack>> substitutes = new HashMap<>();
        private final Map<IAEItemStack, Long> returns = new LinkedHashMap<>();

        private SnapshotPattern(PlanSnapshot.PatternEntry entry, Map<String, Item> items) {
            inputs = toArray(entry.inputs, items);
            outputs = toArray(entry.outputs, items);
            rawSlots = entry.rawSlots == null ? null : toArray(entry.rawSlots, items);
            craftable = entry.craftable;
            substitute = entry.canSubstitute;
            priority = entry.priority;
            if (entry.substitutes != null) {
                for (Map.Entry<Integer, List<PlanSnapshot.StackRef>> substituteEntry : entry.substitutes.entrySet()) {
                    List<IAEItemStack> candidates = new ArrayList<>();
                    for (PlanSnapshot.StackRef ref : substituteEntry.getValue()) {
                        IAEItemStack stack = toAe(ref, items);
                        if (stack != null) {
                            candidates.add(stack);
                        }
                    }
                    substitutes.put(substituteEntry.getKey(), candidates);
                }
            }
            if (entry.returns != null) {
                for (PlanSnapshot.StackRef ref : entry.returns) {
                    IAEItemStack stack = toAe(ref, items);
                    if (stack != null && ref.count > 0L) {
                        returns.merge(RecursiveCraftingHelper.canon(stack), ref.count, Long::sum);
                    }
                }
            }
        }

        private static IAEItemStack[] toArray(List<PlanSnapshot.StackRef> refs, Map<String, Item> items) {
            List<IAEItemStack> result = new ArrayList<>();
            for (PlanSnapshot.StackRef ref : refs) {
                IAEItemStack stack = toAe(ref, items);
                if (stack != null) {
                    result.add(stack);
                }
            }
            return result.toArray(new IAEItemStack[0]);
        }

        @Override
        public Map<IAEItemStack, Long> returnsPerCraft() {
            return Collections.unmodifiableMap(returns);
        }

        @Override
        public ItemStack getPattern() {
            return new ItemStack(net.minecraft.init.Items.PAPER);
        }

        @Override
        public boolean isValidItemForSlot(int slot, ItemStack stack, World world) {
            return true;
        }

        @Override
        public boolean isCraftable() {
            return craftable;
        }

        @Override
        public IAEItemStack[] getInputs() {
            return (rawSlots == null ? inputs : rawSlots).clone();
        }

        @Override
        public IAEItemStack[] getCondensedInputs() {
            return inputs.clone();
        }

        @Override
        public IAEItemStack[] getCondensedOutputs() {
            return outputs.clone();
        }

        @Override
        public IAEItemStack[] getOutputs() {
            return outputs.clone();
        }

        @Override
        public boolean canSubstitute() {
            return substitute;
        }

        @Override
        public List<IAEItemStack> getSubstituteInputs(int slot) {
            return substitutes.getOrDefault(slot, Collections.emptyList());
        }

        @Override
        public ItemStack getOutput(InventoryCrafting crafting, World world) {
            return ItemStack.EMPTY;
        }

        @Override
        public int getPriority() {
            return priority;
        }

        @Override
        public void setPriority(int priority) {
        }
    }
}

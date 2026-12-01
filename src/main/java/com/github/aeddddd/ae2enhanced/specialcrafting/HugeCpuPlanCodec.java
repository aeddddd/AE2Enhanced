package com.github.aeddddd.ae2enhanced.specialcrafting;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.item.AEItemStack;
import com.github.aeddddd.ae2enhanced.craftingapi.CraftingGridAccess;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuPlan;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuPlanBuilder;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.Constants;

import java.util.*;

/**
 * 把持久化的 Huge 作业步重新绑定到当前网络样板。
 *
 * <p>槽位计划与每步净输入随作业保存，因此恢复不重新推断替代变体；只需按样板物品
 * 匹配到活的 {@link ICraftingPatternDetails}。匹配失败返回 null，调用方必须退款而不是
 * 构造半计划。</p>
 */
public final class HugeCpuPlanCodec {

    private HugeCpuPlanCodec() {
    }

    public static HugeCpuPlan read(NBTTagCompound data, CraftingGridAccess access) {
        if (data == null || access == null || data.getInteger("V") != 1) {
            return null;
        }
        if (!data.hasKey("Root") || !data.hasKey("Steps")) {
            return null;
        }
        NBTTagCompound rootTag = data.getCompoundTag("Root");
        IAEItemStack root = AEItemStack.fromNBT(rootTag);
        if (root == null || root.getDefinition().isEmpty()) {
            return null;
        }
        if (rootTag.hasKey("HugeAmount", Constants.NBT.TAG_BYTE_ARRAY) && root instanceof HugeStackView) {
            byte[] huge = rootTag.getByteArray("HugeAmount");
            if (huge.length > 0 && huge.length <= 256) {
                try {
                    ((HugeStackView) root).ae2e$setHugeCount(HugeCount.fromByteArray(huge));
                } catch (RuntimeException exception) {
                    return null;
                }
            }
        }
        List<ICraftingPatternDetails> pool = patterns(access);
        if (pool.isEmpty()) {
            return null;
        }
        NBTTagList stepTags = data.getTagList("Steps", Constants.NBT.TAG_COMPOUND);
        if (stepTags.isEmpty()) {
            return null;
        }
        List<HugeCpuPlan.Step> steps = new ArrayList<>();
        for (int i = 0; i < stepTags.tagCount(); i++) {
            HugeCpuPlan.Step step = readStep(stepTags.getCompoundTagAt(i), pool);
            if (step == null) {
                return null;
            }
            steps.add(step);
        }
        return HugeCpuPlanBuilder.of(root, Collections.emptyMap(), steps);
    }

    private static HugeCpuPlan.Step readStep(NBTTagCompound tag, List<ICraftingPatternDetails> pool) {
        if (!tag.hasKey("P") || !tag.hasKey("C") || !tag.hasKey("I") || !tag.hasKey("L")) {
            return null;
        }
        ICraftingPatternDetails pattern = match(pool, new ItemStack(tag.getCompoundTag("P")));
        if (pattern == null) {
            return null;
        }
        HugeCount count;
        try {
            count = HugeCount.fromByteArray(tag.getByteArray("C"));
        } catch (RuntimeException exception) {
            return null;
        }
        if (count.isZero()) {
            return null;
        }
        Map<IAEItemStack, Long> perCraft = new LinkedHashMap<>();
        NBTTagList inputs = tag.getTagList("I", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < inputs.tagCount(); i++) {
            NBTTagCompound entry = inputs.getCompoundTagAt(i);
            IAEItemStack key = AEItemStack.fromNBT(entry);
            long amount = entry.getLong("N");
            if (key == null || amount <= 0L) {
                return null;
            }
            perCraft.put(RecursiveCraftingHelper.canon(key), amount);
        }
        NBTTagList slotTags = tag.getTagList("L", Constants.NBT.TAG_COMPOUND);
        if (slotTags.tagCount() != pattern.getInputs().length) {
            return null;
        }
        List<IAEItemStack> slots = new ArrayList<>(slotTags.tagCount());
        for (int i = 0; i < slotTags.tagCount(); i++) {
            NBTTagCompound slot = slotTags.getCompoundTagAt(i);
            if (!slot.hasKey("id")) {
                slots.add(null);
                continue;
            }
            IAEItemStack stack = AEItemStack.fromNBT(slot);
            if (stack == null) {
                return null;
            }
            slots.add(stack);
        }
        return HugeCpuPlanBuilder.step(pattern, count.toBigInteger(), perCraft, slots);
    }

    private static List<ICraftingPatternDetails> patterns(CraftingGridAccess access) {
        Map<IAEItemStack, List<ICraftingPatternDetails>> snapshot = access.ae2enhanced$craftableSnapshot();
        if (snapshot == null || snapshot.isEmpty()) {
            return Collections.emptyList();
        }
        Set<ICraftingPatternDetails> unique = Collections.newSetFromMap(new IdentityHashMap<>());
        List<ICraftingPatternDetails> result = new ArrayList<>();
        for (List<ICraftingPatternDetails> list : snapshot.values()) {
            if (list == null) {
                continue;
            }
            for (ICraftingPatternDetails pattern : list) {
                if (pattern != null && unique.add(pattern)) {
                    result.add(pattern);
                }
            }
        }
        return result;
    }

    private static ICraftingPatternDetails match(List<ICraftingPatternDetails> pool, ItemStack target) {
        if (target.isEmpty()) {
            return null;
        }
        for (ICraftingPatternDetails pattern : pool) {
            ItemStack stored = pattern.getPattern();
            if (stored == null || stored.isEmpty()) {
                continue;
            }
            ItemStack comparable = target.copy();
            comparable.setCount(stored.getCount());
            if (ItemStack.areItemStacksEqual(stored, comparable)) {
                return pattern;
            }
        }
        return null;
    }
}

package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuAmountCodec;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuPlan;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import java.util.Map;

/** Huge CPU 作业的持久化格式。 */
public final class HugeCpuJobCodec {

    public static final int VERSION = 1;
    public static final String KEY = "ae2eHugeJob";
    public static final String PENDING_KEY = "ae2eHugePendingResume";

    private HugeCpuJobCodec() {
    }

    public static NBTTagCompound write(HugeCpuJob job) {
        NBTTagCompound root = new NBTTagCompound();
        root.setInteger("V", VERSION);
        NBTTagCompound rootTag = writeStack(job.rootOutput());
        HugeCpuAmountCodec.validateAmountForWrite(job.rootAmount());
        rootTag.setByteArray("HugeAmount", job.rootAmount().toByteArray());
        root.setTag("Root", rootTag);
        HugeCpuAmountCodec.validateAmountForWrite(job.deliveredRoot());
        root.setByteArray("DeliveredRoot", job.deliveredRoot().toByteArray());
        root.setTag("Inventory", job.inventory().writeNbt());
        root.setTag("Initial", writeAmounts(job.initialExtractions()));
        root.setTag("Emissions", writeAmounts(job.emissionObligations()));
        root.setTag("ExpectedOutputs", writeAmounts(job.expectedOutputs()));
        root.setTag("ReceivedOutputs", writeAmounts(job.receivedOutputs()));
        NBTTagList steps = new NBTTagList();
        for (int i = job.nextStep(); i >= 0 && i < job.stepCount(); i++) {
            HugeCpuPlan.Step step = job.step(i);
            if (step.inputSlots() == null) {
                throw new IllegalArgumentException("不得持久化缺少槽位计划的 Huge 步: " + i);
            }
            NBTTagCompound entry = new NBTTagCompound();
            entry.setTag("P", writeStack(step.pattern().getPattern()));
            HugeCpuAmountCodec.validateAmountForWrite(job.remaining(i));
            entry.setByteArray("C", job.remaining(i).toByteArray());
            NBTTagList inputs = new NBTTagList();
            for (Map.Entry<IAEItemStack, Long> input : step.perCraftInputs().entrySet()) {
                NBTTagCompound item = writeStack(input.getKey());
                item.setLong("N", input.getValue());
                inputs.appendTag(item);
            }
            entry.setTag("I", inputs);
            NBTTagList slots = new NBTTagList();
            for (IAEItemStack slot : step.inputSlots()) {
                slots.appendTag(slot == null ? new NBTTagCompound() : writeStack(slot));
            }
            entry.setTag("L", slots);
            NBTTagList outputs = new NBTTagList();
            for (IAEItemStack output : step.pattern().getCondensedOutputs()) {
                if (output != null && output.getStackSize() > 0L) {
                    outputs.appendTag(writeStack(output));
                }
            }
            entry.setTag("O", outputs);
            NBTTagList returns = new NBTTagList();
            for (Map.Entry<IAEItemStack, Long> returned : step.perCraftReturns().entrySet()) {
                if (returned.getKey() == null || returned.getValue() == null || returned.getValue() <= 0L) {
                    continue;
                }
                NBTTagCompound item = writeStack(returned.getKey());
                item.setLong("N", returned.getValue());
                returns.appendTag(item);
            }
            entry.setTag("R", returns);
            steps.appendTag(entry);
        }
        root.setTag("Steps", steps);
        return job.mergePreservedRoot(root);
    }

    private static NBTTagList writeAmounts(Map<ResourceKey, HugeCount> amounts) {
        return HugeCpuAmountCodec.write(amounts);
    }

    private static NBTTagCompound writeStack(IAEItemStack stack) {
        NBTTagCompound tag = new NBTTagCompound();
        stack.writeToNBT(tag);
        return tag;
    }

    private static NBTTagCompound writeStack(ItemStack stack) {
        NBTTagCompound tag = new NBTTagCompound();
        stack.writeToNBT(tag);
        return tag;
    }

    public static HugeCpuInventory readInventory(NBTTagCompound data) {
        if (data == null || data.getInteger("V") != VERSION || !data.hasKey("Inventory", 10)) {
            return null;
        }
        HugeCpuInventory inventory = new HugeCpuInventory();
        try {
            inventory.readNbt(data.getCompoundTag("Inventory"));
        } catch (RuntimeException exception) {
            return null;
        }
        return inventory;
    }

    public static Map<ResourceKey, HugeCount> readExpectedOutputs(NBTTagCompound data) {
        return readOutputs(data, "ExpectedOutputs");
    }

    public static Map<ResourceKey, HugeCount> readReceivedOutputs(NBTTagCompound data) {
        return readOutputs(data, "ReceivedOutputs");
    }

    private static Map<ResourceKey, HugeCount> readOutputs(NBTTagCompound data, String key) {
        if (data != null && !data.hasKey("ExpectedOutputs") && !data.hasKey("ReceivedOutputs")
                && data.getTagList("Steps", 10).isEmpty()) {
            return java.util.Collections.emptyMap();
        }
        if (data == null || !data.hasKey("ExpectedOutputs") || !data.hasKey("ReceivedOutputs")) {
            return null;
        }
        return HugeCpuAmountCodec.read(data, key);
    }

    public static HugeCount readDeliveredRoot(NBTTagCompound data) {
        if (data == null || !data.hasKey("DeliveredRoot", 7)) {
            return HugeCount.ZERO;
        }
        byte[] bytes = data.getByteArray("DeliveredRoot");
        if (bytes.length == 0 || bytes.length > 256) {
            return null;
        }
        try {
            return HugeCount.fromByteArray(bytes);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    public static boolean present(NBTTagCompound data) {
        return data != null && data.hasKey("V") && data.getInteger("V") == VERSION;
    }
}

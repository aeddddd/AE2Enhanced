package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.craftingapi.HugeCpuPlan;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import java.util.Map;

/**
 * Huge CPU 作业的持久化格式。
 *
 * <p>只保存尚未推进的见证步与整单库存：介质中在途的合成与原生树一样不跨重启恢复，
 * 其已扣输入按“丢失”处理，不伪造完成；已回收输出保留在库存中。读取侧由
 * specialcrafting 把样板 NBT 重新绑定到网络样板。</p>
 */
public final class HugeCpuJobCodec {

    public static final int VERSION = 1;
    public static final String KEY = "ae2eHugeJob";

    private HugeCpuJobCodec() {
    }

    public static NBTTagCompound write(HugeCpuJob job) {
        NBTTagCompound root = new NBTTagCompound();
        root.setInteger("V", VERSION);
        NBTTagCompound rootTag = writeStack(job.rootOutput());
        rootTag.setByteArray("HugeAmount", job.rootAmount().toByteArray());
        root.setTag("Root", rootTag);
        root.setByteArray("DeliveredRoot", job.deliveredRoot().toByteArray());
        root.setTag("Inventory", job.inventory().writeNbt());
        NBTTagList steps = new NBTTagList();
        for (int i = job.nextStep(); i >= 0 && i < job.stepCount(); i++) {
            HugeCpuPlan.Step step = job.step(i);
            if (step.inputSlots() == null) {
                continue;
            }
            NBTTagCompound entry = new NBTTagCompound();
            entry.setTag("P", writeStack(step.pattern().getPattern()));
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
            steps.appendTag(entry);
        }
        root.setTag("Steps", steps);
        return root;
    }

    private static NBTTagCompound writeStack(IAEItemStack stack) {
        NBTTagCompound tag = new NBTTagCompound();
        stack.writeToNBT(tag);
        return tag;
    }

    private static NBTTagCompound writeStack(net.minecraft.item.ItemStack stack) {
        NBTTagCompound tag = new NBTTagCompound();
        stack.writeToNBT(tag);
        return tag;
    }

    /** 读取整单库存；格式非法时返回 null，由调用方转入退款或显式失败。 */
    public static HugeCpuInventory readInventory(NBTTagCompound data) {
        if (data == null || data.getInteger("V") != VERSION || !data.hasKey("Inventory")) {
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

    public static HugeCount readDeliveredRoot(NBTTagCompound data) {
        if (data == null || !data.hasKey("DeliveredRoot", 7)) {
            return HugeCount.ZERO;
        }
        try {
            return HugeCount.fromByteArray(data.getByteArray("DeliveredRoot"));
        } catch (RuntimeException exception) {
            return HugeCount.ZERO;
        }
    }

    public static boolean present(NBTTagCompound data) {
        return data != null && data.getInteger("V") == VERSION && data.hasKey("Steps");
    }
}

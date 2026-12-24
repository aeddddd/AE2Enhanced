package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.config.Actionable;
import appeng.api.config.PowerMultiplier;
import appeng.api.config.Settings;
import appeng.api.config.YesNo;
import appeng.api.networking.crafting.ICraftingMedium;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.data.IAEItemStack;
import appeng.container.ContainerNull;
import appeng.helpers.DualityInterface;
import appeng.helpers.IInterfaceHost;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.crafting.compat.MMCEAdditionReflect;
import com.github.aeddddd.ae2enhanced.crafting.compat.RCIntelligentBlockingReflect;
import com.github.aeddddd.ae2enhanced.craftingapi.SpecialCraftingPorts;
import com.github.aeddddd.ae2enhanced.craftingapi.ReturnsProvider;
import com.github.aeddddd.ae2enhanced.observation.Observations;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** CPU 聚合发配的普通 Java 实现。 */
public final class AggregateCraftingService {

    private static final Map<String, Long> DEBUG_THROTTLE = new HashMap<>();
    private static final boolean DISABLE_AGGREGATE = Boolean.getBoolean("ae2e.disableAggregate");

    private AggregateCraftingService() {
    }

    public static void begin(CraftingCpuExecutionContext context) {
        context.clearQuotaPushedThisTick();
        if (Observations.isEnabled("perf")) {
            Observations.Timer timer = Observations.timer("ae2.craftingcpu.executeCrafting");
            context.executeStartNanos(timer.shouldSample() ? System.nanoTime() : -1L);
        } else {
            context.executeStartNanos(-1L);
        }
    }

    public static void end(CraftingCpuExecutionContext context) {
        if (context.executeStartNanos() >= 0L) {
            Observations.timer("ae2.craftingcpu.executeCrafting")
                    .record(System.nanoTime() - context.executeStartNanos());
            context.executeStartNanos(-1L);
        }
    }

    public static boolean dispatch(CraftingCpuAdapter cpu, boolean coreCluster, ICraftingMedium medium,
            ICraftingPatternDetails details, InventoryCrafting table, IEnergyGrid energy,
            ICreativeEnergyAccess creative, PushCall original, PushCall extractionFallback, PushCall scaledPush) {
        CraftingCpuExecutionContext context = cpu.context();
        long quotaAllowance = remainingQuota(cpu, details);
        boolean quotaTracked = quotaAllowance != Long.MAX_VALUE;
        if (quotaAllowance <= 0) return false;
        long batch = 1;
        boolean retrySingle = false;
        if (CpuExecutionSemantics.batchedDispatch() && !DISABLE_AGGREGATE && !details.isCraftable()) {
            try {
                if (isBatchTarget(medium)) {
                    batch = computeBatch(cpu, details, table, medium);
                }
            } catch (Throwable throwable) {
                AE2Enhanced.LOGGER.error("[AE2E] batch aggregate check failed: {}", throwable.toString(), throwable);
                batch = 1;
            }
        }
        if (batch > 1) {
            if (!coreCluster) {
                batch = Math.min(batch, Math.max(1L, cpu.remainingOperations()));
            }
            if (quotaAllowance != Long.MAX_VALUE) {
                batch = Math.min(batch, quotaAllowance);
            }
            Long ceiling = context.batchCeilings().get(medium);
            if (ceiling != null) {
                retrySingle = batch > 1 && ceiling == 1L;
                batch = Math.min(batch, ceiling);
            }
        }

        double perSet = 0;
        boolean creativeEnergy = batch > 1 && energy != null && creative.ae2e$hasCreativeEnergy(energy);
        if (batch > 1 && !creativeEnergy) {
            for (IAEItemStack input : details.getInputs()) {
                if (input != null) {
                    perSet += (double) input.getStackSize();
                }
            }
            if (perSet > 0 && energy != null) {
                double affordable = energy.extractAEPower(perSet * (batch - 1), Actionable.SIMULATE,
                        PowerMultiplier.CONFIG);
                long affordableBatch = 1 + (long) (affordable / perSet);
                if (affordableBatch < batch) {
                    batch = affordableBatch;
                }
            }
        }
        if (batch <= 1) {
            boolean pushed = original.call(medium, details, table);
            if (pushed && retrySingle) context.acceptedSingle(medium);
            if (pushed && quotaTracked) context.recordQuotaPushed(details, 1L);
            if (pushed) expectProcessingReturns(cpu, details, 1);
            return pushed;
        }

        IMEInventory<IAEItemStack> inventory = cpu.inventory();
        List<IAEItemStack> extras = new ArrayList<>();
        boolean extractedAll = true;
        for (IAEItemStack input : details.getCondensedInputs()) {
            if (input == null || input.getStackSize() <= 0) {
                continue;
            }
            IAEItemStack need = input.copy();
            need.setStackSize(Math.multiplyExact(input.getStackSize(), batch - 1));
            IAEItemStack got = inventory.extractItems(need, Actionable.MODULATE, cpu.machineSource());
            long gotSize = got == null ? 0 : got.getStackSize();
            if (gotSize > 0) {
                extras.add(got);
                cpu.access().ae2e$postChange(got.copy(), cpu.machineSource());
            }
            if (gotSize < need.getStackSize()) {
                extractedAll = false;
                break;
            }
        }
        double charged = 0;
        if (extractedAll && !creativeEnergy && perSet > 0 && energy != null) {
            double needed = perSet * (batch - 1);
            charged = energy.extractAEPower(needed, Actionable.MODULATE, PowerMultiplier.CONFIG);
            extractedAll = charged >= needed - Math.ulp(needed);
        }
        if (!extractedAll) {
            refundPower(energy, charged);
            for (IAEItemStack extra : extras) {
                inventory.injectItems(extra, Actionable.MODULATE, cpu.machineSource());
            }
            debug(medium, "extras-extraction-shortfall");
            boolean pushed = extractionFallback.call(medium, details, table);
            if (pushed && quotaTracked) context.recordQuotaPushed(details, 1L);
            if (pushed) expectProcessingReturns(cpu, details, 1);
            return pushed;
        }

        boolean result = scaledPush.call(medium, details, scaleTable(table, batch));
        if (!result) {
            context.rejectedBatch(medium, batch);
            refundPower(energy, charged);
            for (IAEItemStack extra : extras) {
                inventory.injectItems(extra, Actionable.MODULATE, cpu.machineSource());
            }
            debug(medium, "push-failed batch=" + batch);
            return false;
        }

        if (!coreCluster) {
            cpu.remainingOperations(cpu.remainingOperations()
                    - (int) Math.min(batch - 1, cpu.remainingOperations()));
        }
        Long ceiling = context.batchCeilings().get(medium);
        if (ceiling != null && batch >= ceiling && ceiling < (1L << 60)) {
            context.acceptedBatch(medium, ceiling);
        }
        if (quotaTracked) {
            context.recordQuotaPushed(details, batch);
        }
        correctCounts(cpu, details, batch - 1);
        expectProcessingReturns(cpu, details, batch);
        return true;
    }

    static long remainingQuota(CraftingCpuAdapter cpu, ICraftingPatternDetails details) {
        CraftingCpuExecutionContext context = cpu.context();
        Map<ICraftingPatternDetails, Long> snapshot = context.remainingSnapshot();
        if (!context.specialMarked() || snapshot == null) return Long.MAX_VALUE;
        long allowed = SpecialCraftingPorts.get().pushAllowance(context, details, cpu.finalOutput(), snapshot);
        if (allowed == Long.MAX_VALUE || context.quotaPushedThisTick() == null) return allowed;
        return allowed - context.quotaPushedThisTick().getOrDefault(details, 0L);
    }

    private static void refundPower(IEnergyGrid energy, double charged) {
        // UEL extractAEPower 按 multiplier 除回调用单位，injectPower 直接收 AE。
        if (energy != null && charged > 0) {
            double rejected = energy.injectPower(PowerMultiplier.CONFIG.multiply(charged), Actionable.MODULATE);
            if (rejected > 0) AE2Enhanced.LOGGER.warn("[AE2E] CPU batch energy refund rejected: {} AE", rejected);
        }
    }

    // UEL 负责第一套声明输出和工作台逐槽剩余物。处理机额外声明的返还涵盖首套。
    static void expectProcessingReturns(CraftingCpuAdapter cpu, ICraftingPatternDetails details, long sets) {
        if (!(details instanceof ReturnsProvider) || details.isCraftable() || cpu.waitingFor() == null) return;
        ((ReturnsProvider) details).returnsPerCraft().forEach((key, amount) -> {
            if (key == null || amount == null || amount <= 0) return;
            IAEItemStack returned = key.copy();
            returned.setStackSize(Math.multiplyExact(amount, sets));
            cpu.postChange(returned.copy(), cpu.machineSource());
            cpu.waitingFor().add(returned);
            cpu.postCraftingStatusChange(returned.copy());
        });
    }

    static boolean isBatchTarget(ICraftingMedium medium) {
        // MMCE 总成/供应器接收自身的缓冲库存，不走 DualityInterface 的逐槽模拟。
        if (MMCEAdditionReflect.isBatchablePatternProvider(medium)
                || MMCEAdditionReflect.isPatternAssembly(medium)) {
            return true;
        }
        DualityInterface duality;
        if (medium instanceof DualityInterface) {
            duality = (DualityInterface) medium;
        } else if (medium instanceof IInterfaceHost) {
            duality = ((IInterfaceHost) medium).getInterfaceDuality();
        } else {
            return false;
        }
        if (duality == null) {
            debug(medium, "duality-null");
            return false;
        }
        boolean allowed = duality.getConfigManager().getSetting(Settings.BLOCK) != YesNo.YES
                || RCIntelligentBlockingReflect.isIntelligentBlockingOpen(duality);
        if (!allowed) {
            debug(medium, "blocking-on-without-intelligent-blocking");
            return false;
        }
        Object host = medium instanceof IInterfaceHost ? medium : duality.getHost();
        return !(host instanceof IInterfaceHost) || !feedsAggregator((IInterfaceHost) host);
    }

    // AE2 分别模拟每种原料，不预留前一种占用的槽。聚合器的三个通用槽必须按套投料。
    private static boolean feedsAggregator(IInterfaceHost host) {
        TileEntity tile = host.getTileEntity();
        World world = tile == null ? null : tile.getWorld();
        if (world == null) return false;
        for (EnumFacing side : host.getTargets()) {
            BlockPos pos = tile.getPos().offset(side);
            if (!world.isBlockLoaded(pos)) continue;
            TileEntity target = world.getTileEntity(pos);
            if (target == null) continue;
            for (Class<?> type = target.getClass(); type != null && type != TileEntity.class;
                    type = type.getSuperclass()) {
                if ("io.github.phantamanta44.threng.tile.TileAggregator".equals(type.getName())) return true;
            }
        }
        return false;
    }

    private static long computeBatch(CraftingCpuAdapter cpu, ICraftingPatternDetails details,
            InventoryCrafting table, ICraftingMedium medium) {
        if (cpu.tasks().get(details) == null) {
            debug(medium, "no-task-progress");
            return 1;
        }
        long remaining = cpu.taskRemaining(details);
        if (remaining <= 1) {
            return 1;
        }
        long batch = remaining;
        for (int i = 0; i < table.getSizeInventory(); i++) {
            ItemStack stack = table.getStackInSlot(i);
            if (!stack.isEmpty()) {
                long perSlot = effectiveSlotAmount(stack);
                if (perSlot > 0) {
                    batch = Math.min(batch, Integer.MAX_VALUE / perSlot);
                }
            }
        }
        if (batch <= 1) {
            return 1;
        }
        IMEInventory<IAEItemStack> inventory = cpu.inventory();
        for (IAEItemStack input : details.getCondensedInputs()) {
            if (input == null || input.getStackSize() <= 0) {
                continue;
            }
            batch = Math.min(batch, Long.MAX_VALUE / input.getStackSize());
            if (batch <= 1) return 1;
            IAEItemStack probe = input.copy();
            // 原生 executeCrafting 已将首套放入 table。这里只模拟额外提取，与实际扣料一致。
            probe.setStackSize(Math.multiplyExact(input.getStackSize(), batch - 1));
            IAEItemStack available = inventory.extractItems(probe, Actionable.SIMULATE, cpu.machineSource());
            long availableSize = available == null ? 0 : available.getStackSize();
            batch = 1 + Math.min(batch - 1, availableSize / input.getStackSize());
            if (batch <= 1) {
                debug(medium, "materials-insufficient per=" + input.getStackSize() + " avail=" + availableSize);
                return 1;
            }
        }
        for (IAEItemStack output : details.getCondensedOutputs()) {
            if (output != null && output.getStackSize() > 0) {
                batch = Math.min(batch, Long.MAX_VALUE / output.getStackSize());
                if (batch <= 1) return 1;
            }
        }
        return limitForReturns(details, batch);
    }

    static long limitForReturns(ICraftingPatternDetails details, long batch) {
        if (details instanceof ReturnsProvider && !details.isCraftable()) {
            for (Long amount : ((ReturnsProvider) details).returnsPerCraft().values()) {
                if (amount != null && amount > 0) batch = Math.min(batch, Long.MAX_VALUE / amount);
            }
        }
        return batch;
    }

    private static long effectiveSlotAmount(ItemStack stack) {
        NBTTagCompound tag = stack.getTagCompound();
        if (tag != null) {
            if (tag.hasKey("FluidStack", 10)) {
                return tag.getCompoundTag("FluidStack").getInteger("Amount");
            }
            if (tag.hasKey("GasStack", 10)) {
                return tag.getCompoundTag("GasStack").getInteger("amount");
            }
        }
        return stack.getCount();
    }

    private static InventoryCrafting scaleTable(InventoryCrafting table, long batch) {
        int size = table.getSizeInventory();
        int dimension = (int) Math.ceil(Math.sqrt(size));
        dimension = Math.max(3, Math.min(10, dimension));
        InventoryCrafting scaled = new InventoryCrafting(new ContainerNull(), dimension, dimension);
        for (int i = 0; i < size && i < scaled.getSizeInventory(); i++) {
            ItemStack stack = table.getStackInSlot(i);
            if (stack.isEmpty()) {
                continue;
            }
            ItemStack copy = stack.copy();
            if (!scalePacketAmount(copy, batch)) {
                copy.setCount((int) Math.multiplyExact(stack.getCount(), batch));
            }
            scaled.setInventorySlotContents(i, copy);
        }
        return scaled;
    }

    private static boolean scalePacketAmount(ItemStack stack, long batch) {
        NBTTagCompound tag = stack.getTagCompound();
        if (tag == null) {
            return false;
        }
        if (tag.hasKey("FluidStack", 10)) {
            NBTTagCompound fluid = tag.getCompoundTag("FluidStack");
            long amount = Math.multiplyExact((long) fluid.getInteger("Amount"), batch);
            fluid.setInteger("Amount", (int) amount);
            return true;
        }
        if (tag.hasKey("GasStack", 10)) {
            NBTTagCompound gas = tag.getCompoundTag("GasStack");
            long amount = Math.multiplyExact((long) gas.getInteger("amount"), batch);
            gas.setInteger("amount", (int) amount);
            return true;
        }
        return false;
    }

    private static void correctCounts(CraftingCpuAdapter cpu, ICraftingPatternDetails details, long extra) {
        cpu.correctTaskRemaining(details, extra);
        if (cpu.waitingFor() == null) {
            return;
        }
        for (IAEItemStack output : details.getCondensedOutputs()) {
            if (output == null || output.getStackSize() <= 0) {
                continue;
            }
            IAEItemStack extraOutput = output.copy();
            extraOutput.setStackSize(Math.multiplyExact(output.getStackSize(), extra));
            cpu.access().ae2e$postChange(extraOutput.copy(), cpu.machineSource());
            cpu.waitingFor().add(extraOutput);
            cpu.access().ae2e$postCraftingStatusChange(extraOutput.copy());
        }
    }

    private static void debug(ICraftingMedium medium, String reason) {
        if (!Observations.isEnabled("batchaggregate")) {
            return;
        }
        String key = (medium == null ? "null" : medium.getClass().getName()) + "|" + reason;
        long now = System.currentTimeMillis();
        synchronized (DEBUG_THROTTLE) {
            Long last = DEBUG_THROTTLE.get(key);
            if (last != null && now - last < 5000) {
                return;
            }
            DEBUG_THROTTLE.put(key, now);
        }
        AE2Enhanced.LOGGER.info("[AE2E] batch aggregate debug: medium={} reason={}",
                medium == null ? "null" : medium.getClass().getName(), reason);
    }

    @FunctionalInterface
    public interface PushCall {
        boolean call(ICraftingMedium medium, ICraftingPatternDetails details, InventoryCrafting table);
    }
}

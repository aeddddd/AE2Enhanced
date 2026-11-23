package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.data.IAEItemStack;

import java.util.function.BooleanSupplier;

/** 以 CPU 库存注入版本号为键的 canCraft 失败缓存。 */
public final class CanCraftCacheService {

    private CanCraftCacheService() {
    }

    public static boolean canCraft(CraftingCpuAdapter cpu, ICraftingPatternDetails details,
            BooleanSupplier original) {
        return canCraft(cpu, details, original, original);
    }

    public static boolean canCraft(CraftingCpuAdapter cpu, ICraftingPatternDetails details,
            BooleanSupplier withoutVersion, BooleanSupplier original) {
        IMEInventory<IAEItemStack> inventory = cpu.inventory();
        if (!(inventory instanceof IMeInventoryVersionAccess)) {
            boolean result = withoutVersion.getAsBoolean();
            if (result) {
                cpu.context().resources().clear(details, BlockReason.Code.WAITING_STOCK,
                        BlockReason.Code.WAITING_RETURN, BlockReason.Code.QUOTA_WAIT);
            } else {
                recordMissingInput(cpu, details);
            }
            return result;
        }
        long version = ((IMeInventoryVersionAccess) inventory).ae2e$getInjectVersion();
        Long failedAt = cpu.context().canCraftFailures().get(details);
        if (failedAt != null && failedAt == version) {
            return false;
        }
        boolean result = original.getAsBoolean();
        if (result) {
            cpu.context().canCraftFailures().remove(details);
            cpu.context().resources().clear(details, BlockReason.Code.WAITING_STOCK,
                    BlockReason.Code.WAITING_RETURN, BlockReason.Code.QUOTA_WAIT);
        } else {
            cpu.context().canCraftFailures().put(details, version);
            recordMissingInput(cpu, details);
        }
        return result;
    }

    private static void recordMissingInput(CraftingCpuAdapter cpu, ICraftingPatternDetails details) {
        if (details.isCraftable() || details.canSubstitute()) {
            cpu.context().resources().record(BlockReason.Code.UNKNOWN, details,
                    cpu.world() == null ? 0L : cpu.world().getTotalWorldTime(), null, 0L);
            return;
        }
        IAEItemStack[] inputs = details.getCondensedInputs();
        if (inputs == null) return;
        for (IAEItemStack input : inputs) {
            if (input == null || input.getStackSize() <= 0L) continue;
            IAEItemStack available = cpu.inventory().extractItems(input.copy(),
                    appeng.api.config.Actionable.SIMULATE, cpu.machineSource());
            if (available != null && available.getStackSize() >= input.getStackSize()) continue;
            boolean returning = cpu.waitingFor() != null && cpu.waitingFor().findPrecise(input) != null;
            cpu.context().resources().record(returning ? BlockReason.Code.WAITING_RETURN
                            : BlockReason.Code.WAITING_STOCK, details,
                    cpu.world() == null ? 0L : cpu.world().getTotalWorldTime(), null, 0L);
            return;
        }
    }

    public static void invalidate(CraftingCpuExecutionContext context) {
        context.canCraftFailures().clear();
    }
}

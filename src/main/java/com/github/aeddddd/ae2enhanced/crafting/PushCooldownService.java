package com.github.aeddddd.ae2enhanced.crafting;

import appeng.api.networking.crafting.ICraftingMedium;
import net.minecraft.world.World;

import java.util.function.BooleanSupplier;

/** per-medium 推送失败冷却。 */
public final class PushCooldownService {

    private static final long COOLDOWN_TICKS = 5L;

    private PushCooldownService() {
    }

    public static boolean isBusy(CraftingCpuExecutionContext context, ICraftingMedium medium,
            appeng.api.networking.crafting.ICraftingPatternDetails details, World world, BooleanSupplier original) {
        long tick = world == null ? 0L : world.getTotalWorldTime();
        Long failed = context.pushFailureTicks().get(medium);
        if (CpuExecutionSemantics.batchedDispatch() && failed != null && world != null
                && tick - failed < COOLDOWN_TICKS) {
            context.resources().record(BlockReason.Code.PUSH_COOLDOWN, details, failed, medium, COOLDOWN_TICKS);
            return true;
        }
        boolean busy = original.getAsBoolean();
        if (busy) {
            context.resources().record(BlockReason.Code.TARGET_BUSY, details, tick, medium, 0L);
        }
        return busy;
    }

    public static boolean pushed(CraftingCpuExecutionContext context, ICraftingMedium medium,
            appeng.api.networking.crafting.ICraftingPatternDetails details, World world, boolean result) {
        if (result) {
            context.resources().clear(details);
        } else if (world != null) {
            if (CpuExecutionSemantics.batchedDispatch()) {
                context.pushFailureTicks().put(medium, world.getTotalWorldTime());
            }
            context.resources().record(BlockReason.Code.TARGET_REJECT, details,
                    world.getTotalWorldTime(), medium, 0L);
        }
        return result;
    }
}

package com.github.aeddddd.ae2enhanced.client.crafting;

import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.crafting.BlockReason;
import com.github.aeddddd.ae2enhanced.crafting.CraftingResourceStatus;
import com.github.aeddddd.ae2enhanced.storage.QuantityFormatter;
import net.minecraft.client.resources.I18n;

import java.util.ArrayList;
import java.util.List;

/** 所有原生计划/CPU 状态共用的只读 Tooltip 文案。 */
public final class CraftingResourceTooltip {
    private CraftingResourceTooltip() {
    }

    public static String append(String original, IAEItemStack stack) {
        CraftingResourceStatus status = CraftingResourceClientCache.find(stack);
        if (status == null) return original;
        String title = original;
        int newline = original.indexOf('\n');
        if (newline >= 0) title = original.substring(0, newline);
        List<String> lines = new ArrayList<>();
        lines.add(title);
        lines.add(I18n.format("gui.ae2enhanced.resource.available", amount(status.available, status.infinite)));
        if (!status.active.isZero()) {
            lines.add(I18n.format("gui.ae2enhanced.resource.active", amount(status.active, false)));
        }
        if (!status.planned.isZero()) {
            lines.add(I18n.format("gui.ae2enhanced.resource.planned", amount(status.planned, false)));
        }
        if (!status.cpuStored.isZero()) {
            lines.add(I18n.format("gui.ae2enhanced.resource.cpu_stored", amount(status.cpuStored, false)));
        }
        if (!status.pendingDispatch.isZero()) {
            lines.add(I18n.format("gui.ae2enhanced.resource.pending", amount(status.pendingDispatch, false)));
        }
        if (!status.missing.isZero()) {
            lines.add(I18n.format("gui.ae2enhanced.resource.missing", amount(status.missing, false)));
        }
        if (status.blockReason != null) {
            BlockReason reason = status.blockReason;
            lines.add("\u00a7e" + I18n.format("gui.ae2enhanced.resource.blocked"));
            String detail = I18n.format("gui.ae2enhanced.resource.reason." + reason.code.name());
            if (reason.code == BlockReason.Code.PUSH_COOLDOWN) {
                detail = I18n.format("gui.ae2enhanced.resource.cooldown_ticks", reason.remainingTicks);
            }
            if (reason.blockedTaskCount > 1) {
                detail += I18n.format("gui.ae2enhanced.resource.more_tasks", reason.blockedTaskCount - 1);
            }
            lines.add("\u00a7f" + detail);
        }
        return String.join("\n", lines);
    }

    private static String amount(com.github.aeddddd.ae2enhanced.storage.HugeCount value, boolean infinite) {
        return QuantityFormatter.format(value, infinite);
    }
}

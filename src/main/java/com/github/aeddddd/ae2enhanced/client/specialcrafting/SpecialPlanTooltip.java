package com.github.aeddddd.ae2enhanced.client.specialcrafting;

import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanExactInfo;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanInfo;
import net.minecraft.client.resources.I18n;

import java.util.ArrayList;
import java.util.List;
import javax.annotation.Nullable;

/**
 * 特殊计划显示文案构建（1.12.2 移植,Component 适配为 String + § 格式码）.
 */
public final class SpecialPlanTooltip {

    private SpecialPlanTooltip() {
    }

    /** 78 号包只能说明原生字节数不可信。只有已同步的未解出状态才能说明失败原因。 */
    @Nullable
    public static String byteWarningKey(int unresolvedUnits) {
        if (SpecialPlanClientCache.totals() != null) return null;
        if (unresolvedUnits > 0) return "gui.ae2enhanced.plan.exact.unresolved";
        SpecialPlanExactInfo exact = SpecialPlanClientCache.exactInfo();
        if (exact != null && !exact.bytesAvailable) {
            return "gui.ae2enhanced.plan.exact.bytes_unavailable";
        }
        return null;
    }

    /**
     * 计划调用次数的兼容文案；实际展示位于 Tooltip，不显示调度轮次.
     */
    /**
     * 普通处理样板的行内描述:仅显示调用次数.
     */
    public static String normalDescriptionLine(long calls) {
        return "\u00a77" + I18n.format("gui.ae2enhanced.special_plan.normal_calls", compact(calls));
    }

    /**
     * 悬停详情:完整结构信息.
     */
    public static List<String> tooltipLines(IAEItemStack key, SpecialPlanInfo.Entry entry) {
        List<String> lines = new ArrayList<>();
        if (entry.kind == SpecialPlanInfo.KIND_SELF_DUP) {
            lines.add("\u00a76" + I18n.format("gui.ae2enhanced.special_plan.dup_header"));
            lines.add(I18n.format("gui.ae2enhanced.special_plan.dup_per_craft",
                    format(key, entry.perRoundConsume), format(key, entry.perRoundProduce),
                    format(key, entry.perRoundProduce - entry.perRoundConsume)));
            lines.add(I18n.format("gui.ae2enhanced.special_plan.dup_total", compact(entry.totalCrafts),
                    format(key, entry.initialExtract)));
        } else {
            lines.add("\u00a76" + I18n.format("gui.ae2enhanced.special_plan.cycle_header"));
            lines.add(I18n.format("gui.ae2enhanced.special_plan.dup_total", compact(entry.totalCrafts),
                    format(key, entry.initialExtract)));
            lines.add(I18n.format("gui.ae2enhanced.special_plan.cycle_per_round",
                    format(key, entry.perRoundConsume), format(key, entry.perRoundProduce)));
            if (entry.initialExtract > 0) {
                lines.add(I18n.format("gui.ae2enhanced.special_plan.initial_extract",
                        format(key, entry.initialExtract)));
            }
        }
        return lines;
    }

    private static String format(IAEItemStack key, long amount) {
        return amount + " " + key.getDefinition().getDisplayName();
    }

    /** 大数字缩写统一走整数运算，long 边界不经过 double。 */
    public static String compact(long number) {
        return com.github.aeddddd.ae2enhanced.storage.QuantityFormatter.compact(
                com.github.aeddddd.ae2enhanced.storage.HugeCount.of(Math.max(0L, number)));
    }
}

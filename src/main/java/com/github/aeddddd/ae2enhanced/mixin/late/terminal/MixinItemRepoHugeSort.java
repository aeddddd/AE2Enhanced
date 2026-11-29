package com.github.aeddddd.ae2enhanced.mixin.late.terminal;

import appeng.api.config.SortDir;
import appeng.api.config.SortOrder;
import appeng.api.storage.data.IAEItemStack;
import appeng.client.gui.widgets.ISortSource;
import appeng.client.me.ItemRepo;
import com.github.aeddddd.ae2enhanced.client.gui.HugeStackLabels;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Comparator;
import java.util.List;

/** 客户端 AMOUNT 排序优先使用会话精确值；其它排序不受影响。 */
@Mixin(value = ItemRepo.class, remap = false)
public class MixinItemRepoHugeSort {

    @Shadow
    private List<IAEItemStack> view;
    @Shadow
    private ISortSource sortSrc;

    private static HugeCount exactCount(IAEItemStack stack) {
        HugeCount exact = HugeStackLabels.lookup(stack.getDefinition());
        return exact != null ? exact : HugeCount.of(stack.getStackSize());
    }

    @Inject(method = "updateView", at = @At("RETURN"))
    private void ae2e$resortByExactAmount(CallbackInfo ci) {
        if (this.sortSrc == null || this.view == null || this.view.size() < 2) {
            return;
        }
        if (this.sortSrc.getSortBy() != SortOrder.AMOUNT) {
            return;
        }
        boolean descending = this.sortSrc.getSortDir() == SortDir.DESCENDING;
        Comparator<IAEItemStack> exact = (left, right) -> {
            int comparison = exactCount(left).compareTo(exactCount(right));
            return descending ? -comparison : comparison;
        };
        this.view.sort(exact);
    }
}

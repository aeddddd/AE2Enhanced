package com.github.aeddddd.ae2enhanced.mixin.late.terminal;

import com.github.aeddddd.ae2enhanced.client.gui.HugeStackLabels;
import com.github.aeddddd.ae2enhanced.client.gui.TerminalHugeRequester;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.QuantityFormatter;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.ItemStack;
import net.minecraft.util.text.TextFormatting;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/** 物品 Tooltip 追加精确数量；仅在当前帧存在超 long 载体时生效。 */
@Mixin(value = GuiScreen.class)
public class MixinGuiContainerHugeTooltip {

    @Inject(method = "func_73863_a", at = @At("HEAD"))
    private void ae2e$beginHugeLabelFrame(int mouseX, int mouseY, float partialTicks, CallbackInfo ci) {
        HugeStackLabels.beginFrame();
        TerminalHugeRequester.tick();
    }

    @Inject(method = "getItemToolTip", at = @At("RETURN"))
    private void ae2e$appendHugeTooltip(ItemStack stack, CallbackInfoReturnable<List<String>> cir) {
        HugeCount count = HugeStackLabels.lookup(stack);
        if (count == null) {
            return;
        }
        List<String> lines = cir.getReturnValue();
        if (lines == null || lines.isEmpty()) {
            return;
        }
        lines.add(TextFormatting.GRAY + I18n.format("gui.ae2enhanced.huge_exact",
                QuantityFormatter.format(count)));
    }
}

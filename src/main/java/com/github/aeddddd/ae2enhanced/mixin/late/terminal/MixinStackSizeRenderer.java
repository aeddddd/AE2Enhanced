package com.github.aeddddd.ae2enhanced.mixin.late.terminal;

import appeng.api.storage.data.IAEItemStack;
import appeng.client.render.StackSizeRenderer;
import appeng.core.AEConfig;
import com.github.aeddddd.ae2enhanced.client.gui.HugeStackLabels;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import com.github.aeddddd.ae2enhanced.storage.QuantityFormatter;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.GlStateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 超过 long 的精确数量使用本模组格式化器绘制；没有精确载体时保持 AE2 原生显示。 */
@Mixin(value = StackSizeRenderer.class, remap = false)
public class MixinStackSizeRenderer {

    @Inject(method = "renderStackSize", at = @At("HEAD"), cancellable = true)
    private void ae2e$renderHugeSize(FontRenderer fontRenderer, IAEItemStack stack, int xPos, int yPos,
            CallbackInfo ci) {
        HugeStackLabels.remember(stack);
        HugeCount count = stack instanceof HugeStackView
                ? ((HugeStackView) stack).ae2e$hugeCount() : null;
        if (count == null || !count.exceedsLong()) {
            if (!HugeStackLabels.hasSession()) {
                return;
            }
            // 聚合视图被 AE2_VIEW_CAP 截断但仍在 long 内时，用会话精确值补显示。
            HugeCount session = HugeStackLabels.lookup(stack.getDefinition());
            if (session == null || session.toLongSaturated() <= stack.getStackSize()) {
                return;
            }
            count = session;
        }
        ci.cancel();
        String label = QuantityFormatter.compact(count);
        float scaleFactor = AEConfig.instance().useTerminalUseLargeFont() ? 0.85F : 0.5F;
        float inverseScaleFactor = 1.0F / scaleFactor;
        int offset = AEConfig.instance().useTerminalUseLargeFont() ? 0 : -1;
        GlStateManager.disableLighting();
        GlStateManager.disableDepth();
        GlStateManager.disableBlend();
        GlStateManager.pushMatrix();
        GlStateManager.scale(scaleFactor, scaleFactor, scaleFactor);
        int x = (int) ((xPos + offset + 16.0F - fontRenderer.getStringWidth(label) * scaleFactor)
                * inverseScaleFactor);
        int y = (int) ((yPos + offset + 16.0F - 7.0F * scaleFactor) * inverseScaleFactor);
        fontRenderer.drawStringWithShadow(label, x, y, 0xFFFFFF);
        GlStateManager.popMatrix();
        GlStateManager.enableLighting();
        GlStateManager.enableDepth();
        GlStateManager.enableBlend();
    }
}

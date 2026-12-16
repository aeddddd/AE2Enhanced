package com.github.aeddddd.ae2enhanced.mixin.late.terminal;

import appeng.client.gui.implementations.GuiCraftAmount;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.network.packet.PacketCraftRequestLong;
import com.github.aeddddd.ae2enhanced.network.packet.PacketCraftRequestHuge;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainer;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.util.AmountParser;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiTextField;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;
import java.math.BigInteger;

/**
 * 合成数量输入与下单共用解析结果，超 long 时仅请求 IM 模拟。
 */
@Mixin(value = GuiCraftAmount.class, remap = false)
public class MixinGuiCraftAmount {

    @Shadow
    private GuiTextField amountToCraft;

    @Shadow
    private GuiButton next;

    @Inject(method = "func_73866_w_", at = @At("TAIL"))
    private void ae2enhanced$extendInput(CallbackInfo ci) {
        this.amountToCraft.setMaxStringLength(256);
    }

    @Inject(method = "func_146284_a", at = @At("HEAD"), cancellable = true)
    private void ae2enhanced$onActionPerformed(GuiButton btn, CallbackInfo ci) throws IOException {
        if (btn == this.next) {
            ci.cancel();
            HugeCount exact = AmountParser.parseCraft(this.amountToCraft.getText());
            if (exact.exceedsLong()) {
                int window = ((GuiContainer) (Object) this).inventorySlots.windowId;
                AE2Enhanced.network.sendToServer(new PacketCraftRequestHuge(window, exact));
            } else if (!exact.isZero()) {
                AE2Enhanced.network.sendToServer(new PacketCraftRequestLong(
                        exact.toLongSaturated(), GuiScreen.isShiftKeyDown()));
            }
        }
    }

    /**
     * E2b：AE2 原生 updateScreen 用 MathExpressionParser 校验，无法识别 k/m/g 后缀，
     * 会把 Next 按钮置灰；这里在 TAIL 用统一的 AmountParser/HugeCount 重新启用。
     */
    @Inject(method = "drawFG", at = @At("TAIL"), require = 0)
    private void ae2enhanced$updateNextEnabled(int offsetX, int offsetY, int mouseX, int mouseY, CallbackInfo ci) {
        if (this.next == null || this.amountToCraft == null) {
            return;
        }
        this.next.enabled = !AmountParser.parseCraft(this.amountToCraft.getText()).isZero();
    }

    /**
     * E2b：让加减按钮支持 long 数量,避免超过 int 范围后溢出.
     */
    @Inject(method = "addQty", at = @At("HEAD"), cancellable = true)
    private void ae2enhanced$onAddQty(int i, CallbackInfo ci) {
        ci.cancel();
        String text = this.amountToCraft.getText();
        HugeCount exact = AmountParser.parseCraft(text);
        if (i > 0 && exact.toBigInteger().equals(BigInteger.ONE) && (i > 1 || ae2enhanced$isAmountFullySelected())) {
            this.amountToCraft.setText(Integer.toString(i));
            return;
        }
        String next = exact.toBigInteger().add(BigInteger.valueOf(i)).max(BigInteger.ONE).toString();
        if (next.length() <= this.amountToCraft.getMaxStringLength()) this.amountToCraft.setText(next);
    }

    @Unique
    private boolean ae2enhanced$isAmountFullySelected() {
        String text = this.amountToCraft.getText();
        if (text == null || text.isEmpty()) {
            return false;
        }
        int cursor = this.amountToCraft.getCursorPosition();
        int selection = this.amountToCraft.getSelectionEnd();
        int start = Math.min(cursor, selection);
        int end = Math.max(cursor, selection);
        return start == 0 && end == text.length();
    }
}

package com.github.aeddddd.ae2enhanced.mixin.late.terminal;

import appeng.client.gui.MathExpressionParser;
import appeng.client.gui.implementations.GuiCraftAmount;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.network.packet.PacketCraftRequestLong;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.QuantityFormatter;
import com.github.aeddddd.ae2enhanced.util.AmountParser;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiTextField;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;
import java.math.BigInteger;

/**
 * E2b：合成数量 GUI 增强，下单量 int -> long。
 */
@Mixin(value = GuiCraftAmount.class, remap = false)
public class MixinGuiCraftAmount {

    @Shadow
    private GuiTextField amountToCraft;

    @Shadow
    private GuiButton next;

    /**
     * E2b：拦截 Next/Start 按钮,将下单量从 int 提升为 long.
     */
    @Inject(method = "func_146284_a", at = @At("HEAD"), cancellable = true)
    private void ae2enhanced$onActionPerformed(GuiButton btn, CallbackInfo ci) throws IOException {
        if (btn == this.next) {
            try {
                String out = this.amountToCraft.getText();
                HugeCount exact = QuantityFormatter.parseExact(out);
                if (exact != null && !exact.isZero()) {
                    if (exact.exceedsLong()) {
                        this.amountToCraft.setText("1");
                        net.minecraft.entity.player.EntityPlayer player =
                                net.minecraft.client.Minecraft.getMinecraft().player;
                        if (player != null) {
                            player.sendStatusMessage(new net.minecraft.util.text.TextComponentTranslation(
                                    "gui.ae2enhanced.craft_amount.exceeds_long"), false);
                        }
                        ci.cancel();
                        return;
                    }
                    boolean shift = net.minecraft.client.gui.GuiScreen.isShiftKeyDown();
                    AE2Enhanced.network.sendToServer(new PacketCraftRequestLong(
                            exact.toLongSaturated(), shift));
                    ci.cancel();
                    return;
                }
                double resultD = AmountParser.parse(out);
                long result = resultD <= 0.0 || Double.isNaN(resultD) ? 1L : (long) MathExpressionParser.round(resultD, 0);
                AE2Enhanced.network.sendToServer(new PacketCraftRequestLong(result, net.minecraft.client.gui.GuiScreen.isShiftKeyDown()));
                ci.cancel();
            } catch (NumberFormatException e) {
                this.amountToCraft.setText("1");
                ci.cancel();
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
        String text = this.amountToCraft.getText();
        boolean valid;
        try {
            HugeCount exact = QuantityFormatter.parseExact(text);
            if (exact != null) {
                valid = !exact.isZero();
            } else {
                double parsed = AmountParser.parse(text);
                valid = !Double.isNaN(parsed) && parsed > 0.0D;
            }
        } catch (Throwable throwable) {
            valid = false;
        }
        this.next.enabled = valid;
    }

    /**
     * E2b：让加减按钮支持 long 数量,避免超过 int 范围后溢出.
     */
    @Inject(method = "addQty", at = @At("HEAD"), cancellable = true)
    private void ae2enhanced$onAddQty(int i, CallbackInfo ci) {
        try {
            // 打开界面时原生会把数量全选；此时 +1/+10/... 应替换为 1/10/...，
            // 而不是在已选内容上再加一次（1 被当成基数得到 2/11/...）。
            if (i > 0 && ae2enhanced$isAmountFullySelected()) {
                this.amountToCraft.setText(Integer.toString(i));
                ci.cancel();
                return;
            }
            String out = this.amountToCraft.getText();
            HugeCount exact = QuantityFormatter.parseExact(out);
            if (exact != null) {
                BigInteger next = exact.toBigInteger().add(BigInteger.valueOf(i));
                if (next.signum() <= 0) {
                    next = BigInteger.ONE;
                }
                this.amountToCraft.setText(next.toString());
                ci.cancel();
                return;
            }
            double resultD = AmountParser.parse(out);
            long result = resultD <= 0.0 || Double.isNaN(resultD) ? 0L : (long) MathExpressionParser.round(resultD, 0);
            if (result == 1 && i > 1) {
                result = 0;
            }
            result += i;
            if (result < 1) {
                result = 1;
            }
            this.amountToCraft.setText(Long.toString(result));
            ci.cancel();
        } catch (NumberFormatException e) {
            // empty catch block, matching original style
        }
    }

    @org.spongepowered.asm.mixin.Unique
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
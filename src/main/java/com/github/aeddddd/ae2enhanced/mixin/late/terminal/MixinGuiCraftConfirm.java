package com.github.aeddddd.ae2enhanced.mixin.late.terminal;

import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.client.gui.implementations.GuiCraftConfirm;
import appeng.container.implementations.ContainerCraftConfirm;
import appeng.core.localization.GuiText;
import appeng.util.ReadableNumberConverter;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.client.gui.GuiButtonListHelper;
import com.github.aeddddd.ae2enhanced.client.gui.planview.IPlanViewHost;
import com.github.aeddddd.ae2enhanced.client.gui.planview.PlanSearchField;
import com.github.aeddddd.ae2enhanced.client.gui.planview.PlanStatsAccess;
import com.github.aeddddd.ae2enhanced.client.gui.planview.PlanViewHelper;
import com.github.aeddddd.ae2enhanced.client.specialcrafting.SpecialPlanClientCache;
import com.github.aeddddd.ae2enhanced.client.specialcrafting.SpecialPlanTooltip;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanExactInfo;
import com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanInfo;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.network.packet.PacketCraftPlanTotals;
import com.github.aeddddd.ae2enhanced.storage.QuantityFormatter;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.resources.I18n;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Collections;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 合成确认界面(GuiCraftConfirm)显示增强.
 * <ul>
 * <li>混合排序: 缺料组置顶, 组内按指标降序; 排序模式可由玩家点击按钮切换并持久化
 * (缺料优先 / 按数量 / 按待合成 / 特殊计划优先), 见 {@link PlanViewHelper}.</li>
 * <li>搜索框: 标题栏右侧, 按物品显示名过滤列表.</li>
 * <li>特殊计划显示: 悬停 tooltip 追加自增殖/循环链结构信息与样板调用次数;
 * 不在格子中追加轮次或半缩放小字.</li>
 * </ul>
 */
@Mixin(value = GuiCraftConfirm.class, remap = false)
public abstract class MixinGuiCraftConfirm implements IPlanViewHost {

    @Shadow
    private List<IAEItemStack> visual;

    @Shadow
    private IItemList<IAEItemStack> missing;

    @Shadow
    private IItemList<IAEItemStack> storage;

    @Shadow
    private IItemList<IAEItemStack> pending;

    @Shadow
    private int tooltip;

    @Shadow
    private ContainerCraftConfirm ccc;

    @Unique
    private GuiButton ae2enhanced$sortButton;

    @Unique
    private PlanSearchField ae2enhanced$search;

    @Unique
    private final PlanViewHelper.ViewStats ae2enhanced$stats = new PlanViewHelper.ViewStats();

    /** drawFG 循环中当前绘制的格子(由 visual.get 包装跟踪), 供计数行重格式化取真实数量. */
    @Unique
    private IAEItemStack ae2enhanced$cellStack;

    @Unique
    private long ae2enhanced$planStartNanos;
    @Unique
    private boolean ae2enhanced$planTimed;
    @Unique
    private long ae2enhanced$planElapsedNanos = -1L;
    @Unique
    private HugeCount ae2enhanced$storedTotal = HugeCount.ZERO;
    @Unique
    private HugeCount ae2enhanced$pendingTotal = HugeCount.ZERO;
    @Unique
    private HugeCount ae2enhanced$missingTotal = HugeCount.ZERO;
    @Unique
    private int ae2enhanced$planWindowId = -1;
    @Unique
    private int ae2enhanced$panelX = -1;
    @Unique
    private int ae2enhanced$panelY;

    // ==================== 列表重建(排序 + 搜索过滤) ====================

    @Inject(method = "postUpdate", at = @At("HEAD"))
    private void ae2enhanced$capturePlanTime(List<IAEItemStack> list, byte ref, CallbackInfo ci) {
        SpecialPlanClientCache.beginWindow(this, this.ccc.windowId,
                ((PlanStatsAccess) this.ccc).ae2e$targetStackValue());
        if (!this.ae2enhanced$planTimed && this.ae2enhanced$planStartNanos > 0L) {
            this.ae2enhanced$planTimed = true;
            this.ae2enhanced$planElapsedNanos = Math.max(0L, System.nanoTime() - this.ae2enhanced$planStartNanos);
        }
    }

    @Inject(method = "postUpdate", at = @At("TAIL"))
    private void ae2enhanced$onPostUpdate(List<IAEItemStack> list, byte ref, CallbackInfo ci) {
        this.ae2enhanced$storedTotal = PlanViewHelper.totalCount(this.storage);
        this.ae2enhanced$pendingTotal = PlanViewHelper.totalCount(this.pending);
        this.ae2enhanced$missingTotal = PlanViewHelper.totalCount(this.missing);
        ae2enhanced$refreshView();
    }

    @Unique
    private void ae2enhanced$refreshView() {
        PlanViewHelper.refreshConfirm(this.visual, this.storage, this.pending, this.missing,
                this.ae2enhanced$search == null ? "" : this.ae2enhanced$search.text(),
                PlanViewHelper.confirmMode(), this.ae2enhanced$stats);
        // 原生 setScrollBar 已在重建前执行, 用过滤后的尺寸重设范围(5 行视图)
        ((MixinAEBaseGuiAccessor) this).ae2enhanced$getMyScrollBar()
                .setRange(0, (this.visual.size() + 2) / 3 - 5, 1);
    }

    // ==================== 排序按钮 + 搜索框 ====================

    @Inject(method = "func_73866_w_", at = @At("TAIL"))
    private void ae2enhanced$onInitGui(CallbackInfo ci) {
        // 此处异常绝不能逃出 initGui: 中断 GuiCraftConfirm/GuiCraftingStatus 的初始化会让屏幕
        // 以未初始化状态留在屏幕上, 并在下一帧渲染时崩溃.
        try {
            GuiContainer self = (GuiContainer) (Object) this;
            if (self.inventorySlots != null) {
                int windowId = self.inventorySlots.windowId;
                if (this.ae2enhanced$planWindowId != windowId) {
                    this.ae2enhanced$planWindowId = windowId;
                    this.ae2enhanced$planStartNanos = System.nanoTime();
                    this.ae2enhanced$planTimed = false;
                    this.ae2enhanced$planElapsedNanos = -1L;
                }
                SpecialPlanClientCache.beginWindow(this, windowId,
                        ((PlanStatsAccess) this.ccc).ae2e$targetStackValue());
            }
            int guiLeft = self.getGuiLeft();
            int guiTop = self.getGuiTop();
            // 底部按钮行空位(Cancel 与 Start 之间)
            GuiButton sortButton = new GuiButton(3090, guiLeft + 60, guiTop + 181, 100, 20, "");
            // 按钮列表不可访问时置 null, 其余钩子均按 null 跳过
            this.ae2enhanced$sortButton = GuiButtonListHelper.addButton(self, sortButton) ? sortButton : null;
            // 宽度收窄至右缘 208: 与 GuiCraftingStatus 一致, 避开右上角(滚动条列 218/窗口右缘 238)
            if (this.ae2enhanced$search == null) {
                this.ae2enhanced$search = new PlanSearchField(3091, guiLeft + 154, guiTop + 4, 54);
            } else {
                this.ae2enhanced$search.relocate(guiLeft + 154, guiTop + 4, 54);
            }
            ae2enhanced$updateSortButtonText();
        } catch (Throwable t) {
            AE2Enhanced.LOGGER.warn("[AE2E] 计划视图控件初始化失败, 已跳过", t);
        }
    }

    @Inject(method = "func_146284_a", at = @At("HEAD"))
    private void ae2enhanced$onActionPerformed(GuiButton btn, CallbackInfo ci) {
        if (btn == this.ae2enhanced$sortButton) {
            PlanViewHelper.cycleConfirmMode(GuiScreen.isShiftKeyDown());
            ae2enhanced$updateSortButtonText();
            ae2enhanced$refreshView();
        }
    }

    @Unique
    private void ae2enhanced$updateSortButtonText() {
        if (this.ae2enhanced$sortButton != null) {
            this.ae2enhanced$sortButton.displayString = I18n.format(
                    "gui.ae2enhanced.plan_sort.button", PlanViewHelper.confirmMode().label());
        }
    }

    /**
     * 搜索框按键: 本类目标 GUI 自行覆写了 keyTyped(原生 Enter 触发 Start),
     * 必须在自身 HEAD 先消费, 等不到 GuiScreen 钩子转发.
     */
    @Inject(method = "func_73869_a", at = @At("HEAD"), cancellable = true)
    private void ae2enhanced$onKeyTyped(char character, int key, CallbackInfo ci) {
        if (ae2enhanced$planKeyTyped(character, key)) {
            ci.cancel();
        }
    }

    @Inject(method = "func_73863_a", at = @At("TAIL"))
    private void ae2enhanced$onDrawScreen(int mouseX, int mouseY, float partialTicks, CallbackInfo ci) {
        ae2enhanced$updateSortButtonText();
        if (this.ae2enhanced$search != null) {
            this.ae2enhanced$search.draw();
        }
        GuiScreen self = (GuiScreen) (Object) this;
        SpecialPlanExactInfo exact = SpecialPlanClientCache.exactInfo();
        PacketCraftPlanTotals totals = SpecialPlanClientCache.totals();
        GuiContainer gui = (GuiContainer) self;
        if (totals != null && ((ae2enhanced$panelX >= 0
                && ae2enhanced$isHover(ae2enhanced$panelX, ae2enhanced$panelY - 20, 88, 10, mouseX, mouseY))
                || ae2enhanced$isHover(gui.getGuiLeft(), gui.getGuiTop(), 140, 16, mouseX, mouseY))) {
            FontRenderer font = Minecraft.getMinecraft().fontRenderer;
            int width = Math.max(80, Math.max(mouseX, self.width - mouseX) - 24);
            List<String> lines = new ArrayList<>(font.listFormattedStringToWidth(
                    I18n.format("gui.ae2enhanced.plan.stats.bytes", totals.bytes()), width));
            lines.addAll(font.listFormattedStringToWidth(
                    I18n.format("gui.ae2enhanced.plan.stats.request", totals.request()), width));
            self.drawHoveringText(lines, mouseX, mouseY);
            return;
        }
        if (exact != null && ae2enhanced$panelX >= 0
                && ae2enhanced$isHover(ae2enhanced$panelX, ae2enhanced$panelY, 88, 30, mouseX, mouseY)) {
            int row = (mouseY - ae2enhanced$panelY) / 10;
            HugeCount total = row == 0 ? exact.storedTotal : row == 1 ? exact.pendingTotal : exact.missingTotal;
            int width = Math.max(80, Math.max(mouseX, self.width - mouseX) - 24);
            self.drawHoveringText(Minecraft.getMinecraft().fontRenderer.listFormattedStringToWidth(
                    QuantityFormatter.format(total), width), mouseX, mouseY);
            return;
        }
        if (this.ae2enhanced$sortButton != null && ae2enhanced$isHover(this.ae2enhanced$sortButton.x,
                this.ae2enhanced$sortButton.y, this.ae2enhanced$sortButton.width,
                this.ae2enhanced$sortButton.height, mouseX, mouseY)) {
            self.drawHoveringText(Collections.singletonList(
                    I18n.format("gui.ae2enhanced.plan_sort.hint")), mouseX, mouseY);
        } else if (this.ae2enhanced$search != null && this.ae2enhanced$search.shouldShowHint(mouseX, mouseY)) {
            self.drawHoveringText(Collections.singletonList(
                    I18n.format("gui.ae2enhanced.plan_search.hint")), mouseX, mouseY);
        }
    }

    @Unique
    private boolean ae2enhanced$isHover(int x, int y, int w, int h, int mouseX, int mouseY) {
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
    }

    // ==================== IPlanViewHost(搜索框事件, 由钩子 mixin 转发) ====================

    @Override
    public void ae2enhanced$planMouseClicked(int mouseX, int mouseY, int button) {
        if (this.ae2enhanced$search != null) {
            this.ae2enhanced$search.mouseClicked(mouseX, mouseY, button);
        }
    }

    @Override
    public boolean ae2enhanced$planKeyTyped(char typedChar, int keyCode) {
        return this.ae2enhanced$search != null
                && this.ae2enhanced$search.keyTyped(typedChar, keyCode, this::ae2enhanced$refreshView);
    }

    @Override
    public void ae2enhanced$planUpdateScreen() {
        if (this.ae2enhanced$search != null) {
            this.ae2enhanced$search.updateCursor();
        }
    }

    // ==================== 标题截断 + 计数行完整格式化(统一 drawString 包装) ====================

    @Inject(method = "drawFG", at = @At("HEAD"), require = 0)
    private void ae2enhanced$resetCellTracking(int offsetX, int offsetY, int mouseX, int mouseY,
            CallbackInfo ci) {
        this.ae2enhanced$cellStack = null;
    }

    /** 跟踪 drawFG 循环当前格子(visual.get 是循环体内唯一的 List.get 调用). */
    @WrapOperation(
        method = "drawFG",
        at = @At(value = "INVOKE", target = "Ljava/util/List;get(I)Ljava/lang/Object;"),
        require = 0
    )
    private Object ae2enhanced$trackCell(List<IAEItemStack> list, int index, Operation<Object> original) {
        Object result = original.call(list, index);
        if (result instanceof IAEItemStack) {
            this.ae2enhanced$cellStack = (IAEItemStack) result;
        }
        return result;
    }

    @WrapOperation(
        method = "drawFG",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/FontRenderer;func_78276_b(Ljava/lang/String;III)I"
        ),
        require = 0
    )
    private int ae2enhanced$wrapDrawString(FontRenderer fr, String text, int x, int y, int color,
            Operation<Integer> original) {
        return original.call(fr, ae2enhanced$rewriteText(text), x, y, color);
    }

    /** 计数行居中宽度同步用重写后的文本计算(重写幂等). */
    @WrapOperation(
        method = "drawFG",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/FontRenderer;func_78256_a(Ljava/lang/String;)I"
        ),
        require = 0
    )
    private int ae2enhanced$wrapStringWidth(FontRenderer fr, String text, Operation<Integer> original) {
        return original.call(fr, ae2enhanced$rewriteText(text));
    }

    private static final Pattern AE2E_BYTES = Pattern.compile("(\\d[\\d,]*)(\\s*(?:字节|bytes))");

    @Unique
    private static String ae2enhanced$abbreviateBytes(String text) {
        Matcher matcher = AE2E_BYTES.matcher(text);
        StringBuffer out = new StringBuffer();
        while (matcher.find()) {
            try {
                long value = Long.parseLong(matcher.group(1).replace(",", ""));
                matcher.appendReplacement(out, Matcher.quoteReplacement(
                        ReadableNumberConverter.INSTANCE.toWideReadableForm(value) + matcher.group(2)));
            } catch (NumberFormatException ignored) {
                matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group(0)));
            }
        }
        matcher.appendTail(out);
        return out.toString();
    }


    /**
     * 计划窗口左侧（放不下时右侧）统计面板：字节、耗时、目标、库存/合成/缺料、合成项。
     * 不挤占 238px 主窗口，也不再把统计塞进标题导致遮挡。
     */
    @Inject(method = "drawFG", at = @At("TAIL"))
    private void ae2enhanced$drawPlanStats(int offsetX, int offsetY, int mouseX, int mouseY,
            CallbackInfo ci) {
        ae2enhanced$panelX = -1;
        try {
            GuiContainer self = (GuiContainer) (Object) this;
            FontRenderer font = Minecraft.getMinecraft().fontRenderer;
            if (font == null || this.ccc == null) {
                return;
            }
            int panelWidth = 88;
            int panelHeight = 96;
            // drawFG 运行在“已 translate(guiLeft, guiTop)”的矩阵里：绘制坐标必须是窗口局部坐标，
            // offsetX/offsetY 只用于判断屏幕空间够不够。之前把屏幕坐标直接画进去，等于又加了一次 guiLeft。
            int originX = offsetX;
            int localLeft = -panelWidth - 6;
            if (originX + localLeft < 2) {
                localLeft = 238 + 6;
            }
            int screenLeft = originX + localLeft;
            if (screenLeft < 2 || screenLeft + panelWidth > self.width - 2) {
                return;
            }
            int left = localLeft;
            int top = 4;
            // 与 1.12 计划窗口一致的右下投影 + 内凹 bevel（不是贴纸式 1px 黑边）。
            Gui.drawRect(left + panelWidth, top + 2,
                    left + panelWidth + 2, top + panelHeight + 2, 0x66000000);
            Gui.drawRect(left + 2, top + panelHeight,
                    left + panelWidth + 2, top + panelHeight + 2, 0x66000000);
            Gui.drawRect(left, top, left + panelWidth, top + panelHeight, 0xFFC6C6C6);
            Gui.drawRect(left, top, left + panelWidth, top + 1, 0xFF000000);
            Gui.drawRect(left, top + panelHeight - 1,
                    left + panelWidth, top + panelHeight, 0xFF000000);
            Gui.drawRect(left, top, left + 1, top + panelHeight, 0xFF000000);
            Gui.drawRect(left + panelWidth - 1, top,
                    left + panelWidth, top + panelHeight, 0xFF000000);
            Gui.drawRect(left + 1, top + 1,
                    left + panelWidth - 1, top + 2, 0xFFFFFFFF);
            Gui.drawRect(left + 1, top + 1,
                    left + 2, top + panelHeight - 1, 0xFFFFFFFF);
            Gui.drawRect(left + 1, top + panelHeight - 2,
                    left + panelWidth - 1, top + panelHeight - 1, 0xFF555555);
            Gui.drawRect(left + panelWidth - 2, top + 1,
                    left + panelWidth - 1, top + panelHeight - 1, 0xFF555555);
            font.drawString(I18n.format("gui.ae2enhanced.plan.stats.title"),
                    left + 6, top + 5, 0xFF404040, false);
            Gui.drawRect(left + 4, top + 15,
                    left + panelWidth - 4, top + 16, 0xFF8B8B8B);
            int y = top + 19;
            SpecialPlanExactInfo exact = SpecialPlanClientCache.exactInfo();
            PacketCraftPlanTotals totals = SpecialPlanClientCache.totals();
            String bytesText = totals != null ? QuantityFormatter.compact(totals.bytes())
                    : SpecialPlanTooltip.byteWarningKey(((PlanStatsAccess) this.ccc).ae2e$unresolvedUnitsValue()) != null
                    ? I18n.format("gui.ae2enhanced.plan.stats.unavailable")
                    : PlanViewHelper.formatBytes(this.ccc.getUsedBytes());
            font.drawString(ae2enhanced$fitStat(font, "gui.ae2enhanced.plan.stats.bytes", bytesText, panelWidth - 10),
                    left + 5, y, 0xFF404040, false);
            y += 10;
            String time = this.ae2enhanced$planElapsedNanos >= 0L
                    ? ae2enhanced$formatPlanTime() : "-";
            font.drawString(I18n.format("gui.ae2enhanced.plan.stats.time", time),
                    left + 5, y, 0xFF404040, false);
            y += 10;
            ae2enhanced$panelX = screenLeft;
            ae2enhanced$panelY = offsetY + y;
            font.drawString(ae2enhanced$fitStat(font, "gui.ae2enhanced.plan.stats.stored",
                    exact != null ? PlanViewHelper.formatCount(exact.storedTotal)
                            : PlanViewHelper.formatCount(ae2enhanced$storedTotal), panelWidth - 10),
                    left + 5, y, 0xFF404040, false);
            y += 10;
            font.drawString(ae2enhanced$fitStat(font, "gui.ae2enhanced.plan.stats.crafting",
                    exact != null ? PlanViewHelper.formatCount(exact.pendingTotal)
                            : PlanViewHelper.formatCount(ae2enhanced$pendingTotal), panelWidth - 10),
                    left + 5, y, 0xFF404040, false);
            y += 10;
            font.drawString(ae2enhanced$fitStat(font, "gui.ae2enhanced.plan.stats.missing",
                    exact != null ? PlanViewHelper.formatCount(exact.missingTotal)
                            : PlanViewHelper.formatCount(ae2enhanced$missingTotal), panelWidth - 10),
                    left + 5, y, 0xFF404040, false);
            y += 10;
            PlanStatsAccess access = (PlanStatsAccess) this.ccc;
            int unresolved = access.ae2e$unresolvedUnitsValue();
            if (unresolved > 0) {
                font.drawString(I18n.format("gui.ae2enhanced.plan.stats.unresolved", unresolved),
                        left + 5, y, 0xFFAA0000, false);
            } else {
                int patterns = access.ae2e$patternCountValue();
                String patternLine = patterns >= 0
                        ? I18n.format("gui.ae2enhanced.plan.stats.patterns", patterns)
                        : I18n.format("gui.ae2enhanced.plan.stats.types",
                                ae2enhanced$stats.second);
                font.drawString(patternLine, left + 5, y, 0xFF404040, false);
            }
            y += 10;
            String target = access.ae2e$targetNameValue();
            if (target == null || target.isEmpty()) {
                target = PlanViewHelper.firstPendingName(this.pending);
            }
            font.drawString(font.trimStringToWidth(
                    I18n.format("gui.ae2enhanced.plan.stats.target", target), panelWidth - 10),
                    left + 5, y, 0xFF404040, false);
        } catch (Throwable ignored) {
            // 统计面板不能影响计划窗口本身的渲染。
        }
    }

    @Unique
    private static String ae2enhanced$fitStat(FontRenderer font, String key, String value, int width) {
        return ae2enhanced$fitCount(font, I18n.format(key, ""), value, width);
    }

    @Unique
    private static String ae2enhanced$fitCount(FontRenderer font, String prefix, String value, int width) {
        String line = prefix + value;
        if (font.getStringWidth(line) <= width) return line;
        String suffix = "… " + value;
        int remaining = width - font.getStringWidth(suffix);
        return remaining <= 0 ? value : font.trimStringToWidth(prefix, remaining) + suffix;
    }

    @Unique
    private String ae2enhanced$formatPlanTime() {
        long nanos = this.ae2enhanced$planElapsedNanos;
        if (nanos < 1_000_000L) {
            return String.format(java.util.Locale.ROOT, "%.1fµs", nanos / 1_000.0D);
        }
        return String.format(java.util.Locale.ROOT, "%.2fms", nanos / 1_000_000.0D);
    }

    @Unique
    private String ae2enhanced$rewriteText(String text) {
        // 标题行: 字节数缩写 + 截断为搜索框留位
        if (text.startsWith(GuiText.CraftingPlan.getLocal() + " - ")) {
            PacketCraftPlanTotals totals = SpecialPlanClientCache.totals();
            String rewritten = totals != null && totals.bytes().exceedsLong()
                    ? GuiText.CraftingPlan.getLocal() + " - " + QuantityFormatter.compact(totals.bytes()) + " B"
                    : SpecialPlanTooltip.byteWarningKey(((PlanStatsAccess) this.ccc).ae2e$unresolvedUnitsValue()) != null
                    ? GuiText.CraftingPlan.getLocal() + " - "
                            + I18n.format("gui.ae2enhanced.plan.stats.unavailable")
                    : ae2enhanced$abbreviateBytes(text);
            if (totals != null && totals.bytes().exceedsLong()) {
                FontRenderer font = Minecraft.getMinecraft().fontRenderer;
                String time = this.ae2enhanced$planElapsedNanos >= 0L ? " · " + ae2enhanced$formatPlanTime() : "";
                if (font.getStringWidth(rewritten + time) <= 140) return rewritten + time;
                if (font.getStringWidth(rewritten) <= 140) return rewritten;
                return QuantityFormatter.compact(totals.bytes()) + " B";
            }
            if (this.ae2enhanced$planElapsedNanos >= 0L) {
                String suffix = " · " + ae2enhanced$formatPlanTime();
                int suffixWidth = Minecraft.getMinecraft()
                        .fontRenderer.getStringWidth(suffix);
                // 先按“留给耗时”的宽度截断字节数，保证极端情况下耗时不会被裁掉。
                return PlanViewHelper.truncateTitle(rewritten, Math.max(40, 140 - suffixWidth)) + suffix;
            }
            return PlanViewHelper.truncateTitle(rewritten, 140);
        }
        // 计数行(库存/缺料/待合成): 原生 >= 10M 封顶为 m, 扩展为完整 K/M/G/T/P/E 缩写
        String prefix;
        IItemList<IAEItemStack> list;
        SpecialPlanExactInfo.Kind kind;
        if (text.startsWith(prefix = GuiText.FromStorage.getLocal() + ": ")) {
            list = this.storage;
            kind = SpecialPlanExactInfo.Kind.STORED;
        } else if (text.startsWith(prefix = GuiText.Missing.getLocal() + ": ")) {
            list = this.missing;
            kind = SpecialPlanExactInfo.Kind.MISSING;
        } else if (text.startsWith(prefix = GuiText.ToCraft.getLocal() + ": ")) {
            list = this.pending;
            kind = SpecialPlanExactInfo.Kind.PENDING;
        } else {
            return text;
        }
        IAEItemStack cell = this.ae2enhanced$cellStack;
        if (cell == null || list == null) {
            return text;
        }
        HugeCount exactAmount = SpecialPlanClientCache.exactAmount(cell, kind);
        if (exactAmount != null && exactAmount.exceedsLong()) {
            // 原生物料行按 0.5 倍绘制，图标左侧为文字预留 46 像素。
            return ae2enhanced$fitCount(Minecraft.getMinecraft().fontRenderer, prefix,
                    QuantityFormatter.compact(exactAmount), 92);
        }
        IAEItemStack stack = list.findPrecise(cell);
        if (stack == null || stack.getStackSize() < 10_000_000L) {
            return text; // 原生格式未封顶, 保持原样
        }
        return prefix + ReadableNumberConverter.INSTANCE.toWideReadableForm(stack.getStackSize());
    }

    // ==================== Special Plan Tooltip ====================

    /**
     * 特殊计划显示:在合成确认界面的悬停 tooltip 末尾追加
     * 自增殖/循环链结构信息与样板调用次数(显示层始终启用,不受功能开关影响).
     */
    @WrapOperation(
        method = "drawFG",
        at = @At(
            value = "INVOKE",
            target = "Lappeng/client/gui/implementations/GuiCraftConfirm;drawTooltip(IILjava/lang/String;)V"
        ),
        require = 0
    )
    private void ae2enhanced$wrapPlanTooltip(GuiCraftConfirm self, int x, int y, String message,
            Operation<Void> original) {
        original.call(self, x, y, ae2enhanced$appendSpecialPlanLines(message));
    }

    @Unique
    private String ae2enhanced$appendSpecialPlanLines(String message) {
        try {
            IAEItemStack hovered = ae2enhanced$hoveredStack();
            if (hovered == null) {
                return message;
            }
            SpecialPlanInfo info = SpecialPlanClientCache.infoFor(hovered.asItemStackRepresentation());
            SpecialPlanExactInfo exact = SpecialPlanClientCache.exactInfo();
            String byteWarning = SpecialPlanTooltip.byteWarningKey(((PlanStatsAccess) this.ccc).ae2e$unresolvedUnitsValue());
            if (info == null && exact == null && byteWarning == null) {
                return message;
            }
            StringBuilder sb = new StringBuilder(message);
            if (info != null) {
                SpecialPlanInfo.Entry entry = info.entryFor(hovered);
                if (entry != null) {
                    for (String line : SpecialPlanTooltip
                            .tooltipLines(hovered, entry)) {
                        sb.append('\n').append(line);
                    }
                } else {
                    long calls = info.callCountOf(hovered);
                    if (calls > 0 && (exact == null || exact.callCountOf(hovered) == null)) {
                        sb.append('\n').append(SpecialPlanTooltip
                                .normalDescriptionLine(calls));
                    }
                }
            }
            if (exact != null) {
                ae2enhanced$appendExactAmount(sb, "gui.ae2enhanced.plan.exact.stored",
                        exact.amountFor(hovered, SpecialPlanExactInfo.Kind.STORED));
                ae2enhanced$appendExactAmount(sb, "gui.ae2enhanced.plan.exact.crafting",
                        exact.amountFor(hovered, SpecialPlanExactInfo.Kind.PENDING));
                ae2enhanced$appendExactAmount(sb, "gui.ae2enhanced.plan.exact.missing",
                        exact.amountFor(hovered, SpecialPlanExactInfo.Kind.MISSING));
                ae2enhanced$appendExactAmount(sb, "gui.ae2enhanced.plan.exact.calls",
                        exact.callCountOf(hovered));
                if (exact.truncated) {
                    sb.append('\n').append("\u00a7c")
                            .append(I18n.format("gui.ae2enhanced.plan.exact.truncated"));
                }
            }
            if (byteWarning != null) sb.append('\n').append(I18n.format(byteWarning));
            return sb.toString();
        } catch (Throwable t) {
            return message;
        }
    }

    @Unique
    private void ae2enhanced$appendExactAmount(StringBuilder sb, String langKey, HugeCount amount) {
        if (amount != null && amount.exceedsLong()) {
            int width = Math.max(80, ((GuiScreen) (Object) this).width / 2 - 24);
            for (String line : Minecraft.getMinecraft().fontRenderer.listFormattedStringToWidth(
                    I18n.format(langKey, QuantityFormatter.format(amount)), width)) {
                sb.append('\n').append("\u00a77").append(line);
            }
        }
    }

    @Unique
    private IAEItemStack ae2enhanced$hoveredStack() {
        if (this.tooltip < 0 || this.visual == null) {
            return null;
        }
        int viewStart = ((MixinAEBaseGuiAccessor) this).ae2enhanced$getMyScrollBar().getCurrentScroll() * 3;
        int idx = viewStart + this.tooltip;
        if (idx < 0 || idx >= this.visual.size()) {
            return null;
        }
        return this.visual.get(idx);
    }

}

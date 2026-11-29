package com.github.aeddddd.ae2enhanced.mixin.late.terminal;

import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.client.gui.implementations.GuiCraftingCPU;
import appeng.client.gui.implementations.GuiCraftingStatus;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.client.gui.GuiButtonListHelper;
import com.github.aeddddd.ae2enhanced.client.gui.planview.CraftingDurationTracker;
import com.github.aeddddd.ae2enhanced.client.gui.planview.IPlanViewHost;
import com.github.aeddddd.ae2enhanced.client.gui.planview.PlanSearchField;
import com.github.aeddddd.ae2enhanced.client.gui.planview.PlanViewHelper;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.FontRenderer;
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
import java.util.List;

/**
 * Crafting CPU 状态界面显示增强.
 * <ul>
 * <li>混合排序: 进行中组置顶, 组内按指标降序; 排序模式可由玩家点击按钮切换并持久化
 * (进行中优先 / 按持续时间 / 按数量), 见 {@link PlanViewHelper}.</li>
 * <li>搜索框: 标题栏右侧, 按物品显示名过滤列表.</li>
 * <li>统一资源状态、阻塞原因与子项持续时间只显示在悬停 tooltip.
 * 计时跨界面关闭/重开延续(静态共享跟踪器), 换世界/换服时重置.
 * 总已持续时间(替换原生 ETA)由 MixinContainerCraftingCPUElapsed 在服务端同步.</li>
 * </ul>
 */
@Mixin(value = GuiCraftingCPU.class, remap = false)
public abstract class MixinGuiCraftingCPU implements IPlanViewHost {

    @Shadow
    private List<IAEItemStack> visual;

    @Shadow
    private IItemList<IAEItemStack> storage;

    @Shadow
    private IItemList<IAEItemStack> active;

    @Shadow
    private IItemList<IAEItemStack> pending;

    @Shadow
    private int tooltip;

    @Unique
    private GuiButton ae2enhanced$sortButton;

    @Unique
    private PlanSearchField ae2enhanced$search;

    /**
     * 子项持续时间跟踪器: 静态共享, 跨 GUI 会话持久(关闭/重开界面不清零),
     * 切换世界/服务器时由 {@link CraftingDurationTracker#update} 自动重置.
     */
    @Unique
    private static final CraftingDurationTracker ae2enhanced$durations = new CraftingDurationTracker();

    @Unique
    private final PlanViewHelper.ViewStats ae2enhanced$stats = new PlanViewHelper.ViewStats();

    // ==================== 列表重建(排序 + 搜索过滤) ====================

    @Inject(method = "postUpdate", at = @At("TAIL"))
    private void ae2enhanced$onPostUpdate(List<IAEItemStack> list, byte ref, CallbackInfo ci) {
        this.ae2enhanced$durations.update(this.active);
        ae2enhanced$refreshView();
    }

    @Unique
    private void ae2enhanced$refreshView() {
        PlanViewHelper.refreshCpu(this.visual, this.storage, this.active, this.pending,
                this.ae2enhanced$search == null ? "" : this.ae2enhanced$search.text(),
                PlanViewHelper.cpuMode(), this.ae2enhanced$durations,
                this.ae2enhanced$stats);
        // 原生 setScrollBar 已在重建前执行, 用过滤后的尺寸重设范围(6 行视图)
        ((MixinAEBaseGuiAccessor) this).ae2enhanced$getMyScrollBar()
                .setRange(0, (this.visual.size() + 2) / 3 - 6, 1);
    }

    @Unique
    private boolean ae2enhanced$isStatusScreen() {
        return (Object) this instanceof GuiCraftingStatus;
    }

    // ==================== 排序按钮 + 搜索框 ====================

    @Inject(method = "func_73866_w_", at = @At("TAIL"))
    private void ae2enhanced$onInitGui(CallbackInfo ci) {
        // 此处异常绝不能逃出 initGui: GuiCraftingStatus.initGui 在 super 调用之后才创建
        // cpuScrollbar, 一旦中断, 屏幕会以未初始化状态留在屏幕上, 下一帧渲染即 AE2 侧 NPE.
        try {
            com.github.aeddddd.ae2enhanced.client.crafting.CraftingResourceClientCache.open();
            GuiContainer self = (GuiContainer) (Object) this;
            int guiLeft = self.getGuiLeft();
            int guiTop = self.getGuiTop();
            GuiButton sortButton;
            if (ae2enhanced$isStatusScreen()) {
                // GuiCraftingStatus(CPU 选择界面)底行无空位: 排序按钮置于左侧 CPU 面板顶部,
                // 搜索框收窄避开右上角 tab 按钮(标题截断相应收窄)
                sortButton = new GuiButton(3092, guiLeft - 85, guiTop + 4, 76, 13, "");
                ae2enhanced$layoutSearch(guiLeft + 126, guiTop + 4, 82);
            } else {
                sortButton = new GuiButton(3092, guiLeft + 6, guiTop + 159, 100, 20, "");
                ae2enhanced$layoutSearch(guiLeft + 154, guiTop + 4, 78);
            }
            // 按钮列表不可访问时置 null, 其余钩子均按 null 跳过
            this.ae2enhanced$sortButton = GuiButtonListHelper.addButton(self, sortButton) ? sortButton : null;
            ae2enhanced$updateSortButtonText();
        } catch (Throwable t) {
            AE2Enhanced.LOGGER.warn("[AE2E] 计划视图控件初始化失败, 已跳过", t);
        }
    }

    @Unique
    private void ae2enhanced$layoutSearch(int x, int y, int width) {
        if (this.ae2enhanced$search == null) {
            this.ae2enhanced$search = new PlanSearchField(3093, x, y, width);
        } else {
            this.ae2enhanced$search.relocate(x, y, width);
        }
    }

    @Inject(method = "func_146284_a", at = @At("HEAD"))
    private void ae2enhanced$onActionPerformed(GuiButton btn, CallbackInfo ci) {
        if (btn == this.ae2enhanced$sortButton) {
            PlanViewHelper.cycleCpuMode(GuiScreen.isShiftKeyDown());
            ae2enhanced$updateSortButtonText();
            ae2enhanced$refreshView();
        }
    }

    @Unique
    private void ae2enhanced$updateSortButtonText() {
        if (this.ae2enhanced$sortButton != null) {
            this.ae2enhanced$sortButton.displayString = I18n.format(
                    "gui.ae2enhanced.plan_sort.button", PlanViewHelper.cpuMode().label());
        }
    }

    @Inject(method = "func_73863_a", at = @At("TAIL"))
    private void ae2enhanced$onDrawScreen(int mouseX, int mouseY, float partialTicks, CallbackInfo ci) {
        ae2enhanced$updateSortButtonText();
        if (this.ae2enhanced$search != null) {
            this.ae2enhanced$search.draw();
        }
        GuiScreen self = (GuiScreen) (Object) this;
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

    // ==================== 标题截断(为搜索框留位) ====================

    @WrapOperation(
        method = "drawFG",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/FontRenderer;func_78276_b(Ljava/lang/String;III)I",
            ordinal = 0
        ),
        require = 0
    )
    private int ae2enhanced$truncateTitle(FontRenderer fr, String title, int x, int y, int color,
            Operation<Integer> original) {
        // CPU 选择界面右上角有 tab 按钮, 标题截断相应收窄
        return original.call(fr, PlanViewHelper.truncateTitle(title, ae2enhanced$isStatusScreen() ? 110 : 140),
                x, y, color);
    }

    // ==================== 统一资源状态与持续时间 Tooltip ====================

    @WrapOperation(
        method = "drawFG",
        at = @At(
            value = "INVOKE",
            target = "Lappeng/client/gui/implementations/GuiCraftingCPU;drawTooltip(IILjava/lang/String;)V"
        ),
        require = 0
    )
    private void ae2enhanced$wrapStatusTooltip(GuiCraftingCPU self, int x, int y, String message,
            Operation<Void> original) {
        original.call(self, x, y, ae2enhanced$appendElapsedLine(message));
    }

    @Unique
    private String ae2enhanced$appendElapsedLine(String message) {
        IAEItemStack hovered = ae2enhanced$hoveredStack();
        if (hovered == null) return message;
        String result = com.github.aeddddd.ae2enhanced.client.crafting.CraftingResourceTooltip
                .append(message, hovered);
        result = ae2enhanced$appendPlanLines(hovered, result);
        IAEItemStack activeStack = this.active.findPrecise(hovered);
        if (activeStack == null || activeStack.getStackSize() <= 0) return result;
        long elapsed = this.ae2enhanced$durations.elapsedMs(hovered);
        return elapsed <= 0 ? result : result + '\n' + "\u00a77" + I18n.format(
                "gui.ae2enhanced.cpu.item_elapsed", CraftingDurationTracker.format(elapsed));
    }

    @Unique
    private String ae2enhanced$appendPlanLines(IAEItemStack hovered, String message) {
        net.minecraft.item.ItemStack stack = hovered.createItemStack();
        if (stack == null || stack.isEmpty()) return message;
        com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanInfo info =
                com.github.aeddddd.ae2enhanced.client.specialcrafting.SpecialPlanClientCache.infoFor(stack);
        if (info == null) return message;
        com.github.aeddddd.ae2enhanced.specialcrafting.SpecialPlanInfo.Entry entry = info.entryFor(hovered);
        if (entry != null) {
            StringBuilder builder = new StringBuilder(message);
            for (String line : com.github.aeddddd.ae2enhanced.client.specialcrafting.SpecialPlanTooltip
                    .tooltipLines(hovered, entry)) {
                builder.append('\n').append(line);
            }
            return builder.toString();
        }
        long calls = info.callCountOf(hovered);
        return calls <= 0 ? message : message + '\n'
                + com.github.aeddddd.ae2enhanced.client.specialcrafting.SpecialPlanTooltip
                        .normalDescriptionLine(calls);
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

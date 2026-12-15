package com.github.aeddddd.ae2enhanced.client.gui;

import appeng.api.implementations.ICraftingPatternItem;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.client.gui.widget.Ae2TextField;
import com.github.aeddddd.ae2enhanced.container.ContainerAssemblyFormed;
import com.github.aeddddd.ae2enhanced.container.PatternWindowHandler;
import com.github.aeddddd.ae2enhanced.network.packet.PacketAssemblyAction;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.QuantityFormatter;
import com.github.aeddddd.ae2enhanced.tile.TileAssemblyController;
import net.minecraft.client.audio.PositionedSoundRecord;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.SoundEvents;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * 装配枢纽统一界面：左按钮、搜索、9×6 样板窗口、背包、升级卡与状态面板.
 */
public class GuiAssemblyFormed extends GuiContainer {

    private static final ResourceLocation TEXTURE =
            new ResourceLocation(AE2Enhanced.MOD_ID, "textures/gui/assembly_hub.png");
    private static final ResourceLocation WIDGETS =
            new ResourceLocation(AE2Enhanced.MOD_ID, "textures/gui/assembly_hub_widgets.png");

    private static final int TITLE_COLOR = 0xFF413F54;
    private static final int TEXT_COLOR = 0xFF2A2C3E;
    private static final int TEXT_ACTIVE = 0xFF1A4FA0;
    private static final int TEXT_BOOTING = 0xFF7A4300;
    private static final int TEXT_OFFLINE = 0xFF8A2418;

    private static final int BUTTON_X = 4;
    private static final int BUTTON_IMPORT_Y = 36;
    private static final int BUTTON_OPTIMIZE_Y = 56;
    private static final int BUTTON_SIZE = 18;

    private static final int SPRITE_IMPORT_NORMAL = 0;
    private static final int SPRITE_IMPORT_HOVER = 18;
    private static final int SPRITE_IMPORT_DISABLED = 36;
    private static final int SPRITE_OPTIMIZE_NORMAL = 54;
    private static final int SPRITE_OPTIMIZE_HOVER = 72;
    private static final int SPRITE_OPTIMIZE_DISABLED = 90;
    private static final int SPRITE_SCROLL_THUMB = 116;
    private static final int SPRITE_SCROLL_THUMB_HOVER = 123;

    private static final int SCROLL_X = 189;
    private static final int SCROLL_Y = 36;
    private static final int SCROLL_HEIGHT = 108;
    private static final int SCROLL_THUMB_HEIGHT = 15;

    private static final int PATTERN_X = 26;
    private static final int PATTERN_Y = 37;
    private static final int PATTERN_WIDTH = PatternWindowHandler.COLUMNS * 18 - 2;
    private static final int PATTERN_HEIGHT = PatternWindowHandler.ROWS * 18 - 2;

    private static final int PANEL_X = 197;
    private static final int PANEL_Y = 80;
    private static final int PANEL_LINE = 12;
    private static final int PANEL_RIGHT = 247;

    private final TileAssemblyController tile;
    private final ContainerAssemblyFormed container;
    private final Map<ItemStack, ItemStack> outputCache = new IdentityHashMap<>();
    private Ae2TextField search;
    private boolean draggingScroll;
    private int lastBaseRow;
    private String lastQuery = "";

    public GuiAssemblyFormed(InventoryPlayer playerInv, TileAssemblyController tile) {
        super(new ContainerAssemblyFormed(playerInv, tile));
        this.tile = tile;
        this.container = (ContainerAssemblyFormed) this.inventorySlots;
        this.xSize = 256;
        this.ySize = 240;
    }

    private static String compact(long value) {
        if (value >= Long.MAX_VALUE / 2 || value == Integer.MAX_VALUE) {
            return "∞";
        }
        return QuantityFormatter.compact(HugeCount.of(Math.max(0L, value)));
    }

    @Override
    public void initGui() {
        super.initGui();
        this.search = new Ae2TextField(0, this.fontRenderer,
                this.guiLeft + 25, this.guiTop + 18, 162);
        this.search.setMaxStringLength(80);
        this.search.setCanLoseFocus(true);
        this.search.setTextColor(TEXT_COLOR);
        this.search.setPlaceholder(I18n.format("gui.ae2enhanced.formed.search.hint"));
        this.search.hideBackground(14);
        this.outputCache.clear();
        this.lastBaseRow = this.container.getBaseRow();
        this.lastQuery = this.search.getText() == null ? "" : this.search.getText();
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        this.drawDefaultBackground();
        // GuiContainer.drawScreen 已在末尾调用 renderHoveredToolTip；这里重复调用会把
        // 槽位 tooltip 画两遍（第二遍叠在第一遍上，表现为发黑/错位）。
        super.drawScreen(mouseX, mouseY, partialTicks);
        drawWidgetTooltips(mouseX, mouseY);
    }

    @Override
    protected void drawGuiContainerBackgroundLayer(float partialTicks, int mouseX, int mouseY) {
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        this.mc.getTextureManager().bindTexture(TEXTURE);
        this.drawTexturedModalRect(this.guiLeft, this.guiTop, 0, 0, this.xSize, this.ySize);

        this.mc.getTextureManager().bindTexture(WIDGETS);
        drawButton(BUTTON_X, BUTTON_IMPORT_Y, SPRITE_IMPORT_NORMAL, SPRITE_IMPORT_HOVER,
                SPRITE_IMPORT_DISABLED, isImportEnabled(), mouseX, mouseY);
        drawButton(BUTTON_X, BUTTON_OPTIMIZE_Y, SPRITE_OPTIMIZE_NORMAL, SPRITE_OPTIMIZE_HOVER,
                SPRITE_OPTIMIZE_DISABLED, isOptimizeEnabled(), mouseX, mouseY);
        drawScrollbar(mouseX, mouseY);

        if (this.search != null) {
            this.search.drawTextBox();
        }
    }

    private void drawButton(int x, int y, int normal, int hover, int disabled,
                            boolean enabled, int mouseX, int mouseY) {
        int sprite = normal;
        if (!enabled) {
            sprite = disabled;
        } else if (isMouseOverButton(mouseX, mouseY, y)) {
            sprite = hover;
        }
        drawModalRectWithCustomSizedTexture(this.guiLeft + x, this.guiTop + y,
                sprite, 0, BUTTON_SIZE, BUTTON_SIZE, 144.0F, 18.0F);
    }

    private void drawScrollbar(int mouseX, int mouseY) {
        int max = this.container.maxBaseRow();
        if (max <= 0) {
            return;
        }
        int sprite = isMouseOverScrollbar(mouseX, mouseY) || draggingScroll
                ? SPRITE_SCROLL_THUMB_HOVER : SPRITE_SCROLL_THUMB;
        drawModalRectWithCustomSizedTexture(this.guiLeft + SCROLL_X, this.guiTop + scrollThumbY(),
                sprite, 0, 7, SCROLL_THUMB_HEIGHT, 144.0F, 18.0F);
    }

    private int scrollThumbY() {
        int max = this.container.maxBaseRow();
        if (max <= 0) {
            return SCROLL_Y;
        }
        int travel = SCROLL_HEIGHT - SCROLL_THUMB_HEIGHT;
        double fraction = this.container.getBaseRow() / (double) max;
        fraction = Math.max(0.0D, Math.min(1.0D, fraction));
        return SCROLL_Y + (int) Math.round(travel * fraction);
    }

    @Override
    protected void drawGuiContainerForegroundLayer(int mouseX, int mouseY) {
        String title = I18n.format("gui.ae2enhanced.formed.title");
        // 无粗体字形：错位 1px 再画一遍模拟加粗，下方压 1px 分隔线.
        this.fontRenderer.drawString(title, 26, 5, TITLE_COLOR);
        this.fontRenderer.drawString(title, 27, 5, TITLE_COLOR);
        drawRect(25, 15, 187, 16, 0xFF878FA5);

        int y = PANEL_Y + 6;
        drawPanelRow(y, "gui.ae2enhanced.formed.label.parallel",
                compact(tile.getParallelCap()), TEXT_COLOR);
        drawPanelRow(y + PANEL_LINE, "gui.ae2enhanced.formed.label.concurrent",
                compact(tile.getConcurrentRecipeLimit()), TEXT_COLOR);
        drawPanelRow(y + PANEL_LINE * 2, "gui.ae2enhanced.formed.label.patterns",
                compact(tile.getPatternCount()), TEXT_COLOR);
        drawQualityRow(y + PANEL_LINE * 3);
        drawPanelRow(y + PANEL_LINE * 4, "gui.ae2enhanced.formed.label.ticks",
                compact(tile.getCraftingTicks()) + "t", TEXT_COLOR);
        drawPanelRow(y + PANEL_LINE * 5, "gui.ae2enhanced.formed.label.energy",
                compact(tile.getEnergyPerCraft()), TEXT_COLOR);

        String net;
        int netColor;
        if (tile.isNetworkActive()) {
            net = I18n.format("gui.ae2enhanced.formed.network.active");
            netColor = TEXT_ACTIVE;
        } else if (tile.isNetworkPowered()) {
            net = I18n.format("gui.ae2enhanced.formed.network.booting");
            netColor = TEXT_BOOTING;
        } else {
            net = I18n.format("gui.ae2enhanced.formed.network.offline");
            netColor = TEXT_OFFLINE;
        }
        int netY = y + PANEL_LINE * 7;
        drawRect(PANEL_X + 4, netY + 2, PANEL_X + 8, netY + 6, netColor);
        this.fontRenderer.drawString(net, PANEL_X + 10, netY, netColor);

        drawPatternOutputs();
    }

    /** 终端风两列行：标签左对齐，数值右对齐到面板内缘. */
    private void drawPanelRow(int y, String labelKey, String value, int valueColor) {
        this.fontRenderer.drawString(I18n.format(labelKey), PANEL_X + 4, y, TEXT_COLOR);
        int width = this.fontRenderer.getStringWidth(value);
        this.fontRenderer.drawString(value, PANEL_RIGHT - width, y, valueColor);
    }

    /** 编码质量行：状态点 + 标签 + 问题项数/优良. */
    private void drawQualityRow(int y) {
        int issues = tile.getDuplicateOutputPatterns() + tile.getSubstitutePatterns();
        int color = issues == 0 ? 0xFF2E7D32 : 0xFFA85F00;
        drawRect(PANEL_X + 4, y + 2, PANEL_X + 8, y + 6, color);
        this.fontRenderer.drawString(I18n.format("gui.ae2enhanced.formed.label.quality"),
                PANEL_X + 10, y, TEXT_COLOR);
        String value = issues == 0
                ? I18n.format("gui.ae2enhanced.formed.quality.good")
                : String.valueOf(issues);
        int width = this.fontRenderer.getStringWidth(value);
        this.fontRenderer.drawString(value, PANEL_RIGHT - width, y, color);
    }

    /**
     * 样板槽显示编码产物而不是样板本体；解不出产物时保留样板图标.
     */
    private void drawPatternOutputs() {
        GlStateManager.pushMatrix();
        RenderHelper.enableGUIStandardItemLighting();
        this.zLevel = 100.0F;
        this.itemRender.zLevel = 100.0F;
        for (int index = 0; index < PatternWindowHandler.WINDOW_SLOTS; index++) {
            Slot slot = this.container.inventorySlots.get(ContainerAssemblyFormed.PATTERN_START + index);
            if (!slot.isEnabled() || slot.getStack().isEmpty()) {
                continue;
            }
            ItemStack output = patternOutput(slot.getStack());
            if (output.isEmpty()) {
                continue;
            }
            // 先盖住样板本体再画产物：样板在 z=200，禁深度画同层遮罩，产物随后仍能覆盖.
            GlStateManager.disableDepth();
            this.drawGradientRect(slot.xPos, slot.yPos, slot.xPos + 16, slot.yPos + 16,
                    0xFFADB0C4, 0xFFADB0C4);
            GlStateManager.enableDepth();
            this.itemRender.renderItemAndEffectIntoGUI(output, slot.xPos, slot.yPos);
            this.itemRender.renderItemOverlayIntoGUI(this.fontRenderer, output,
                    slot.xPos, slot.yPos, output.getCount() > 1 ? String.valueOf(output.getCount()) : "");
            if (this.getSlotUnderMouse() == slot) {
                GlStateManager.disableDepth();
                this.drawGradientRect(slot.xPos, slot.yPos, slot.xPos + 16, slot.yPos + 16,
                        -2130706433, -2130706433);
                GlStateManager.enableDepth();
            }
        }
        this.itemRender.zLevel = 0.0F;
        this.zLevel = 0.0F;
        RenderHelper.disableStandardItemLighting();
        GlStateManager.popMatrix();
    }

    private ItemStack patternOutput(ItemStack pattern) {
        ItemStack cached = outputCache.get(pattern);
        if (cached != null) {
            return cached;
        }
        ItemStack output = readEncodedOutput(pattern);
        outputCache.put(pattern, output);
        return output;
    }

    /** 编码样板 NBT 的 out 槽位就是主产物，读取它不需要解码配方. */
    private static ItemStack readEncodedOutput(ItemStack pattern) {
        NBTTagCompound tag = pattern.getTagCompound();
        if (tag != null && tag.hasKey("out", 9)) {
            NBTTagList out = tag.getTagList("out", 10);
            if (out.tagCount() > 0) {
                ItemStack stack = new ItemStack(out.getCompoundTagAt(0));
                if (!stack.isEmpty()) {
                    return stack;
                }
            }
        }
        if (!(pattern.getItem() instanceof ICraftingPatternItem) || pattern.getCount() <= 0) {
            return ItemStack.EMPTY;
        }
        try {
            ICraftingPatternDetails details = ((ICraftingPatternItem) pattern.getItem())
                    .getPatternForItem(pattern, null);
            if (details == null) {
                return ItemStack.EMPTY;
            }
            IAEItemStack[] outputs = details.getCondensedOutputs();
            if (outputs == null || outputs.length == 0 || outputs[0] == null) {
                return ItemStack.EMPTY;
            }
            return outputs[0].createItemStack();
        } catch (RuntimeException exception) {
            return ItemStack.EMPTY;
        }
    }

    private boolean isMouseOverButton(int mouseX, int mouseY, int buttonY) {
        return mouseX >= guiLeft + BUTTON_X && mouseX < guiLeft + BUTTON_X + BUTTON_SIZE
                && mouseY >= guiTop + buttonY && mouseY < guiTop + buttonY + BUTTON_SIZE;
    }

    private boolean isMouseOverScrollbar(int mouseX, int mouseY) {
        return mouseX >= guiLeft + SCROLL_X && mouseX < guiLeft + SCROLL_X + 7
                && mouseY >= guiTop + SCROLL_Y && mouseY < guiTop + SCROLL_Y + SCROLL_HEIGHT;
    }

    private boolean isMouseOverPatternWindow(int mouseX, int mouseY) {
        return mouseX >= guiLeft + PATTERN_X && mouseX < guiLeft + PATTERN_X + PATTERN_WIDTH
                && mouseY >= guiTop + PATTERN_Y && mouseY < guiTop + PATTERN_Y + PATTERN_HEIGHT;
    }

    private boolean isImportEnabled() {
        return tile.isNetworkActive();
    }

    private boolean isOptimizeEnabled() {
        return tile.getPatternCount() > tile.getUniquePatternCount();
    }

    private void drawWidgetTooltips(int mouseX, int mouseY) {
        if (isMouseOverButton(mouseX, mouseY, BUTTON_IMPORT_Y)) {
            List<String> lines = new ArrayList<>();
            lines.add(I18n.format("gui.ae2enhanced.formed.button.import"));
            lines.add(I18n.format("gui.ae2enhanced.formed.button.import.tooltip"));
            if (!isImportEnabled()) {
                lines.add(I18n.format("gui.ae2enhanced.formed.button.disabled.offline"));
            }
            this.drawHoveringText(lines, mouseX, mouseY);
            return;
        }
        if (isMouseOverButton(mouseX, mouseY, BUTTON_OPTIMIZE_Y)) {
            List<String> lines = new ArrayList<>();
            lines.add(I18n.format("gui.ae2enhanced.formed.button.optimize"));
            lines.add(I18n.format("gui.ae2enhanced.formed.button.optimize.tooltip"));
            if (!isOptimizeEnabled()) {
                lines.add(I18n.format("gui.ae2enhanced.formed.button.disabled.no_duplicate"));
            }
            this.drawHoveringText(lines, mouseX, mouseY);
            return;
        }
        String[] keys = {
                "gui.ae2enhanced.formed.tooltip.parallel",
                "gui.ae2enhanced.formed.tooltip.concurrent",
                "gui.ae2enhanced.formed.tooltip.patterns",
                "gui.ae2enhanced.formed.tooltip.quality",
                "gui.ae2enhanced.formed.tooltip.ticks",
                "gui.ae2enhanced.formed.tooltip.energy",
                "",
                "gui.ae2enhanced.formed.tooltip.network"
        };
        if (mouseX >= guiLeft + PANEL_X && mouseX < guiLeft + xSize
                && mouseY >= guiTop + PANEL_Y) {
            int line = Math.floorDiv(mouseY - guiTop - PANEL_Y - 6, PANEL_LINE);
            if (line >= 0 && line < keys.length && !keys[line].isEmpty()) {
                if (line == 2) {
                    this.drawHoveringText(Collections.singletonList(I18n.format(keys[line],
                            compact(tile.getPatternCount()),
                            tile.isPatternCapacityInfinite()
                                    ? "∞" : compact(tile.getPatternSlotCount()))), mouseX, mouseY);
                } else if (line == 3) {
                    this.drawHoveringText(Collections.singletonList(I18n.format(keys[line],
                            tile.getDuplicateOutputPatterns(),
                            tile.getSubstitutePatterns())), mouseX, mouseY);
                } else {
                    this.drawHoveringText(Collections.singletonList(I18n.format(keys[line])),
                            mouseX, mouseY);
                }
            }
        }
    }

    @Override
    protected void renderHoveredToolTip(int mouseX, int mouseY) {
        if (!this.mc.player.inventory.getItemStack().isEmpty()) {
            super.renderHoveredToolTip(mouseX, mouseY);
            return;
        }
        Slot slot = this.getSlotUnderMouse();
        if (slot != null && isPatternSlot(slot) && !slot.getStack().isEmpty()) {
            ItemStack pattern = slot.getStack();
            List<String> lines = new ArrayList<>(this.getItemToolTip(pattern));
            ItemStack output = patternOutput(pattern);
            if (!output.isEmpty()) {
                lines.add(I18n.format("gui.ae2enhanced.formed.tooltip.output",
                        output.getDisplayName(), output.getCount()));
            }
            this.drawHoveringText(lines, mouseX, mouseY);
            return;
        }
        super.renderHoveredToolTip(mouseX, mouseY);
    }

    private boolean isPatternSlot(Slot slot) {
        int index = this.container.inventorySlots.indexOf(slot);
        return index >= ContainerAssemblyFormed.PATTERN_START
                && index < ContainerAssemblyFormed.PATTERN_END;
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        if (mouseButton == 0) {
            if (isMouseOverButton(mouseX, mouseY, BUTTON_IMPORT_Y)) {
                if (isImportEnabled()) {
                    sendAction(PacketAssemblyAction.IMPORT, 0, "");
                    clickSound();
                }
                return;
            }
            if (isMouseOverButton(mouseX, mouseY, BUTTON_OPTIMIZE_Y)) {
                if (isOptimizeEnabled()) {
                    sendAction(PacketAssemblyAction.OPTIMIZE, 0, "");
                    clickSound();
                }
                return;
            }
            if (isMouseOverScrollbar(mouseX, mouseY)) {
                draggingScroll = true;
                scrollToMouse(mouseY);
                return;
            }
        }
        if (this.search != null && this.search.mouseClicked(mouseX, mouseY, mouseButton)) {
            return;
        }
        super.mouseClicked(mouseX, mouseY, mouseButton);
    }

    @Override
    protected void mouseClickMove(int mouseX, int mouseY, int clickedMouseButton, long timeSinceLastClick) {
        if (draggingScroll) {
            scrollToMouse(mouseY);
            return;
        }
        super.mouseClickMove(mouseX, mouseY, clickedMouseButton, timeSinceLastClick);
    }

    @Override
    protected void mouseReleased(int mouseX, int mouseY, int state) {
        draggingScroll = false;
        super.mouseReleased(mouseX, mouseY, state);
    }

    private void scrollToMouse(int mouseY) {
        int max = this.container.maxBaseRow();
        if (max <= 0) {
            return;
        }
        int travel = SCROLL_HEIGHT - SCROLL_THUMB_HEIGHT;
        double fraction = (mouseY - guiTop - SCROLL_Y - SCROLL_THUMB_HEIGHT / 2.0D) / travel;
        fraction = Math.max(0.0D, Math.min(1.0D, fraction));
        setBaseRow((int) Math.round(fraction * max));
    }

    private void setBaseRow(int row) {
        int before = this.container.getBaseRow();
        this.container.setBaseRow(row);
        if (this.container.getBaseRow() != before) {
            this.outputCache.clear();
            sendAction(PacketAssemblyAction.SCROLL, this.container.getBaseRow(), "");
        }
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (this.search != null && this.search.isFocused()) {
            if (keyCode == Keyboard.KEY_RETURN) {
                sendSearchIfChanged();
                return;
            }
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.search.setFocused(false);
                return;
            }
            if (this.search.textboxKeyTyped(typedChar, keyCode)) {
                // 输入即筛选；服务端回包同步窗口映射与命中状态。
                sendSearchIfChanged();
                return;
            }
        }
        super.keyTyped(typedChar, keyCode);
    }

    @Override
    public void updateScreen() {
        super.updateScreen();
        if (this.search != null) {
            this.search.updateCursorCounter();
        }
        if (this.container.getBaseRow() != lastBaseRow) {
            lastBaseRow = this.container.getBaseRow();
            this.outputCache.clear();
        }
        // 右键清空搜索框不经过 keyTyped；统一在这里捕获文本变化并重新筛选。
        if (this.search != null
                && !(this.search.getText() == null ? "" : this.search.getText()).equals(lastQuery)) {
            sendSearchIfChanged();
        }
    }

    @Override
    public void handleMouseInput() throws IOException {
        super.handleMouseInput();
        int wheel = Mouse.getEventDWheel();
        if (wheel != 0) {
            int mouseX = Mouse.getEventX() * this.width / this.mc.displayWidth;
            int mouseY = this.height - Mouse.getEventY() * this.height / this.mc.displayHeight - 1;
            if (isMouseOverPatternWindow(mouseX, mouseY) || isMouseOverScrollbar(mouseX, mouseY)) {
                setBaseRow(this.container.getBaseRow() + (wheel > 0 ? -1 : 1));
            }
        }
    }

    private void sendAction(byte action, int value, String query) {
        AE2Enhanced.network.sendToServer(new PacketAssemblyAction(
                tile.getPos(), action, value, query));
    }

    /** 只在文本真正变化时发 SEARCH，避免方向键/Home/End 也触发整库重筛。 */
    private void sendSearchIfChanged() {
        String text = this.search == null || this.search.getText() == null
                ? "" : this.search.getText();
        if (text.equals(this.lastQuery)) {
            return;
        }
        this.lastQuery = text;
        sendAction(PacketAssemblyAction.SEARCH, 0, text);
    }

    private void clickSound() {
        this.mc.getSoundHandler().playSound(
                PositionedSoundRecord.getMasterRecord(
                        SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }
}

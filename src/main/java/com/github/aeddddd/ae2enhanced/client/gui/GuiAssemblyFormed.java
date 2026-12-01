package com.github.aeddddd.ae2enhanced.client.gui;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.container.ContainerAssemblyFormed;
import com.github.aeddddd.ae2enhanced.network.packet.PacketAssemblyAction;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.QuantityFormatter;
import com.github.aeddddd.ae2enhanced.tile.TileAssemblyController;
import net.minecraft.client.audio.PositionedSoundRecord;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.SoundEvents;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import java.io.IOException;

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

    private static final int SCROLL_X = 189;
    private static final int SCROLL_Y = 36;
    private static final int SCROLL_HEIGHT = 108;
    private static final int SCROLL_THUMB_HEIGHT = 15;

    private final TileAssemblyController tile;
    private final ContainerAssemblyFormed container;
    private GuiTextField search;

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
        this.search = new GuiTextField(0, this.fontRenderer,
                this.guiLeft + 30, this.guiTop + 20, 150, 10);
        this.search.setEnableBackgroundDrawing(false);
        this.search.setMaxStringLength(80);
        this.search.setCanLoseFocus(true);
        this.search.setTextColor(0xFF2A2C3E);
    }

    @Override
    protected void drawGuiContainerBackgroundLayer(float partialTicks, int mouseX, int mouseY) {
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        this.mc.getTextureManager().bindTexture(TEXTURE);
        this.drawTexturedModalRect(this.guiLeft, this.guiTop, 0, 0, this.xSize, this.ySize);

        this.mc.getTextureManager().bindTexture(WIDGETS);
        int max = this.container.maxBaseRow();
        if (max > 0) {
            int travel = SCROLL_HEIGHT - SCROLL_THUMB_HEIGHT;
            int y = SCROLL_Y + (int) Math.round(travel
                    * (this.container.getBaseRow() / (double) max));
            this.drawTexturedModalRect(this.guiLeft + SCROLL_X,
                    this.guiTop + y, 116, 0, 7, SCROLL_THUMB_HEIGHT);
        } else {
            this.drawTexturedModalRect(this.guiLeft + SCROLL_X,
                    this.guiTop + SCROLL_Y, 130, 0, 7, SCROLL_THUMB_HEIGHT);
        }

        if (isMouseOverButton(mouseX, mouseY, BUTTON_IMPORT_Y)) {
            this.drawTexturedModalRect(this.guiLeft + BUTTON_X,
                    this.guiTop + BUTTON_IMPORT_Y, 18, 0, BUTTON_SIZE, BUTTON_SIZE);
        }
        if (isMouseOverButton(mouseX, mouseY, BUTTON_OPTIMIZE_Y)) {
            this.drawTexturedModalRect(this.guiLeft + BUTTON_X,
                    this.guiTop + BUTTON_OPTIMIZE_Y, 72, 0, BUTTON_SIZE, BUTTON_SIZE);
        }
        if (this.search != null) {
            this.search.drawTextBox();
        }
    }

    @Override
    protected void drawGuiContainerForegroundLayer(int mouseX, int mouseY) {
        this.fontRenderer.drawString(I18n.format("gui.ae2enhanced.formed.title"),
                26, 5, TITLE_COLOR);

        int x = 201;
        int y = 86;
        int line = 12;
        this.fontRenderer.drawString(I18n.format("gui.ae2enhanced.formed.short.parallel",
                compact(tile.getParallelCap())), x, y, TEXT_COLOR);
        this.fontRenderer.drawString(I18n.format("gui.ae2enhanced.formed.short.concurrent",
                compact(tile.getConcurrentRecipeLimit())), x, y + line, TEXT_COLOR);
        this.fontRenderer.drawString(I18n.format("gui.ae2enhanced.formed.short.patterns",
                compact(tile.getPatternCount()),
                tile.isPatternCapacityInfinite() ? "∞" : compact(tile.getPatternSlotCount())),
                x, y + line * 2, TEXT_COLOR);
        this.fontRenderer.drawString(I18n.format("gui.ae2enhanced.formed.short.unique",
                compact(tile.getUniquePatternCount())), x, y + line * 3, TEXT_COLOR);
        this.fontRenderer.drawString(I18n.format("gui.ae2enhanced.formed.short.ticks",
                tile.getCraftingTicks()), x, y + line * 4, TEXT_COLOR);
        this.fontRenderer.drawString(I18n.format("gui.ae2enhanced.formed.short.energy",
                compact(tile.getEnergyPerCraft())), x, y + line * 5, TEXT_COLOR);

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
        this.fontRenderer.drawString(net, x, y + line * 7, netColor);
    }

    private boolean isMouseOverButton(int mouseX, int mouseY, int buttonY) {
        return mouseX >= guiLeft + BUTTON_X && mouseX < guiLeft + BUTTON_X + BUTTON_SIZE
                && mouseY >= guiTop + buttonY && mouseY < guiTop + buttonY + BUTTON_SIZE;
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        if (mouseButton == 0) {
            if (isMouseOverButton(mouseX, mouseY, BUTTON_IMPORT_Y)) {
                sendAction(PacketAssemblyAction.IMPORT, 0, "");
                clickSound();
                return;
            }
            if (isMouseOverButton(mouseX, mouseY, BUTTON_OPTIMIZE_Y)) {
                sendAction(PacketAssemblyAction.OPTIMIZE, 0, "");
                clickSound();
                return;
            }
        }
        if (this.search != null) {
            this.search.mouseClicked(mouseX, mouseY, mouseButton);
        }
        super.mouseClicked(mouseX, mouseY, mouseButton);
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (this.search != null && this.search.isFocused()) {
            if (keyCode == Keyboard.KEY_RETURN) {
                sendAction(PacketAssemblyAction.SEARCH, 0, this.search.getText());
                return;
            }
            if (keyCode == Keyboard.KEY_ESCAPE) {
                this.search.setFocused(false);
                return;
            }
            if (this.search.textboxKeyTyped(typedChar, keyCode)) {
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
    }

    @Override
    public void handleMouseInput() throws IOException {
        super.handleMouseInput();
        int wheel = Mouse.getEventDWheel();
        if (wheel != 0) {
            int before = this.container.getBaseRow();
            this.container.scrollRows(wheel > 0 ? -1 : 1);
            if (this.container.getBaseRow() != before) {
                sendAction(PacketAssemblyAction.SCROLL, this.container.getBaseRow(), "");
            }
        }
    }

    private void sendAction(byte action, int value, String query) {
        AE2Enhanced.network.sendToServer(new PacketAssemblyAction(
                tile.getPos(), action, value, query));
    }

    private void clickSound() {
        this.mc.getSoundHandler().playSound(
                PositionedSoundRecord.getMasterRecord(
                        SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }
}

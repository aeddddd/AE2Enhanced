package com.github.aeddddd.ae2enhanced.client.gui;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.client.ClientPersonalDimensionRules;
import com.github.aeddddd.ae2enhanced.config.ServerConfig;
import com.github.aeddddd.ae2enhanced.container.ContainerPersonalDimensionConfig;
import com.github.aeddddd.ae2enhanced.dimension.*;
import com.github.aeddddd.ae2enhanced.dimension.DimensionOwner.Scope;
import com.github.aeddddd.ae2enhanced.network.packet.PacketPersonalDimensionFloorAction;
import com.github.aeddddd.ae2enhanced.network.packet.PacketPersonalDimensionLayoutAction;
import com.github.aeddddd.ae2enhanced.network.packet.PacketPersonalDimensionRules;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.MathHelper;

import java.io.IOException;
import java.util.Locale;

/** 与 1.20.1 管理器同几何的规则、预设、布局三页签。 */
public final class GuiPersonalDimensionConfig extends GuiContainer {
    private static final ResourceLocation TEXTURE = new ResourceLocation(AE2Enhanced.MOD_ID,
            "textures/gui/personal_dimension.png");
    private static final int GUI_W = 240;
    private static final int GUI_H = 220;
    /** 纹理实际尺寸（atlas 512x512）。 */
    private static final int TEX_W = 512;
    private static final int TEX_H = 512;
    private static final int TAB_RULES = 0;
    private static final int TAB_PRESET = 1;
    private static final int TAB_LAYOUT = 2;
    private static final int[] COLOR_ROLES = {7, 0, 15};
    private static final String[] ROLE_KEYS = {"road_base", "road_line", "platform_base"};
    private static final String[] RULE_KEYS = {
            "spawn_mobs", "lock_weather", "lock_time", "daylight_cycle", "flight", "no_inertia"};

    private final PersonalDimensionRules rules;
    private final int[] originalColors;
    private String styleId;
    private int[] colors;
    private PersonalDimFloorLayout layout;
    private int tab;
    private int dragParam = -1;
    private int colorEditorRole = -1;
    private int previewCells = FloorPreviewMath.DEFAULT_CELLS;
    private int submitCount;

    public GuiPersonalDimensionConfig(EntityPlayer player, ContainerPersonalDimensionConfig container) {
        super(container);
        this.xSize = GUI_W;
        this.ySize = GUI_H;
        this.rules = ClientPersonalDimensionRules.get().copy();
        FloorDefinition floor = ClientPersonalDimensionRules.floor();
        this.styleId = floor.getFloorStyleId();
        this.colors = floor.getColorScheme();
        this.originalColors = floor.getColorScheme();
        this.layout = ClientPersonalDimensionRules.layout();
    }

    @Override
    public void initGui() {
        super.initGui();
        rebuildButtons();
    }

    /**
     * 按按钮底色的亮度选文字色：浅底用 #413F54，深底用 #F2F2F2。
     * 颜色值来自 personal_dimension.png 的精灵行（与纹理实际色一致）。
     */
    private static int textColorForSprite(int u, int v, int sourceV) {
        int background = 0x9A9FB4;
        if (u == 336) {
            background = sourceV == 40 ? 0x9CD3FF : sourceV == 20 ? 0xADB0C4 : 0x9A9FB4;
        } else if (u == 256 && v == 64) {
            background = sourceV == 124 ? 0xBAE4FF : sourceV == 104 ? 0x9CD3FF
                    : sourceV == 84 ? 0xADB0C4 : 0x9A9FB4;
        } else if (u == 256 && v == 148) {
            background = sourceV == 192 ? 0x696D88 : sourceV == 170 ? 0xADB0C4 : 0x9A9FB4;
        }
        int r = (background >> 16) & 0xFF;
        int g = (background >> 8) & 0xFF;
        int b = background & 0xFF;
        double luminance = (0.299D * r + 0.587D * g + 0.114D * b) / 255.0D;
        return luminance < 0.62D ? 0xF2F2F2 : 0x413F54;
    }

    static int buttonSpriteV(int u, int v, boolean selected, boolean hovered, boolean enabled) {
        if (!enabled) {
            return v;
        }
        if (u == 256 && v == 64) {
            return selected ? hovered ? 124 : 104 : hovered ? 84 : 64;
        }
        if (u == 256 && v == 148) {
            return selected ? 192 : hovered ? 170 : 148;
        }
        return selected ? v + 40 : hovered ? v + 20 : v;
    }

    private void rebuildButtons() {
        buttonList.clear();
        int tabsWidth = 3 * 54 + 2 * 4;
        int tabX = guiLeft + (GUI_W - tabsWidth) / 2;
        for (int index = 0; index < 3; index++) {
            String key = index == 0 ? "rules" : index == 1 ? "preset" : "layout";
            buttonList.add(new PdimButton(100 + index, tabX + index * 58, guiTop + 26, 54, 18,
                    I18n.format("gui.ae2enhanced.personal_dimension.tab." + key), 336, 0, tab == index));
        }
        boolean canManage = ClientPersonalDimensionRules.info().canManage;
        if (tab == TAB_RULES) {
            for (int index = 0; index < RULE_KEYS.length; index++) {
                String label = I18n.format("gui.ae2enhanced.personal_dimension." + RULE_KEYS[index])
                        + ": " + I18n.format(ruleValue(index) ? "gui.ae2enhanced.personal_dimension.on"
                        : "gui.ae2enhanced.personal_dimension.off");
                PdimButton button = new PdimButton(index, guiLeft + 8 + index % 2 * 114,
                        guiTop + 54 + index / 2 * 22, 110, 18, label, 256, 64, ruleValue(index));
                button.enabled = canManage;
                buttonList.add(button);
            }
            DimensionPreference[] modes = DimensionPreference.values();
            DimensionPreference current = ClientPersonalDimensionRules.info().preference;
            for (int index = 0; index < modes.length; index++) {
                PdimButton button = new PdimButton(20 + index, guiLeft + 8 + index * 77, guiTop + 180,
                        72, 18, I18n.format("gui.ae2enhanced.personal_dimension.mode."
                        + modes[index].name().toLowerCase(Locale.ROOT)), 336, 0, current == modes[index]);
                button.enabled = current != modes[index]
                        && (modes[index] != DimensionPreference.TEAM
                        || ClientPersonalDimensionRules.teamInfo().teamAvailable);
                buttonList.add(button);
            }
        } else if (tab == TAB_PRESET) {
            PdimButton style = new PdimButton(14, guiLeft + 8, guiTop + 108, 118, 18,
                    I18n.format("gui.ae2enhanced.personal_dimension.floor.style", styleId), 256, 440, false);
            style.enabled = canManage;
            buttonList.add(style);
            for (int index = 0; index < COLOR_ROLES.length; index++) {
                int role = COLOR_ROLES[index];
                String dye = new ItemStack(Blocks.CONCRETE, 1, colors[role]).getDisplayName();
                PdimButton button = new PdimButton(10 + index, guiLeft + 8, guiTop + 128 + index * 22,
                        118, 18, I18n.format("gui.ae2enhanced.personal_dimension.floor.color." + ROLE_KEYS[index], dye),
                        256, 440, false);
                button.enabled = canManage;
                buttonList.add(button);
            }
            PdimButton apply = new PdimButton(13, guiLeft + 132, guiTop + 174, 100, 20,
                    I18n.format("gui.ae2enhanced.personal_dimension.floor.apply"), 256, 148, false);
            apply.enabled = canManage;
            buttonList.add(apply);
            if (colorEditorRole >= 0) {
                for (int dye = 0; dye < FloorDefinition.COLOR_ROLES; dye++) {
                    buttonList.add(new PdimButton(40 + dye, guiLeft + 132 + dye % 4 * 20,
                            guiTop + 66 + dye / 4 * 20, 18, 18, "", 256, 440, false));
                }
                buttonList.add(new PdimButton(56, guiLeft + 214, guiTop + 46, 18, 18, "X", 256, 440, false));
            }
        } else {
            PdimButton road = new PdimButton(30, guiLeft + 8, guiTop + 54, 110, 18,
                    I18n.format("gui.ae2enhanced.personal_dimension.layout.road") + ": "
                            + I18n.format(layout.roadEnabled ? "gui.ae2enhanced.personal_dimension.on"
                            : "gui.ae2enhanced.personal_dimension.off"), 256, 64, layout.roadEnabled);
            road.enabled = canManage && ClientPersonalDimensionRules.teamInfo().layoutApplies;
            buttonList.add(road);
            PdimButton apply = new PdimButton(31, guiLeft + 8, guiTop + 140, 100, 20,
                    I18n.format("gui.ae2enhanced.personal_dimension.layout.apply"), 256, 148, false);
            apply.enabled = canManage && ClientPersonalDimensionRules.teamInfo().layoutApplies;
            buttonList.add(apply);
        }
    }
    @Override
    protected void actionPerformed(GuiButton button) throws IOException {
        if (button.id >= 100 && button.id <= 102) {
            tab = button.id - 100;
            dragParam = -1;
            rebuildButtons();
            return;
        }
        if (button.id >= 40 && button.id < 56 && colorEditorRole >= 0) {
            colors[colorEditorRole] = button.id - 40;
            colorEditorRole = -1;
            rebuildButtons();
            return;
        }
        if (button.id == 56) {
            colorEditorRole = -1;
            rebuildButtons();
            return;
        }
        if (button.id == 14) {
            java.util.List<String> styles = FloorStyleRegistry.availableStyles();
            int next = (styles.indexOf(styleId) + 1 + styles.size()) % styles.size();
            styleId = styles.get(next);
            rebuildButtons();
            return;
        }
        if (button.id >= 0 && button.id < RULE_KEYS.length) {
            toggleRule(button.id);
        } else if (button.id >= 20 && button.id < 20 + DimensionPreference.values().length) {
            DimensionPreference mode = DimensionPreference.values()[button.id - 20];
            mc.player.sendChatMessage("/ae2e pd mode " + mode.name().toLowerCase(Locale.ROOT));
        } else if (button.id >= 10 && button.id < 13) {
            colorEditorRole = COLOR_ROLES[button.id - 10];
            rebuildButtons();
        } else if (button.id == 13) {
            submitCount++;
            AE2Enhanced.network.sendToServer(new PacketPersonalDimensionFloorAction(definition(), true));
        } else if (button.id == 30) {
            layout.roadEnabled = !layout.roadEnabled;
            rebuildButtons();
        } else if (button.id == 31) {
            layout.clamp(ServerConfig.current().personalDimension.floorY);
            submitCount++;
            AE2Enhanced.network.sendToServer(new PacketPersonalDimensionLayoutAction(layout, true));
        }
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        super.drawScreen(mouseX, mouseY, partialTicks);
        if (colorEditorRole >= 0) {
            for (int dye = 0; dye < FloorDefinition.COLOR_ROLES; dye++) {
                IBlockState state = Blocks.CONCRETE.getStateFromMeta(dye);
                int color = state.getBlock().getMapColor(state, null, null).colorValue;
                int x = guiLeft + 132 + dye % 4 * 20;
                int y = guiTop + 66 + dye / 4 * 20;
                drawRect(x + 1, y + 1, x + 17, y + 17, 0xff000000 | color);
            }
        } else if (tab == TAB_PRESET && mouseX >= guiLeft + 132 && mouseX < guiLeft + 232
                && mouseY >= guiTop + 66 && mouseY < guiTop + 166) {
            drawHoveringText(java.util.Arrays.asList(styleId,
                    I18n.format("gui.ae2enhanced.personal_dimension.floor", styleId,
                            ClientPersonalDimensionRules.floor().getRevision())), mouseX, mouseY);
        }
    }

    @Override
    public void handleMouseInput() throws IOException {
        int scrollDirection = org.lwjgl.input.Mouse.getEventDWheel();
        if (tab == TAB_PRESET && scrollDirection != 0) {
            int mouseX = org.lwjgl.input.Mouse.getEventX() * this.width / this.mc.displayWidth;
            int mouseY = this.height - org.lwjgl.input.Mouse.getEventY() * this.height / this.mc.displayHeight - 1;
            if (mouseX >= guiLeft + 132 && mouseX < guiLeft + 232
                    && mouseY >= guiTop + 66 && mouseY < guiTop + 166) {
                previewCells = FloorPreviewMath.cellsAfterScroll(previewCells, scrollDirection);
                return;
            }
        }
        super.handleMouseInput();
    }

    @Override
    protected void drawGuiContainerBackgroundLayer(float partialTicks, int mouseX, int mouseY) {
        // personal_dimension.png 是 512x512 atlas；drawTexturedModalRect 按 256x256 折算 UV，
        // 大图会被采样成碎片（实机就是"GUI 完全乱"）。必须走显式纹理尺寸的重载。
        mc.getTextureManager().bindTexture(TEXTURE);
        // drawGuiContainerBackgroundLayer 不做 guiLeft/guiTop 平移（1.12.2 由实现自己加）。
        drawModalRectWithCustomSizedTexture(guiLeft, guiTop, 0, 0, GUI_W, GUI_H, TEX_W, TEX_H);
        if (tab == TAB_RULES) {
            drawSlider(128, (int) rules.timeValue, 0, 23999,
                    I18n.format("gui.ae2enhanced.personal_dimension.time_value", rules.timeValue));
            drawSlider(156, Math.round(rules.movementSpeed * 100), 5, 200,
                    I18n.format("gui.ae2enhanced.personal_dimension.speed") + ": "
                            + Math.round(rules.movementSpeed * 100) + "%");
        } else if (tab == TAB_PRESET) {
            drawPresetPreview();
        } else {
            drawSlider(82, layout.roadChunks, PersonalDimFloorLayout.MIN_ROAD_CHUNKS,
                    PersonalDimFloorLayout.MAX_ROAD_CHUNKS,
                    I18n.format("gui.ae2enhanced.personal_dimension.layout.road_chunks",
                            layout.roadChunks, layout.roadChunks));
            drawSlider(110, layout.floorCount, 1,
                    PersonalDimFloorLayout.maxFloorCount(ServerConfig.current().personalDimension.floorY),
                    I18n.format("gui.ae2enhanced.personal_dimension.layout.floors", layout.floorCount));
        }
    }

    @Override
    protected void drawGuiContainerForegroundLayer(int mouseX, int mouseY) {
        String title = I18n.format("gui.ae2enhanced.personal_dimension.manager");
        fontRenderer.drawString(title, (GUI_W - fontRenderer.getStringWidth(title)) / 2, 7, 0x413f54, false);
        if (tab == TAB_PRESET) {
            drawPresetInfo();
        } else if (tab == TAB_LAYOUT) {
            fontRenderer.drawSplitString(I18n.format("gui.ae2enhanced.personal_dimension.layout.note",
                    PersonalDimFloorLayout.LAYER_SPACING), 8, 166, 224, 0x696d88);
        }
    }

    private void drawPresetInfo() {
        PrivateDimensionInfo info = ClientPersonalDimensionRules.info();
        PrivateDimensionTeamInfo teamInfo = ClientPersonalDimensionRules.teamInfo();
        FloorPreset preset = FloorStyleRegistry.resolve(definition(), layout);
        String ownerName = info.scope == Scope.TEAM && !teamInfo.displayName.isEmpty()
                ? teamInfo.displayName : info.displayName;
        fontRenderer.drawString(fontRenderer.trimStringToWidth(
                I18n.format("gui.ae2enhanced.personal_dimension.owner", ownerName), 120), 8, 54, 0x413f54, false);
        if (info.scope == Scope.TEAM) {
            fontRenderer.drawString(I18n.format("gui.ae2enhanced.personal_dimension.team_members",
                    teamInfo.memberCount), 8, 65, 0x696d88, false);
        }
        fontRenderer.drawString(I18n.format("gui.ae2enhanced.personal_dimension.floor_y",
                ServerConfig.current().personalDimension.floorY), 8, 76, 0x696d88, false);
        fontRenderer.drawString(I18n.format("gui.ae2enhanced.personal_dimension.entry_y",
                ServerConfig.current().personalDimension.entryY), 8, 87, 0x696d88, false);
        fontRenderer.drawString(I18n.format("gui.ae2enhanced.personal_dimension.preset_size",
                preset.width, preset.depth), 8, 98, 0x696d88, false);
        fontRenderer.drawString(I18n.format("gui.ae2enhanced.personal_dimension.floor.preview"), 132, 54, 0x413f54, false);
        if (!teamInfo.layoutApplies) {
            fontRenderer.drawSplitString(I18n.format("gui.ae2enhanced.personal_dimension.floor.layout_inapplicable"),
                    132, 168, 100, 0x696d88);
        }
        int pending = ClientPersonalDimensionRules.repaintPending();
        fontRenderer.drawSplitString(I18n.format(pending < 0 ? "gui.ae2enhanced.personal_dimension.floor.idle"
                : "gui.ae2enhanced.personal_dimension.floor.pending", pending), 8, 198, 118, 0x878fa5);
    }

    private void drawSlider(int y, int value, int min, int max, String text) {
        mc.getTextureManager().bindTexture(TEXTURE);
        int left = guiLeft + 8;
        int top = guiTop + y;
        drawModalRectWithCustomSizedTexture(left, top + 12, 256, 386, 224, 8, TEX_W, TEX_H);
        float ratio = max == min ? 0.0F : MathHelper.clamp((value - min) / (float) (max - min), 0.0F, 1.0F);
        int fill = Math.round(ratio * 224);
        if (fill > 0) {
            drawModalRectWithCustomSizedTexture(left, top + 12, 256, 396, fill, 8, TEX_W, TEX_H);
        }
        drawModalRectWithCustomSizedTexture(left + Math.round(ratio * 214), top + 9, 256, 406, 10, 14,
                TEX_W, TEX_H);
        fontRenderer.drawString(text, left + 2, top, 0x413f54, false);
    }

    private void drawPresetPreview() {
        FloorPreset preset = FloorStyleRegistry.resolve(definition(), layout);
        // 预览框是 100x100 的实心槽色面板 + 1px 边框：必须先画框，再把配色格子铺在框内，
        // 否则整块预览会被面板盖成一片纯色（旧实现的"黑/灰预览"）。
        mc.getTextureManager().bindTexture(TEXTURE);
        drawModalRectWithCustomSizedTexture(guiLeft + 132, guiTop + 66, 256, 282, 100, 100, TEX_W, TEX_H);
        int innerX = guiLeft + 133;
        int innerY = guiTop + 67;
        int innerSize = 98;
        int step = FloorPreviewMath.sampleStep(preset.width, preset.depth, previewCells);
        int cellsX = FloorPreviewMath.cellsOnAxis(preset.width, step);
        int cellsZ = FloorPreviewMath.cellsOnAxis(preset.depth, step);
        int cellDivisor = Math.max(cellsX, cellsZ);
        for (int z = 0; z < cellsZ; z++) {
            for (int x = 0; x < cellsX; x++) {
                int sourceX = Math.min(preset.width - 1, x * step);
                int sourceZ = Math.min(preset.depth - 1, z * step);
                int x1 = innerX + x * innerSize / cellDivisor;
                int y1 = innerY + z * innerSize / cellDivisor;
                int x2 = innerX + (x + 1) * innerSize / cellDivisor;
                int y2 = innerY + (z + 1) * innerSize / cellDivisor;
                drawRect(x1, y1, Math.max(x1 + 1, x2), Math.max(y1 + 1, y2),
                        previewColor(preset.getState(sourceX, sourceZ)));
            }
        }
    }

    private FloorDefinition definition() {
        FloorDefinition definition = new FloorDefinition();
        definition.setStyle(styleId, colors);
        return definition;
    }

    private int previewColor(IBlockState state) {
        if (state == null) return 0xff808080;
        if (state.getBlock() instanceof com.github.aeddddd.ae2enhanced.block.BlockYellowStripesBlockB) {
            // 自定义条纹块没有 MapColor 覆写（默认铁质灰），地板上却是黄色条纹：
            // 预览必须显式给黄色，否则道路/标线/平台在预览里不可区分。
            return 0xFFFFC21C;
        }
        if (state.getBlock() == Blocks.CONCRETE) {
            int meta = state.getBlock().getMetaFromState(state);
            for (int role : COLOR_ROLES) {
                if (meta == originalColors[role] && meta != colors[role]) {
                    IBlockState recolored = Blocks.CONCRETE.getStateFromMeta(colors[role]);
                    return 0xff000000 | recolored.getBlock().getMapColor(recolored, null, null).colorValue;
                }
            }
        }
        int color = state.getBlock().getMapColor(state, null, null).colorValue;
        return 0xff000000 | (color == 0 ? 0x808080 : color);
    }

    private void toggleRule(int index) {
        switch (index) {
            case 0: rules.disableMobSpawning = !rules.disableMobSpawning; break;
            case 1: rules.lockWeather = !rules.lockWeather; break;
            case 2: rules.lockTime = !rules.lockTime; break;
            case 3: rules.daylightCycle = !rules.daylightCycle; break;
            case 4: rules.flightEnabled = !rules.flightEnabled; break;
            default: rules.noFlightInertia = !rules.noFlightInertia; break;
        }
        submitRules();
        rebuildButtons();
    }

    private boolean ruleValue(int index) {
        switch (index) {
            case 0: return !rules.disableMobSpawning;
            case 1: return rules.lockWeather;
            case 2: return rules.lockTime;
            case 3: return rules.daylightCycle;
            case 4: return rules.flightEnabled;
            default: return rules.noFlightInertia;
        }
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        super.mouseClicked(mouseX, mouseY, mouseButton);
        if (!ClientPersonalDimensionRules.info().canManage) return;
        if (tab == TAB_RULES && in(mouseX, mouseY, 8, 128, 224, 22)) {
            dragParam = 0;
            updateSlider(mouseX);
        } else if (tab == TAB_RULES && in(mouseX, mouseY, 8, 156, 224, 22)) {
            dragParam = 1;
            updateSlider(mouseX);
        } else if (tab == TAB_LAYOUT && layout.roadEnabled && in(mouseX, mouseY, 8, 82, 224, 22)) {
            dragParam = 2;
            updateSlider(mouseX);
        } else if (tab == TAB_LAYOUT && in(mouseX, mouseY, 8, 110, 224, 22)) {
            dragParam = 3;
            updateSlider(mouseX);
        }
    }

    @Override
    protected void mouseClickMove(int mouseX, int mouseY, int clickedMouseButton, long timeSinceLastClick) {
        super.mouseClickMove(mouseX, mouseY, clickedMouseButton, timeSinceLastClick);
        updateSlider(mouseX);
    }

    private boolean in(int mouseX, int mouseY, int x, int y, int width, int height) {
        return mouseX >= guiLeft + x && mouseX < guiLeft + x + width
                && mouseY >= guiTop + y && mouseY < guiTop + y + height;
    }

    private void updateSlider(int mouseX) {
        if (dragParam < 0) return;
        float ratio = MathHelper.clamp((mouseX - guiLeft - 8) / 214.0F, 0.0F, 1.0F);
        if (dragParam == 0) rules.timeValue = Math.round(ratio * 23999);
        else if (dragParam == 1) rules.movementSpeed = (5 + Math.round(ratio * 195)) / 100.0F;
        else if (dragParam == 2) layout.roadChunks = 1 + Math.round(ratio * 13);
        else layout.floorCount = 1 + Math.round(ratio * (PersonalDimFloorLayout.maxFloorCount(
                ServerConfig.current().personalDimension.floorY) - 1));
    }

    private void submitRules() {
        if (ClientPersonalDimensionRules.info().canManage) {
            AE2Enhanced.network.sendToServer(new PacketPersonalDimensionRules(rules));
        }
    }

    @Override
    public void onGuiClosed() {
        super.onGuiClosed();
        submitRules();
    }

    @Override
    protected void mouseReleased(int mouseX, int mouseY, int state) {
        super.mouseReleased(mouseX, mouseY, state);
        if (dragParam == 0 || dragParam == 1) submitRules();
        dragParam = -1;
    }

    private final class PdimButton extends GuiButton {
        private final int u;
        private final int v;
        private final boolean selected;

        PdimButton(int id, int x, int y, int width, int height, String text, int u, int v, boolean selected) {
            super(id, x, y, width, height, text);
            this.u = u;
            this.v = v;
            this.selected = selected;
        }

        @Override
        public void drawButton(Minecraft mc, int mouseX, int mouseY, float partialTicks) {
            if (!visible) return;
            hovered = mouseX >= x && mouseY >= y && mouseX < x + width && mouseY < y + height;
            // drawDefaultBackground / 渐变绘制会把 GlStateManager 颜色留在深色；不复位会把
            // 浅色按钮纹理整体染成深海军蓝，深色文字在深底上直接不可读。
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            mc.getTextureManager().bindTexture(TEXTURE);
            int sourceV = buttonSpriteV(u, v, selected, hovered, enabled);
            drawModalRectWithCustomSizedTexture(x, y, u, sourceV, width, height, TEX_W, TEX_H);
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            int color = textColorForSprite(u, v, sourceV);
            String text = fontRenderer.trimStringToWidth(displayString, width - 6);
            fontRenderer.drawString(text, x + (width - fontRenderer.getStringWidth(text)) / 2,
                    y + (height - 8) / 2 + 1, color, false);
        }
    }
}

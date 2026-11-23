package com.github.aeddddd.ae2enhanced.client.gui.panel;

import com.github.aeddddd.ae2enhanced.client.gui.terminal.FixedTerminalChrome;
import com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm;
import net.minecraft.client.resources.I18n;
import net.minecraft.inventory.Slot;

import java.util.List;

/** 玩家实际携带的 AE2 网络工具库存；未携带时仅显示说明，不创建影子物品。 */
public final class NetworkToolkitPanel extends SlotHostPanel {
    public static final String MODULE_ID = "network_toolkit";
    private static final int ROWS = 3;

    public NetworkToolkitPanel(ContainerSplicedTerm container) {
        super(container);
        addSlotGroup(MODULE_ID, container.networkToolSlots());
    }

    @Override
    public String id() {
        return MODULE_ID;
    }

    @Override
    public String title() {
        return I18n.format("gui.ae2enhanced.spliced_term.network_toolkit");
    }

    @Override
    public int minWidth() {
        return ExtraPanelMetrics.GRID_WIDTH;
    }

    @Override
    public int defaultWidth() {
        return minWidth();
    }

    @Override
    public int minHeight() {
        return ExtraPanelMetrics.GRID_HEIGHT;
    }

    @Override
    public int contentLeft() {
        return ExtraPanelMetrics.contentLeft(x);
    }

    @Override
    public int contentTop() {
        return ExtraPanelMetrics.contentTop(y);
    }

    @Override
    public int contentWidth() {
        return ExtraPanelMetrics.contentWidth(width);
    }

    @Override
    public int contentHeight() {
        return ExtraPanelMetrics.contentHeight(ROWS);
    }

    @Override
    public int defaultHeight() {
        return minHeight();
    }

    @Override
    public void layoutSlots() {
        if (!prepareLayout()) return;
        List<Slot> slots = container.networkToolSlots();
        for (int index = 0; index < slots.size(); index++) {
            placeSlot(slots.get(index), contentLeft() + index % 3 * 18,
                    contentTop() + index / 3 * 18);
        }
    }

    @Override
    public void renderBackgroundContent(int mouseX, int mouseY, float partialTicks, float zLevel) {
        if (visible) {
            FixedTerminalChrome.drawExtraPanel3x3(x, y, zLevel);
        }
    }

    @Override
    public void renderForegroundContent(int mouseX, int mouseY, float partialTicks, float zLevel) {
        if (visible && container.networkToolSlots().isEmpty() && contains(mouseX, mouseY)) {
            net.minecraft.client.Minecraft.getMinecraft().currentScreen.drawHoveringText(
                    I18n.format("gui.ae2enhanced.spliced_term.network_toolkit.required"), mouseX, mouseY);
        }
    }
}

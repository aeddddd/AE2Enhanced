package com.github.aeddddd.ae2enhanced.terminal.client;

import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.terminal.ResourceTerminalActions;
import net.minecraft.client.resources.I18n;
import net.minecraft.inventory.ClickType;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 无 TII fallback 的资源终端处理器骨架.
 *
 * <p>统一"容器工作 → 数据包存入 → 空手提取"的点击流程与资源 tooltip 结构；
 * 资源差异（物品、颜色、提取量、容器判定）由子类提供.</p>
 */
@SideOnly(Side.CLIENT)
public abstract class AbstractResourceTerminalHandler implements IResourceTerminalHandler {

    private static final int QUICK_MOVE_MULTIPLIER = 64;

    /** 终端中代表本资源的数据包物品 */
    protected abstract Item resourceDrop();

    /** 资源 tooltip 标题颜色 */
    protected abstract TextFormatting titleColor();

    /** 资源 tooltip 标题本地化键 */
    protected abstract String titleKey();

    /** 数量单位后缀，如 "FE" / "Mana" / "Starlight" */
    protected abstract String unitLabel();

    /** 手持数据包物品中的资源数量 */
    protected abstract long packetAmount(ItemStack stack);

    /** 单次点击提取量，默认 1,000,000；快捷移动 ×64 */
    protected long extractAmount() {
        return 1_000_000L;
    }

    /** 资源在当前环境是否可交互 */
    protected boolean isAvailable() {
        return true;
    }

    /** 容器工作时写入额外 NBT 的目标键；null 表示不写 */
    protected String containerTargetKey() {
        return null;
    }

    @Override
    public boolean isResourceStack(IAEItemStack aeStack) {
        return aeStack != null && aeStack.getItem() == resourceDrop();
    }

    @Override
    public boolean isPacketItem(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() == resourceDrop();
    }

    @Override
    public boolean handleClick(ResourceClickContext ctx) {
        if (!isAvailable()) {
            return false;
        }
        ItemStack held = ctx.player.inventory.getItemStack();

        // 手持资源容器：填充或排空网络资源
        if (isContainer(held)) {
            // 目标槽位是否为本资源决定是填充还是排空
            boolean targetResource = ctx.slot.getAEStack() != null && isResourceStack(ctx.slot.getAEStack());
            NBTTagCompound extra = new NBTTagCompound();
            String targetKey = containerTargetKey();
            if (targetKey != null) {
                extra.setBoolean(targetKey, targetResource);
            }
            ResourceTerminalActions.send(getName(), ResourceTerminalActions.ACTION_WORK, 0, extra);
            return true;
        }

        // 手持本资源数据包物品：存入网络
        if (isPacketItem(held)) {
            ResourceTerminalActions.send(getName(), ResourceTerminalActions.ACTION_DEPOSIT, packetAmount(held), null);
            return true;
        }

        // 空手点击本资源槽位：从网络提取数据包物品
        if (held.isEmpty() && ctx.mouseButton != 2 && ctx.slot.getAEStack() != null && isResourceStack(ctx.slot.getAEStack())) {
            long amount = ctx.clickType == ClickType.QUICK_MOVE
                    ? extractAmount() * QUICK_MOVE_MULTIPLIER
                    : extractAmount();
            ResourceTerminalActions.send(getName(), ResourceTerminalActions.ACTION_EXTRACT, amount, null);
            return true;
        }

        return false;
    }

    @Override
    public List<String> getTooltip(IAEItemStack aeStack) {
        List<String> tooltip = new ArrayList<>();
        tooltip.add(titleColor() + I18n.format(titleKey()) + TextFormatting.RESET);
        tooltip.add(formatAmount(aeStack.getStackSize()));
        if (aeStack.isCraftable()) {
            tooltip.add(TextFormatting.GRAY + I18n.format("gui.tooltips.appliedenergistics2.ItemsCraftable"));
        }
        return tooltip;
    }

    protected final String formatAmount(long amount) {
        return TextFormatting.DARK_GRAY + I18n.format("tooltip.ae2enhanced.stored")
                + " : " + NumberFormat.getNumberInstance(Locale.US).format(amount) + " " + unitLabel();
    }
}

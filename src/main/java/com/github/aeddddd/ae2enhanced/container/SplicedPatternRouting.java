package com.github.aeddddd.ae2enhanced.container;

import appeng.api.config.Upgrades;
import appeng.api.networking.IGridNode;
import appeng.helpers.DualityInterface;
import appeng.helpers.IInterfaceHost;
import appeng.items.misc.ItemEncodedPattern;
import appeng.parts.misc.PartInterface;
import appeng.tile.misc.TileInterface;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraftforge.items.IItemHandler;

import java.util.ArrayList;
import java.util.List;

/**
 * 样板路由：JEI 转移模式收敛与玩家样板 shift-click 到接口.
 *
 * <p>转移模式必须按当前可见工作区收敛（固定五区同一时刻只显示一个工作区）；
 * 接口路由只在接口面板可见时生效，并沿用“先填完全空的接口，再填任意有空槽的接口”的顺序.</p>
 */
final class SplicedPatternRouting {

    private final ContainerSplicedTerm container;

    SplicedPatternRouting(ContainerSplicedTerm container) {
        this.container = container;
    }

    /**
     * 固定五区同一时刻只有一个工作区：JEI 的 mode 0（两边）必须按当前可见模块收敛，
     * 否则默认转移会因为另一个隐藏面板而整包被拒。
     *
     * @return 实际交给 {@code ContainerOmniTerm#loadPattern} 的 mode；-1 表示拒绝
     */
    static int adjustTransferMode(int mask, int mode, boolean isCrafting) {
        if (mode < 0 || mode > 2) {
            return -1;
        }
        boolean crafting = SplicedTermModules.isVisible(mask, SplicedTermModules.CRAFTING);
        boolean pattern = SplicedTermModules.isVisible(mask, SplicedTermModules.PATTERN);
        boolean storage = SplicedTermModules.isVisible(mask, SplicedTermModules.STORAGE);
        if (isCrafting) {
            if (mode == 0) {
                if (crafting && pattern) return 0;
                if (crafting) return 2;
                if (pattern) return 1;
                return -1;
            }
            if (mode == 1) {
                return pattern ? 1 : -1;
            }
            return crafting ? 2 : -1;
        }
        if (mode == 2) {
            return storage ? 2 : -1;
        }
        return pattern ? 1 : -1;
    }

    /**
     * 玩家背包里的编码样板 shift-click 到接口：沿真实接口网格找第一个可接收该样板的空槽。
     *
     * <p>返回未插入的剩余栈；没有可见接口/没有空槽时原样返回，交给调用方继续走原有网络/模块路径。</p>
     */
    ItemStack transferToInterface(EntityPlayer player, ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof ItemEncodedPattern)) {
            return stack;
        }
        if (!SplicedTermModules.isVisible(container.getPanelMask(), SplicedTermModules.INTERFACE_TERMINAL)) {
            return stack;
        }
        IGridNode node = container.getNetworkNode();
        if (node == null || node.getGrid() == null) {
            return stack;
        }
        List<IInterfaceHost> hosts = new ArrayList<IInterfaceHost>();
        for (IGridNode machineNode : node.getGrid().getMachines(TileInterface.class)) {
            if (machineNode.isActive() && machineNode.getMachine() instanceof IInterfaceHost) {
                hosts.add((IInterfaceHost) machineNode.getMachine());
            }
        }
        for (IGridNode machineNode : node.getGrid().getMachines(PartInterface.class)) {
            if (machineNode.isActive() && machineNode.getMachine() instanceof IInterfaceHost) {
                hosts.add((IInterfaceHost) machineNode.getMachine());
            }
        }
        // 先填完全空的接口（用户直觉），再退回任意有空槽的接口。
        for (int pass = 0; pass < 2; pass++) {
            for (IInterfaceHost host : hosts) {
                if (pass == 0 && !isEmptyPatternHost(host)) {
                    continue;
                }
                ItemStack remaining = insertPattern(host, stack);
                if (remaining.getCount() < stack.getCount()) {
                    return remaining;
                }
            }
        }
        return stack;
    }

    private static boolean isEmptyPatternHost(IInterfaceHost host) {
        DualityInterface dual = host.getInterfaceDuality();
        IItemHandler patterns = dual.getPatterns();
        int activeSlots = Math.min(patterns.getSlots(),
                9 * (1 + dual.getInstalledUpgrades(Upgrades.PATTERN_EXPANSION)));
        for (int slot = 0; slot < activeSlots; slot++) {
            if (!patterns.getStackInSlot(slot).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static ItemStack insertPattern(IInterfaceHost host, ItemStack stack) {
        DualityInterface dual = host.getInterfaceDuality();
        IItemHandler patterns = dual.getPatterns();
        int activeSlots = Math.min(patterns.getSlots(),
                9 * (1 + dual.getInstalledUpgrades(Upgrades.PATTERN_EXPANSION)));
        for (int slot = 0; slot < activeSlots; slot++) {
            if (!patterns.getStackInSlot(slot).isEmpty() || !patterns.isItemValid(slot, stack)) {
                continue;
            }
            ItemStack remaining = patterns.insertItem(slot, stack, false);
            if (remaining.getCount() != stack.getCount()) {
                dual.saveChanges();
                return remaining;
            }
        }
        return stack;
    }
}

package com.github.aeddddd.ae2enhanced.network.packet;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.ICraftingGrid;
import appeng.api.networking.crafting.ICraftingJob;
import appeng.api.networking.security.IActionHost;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.crafting.ExactCraftingGrid;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeProjection;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import net.minecraft.util.text.TextComponentTranslation;
import appeng.container.ContainerOpenContext;
import appeng.container.implementations.ContainerCraftAmount;
import appeng.container.implementations.ContainerCraftConfirm;
import appeng.container.interfaces.IInventorySlotAware;
import appeng.core.AELog;
import appeng.core.sync.GuiBridge;
import appeng.util.Platform;
import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

import java.util.concurrent.Future;

/**
 * 支持 long 数量下单的合成请求包.
 * AE2-UEL 原生的 PacketCraftRequest 构造函数接收 int,导致超过 int 范围的下单量被截断.
 * 此包复制了原生包的完整服务端处理逻辑,但使用 long 传输数量.
 */
public class PacketCraftRequestLong implements IMessage {

    private long amount;
    private boolean heldShift;

    public PacketCraftRequestLong() {
    }

    public PacketCraftRequestLong(long craftAmt, boolean shift) {
        this.amount = craftAmt;
        this.heldShift = shift;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        this.heldShift = buf.readBoolean();
        this.amount = buf.readLong();
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeBoolean(this.heldShift);
        buf.writeLong(this.amount);
    }

    public static class Handler implements IMessageHandler<PacketCraftRequestLong, IMessage> {

        @Override
        public IMessage onMessage(PacketCraftRequestLong message, MessageContext ctx) {
            if (message.amount > 0) schedule(ctx, HugeCount.of(message.amount), message.heldShift, -1);
            return null;
        }

        static void schedule(MessageContext ctx, HugeCount amount, boolean shift, int windowId) {
            EntityPlayerMP player = ctx.getServerHandler().player;
            player.getServerWorld().addScheduledTask(() -> {
                ContainerCraftAmount cca;
                Object target;
                if (player.openContainer instanceof ContainerCraftAmount
                        && (windowId == -1 || player.openContainer.windowId == windowId)
                        && (target = (cca = (ContainerCraftAmount) player.openContainer).getTarget()) instanceof IActionHost) {
                    IActionHost ah = (IActionHost) target;
                    IGridNode gn = ah.getActionableNode();
                    if (gn == null) return;
                    IGrid g = gn.getGrid();
                    if (g == null || cca.getItemToCraft() == null) return;

                    IAEItemStack request = HugeProjection.apply(cca.getItemToCraft().copy(), amount,
                            HugeProjection.Mode.SINGLE_OPERATION);
                    Future<ICraftingJob> futureJob = null;
                    try {
                        ICraftingGrid cg = g.getCache(ICraftingGrid.class);
                        if (amount.exceedsLong()) {
                            if (request instanceof HugeStackView && cg instanceof ExactCraftingGrid) {
                                ((HugeStackView) request).ae2e$setHugeCount(amount);
                                futureJob = ((ExactCraftingGrid) cg).ae2e$beginExact(cca.getWorld(), cca.getGrid(),
                                        cca.getActionSrc(), request);
                            }
                            if (futureJob == null) {
                                player.sendStatusMessage(new TextComponentTranslation(
                                        "gui.ae2enhanced.craft_amount.exceeds_long"), false);
                                return;
                            }
                        } else {
                            futureJob = cg.beginCraftingJob(cca.getWorld(), cca.getGrid(), cca.getActionSrc(), request, null);
                        }
                        ContainerOpenContext context = cca.getOpenContext();
                        if (context != null) {
                            TileEntity te = context.getTile();
                            if (te != null) {
                                Platform.openGUI(player, te, cca.getOpenContext().getSide(), GuiBridge.GUI_CRAFTING_CONFIRM);
                            } else if (ah instanceof IInventorySlotAware) {
                                IInventorySlotAware i = (IInventorySlotAware) ah;
                                Platform.openGUI(player, i.getInventorySlot(), GuiBridge.GUI_CRAFTING_CONFIRM, i.isBaubleSlot());
                            }
                            if (player.openContainer instanceof ContainerCraftConfirm) {
                                ContainerCraftConfirm ccc = (ContainerCraftConfirm) player.openContainer;
                                ccc.setAutoStart(shift && !amount.exceedsLong());
                                ccc.setJob(futureJob);
                                cca.detectAndSendChanges();
                            }
                        }
                    } catch (Throwable e) {
                        if (futureJob != null) {
                            futureJob.cancel(true);
                        }
                        AELog.debug(e);
                    }
                }
            });
        }
    }
}

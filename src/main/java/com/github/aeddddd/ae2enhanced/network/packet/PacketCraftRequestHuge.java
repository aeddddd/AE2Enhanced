package com.github.aeddddd.ae2enhanced.network.packet;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.ICraftingGrid;
import appeng.api.networking.crafting.ICraftingJob;
import appeng.api.networking.security.IActionHost;
import appeng.api.storage.data.IAEItemStack;
import appeng.container.ContainerOpenContext;
import appeng.container.implementations.ContainerCraftAmount;
import appeng.container.implementations.ContainerCraftConfirm;
import appeng.container.interfaces.IInventorySlotAware;
import appeng.core.AELog;
import appeng.core.sync.GuiBridge;
import appeng.util.Platform;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStackView;
import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

import java.util.concurrent.Future;

/** C2S：用 HugeCount 下单，支持超过 long 的请求量。 */
public final class PacketCraftRequestHuge implements IMessage {

    private static final int MAX_COUNT_BYTES = 256;

    private byte[] amount;
    private boolean heldShift;

    public PacketCraftRequestHuge() {
    }

    public PacketCraftRequestHuge(HugeCount amount, boolean shift) {
        this.amount = amount.toByteArray();
        this.heldShift = shift;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        int length = buf.readUnsignedShort();
        if (length == 0 || length > MAX_COUNT_BYTES || length > buf.readableBytes()) {
            throw new IllegalArgumentException("非法 HugeCount 长度 " + length);
        }
        this.amount = new byte[length];
        buf.readBytes(this.amount);
        this.heldShift = buf.readBoolean();
    }

    @Override
    public void toBytes(ByteBuf buf) {
        byte[] bytes = this.amount == null ? new byte[0] : this.amount;
        if (bytes.length == 0 || bytes.length > MAX_COUNT_BYTES) {
            throw new IllegalArgumentException("非法 HugeCount 长度 " + bytes.length);
        }
        buf.writeShort(bytes.length);
        buf.writeBytes(bytes);
        buf.writeBoolean(this.heldShift);
    }

    public static final class Handler implements IMessageHandler<PacketCraftRequestHuge, IMessage> {
        @Override
        public IMessage onMessage(PacketCraftRequestHuge message, MessageContext ctx) {
            EntityPlayerMP player = ctx.getServerHandler().player;
            player.getServerWorld().addScheduledTask(() -> apply(player, message));
            return null;
        }

        private static void apply(EntityPlayerMP player, PacketCraftRequestHuge message) {
            ContainerCraftAmount cca;
            Object target;
            if (!(player.openContainer instanceof ContainerCraftAmount)
                    || !((target = (cca = (ContainerCraftAmount) player.openContainer).getTarget())
                            instanceof IActionHost)) {
                return;
            }
            IActionHost ah = (IActionHost) target;
            IGridNode gn = ah.getActionableNode();
            if (gn == null) {
                return;
            }
            IGrid grid = gn.getGrid();
            IAEItemStack request = cca.getItemToCraft();
            if (grid == null || request == null) {
                return;
            }
            HugeCount amount;
            try {
                amount = HugeCount.fromByteArray(message.amount);
            } catch (RuntimeException exception) {
                return;
            }
            request.setStackSize(amount.toLongSaturated());
            if (request instanceof HugeStackView) {
                ((HugeStackView) request).ae2e$setHugeCount(amount);
            }
            Future<ICraftingJob> futureJob = null;
            try {
                ICraftingGrid cg = grid.getCache(ICraftingGrid.class);
                futureJob = cg.beginCraftingJob(cca.getWorld(), cca.getGrid(), cca.getActionSrc(),
                        request, null);
                ContainerOpenContext context = cca.getOpenContext();
                if (context != null) {
                    TileEntity te = context.getTile();
                    if (te != null) {
                        Platform.openGUI(player, te, cca.getOpenContext().getSide(),
                                GuiBridge.GUI_CRAFTING_CONFIRM);
                    } else if (ah instanceof IInventorySlotAware) {
                        IInventorySlotAware slot = (IInventorySlotAware) ah;
                        Platform.openGUI(player, slot.getInventorySlot(),
                                GuiBridge.GUI_CRAFTING_CONFIRM, slot.isBaubleSlot());
                    }
                    if (player.openContainer instanceof ContainerCraftConfirm) {
                        ContainerCraftConfirm confirm = (ContainerCraftConfirm) player.openContainer;
                        confirm.setAutoStart(message.heldShift);
                        confirm.setJob(futureJob);
                        cca.detectAndSendChanges();
                    }
                }
            } catch (Throwable throwable) {
                if (futureJob != null) {
                    futureJob.cancel(true);
                }
                AELog.debug(throwable);
            }
        }
    }
}

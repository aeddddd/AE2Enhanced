package com.github.aeddddd.ae2enhanced.network.packet;

import appeng.api.storage.IMEMonitor;
import appeng.api.storage.data.IAEItemStack;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStockSource;
import com.github.aeddddd.ae2enhanced.storage.HugeTerminalAccess;
import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

import java.util.ArrayList;
import java.util.List;

/** C→S：请求当前终端会话中可能超过 long 的精确数量。 */
public final class PacketTerminalHugeRequest implements IMessage {

    private int windowId;
    private int requestId;

    public PacketTerminalHugeRequest() {
    }

    public PacketTerminalHugeRequest(int windowId, int requestId) {
        this.windowId = windowId;
        this.requestId = requestId;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        this.windowId = buf.readInt();
        this.requestId = buf.readInt();
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeInt(this.windowId);
        buf.writeInt(this.requestId);
    }

    public static final class Handler implements IMessageHandler<PacketTerminalHugeRequest, IMessage> {
        private static void respond(EntityPlayerMP player, PacketTerminalHugeRequest message) {
            Container container = player.openContainer;
            if (container == null || container.windowId != message.windowId
                    || !(container instanceof HugeTerminalAccess)) {
                return;
            }
            HugeTerminalAccess access = (HugeTerminalAccess) container;
            IMEMonitor<IAEItemStack> monitor = access.ae2e$terminalMonitor();
            if (monitor == null) {
                return;
            }
            List<IAEItemStack> candidates = new ArrayList<>();
            for (IAEItemStack stack : monitor.getStorageList()) {
                if (stack != null && stack.getStackSize() >= HugeCount.AE2_VIEW_CAP) {
                    candidates.add(stack.copy());
                    if (candidates.size() >= PacketTerminalHugeResult.MAX_ENTRIES) {
                        break;
                    }
                }
            }
            if (candidates.isEmpty()) {
                return;
            }
            HugeStockSource source = access.ae2e$hugeStockSource();
            if (source == null) {
                return;
            }
            List<PacketTerminalHugeResult.Entry> entries = new ArrayList<>();
            for (IAEItemStack template : candidates) {
                HugeCount exact = source.stock(template);
                if (!exact.exceedsLong() && exact.toLongSaturated() <= template.getStackSize()) {
                    continue;
                }
                entries.add(new PacketTerminalHugeResult.Entry(template, exact));
            }
            if (!entries.isEmpty()) {
                AE2Enhanced.network.sendTo(new PacketTerminalHugeResult(message.windowId,
                        message.requestId, entries), player);
            }
        }

        @Override
        public IMessage onMessage(PacketTerminalHugeRequest message, MessageContext ctx) {
            EntityPlayerMP player = ctx.getServerHandler().player;
            player.getServer().addScheduledTask(() -> respond(player, message));
            return null;
        }
    }
}

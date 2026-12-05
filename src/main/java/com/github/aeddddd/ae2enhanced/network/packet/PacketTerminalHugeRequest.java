package com.github.aeddddd.ae2enhanced.network.packet;

import appeng.api.AEApi;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.channels.IItemStorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.storage.HugeCount;
import com.github.aeddddd.ae2enhanced.storage.HugeStack;
import com.github.aeddddd.ae2enhanced.storage.HugeStock;
import com.github.aeddddd.ae2enhanced.storage.HugeStockSource;
import com.github.aeddddd.ae2enhanced.storage.HugeStockView;
import com.github.aeddddd.ae2enhanced.storage.HugeTerminalAccess;
import com.github.aeddddd.ae2enhanced.storage.ResourceKey;
import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
        private static final Map<UUID, Long> LAST_REQUEST = new HashMap<>();

        private static void respond(EntityPlayerMP player, PacketTerminalHugeRequest message) {
            Container container = player.openContainer;
            if (container == null || container.windowId != message.windowId
                    || !(container instanceof HugeTerminalAccess)) {
                return;
            }
            long now = player.world.getTotalWorldTime();
            Long last = LAST_REQUEST.get(player.getUniqueID());
            if (last != null && now - last < 20L) {
                return;
            }
            LAST_REQUEST.put(player.getUniqueID(), now);
            HugeTerminalAccess access = (HugeTerminalAccess) container;
            IMEMonitor<IAEItemStack> monitor = access.ae2e$terminalMonitor();
            HugeStockSource source = access.ae2e$hugeStockSource();
            if (monitor == null || !(source instanceof HugeStockView)) {
                return;
            }
            HugeStock snapshot = ((HugeStockView) source).snapshot();
            IItemStorageChannel channel = AEApi.instance().storage().getStorageChannel(IItemStorageChannel.class);
            IItemList<IAEItemStack> aggregateList = monitor.getStorageList();
            List<PacketHugeStockSnapshot.Entry> entries = new ArrayList<>();
            boolean truncated = false;
            for (HugeStack stack : snapshot.stacks()) {
                ResourceKey key = stack.key();
                HugeCount exact = stack.count();
                if (exact == null) {
                    continue;
                }
                IAEItemStack template = channel.createStack(key.toItemStack());
                if (template == null) {
                    continue;
                }
                IAEItemStack aggregate = aggregateList.findPrecise(template);
                long longView = aggregate == null ? 0L : aggregate.getStackSize();
                if (!exact.exceedsLong() && exact.toLongSaturated() <= longView) {
                    continue;
                }
                entries.add(new PacketHugeStockSnapshot.Entry(key.toItemStack(), exact));
                if (entries.size() >= PacketHugeStockSnapshot.MAX_ENTRIES) {
                    truncated = true;
                    break;
                }
            }
            AE2Enhanced.network.sendTo(new PacketHugeStockSnapshot(message.windowId, message.requestId,
                    truncated, entries), player);
        }

        @Override
        public IMessage onMessage(PacketTerminalHugeRequest message, MessageContext ctx) {
            EntityPlayerMP player = ctx.getServerHandler().player;
            player.getServer().addScheduledTask(() -> respond(player, message));
            return null;
        }
    }
}

package com.github.aeddddd.ae2enhanced.network.packet;

import com.github.aeddddd.ae2enhanced.container.ContainerAssemblyFormed;
import io.netty.buffer.ByteBuf;
import net.minecraft.client.Minecraft;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

/**
 * 服务端 -> 客户端：装配枢纽当前搜索窗口的摘要.
 *
 * <p>只发送“命中总数 + 本窗口 54 个位置是否可见”，不发送完整索引映射：
 * 样板库可达十万条，整表同步会把每次按键变成数百 KB 的包。客户端凭这两个字段
 * 就能正确绘制滚动条范围、禁用无结果槽位，而窗口内容仍由原版槽位同步送达。</p>
 */
public final class PacketAssemblyFilter implements IMessage {

    private int matchCount;
    private long visibleMask;

    public PacketAssemblyFilter() {
    }

    public PacketAssemblyFilter(int matchCount, long visibleMask) {
        this.matchCount = matchCount;
        this.visibleMask = visibleMask;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        this.matchCount = buf.readInt();
        this.visibleMask = buf.readLong();
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeInt(this.matchCount);
        buf.writeLong(this.visibleMask);
    }

    public int getMatchCount() {
        return matchCount;
    }

    public long getVisibleMask() {
        return visibleMask;
    }

    public static final class Handler implements IMessageHandler<PacketAssemblyFilter, IMessage> {
        @Override
        public IMessage onMessage(PacketAssemblyFilter message, MessageContext ctx) {
            Minecraft.getMinecraft().addScheduledTask(() -> {
                if (Minecraft.getMinecraft().player != null
                        && Minecraft.getMinecraft().player.openContainer instanceof ContainerAssemblyFormed) {
                    ((ContainerAssemblyFormed) Minecraft.getMinecraft().player.openContainer)
                            .applyClientFilterSummary(message.getMatchCount(), message.getVisibleMask());
                }
            });
            return null;
        }
    }
}

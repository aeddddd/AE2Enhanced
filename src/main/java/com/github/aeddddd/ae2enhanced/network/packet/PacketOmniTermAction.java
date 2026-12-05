package com.github.aeddddd.ae2enhanced.network.packet;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.container.ContainerOmniTerm;
import com.github.aeddddd.ae2enhanced.container.ContainerSplicedTerm;
import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

/**
 * OmniTerminal 按钮操作网络包
 */
public class PacketOmniTermAction implements IMessage {

    private String action;
    private String value;

    public PacketOmniTermAction() {
    }

    public PacketOmniTermAction(String action, String value) {
        this.action = action;
        this.value = value;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        this.action = ByteBufUtils.readUTF8String(buf);
        this.value = ByteBufUtils.readUTF8String(buf);
    }

    @Override
    public void toBytes(ByteBuf buf) {
        ByteBufUtils.writeUTF8String(buf, this.action);
        ByteBufUtils.writeUTF8String(buf, this.value);
    }

    public static class Handler implements IMessageHandler<PacketOmniTermAction, IMessage> {

        @Override
        public IMessage onMessage(PacketOmniTermAction message, MessageContext ctx) {
            EntityPlayerMP player = ctx.getServerHandler().player;
            player.getServerWorld().addScheduledTask(() -> {
                if (!(player.openContainer instanceof ContainerOmniTerm)) return;
                ContainerOmniTerm c = (ContainerOmniTerm) player.openContainer;
                if (c instanceof ContainerSplicedTerm
                        && !((ContainerSplicedTerm) c).isActionAllowed(message.action)) return;
                switch (message.action) {
                    case "CraftMode":
                        // 线上 value 语义：1 = processing，0 = crafting（与按钮/设置一致）。
                        // setPatternCraftMode 的参数是“crafting 模式”，这里必须取反。
                        c.setPatternCraftMode(!"1".equals(message.value));
                        break;
                    case "Encode":
                        if ("2".equals(message.value)) {
                            c.encodeAndMoveToInventory();
                        } else if ("3".equals(message.value)) {
                            c.encodeMerged();
                        } else if ("4".equals(message.value)) {
                            c.encodeAndMoveMerged();
                        } else {
                            c.encode();
                        }
                        break;
                    case "ClearCrafting":
                        c.clearCrafting();
                        break;
                    case "ClearPattern":
                        c.clearPattern();
                        break;
                    case "MultiplyByTwo":
                        c.multiply(2);
                        break;
                    case "MultiplyByThree":
                        c.multiply(3);
                        break;
                    case "DivideByTwo":
                        c.divide(2);
                        break;
                    case "DivideByThree":
                        c.divide(3);
                        break;
                    case "IncreaseByOne":
                        c.increase(1);
                        break;
                    case "DecreaseByOne":
                        c.decrease(1);
                        break;
                    case "Substitute":
                        c.setSubstitute("1".equals(message.value));
                        break;
                    case "FluidSubstitute":
                        c.setFluidSubstitute(!c.isFluidSubstitute());
                        break;
                    case "CraftToNetwork":
                        if (c instanceof ContainerSplicedTerm) {
                            ((ContainerSplicedTerm) c).setCraftToNetwork("1".equals(message.value));
                        }
                        break;
                    case "AutoRefillBlank":
                        if (c instanceof ContainerSplicedTerm) {
                            ((ContainerSplicedTerm) c).setAutoRefillBlank("1".equals(message.value));
                        }
                        break;
                    case "CycleOutput":
                        c.cycleProcessingOutput();
                        break;
                    case "InterfaceLocate":
                        if (c instanceof ContainerSplicedTerm) {
                            ((ContainerSplicedTerm) c).locateInterface(player, message.value);
                        }
                        break;
                    case "StorageTransfer":
                        try {
                            String[] parts = message.value.split(":");
                            if (parts.length == 3) {
                                int start = Integer.parseInt(parts[1]);
                                int count = Integer.parseInt(parts[2]);
                                if ("player".equals(parts[0])) {
                                    c.storageTransferToPlayer(player, start, count);
                                } else if ("network".equals(parts[0])) {
                                    c.storageTransferToNetwork(start, count);
                                }
                            }
                        } catch (NumberFormatException ignored) {
                        }
                        break;
                    case "Scroll":
                        try {
                            int offset = Integer.parseInt(message.value);
                            c.setRCSlot(offset);
                        } catch (NumberFormatException e) {
                            AE2Enhanced.LOGGER.error("处理 Scroll 动作时数值解析失败: {}", message.value, e);
                        }
                        break;
                    case "PanelVisibility":
                        // 可拼接终端专用：客户端改布局后回写可见性位掩码。
                        // 其它容器不会发这个动作；先判类型，避免把可见性概念泄漏出去。
                        if (c instanceof ContainerSplicedTerm) {
                            try {
                                ((ContainerSplicedTerm) c).setPanelMask(Integer.parseInt(message.value));
                            } catch (NumberFormatException e) {
                                AE2Enhanced.LOGGER.error("处理 PanelVisibility 动作时数值解析失败: {}", message.value, e);
                            }
                        }
                        break;
                    default:
                        break;
                }
            });
            return null;
        }
    }
}

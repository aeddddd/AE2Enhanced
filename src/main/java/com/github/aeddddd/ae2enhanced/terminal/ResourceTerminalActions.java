package com.github.aeddddd.ae2enhanced.terminal;

import com.github.aeddddd.ae2enhanced.AE2Enhanced;
import com.github.aeddddd.ae2enhanced.terminal.packet.PacketMEMonitorableAction;
import net.minecraft.nbt.NBTTagCompound;

/**
 * 非物品资源终端动作的中性定义与发包入口.
 *
 * <p>本类不引用任何客户端 GUI 类型，服务端处理与客户端桥接共用同一份动作名，
 * 避免动作字符串在两侧各写一份而漂移.</p>
 */
public final class ResourceTerminalActions {

    public static final String ACTION_EXTRACT = "extract";
    public static final String ACTION_DEPOSIT = "deposit";
    public static final String ACTION_WORK = "work";

    private ResourceTerminalActions() {}

    /**
     * 组装资源动作包的 NBT 负载；不改动调用方传入的 {@code extra}.
     */
    static NBTTagCompound buildPayload(String resource, String action, long amount, NBTTagCompound extra) {
        NBTTagCompound nbt = extra != null ? extra.copy() : new NBTTagCompound();
        nbt.setString("Resource", resource);
        nbt.setString("Action", action);
        nbt.setLong("Amount", amount);
        return nbt;
    }

    /**
     * 发送统一资源动作包到服务端.
     */
    public static void send(String resource, String action, long amount, NBTTagCompound extra) {
        AE2Enhanced.network.sendToServer(new PacketMEMonitorableAction(
                PacketMEMonitorableAction.RESOURCE_ACTION,
                buildPayload(resource, action, amount, extra)));
    }
}

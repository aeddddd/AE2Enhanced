package com.github.aeddddd.ae2enhanced.client.gui.terminal;

import com.github.aeddddd.ae2enhanced.network.packet.PacketOmniPageResult;

/**
 * Omni 终端 GUI 的公共契约：让分页包与 AE2 终端 mixin 等桥接点统一覆盖
 * {@link GuiSplicedTerm}，而不依赖具体 GUI 类。
 *
 * <p>这里只声明"终端 GUI 必须响应"的最小集合；搜索框、repo、滚动条等
 * 属于具体实现。</p>
 */
public interface IOmniTerminalGui {
    /** R3 分页结果回填（服务端 {@code PacketOmniPageResult} 的落点）。 */
    void handlePageResult(PacketOmniPageResult packet);

    /** R3 变化通知（节流刷新）。 */
    void handleUpdateNotify();

    /** 原生接口终端的供应器/样板 NBT 更新；没有该面板的实现可忽略。 */
    default void postUpdate(net.minecraft.nbt.NBTTagCompound data) {
    }
}
